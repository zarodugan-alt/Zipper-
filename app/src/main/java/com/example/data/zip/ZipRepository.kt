package com.example.data.zip

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.data.db.AppDatabase
import com.example.data.db.ScanCacheDao
import com.example.data.db.ScanCacheEntry
import com.example.data.db.ZipMetaDao
import com.example.data.model.ExtractProgress
import com.example.data.model.ScanProgress
import com.example.data.model.Volume
import com.example.data.model.ZipEntryInfo
import com.example.data.model.ZipItem
import com.example.data.model.ZipSlideError
import com.example.data.model.ZipSource
import com.example.data.model.archiveBaseName
import com.example.data.model.isArchiveFileName
import com.example.data.model.isVisibleImageEntry
import com.example.data.model.naturalKey
import com.example.data.settings.AppSettings
import com.example.data.settings.SettingsRepository
import com.example.data.volume.VolumeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipException

@OptIn(ExperimentalCoroutinesApi::class)
class ZipRepository(
    private val app: Application,
    private val settings: SettingsRepository,
    private val metaDao: ZipMetaDao,
    private val volumes: VolumeRepository,
    private val scanCacheDao: ScanCacheDao = AppDatabase.get(app).scanCacheDao(),
) {

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val walkDispatcher = Dispatchers.IO.limitedParallelism(6)
    private val inspectDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val thumbDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val frameDispatcher = Dispatchers.IO.limitedParallelism(3)

    private val thumbDir: File by lazy {
        File(app.filesDir, "thumbs").apply { mkdirs() }
    }

    private val safTempDir: File by lazy {
        File(app.cacheDir, "saf_zips").apply {
            mkdirs()
            // Clear copies left behind by a previous process.
            listFiles()?.forEach { it.delete() }
        }
    }

    private val maxMemKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 6L).toInt().coerceAtLeast(8 * 1024)
    private val memCache = object : LruCache<String, Bitmap>(maxMemKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            ((value.width.toLong() * value.height * 4L) / 1024L).toInt().coerceAtLeast(1)
    }

    private data class InFlightDecode(
        val deferred: Deferred<Bitmap?>,
        var waiters: Int = 0
    )

    private val inFlightMutex = Mutex()
    private val inFlight = mutableMapOf<String, InFlightDecode>()

    private val _scanProgress = MutableStateFlow<ScanProgress>(ScanProgress.Idle)
    val scanProgressFlow: StateFlow<ScanProgress> = _scanProgress.asStateFlow()

    private val scanLock = Any()
    private var scanJob: Job? = null
    private var rescanQueued = false
    private var warmJob: Job? = null

    init {
        // Invalidate thumbnail cache when thumbnailPx changes in settings
        repoScope.launch {
            settings.settings
                .map { it.thumbnailPx }
                .distinctUntilChanged()
                .drop(1)
                .collect { clearCache() }
        }
    }

    // =========================================================================================
    // Scanning
    // =========================================================================================

    /**
     * Starts a library scan in the app scope (no WorkManager scheduling delay). If a scan is
     * already running and [force] is true, one more pass is queued so changes made meanwhile
     * (e.g. a permission grant) are picked up.
     */
    fun requestScan(force: Boolean = true): Job {
        synchronized(scanLock) {
            val running = scanJob
            if (running != null && running.isActive) {
                if (force) rescanQueued = true
                return running
            }
            val job = repoScope.launch {
                while (true) {
                    synchronized(scanLock) { rescanQueued = false }
                    runScan(targetVolumeId = null)
                    val again = synchronized(scanLock) { rescanQueued }
                    if (!again) break
                }
            }
            scanJob = job
            return job
        }
    }

    fun scan(): Flow<ScanProgress> = flow {
        requestScan(force = true).join()
        emit(_scanProgress.value)
    }

    suspend fun rescanNow() {
        requestScan(force = true).join()
    }

    suspend fun rescanVolumeNow(volumeId: String) {
        withContext(Dispatchers.IO) { runScan(targetVolumeId = volumeId) }
    }

    private data class Candidate(
        val path: String,
        val volumeId: String,
        val name: String,
        val sizeBytes: Long,
        val lastModified: Long,
        val file: File?,
        val docUri: Uri?,
    )

    /** Coalesces Room writes so the UI list updates a few times per second, not per file. */
    private inner class BatchWriter {
        private val mutex = Mutex()
        private val buffer = ArrayList<ScanCacheEntry>(64)
        private var lastFlush = System.currentTimeMillis()

        suspend fun add(entry: ScanCacheEntry) {
            val toWrite = mutex.withLock {
                buffer.add(entry)
                if (buffer.size >= 64 || System.currentTimeMillis() - lastFlush >= 300L) drainLocked() else null
            }
            if (toWrite != null) scanCacheDao.upsertAll(toWrite)
        }

        suspend fun flush() {
            val toWrite = mutex.withLock { drainLocked() }
            if (toWrite != null) scanCacheDao.upsertAll(toWrite)
        }

        private fun drainLocked(): List<ScanCacheEntry>? {
            lastFlush = System.currentTimeMillis()
            if (buffer.isEmpty()) return null
            val copy = ArrayList(buffer)
            buffer.clear()
            return copy
        }
    }

    private suspend fun runScan(targetVolumeId: String?) {
        val startMs = System.currentTimeMillis()
        warmJob?.cancel()
        try {
            coroutineScope {
                val appSettings = settings.settings.first()
                val discovered = volumes.currentVolumes()
                val targets = buildScanTargets(discovered, appSettings)
                    .filter { targetVolumeId == null || it.id == targetVolumeId }
                    .filter { it.isMounted && it.isReadable }

                if (targets.isEmpty()) {
                    _scanProgress.value = ScanProgress.Done(0, System.currentTimeMillis() - startMs)
                    return@coroutineScope
                }

                val existing = scanCacheDao.getAll().associateBy { it.path }
                val seen = ConcurrentHashMap.newKeySet<String>()
                val completedVolumes = ConcurrentHashMap.newKeySet<String>()
                val found = AtomicInteger(0)
                val pending = AtomicInteger(0)
                val volumesDone = AtomicInteger(0)
                val lastPublish = AtomicLong(0L)
                val writer = BatchWriter()
                val inspectQueue = Channel<Candidate>(Channel.UNLIMITED)

                fun publish(force: Boolean = false) {
                    val now = System.currentTimeMillis()
                    if (!force && now - lastPublish.get() < 120L) return
                    lastPublish.set(now)
                    _scanProgress.value = ScanProgress.Scanning(
                        volumesDone = volumesDone.get(),
                        volumesTotal = targets.size,
                        found = found.get(),
                        pending = pending.get()
                    )
                }
                publish(force = true)

                // Periodic flush so a handful of finds show up even while the walk continues.
                val ticker = launch {
                    while (isActive) {
                        delay(350L)
                        writer.flush()
                        publish(force = true)
                    }
                }

                // Phase 2: inspect new/changed archives in parallel.
                val inspectors = List(4) {
                    launch(inspectDispatcher) {
                        for (c in inspectQueue) {
                            val entry = inspect(c)
                            writer.add(entry)
                            pending.decrementAndGet()
                            publish()
                        }
                    }
                }

                // Phase 1: discovery. Every file found is written immediately (uninspected) so
                // the library fills in as fast as the disk can be listed.
                val onCandidate: suspend (Candidate) -> Unit = handler@{ c ->
                    if (!seen.add(c.path)) return@handler
                    found.incrementAndGet()
                    val cached = existing[c.path]
                    val unchanged = cached != null && cached.inspected &&
                        cached.sizeBytes == c.sizeBytes && cached.lastModified == c.lastModified
                    if (unchanged) {
                        if (cached!!.volumeId != c.volumeId || cached.fileName != c.name) {
                            writer.add(cached.copy(volumeId = c.volumeId, fileName = c.name))
                        }
                    } else {
                        writer.add(
                            ScanCacheEntry(
                                path = c.path,
                                volumeId = c.volumeId,
                                fileName = c.name,
                                sizeBytes = c.sizeBytes,
                                lastModified = c.lastModified,
                                imageCount = cached?.imageCount ?: 0,
                                hasCover = false,
                                isEncrypted = false,
                                isCorrupt = false,
                                scannedAt = System.currentTimeMillis(),
                                inspected = false,
                                coverEntry = null
                            )
                        )
                        pending.incrementAndGet()
                        inspectQueue.send(c)
                    }
                    publish()
                }

                // MediaStore knows about most files already: query it first for instant results.
                val mediaStoreJob = launch(walkDispatcher) {
                    runCatching { mediaStoreCandidates(targets, appSettings) }
                        .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "MediaStore query failed", it) }
                        .getOrNull()
                        .orEmpty()
                        .forEach { onCandidate(it) }
                }

                // Then walk the filesystem for anything MediaStore has not indexed.
                val walkers = targets.map { vol ->
                    launch(walkDispatcher) {
                        try {
                            val root = vol.root
                            if (root != null && vol.permissionPath == "Direct") {
                                walkDirect(vol, root, appSettings, onCandidate)
                            } else if (vol.safUri != null) {
                                walkSaf(vol, vol.safUri, appSettings, onCandidate)
                            }
                            completedVolumes.add(vol.id)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Log.w(TAG, "Walking ${vol.id} failed", t)
                        } finally {
                            volumesDone.incrementAndGet()
                            publish(force = true)
                        }
                    }
                }

                walkers.joinAll()
                mediaStoreJob.join()
                inspectQueue.close()
                inspectors.joinAll()
                ticker.cancelAndJoin()
                writer.flush()

                // Prune rows that disappeared — only for volumes that were walked completely.
                for (volId in completedVolumes) {
                    val stale = scanCacheDao.pathsForVolume(volId).filter { it !in seen }
                    if (stale.isNotEmpty()) scanCacheDao.deleteByPaths(stale)
                }

                if (targetVolumeId == null) {
                    sweepThumbnailCache(scanCacheDao.getAll(), appSettings.thumbnailPx)
                }

                _scanProgress.value = ScanProgress.Done(
                    total = found.get(),
                    elapsedMs = System.currentTimeMillis() - startMs
                )
                startWarmThumbnails()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Scan failed", t)
            _scanProgress.value = ScanProgress.Failed(t)
        }
    }

    private suspend fun walkDirect(
        vol: Volume,
        root: File,
        appSettings: AppSettings,
        onFound: suspend (Candidate) -> Unit
    ) = coroutineScope {
        val maxDepth = if (appSettings.includeSubfolders) MAX_DEPTH else 0
        val top = root.listFiles() ?: return@coroutineScope
        for (child in top) {
            val name = child.name
            if (!appSettings.showHidden && name.startsWith(".")) continue
            if (isArchiveFileName(name) && child.isFile) {
                onFound(directCandidate(child, vol.id))
                continue
            }
            if (maxDepth == 0 || isSkippedDir(root, name)) continue
            if (!child.isDirectory) continue
            // Fan out over top-level folders so large trees are listed in parallel.
            launch(walkDispatcher) {
                walkDirectInner(child, 1, maxDepth, appSettings.showHidden, vol.id, onFound)
            }
        }
    }

    private suspend fun walkDirectInner(
        dir: File,
        depth: Int,
        maxDepth: Int,
        showHidden: Boolean,
        volumeId: String,
        onFound: suspend (Candidate) -> Unit
    ) {
        currentCoroutineContext().ensureActive()
        val children = dir.listFiles() ?: return
        for (child in children) {
            val name = child.name
            if (!showHidden && name.startsWith(".")) continue
            if (isArchiveFileName(name) && child.isFile) {
                onFound(directCandidate(child, volumeId))
                continue
            }
            if (depth >= maxDepth || isSkippedDir(dir, name)) continue
            if (child.isDirectory) {
                walkDirectInner(child, depth + 1, maxDepth, showHidden, volumeId, onFound)
            }
        }
    }

    /** Android/data and Android/obb are unreadable on modern Android; Android/media is kept
     *  because WhatsApp and Telegram store received documents there. */
    private fun isSkippedDir(parent: File, name: String): Boolean =
        (parent.name == "Android" && (name == "data" || name == "obb")) ||
            name == ".thumbnails" || name == "LOST.DIR" || name == ".Trash" || name == ".trash"

    private fun directCandidate(file: File, volumeId: String) = Candidate(
        path = file.absolutePath,
        volumeId = volumeId,
        name = file.name,
        sizeBytes = file.length(),
        lastModified = file.lastModified(),
        file = file,
        docUri = null
    )

    private fun mediaStoreCandidates(targets: List<Volume>, appSettings: AppSettings): List<Candidate> {
        if (!volumes.hasAllFilesAccess()) return emptyList()
        val directVolumes = targets.filter { it.root != null && it.permissionPath == "Direct" }
        if (directVolumes.isEmpty()) return emptyList()

        // Query each external volume explicitly (internal + every SD card / USB drive), plus the
        // aggregate view, so OEMs whose "external" view omits removable media are still covered.
        val collections = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val names = runCatching { MediaStore.getExternalVolumeNames(app) }.getOrDefault(emptySet())
            (names.map { MediaStore.Files.getContentUri(it) } +
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)).distinct()
        } else {
            listOf(MediaStore.Files.getContentUri("external"))
        }
        @Suppress("DEPRECATION")
        val dataCol = MediaStore.Files.FileColumns.DATA
        val selection = "$dataCol LIKE ? OR $dataCol LIKE ?"
        val args = arrayOf("%.zip", "%.cbz")
        val maxDepth = if (appSettings.includeSubfolders) MAX_DEPTH else 0

        val out = ArrayList<Candidate>()
        val seenPaths = HashSet<String>()
        for (collection in collections) runCatching {
        app.contentResolver.query(collection, arrayOf(dataCol), selection, args, null)?.use { c ->
            val idx = c.getColumnIndexOrThrow(dataCol)
            while (c.moveToNext()) {
                val path = c.getString(idx) ?: continue
                if (!seenPaths.add(path)) continue
                if (!isArchiveFileName(path)) continue
                val vol = directVolumes
                    .filter { path.startsWith(it.root!!.absolutePath + "/") }
                    .maxByOrNull { it.root!!.absolutePath.length } ?: continue
                val rel = path.removePrefix(vol.root!!.absolutePath + "/")
                val segments = rel.split('/')
                if (segments.size - 1 > maxDepth) continue
                if (!appSettings.showHidden && segments.any { it.startsWith(".") }) continue
                if (rel.startsWith("Android/data/") || rel.startsWith("Android/obb/")) continue
                val file = File(path)
                if (!file.isFile) continue
                out.add(directCandidate(file, vol.id))
            }
        }
        }.onFailure { Log.w(TAG, "MediaStore query failed for $collection", it) }
        return out
    }

    /**
     * Walks a SAF tree with one children query per directory. (DocumentFile issues a separate
     * provider query for every name/size/type lookup, which is orders of magnitude slower.)
     */
    private suspend fun walkSaf(
        vol: Volume,
        treeUri: Uri,
        appSettings: AppSettings,
        onFound: suspend (Candidate) -> Unit
    ) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val maxDepth = if (appSettings.includeSubfolders) MAX_DEPTH else 0
        val stack = ArrayDeque<Pair<String, Int>>()
        stack.addLast(rootDocId to 0)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (docId, depth) = stack.removeLast()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val found = ArrayList<Candidate>()
            runCatching {
                app.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        if (!appSettings.showHidden && name.startsWith(".")) continue
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < maxDepth && name != "data" && name != "obb" && name != ".thumbnails") {
                                stack.addLast(id to depth + 1)
                            }
                        } else if (isArchiveFileName(name)) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            found.add(
                                Candidate(
                                    path = docUri.toString(),
                                    volumeId = vol.id,
                                    name = name,
                                    sizeBytes = if (c.isNull(3)) 0L else c.getLong(3),
                                    lastModified = if (c.isNull(4)) 0L else c.getLong(4),
                                    file = null,
                                    docUri = docUri
                                )
                            )
                        }
                    }
                }
            }.onFailure { Log.w(TAG, "SAF listing failed for $childrenUri", it) }
            for (candidate in found) onFound(candidate)
        }
    }

    private fun inspect(c: Candidate): ScanCacheEntry {
        var imageCount = 0
        var hasCover = false
        var isEncrypted = false
        var isCorrupt = false
        var cover: String? = null

        val source: ZipSource = if (c.file != null) ZipSource.Direct(c.file) else ZipSource.Saf(c.docUri!!, c.name)
        try {
            val handle = openHandle(source, allowTempCopy = false)
            if (handle != null) {
                handle.use { h ->
                    val names = h.imageNames
                    imageCount = names.size
                    cover = ZipIo.resolveCoverName(names)
                    hasCover = cover != null
                    // Probe one entry so unsupported compression / encryption is caught now.
                    val probe = cover ?: h.entries.firstOrNull { !it.isDirectory }?.name
                    if (probe != null) h.openStream(probe)?.use { it.read() }
                }
            } else {
                // SAF provider without seekable file descriptors: stream the archive once.
                val names = ArrayList<String>()
                ZipIo.stream({ app.contentResolver.openInputStream(c.docUri!!) }) { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (isVisibleImageEntry(entry.name, entry.isDirectory)) names.add(entry.name)
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                } ?: run { isCorrupt = true }
                imageCount = names.size
                cover = ZipIo.resolveCoverName(names)
                hasCover = cover != null
            }
        } catch (t: Throwable) {
            if (ZipIo.isEncryptedError(t)) isEncrypted = true else isCorrupt = true
        }

        return ScanCacheEntry(
            path = c.path,
            volumeId = c.volumeId,
            fileName = c.name,
            sizeBytes = c.sizeBytes,
            lastModified = c.lastModified,
            imageCount = imageCount,
            hasCover = hasCover,
            isEncrypted = isEncrypted,
            isCorrupt = isCorrupt,
            scannedAt = System.currentTimeMillis(),
            inspected = true,
            coverEntry = cover
        )
    }

    private fun buildScanTargets(discovered: List<Volume>, appSettings: AppSettings): List<Volume> {
        val list = discovered.toMutableList()
        val knownSafs = list.mapNotNull { it.safUri?.toString() }.toSet()
        for (rawUri in appSettings.customScanRoots) {
            if (rawUri in knownSafs) continue
            val uri = Uri.parse(rawUri)
            val doc = runCatching { DocumentFile.fromTreeUri(app, uri) }.getOrNull()
            val isReadable = runCatching { doc?.canRead() == true }.getOrDefault(false)
            val label = runCatching { doc?.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Custom folder"
            list.add(
                Volume(
                    id = "saf:${rawUri.hashCode().toUInt().toString(16)}",
                    label = label,
                    root = null,
                    safUri = uri,
                    isRemovable = false,
                    isMounted = isReadable,
                    isReadable = isReadable,
                    permissionPath = if (isReadable) "SAF" else "None"
                )
            )
        }
        // A volume that is directly readable makes SAF folders inside it redundant.
        return list
    }

    // =========================================================================================
    // Library observation
    // =========================================================================================

    fun observeCached(): Flow<List<ZipItem>> {
        return combine(
            scanCacheDao.observeAll(),
            metaDao.observeAll(),
            volumes.observeVolumes(),
            settings.settings.map { it.customScanRoots }.distinctUntilChanged()
        ) { cacheEntries, metas, currentVolumes, customRoots ->
            val metaByPath = metas.associateBy { it.path }
            val volumeById = currentVolumes.associateBy { it.id }

            cacheEntries.map { entry ->
                val meta = metaByPath[entry.path]
                val vol = volumeById[entry.volumeId]
                val isSaf = entry.path.startsWith("content://")
                val isMounted = when {
                    vol != null -> vol.isMounted && vol.isReadable
                    isSaf -> customRoots.any { entry.path.startsWith(it) }
                    else -> false
                }
                entry.toZipItem(
                    favorite = meta?.favorite == true,
                    lastFrameIndex = meta?.lastFrameIndex ?: 0,
                    watchCount = meta?.watchCount ?: 0,
                    lastOpenedAt = meta?.updatedAt ?: 0L,
                    isMounted = isMounted
                )
            }
        }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    private fun ScanCacheEntry.toZipItem(
        favorite: Boolean,
        lastFrameIndex: Int,
        watchCount: Int,
        lastOpenedAt: Long,
        isMounted: Boolean
    ): ZipItem {
        val isSaf = path.startsWith("content://")
        return ZipItem(
            path = path,
            displayName = fileName,
            source = if (isSaf) ZipSource.Saf(Uri.parse(path), fileName) else ZipSource.Direct(File(path)),
            volumeId = volumeId,
            sizeBytes = sizeBytes,
            lastModified = lastModified,
            imageCount = imageCount,
            hasCover = hasCover,
            isEncrypted = isEncrypted,
            isCorrupt = isCorrupt,
            favorite = favorite,
            isVolumeMounted = isMounted,
            lastFrameIndex = lastFrameIndex,
            watchCount = watchCount,
            inspected = inspected,
            coverEntry = coverEntry,
            lastOpenedAt = lastOpenedAt
        )
    }

    suspend fun getZipItem(path: String): ZipItem? = withContext(Dispatchers.IO) {
        val entry = scanCacheDao.getByPath(path) ?: return@withContext null
        val meta = metaDao.get(path)
        val vol = volumes.volumeFor(path)
        val isSaf = path.startsWith("content://")
        entry.toZipItem(
            favorite = meta?.favorite == true,
            lastFrameIndex = meta?.lastFrameIndex ?: 0,
            watchCount = meta?.watchCount ?: 0,
            lastOpenedAt = meta?.updatedAt ?: 0L,
            isMounted = vol?.let { it.isMounted && it.isReadable } ?: isSaf
        )
    }

    // =========================================================================================
    // Archive access
    // =========================================================================================

    /**
     * Opens an archive for random access. SAF documents are opened through their file
     * descriptor (no copy); if the provider cannot supply a seekable descriptor we either stage
     * a temp copy ([allowTempCopy]) or return null so callers can fall back to streaming.
     */
    private fun openHandle(source: ZipSource, allowTempCopy: Boolean): ZipHandle? {
        return when (source) {
            is ZipSource.Direct -> ZipIo.open(source.file)
            is ZipSource.Saf -> {
                val pfd = runCatching { app.contentResolver.openFileDescriptor(source.uri, "r") }.getOrNull()
                if (pfd != null) {
                    try {
                        return ZipIo.open(File("/proc/self/fd/${pfd.fd}"), pfd = pfd)
                    } catch (t: Throwable) {
                        runCatching { pfd.close() }
                        if (ZipIo.isEncryptedError(t)) throw t
                    }
                }
                if (!allowTempCopy) return null
                val temp = File(safTempDir, "z_${source.uri.toString().hashCode().toUInt().toString(16)}_${System.nanoTime()}.zip")
                val input = app.contentResolver.openInputStream(source.uri)
                    ?: throw ZipSlideError.SafAccessLost(source.uri)
                input.use { ins -> FileOutputStream(temp).use { out -> ins.copyTo(out, 256 * 1024) } }
                try {
                    ZipIo.open(temp, tempFile = temp)
                } catch (t: Throwable) {
                    temp.delete()
                    throw t
                }
            }
        }
    }

    private fun mapOpenError(zip: ZipItem, t: Throwable): Throwable = when {
        t is ZipSlideError -> t
        t is CancellationException -> t
        ZipIo.isEncryptedError(t) -> ZipSlideError.EncryptedZip(zip.path)
        t is ZipException -> ZipSlideError.CorruptZip(zip.path, t)
        t is SecurityException -> ZipSlideError.PermissionDenied(zip.path)
        t is java.io.FileNotFoundException -> ZipSlideError.FileNotFound(zip.path)
        else -> ZipSlideError.CorruptZip(zip.path, t)
    }

    private fun checkDirectReadable(zip: ZipItem) {
        val src = zip.source
        if (src is ZipSource.Direct) {
            if (!src.file.exists()) throw ZipSlideError.FileNotFound(zip.path)
            if (!src.file.canRead()) throw ZipSlideError.PermissionDenied(zip.path)
        }
    }

    // =========================================================================================
    // Thumbnails
    // =========================================================================================

    /** Memory-cache lookup only — safe to call from the main thread. */
    fun peekThumbnail(zip: ZipItem, px: Int): Bitmap? =
        memCache.get(thumbHash(zip.path, zip.lastModified, zip.sizeBytes, px))

    suspend fun thumbnail(zip: ZipItem, px: Int): Bitmap? = thumbnailInternal(zip, px, cacheInMemory = true)

    private suspend fun thumbnailInternal(zip: ZipItem, px: Int, cacheInMemory: Boolean): Bitmap? {
        if (zip.isCorrupt || zip.isEncrypted) return null
        currentCoroutineContext().ensureActive()

        val hash = thumbHash(zip.path, zip.lastModified, zip.sizeBytes, px)

        memCache.get(hash)?.let { return it }

        val diskFile = thumbFile(hash)
        if (diskFile.exists() && diskFile.length() > 0L) {
            if (!cacheInMemory) return null
            val decoded = withContext(thumbDispatcher) {
                runCatching {
                    val opts = BitmapFactory.Options()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        opts.inPreferredConfig = Bitmap.Config.HARDWARE
                    }
                    BitmapFactory.decodeFile(diskFile.absolutePath, opts)
                        ?: BitmapFactory.decodeFile(diskFile.absolutePath)
                }.getOrNull()
            }
            if (decoded != null) {
                memCache.put(hash, decoded)
                return decoded
            }
        }

        val entry = inFlightMutex.withLock {
            val existing = inFlight[hash]
            if (existing != null && existing.deferred.isActive) {
                existing.waiters++
                existing
            } else {
                val created = InFlightDecode(
                    deferred = repoScope.async(thumbDispatcher) {
                        generateAndCacheThumbnail(zip, px, hash, diskFile)
                    },
                    waiters = 1
                )
                inFlight[hash] = created
                created
            }
        }

        val bitmap = try {
            entry.deferred.await()
        } finally {
            withContext(NonCancellable) {
                inFlightMutex.withLock {
                    entry.waiters--
                    if (entry.waiters <= 0) {
                        if (inFlight[hash] === entry) inFlight.remove(hash)
                        if (entry.deferred.isActive) entry.deferred.cancel()
                    }
                }
            }
        }
        if (bitmap != null && cacheInMemory) memCache.put(hash, bitmap)
        return bitmap
    }

    private suspend fun generateAndCacheThumbnail(
        zip: ZipItem,
        px: Int,
        hash: String,
        diskFile: File
    ): Bitmap? {
        currentCoroutineContext().ensureActive()
        val bytes = readCoverBytes(zip) ?: return null

        currentCoroutineContext().ensureActive()
        val bitmap = ZipIo.decode(bytes, ZipIo.thumbScale(px), hardware = false) ?: return null

        currentCoroutineContext().ensureActive()
        val tmpFile = File(thumbDir, "$hash.jpg.tmp")
        val wrote = runCatching {
            FileOutputStream(tmpFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            if (diskFile.exists()) diskFile.delete()
            tmpFile.renameTo(diskFile)
        }.getOrDefault(false)
        if (!wrote && tmpFile.exists()) tmpFile.delete()
        return bitmap
    }

    private fun readCoverBytes(zip: ZipItem): ByteArray? {
        try {
            val handle = openHandle(zip.source, allowTempCopy = false)
            if (handle != null) {
                return handle.use { h ->
                    val name = zip.coverEntry?.takeIf { h.has(it) }
                        ?: ZipIo.resolveCoverName(h.imageNames)
                        ?: return@use null
                    h.readBytes(name)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (zip.source is ZipSource.Direct) return null
        }
        val src = zip.source as? ZipSource.Saf ?: return null
        return readCoverBytesFromSafStream(src.uri, zip.coverEntry)
    }

    private fun readCoverBytesFromSafStream(uri: Uri, knownCover: String?): ByteArray? = runCatching {
        val candidates = ArrayList<Pair<String, ByteArray>>()
        ZipIo.stream({ app.contentResolver.openInputStream(uri) }) { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (isVisibleImageEntry(name, entry.isDirectory)) {
                    if (knownCover != null && name == knownCover) return@stream zis.readBytes()
                    if (name.substringAfterLast('/').equals("1.jpg", ignoreCase = true)) {
                        return@stream zis.readBytes()
                    }
                    if (candidates.size < 24 || name.substringAfterLast('/').startsWith("1.")) {
                        candidates.add(name to zis.readBytes())
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
            val chosen = ZipIo.resolveCoverName(candidates.map { it.first })
            candidates.firstOrNull { it.first == chosen }?.second
        }
    }.getOrNull()

    private fun thumbHash(path: String, lastModified: Long, sizeBytes: Long, px: Int): String =
        "${path}|$lastModified|$sizeBytes|$px".hashCode().toUInt().toString(16)

    private fun thumbFile(hash: String): File = File(thumbDir, "$hash.jpg")

    private suspend fun invalidateThumb(path: String, lastModified: Long, sizeBytes: Long) {
        val activePx = runCatching { settings.settings.first().thumbnailPx }.getOrDefault(512)
        val commonSizes = setOf(192, 256, 384, 512, 768, 1024, activePx)
        for (px in commonSizes) {
            val hash = thumbHash(path, lastModified, sizeBytes, px)
            memCache.remove(hash)
            thumbFile(hash).delete()
        }
    }

    private fun sweepThumbnailCache(entries: List<ScanCacheEntry>, currentPx: Int) {
        val validNames = HashSet<String>(entries.size * 8)
        val pxSet = setOf(currentPx, 192, 256, 384, 512, 768, 1024)
        for (entry in entries) {
            for (px in pxSet) {
                validNames.add("${thumbHash(entry.path, entry.lastModified, entry.sizeBytes, px)}.jpg")
            }
        }
        thumbDir.listFiles()?.forEach { file ->
            if (file.name !in validNames) file.delete()
        }
    }

    private fun startWarmThumbnails() {
        warmJob?.cancel()
        warmJob = repoScope.launch {
            delay(1500L) // let on-screen thumbnails go first
            runCatching { warmMissingThumbnails() }
        }
    }

    /** Pre-generates disk thumbnails for archives that don't have one yet (one at a time). */
    suspend fun warmMissingThumbnails(onProgress: ((Int, Int) -> Unit)? = null) =
        withContext(Dispatchers.IO) {
            val px = settings.settings.first().thumbnailPx
            val metaByPath = metaDao.observeAll().first().associateBy { it.path }
            val pending = scanCacheDao.getAll()
                .filter { it.inspected && it.hasCover && !it.isCorrupt && !it.isEncrypted }
                .filter { !thumbFile(thumbHash(it.path, it.lastModified, it.sizeBytes, px)).exists() }
                .map { e ->
                    e.toZipItem(
                        favorite = metaByPath[e.path]?.favorite == true,
                        lastFrameIndex = 0,
                        watchCount = 0,
                        lastOpenedAt = 0L,
                        isMounted = true
                    )
                }
            val total = pending.size
            pending.forEachIndexed { idx, item ->
                currentCoroutineContext().ensureActive()
                runCatching { thumbnailInternal(item, px, cacheInMemory = false) }
                onProgress?.invoke(idx + 1, total)
            }
        }

    // =========================================================================================
    // Entries
    // =========================================================================================

    suspend fun listEntries(zip: ZipItem): List<ZipEntryInfo> = withContext(Dispatchers.IO) {
        checkDirectReadable(zip)
        val handle = try {
            openHandle(zip.source, allowTempCopy = false)
        } catch (t: Throwable) {
            throw mapOpenError(zip, t)
        }
        if (handle != null) {
            return@withContext handle.use { h ->
                h.entries.asSequence()
                    .filter { !it.name.startsWith("__MACOSX/") }
                    .map {
                        ZipEntryInfo(
                            name = it.name,
                            isDirectory = it.isDirectory,
                            sizeBytes = it.size.coerceAtLeast(0L),
                            compressedSize = it.compressedSize.coerceAtLeast(0L)
                        )
                    }
                    .toList()
            }
        }
        val src = zip.source as ZipSource.Saf
        try {
            ZipIo.stream({ app.contentResolver.openInputStream(src.uri) }) { zis ->
                val list = ArrayList<ZipEntryInfo>()
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.name.startsWith("__MACOSX/")) {
                        list.add(
                            ZipEntryInfo(
                                name = entry.name,
                                isDirectory = entry.isDirectory,
                                sizeBytes = entry.size.coerceAtLeast(0L),
                                compressedSize = entry.compressedSize.coerceAtLeast(0L)
                            )
                        )
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
                list
            } ?: throw ZipSlideError.SafAccessLost(src.uri)
        } catch (t: Throwable) {
            throw mapOpenError(zip, t)
        }
    }

    suspend fun listImageEntries(zip: ZipItem): List<ZipEntryInfo> = withContext(Dispatchers.IO) {
        val natural = settings.settings.first().naturalSort
        val entries = listEntries(zip).filter { isVisibleImageEntry(it.name, it.isDirectory) }
        sortNames(entries, natural) { it.name }
    }

    private fun <T> sortNames(list: List<T>, natural: Boolean, name: (T) -> String): List<T> =
        if (natural) {
            list.map { naturalKey(name(it)) to it }.sortedBy { it.first }.map { it.second }
        } else {
            list.sortedBy { name(it).lowercase() }
        }

    // =========================================================================================
    // Reads
    // =========================================================================================

    suspend fun readEntry(zip: ZipItem, entryName: String, targetPx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            val bytes = readEntryBytes(zip, entryName) ?: return@withContext null
            currentCoroutineContext().ensureActive()
            ZipIo.decode(bytes, ZipIo.frameScale(targetPx, targetPx), hardware = true)
        }

    private fun readEntryBytes(zip: ZipItem, entryName: String): ByteArray? {
        val handle = openHandle(zip.source, allowTempCopy = false)
        if (handle != null) return handle.use { it.readBytes(entryName) }
        val src = zip.source as? ZipSource.Saf ?: return null
        return ZipIo.stream({ app.contentResolver.openInputStream(src.uri) }) { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == entryName) return@stream zis.readBytes()
                zis.closeEntry()
                entry = zis.nextEntry
            }
            null
        }
    }

    /**
     * Opens the archive once for the whole slideshow. SAF archives use their file descriptor
     * directly when possible and are only staged to a temp file as a last resort.
     */
    suspend fun openSlideshowSession(zip: ZipItem): SlideshowZipSession = withContext(Dispatchers.IO) {
        checkDirectReadable(zip)
        val natural = settings.settings.first().naturalSort
        val handle = try {
            openHandle(zip.source, allowTempCopy = true)!!
        } catch (t: Throwable) {
            throw mapOpenError(zip, t)
        }
        val images = sortNames(handle.imageNames, natural) { it }
        SlideshowZipSession(handle, images)
    }

    suspend fun readEntryFromSession(
        session: SlideshowZipSession,
        entryName: String,
        targetPx: Int
    ): Bitmap? = readFrame(session, entryName, targetPx, targetPx)

    /** Decodes one slideshow frame sized for the screen, on a dedicated frame pool. */
    suspend fun readFrame(
        session: SlideshowZipSession,
        entryName: String,
        screenLong: Int,
        screenShort: Int
    ): Bitmap? = withContext(frameDispatcher) {
        currentCoroutineContext().ensureActive()
        val bytes = session.readEntryBytes(entryName) ?: return@withContext null
        currentCoroutineContext().ensureActive()
        ZipIo.decode(bytes, ZipIo.frameScale(screenLong, screenShort), hardware = true)
    }

    // =========================================================================================
    // Writes
    // =========================================================================================

    suspend fun rename(zip: ZipItem, newName: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = newName.trim()
            require(trimmed.isNotEmpty()) { "Filename cannot be empty." }
            val originalExt = zip.displayName.substringAfterLast('.', "zip")
            val finalName = if (isArchiveFileName(trimmed)) trimmed else "$trimmed.$originalExt"

            when (val src = zip.source) {
                is ZipSource.Direct -> {
                    val file = src.file
                    if (!file.exists()) throw ZipSlideError.FileNotFound(zip.path)
                    val parent = file.parentFile ?: throw ZipSlideError.ReadOnly(zip.path)
                    if (!parent.canWrite()) throw ZipSlideError.ReadOnly(zip.path)
                    val target = File(parent, finalName)
                    if (!file.renameTo(target)) {
                        throw ZipSlideError.ReadOnly(zip.path)
                    }

                    invalidateThumb(zip.path, zip.lastModified, zip.sizeBytes)
                    val oldCache = scanCacheDao.getByPath(zip.path)
                    scanCacheDao.deleteByPath(zip.path)
                    if (oldCache != null) {
                        scanCacheDao.upsert(
                            oldCache.copy(
                                path = target.absolutePath,
                                fileName = target.name,
                                lastModified = target.lastModified(),
                                sizeBytes = target.length()
                            )
                        )
                    }
                    val oldMeta = metaDao.get(zip.path)
                    if (oldMeta != null) {
                        metaDao.delete(zip.path)
                        metaDao.upsert(oldMeta.copy(path = target.absolutePath))
                    }
                    target
                }

                is ZipSource.Saf -> {
                    val doc = DocumentFile.fromSingleUri(app, src.uri)
                        ?: throw ZipSlideError.SafAccessLost(src.uri)
                    if (!doc.canWrite() || !doc.renameTo(finalName)) {
                        throw ZipSlideError.ReadOnly(zip.path)
                    }
                    invalidateThumb(zip.path, zip.lastModified, zip.sizeBytes)
                    val oldCache = scanCacheDao.getByPath(zip.path)
                    if (oldCache != null) {
                        scanCacheDao.upsert(oldCache.copy(fileName = finalName))
                    }
                    File(finalName)
                }
            }
        }
    }

    suspend fun delete(zip: ZipItem): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            when (val src = zip.source) {
                is ZipSource.Direct -> {
                    val file = src.file
                    if (file.exists()) {
                        if (!file.delete()) throw ZipSlideError.ReadOnly(zip.path)
                    }
                }

                is ZipSource.Saf -> {
                    val doc = DocumentFile.fromSingleUri(app, src.uri)
                        ?: throw ZipSlideError.SafAccessLost(src.uri)
                    if (!doc.delete()) throw ZipSlideError.ReadOnly(zip.path)
                }
            }
            invalidateThumb(zip.path, zip.lastModified, zip.sizeBytes)
            scanCacheDao.deleteByPath(zip.path)
            metaDao.delete(zip.path)
        }
    }

    suspend fun copyTo(zip: ZipItem, destDirUri: Uri): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val destDir = DocumentFile.fromTreeUri(app, destDirUri)
                ?: throw ZipSlideError.SafAccessLost(destDirUri)
            if (!destDir.canWrite()) throw ZipSlideError.ReadOnly(destDirUri.toString())

            val destFile = destDir.createFile("application/zip", zip.displayName)
                ?: throw ZipSlideError.ReadOnly(destDirUri.toString())

            val outStream = app.contentResolver.openOutputStream(destFile.uri)
                ?: throw ZipSlideError.ReadOnly(destDirUri.toString())

            outStream.use { out ->
                when (val src = zip.source) {
                    is ZipSource.Direct -> {
                        if (!src.file.exists()) throw ZipSlideError.FileNotFound(zip.path)
                        src.file.inputStream().use { it.copyTo(out, 256 * 1024) }
                    }

                    is ZipSource.Saf -> {
                        val ins = app.contentResolver.openInputStream(src.uri)
                            ?: throw ZipSlideError.SafAccessLost(src.uri)
                        ins.use { it.copyTo(out, 256 * 1024) }
                    }
                }
            }
            destFile.uri
        }
    }

    suspend fun moveTo(zip: ZipItem, destDirUri: Uri): Result<Uri> = withContext(Dispatchers.IO) {
        val copied = copyTo(zip, destDirUri)
        if (copied.isFailure) return@withContext copied
        val deleted = delete(zip)
        if (deleted.isFailure) {
            return@withContext Result.failure(deleted.exceptionOrNull() ?: ZipSlideError.ReadOnly(zip.path))
        }
        copied
    }

    fun extractAll(zip: ZipItem, destDirUri: Uri): Flow<ExtractProgress> = flow {
        val destRoot = DocumentFile.fromTreeUri(app, destDirUri)
            ?: throw ZipSlideError.SafAccessLost(destDirUri)
        if (!destRoot.canWrite()) {
            throw ZipSlideError.ReadOnly(destDirUri.toString())
        }

        val folderName = archiveBaseName(zip.displayName).ifBlank { "extracted" }
        val targetFolder = destRoot.findFile(folderName)?.takeIf { it.isDirectory }
            ?: destRoot.createDirectory(folderName)
            ?: throw ZipSlideError.ReadOnly(destDirUri.toString())

        val handle = openHandle(zip.source, allowTempCopy = true)!!
        handle.use { h ->
            val files = h.entries.filter { !it.isDirectory && !it.name.startsWith("__MACOSX/") }
            val total = files.size.coerceAtLeast(1)
            files.forEachIndexed { idx, entry ->
                currentCoroutineContext().ensureActive()
                emit(ExtractProgress(idx, total, entry.name))
                val safeName = sanitizeEntryPath(entry.name) ?: return@forEachIndexed
                val outFile = createNestedDocFile(targetFolder, safeName)
                    ?: throw ZipSlideError.ReadOnly(destDirUri.toString())
                app.contentResolver.openOutputStream(outFile.uri)?.use { out ->
                    h.zip.getInputStream(entry).use { ins -> ins.copyTo(out, 128 * 1024) }
                } ?: throw ZipSlideError.ReadOnly(destDirUri.toString())
            }
            emit(ExtractProgress(files.size, files.size, "Done"))
        }
    }.flowOn(Dispatchers.IO)

    fun extractToGallery(zip: ZipItem): Flow<ExtractProgress> = flow {
        val natural = settings.settings.first().naturalSort
        val albumName = archiveBaseName(zip.displayName)
            .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
            .ifBlank { "ZipSlide" }

        val handle = openHandle(zip.source, allowTempCopy = true)!!
        handle.use { h ->
            val images = sortNames(h.imageNames, natural) { it }
            val total = images.size
            if (total == 0) {
                emit(ExtractProgress(0, 0, ""))
                return@use
            }
            images.forEachIndexed { idx, name ->
                currentCoroutineContext().ensureActive()
                emit(ExtractProgress(idx, total, name))
                val bytes = h.readBytes(name) ?: return@forEachIndexed
                insertImageIntoMediaStore(
                    displayName = name.substringAfterLast('/'),
                    subFolder = "ZipSlide/$albumName",
                    bytes = bytes
                )
            }
            emit(ExtractProgress(total, total, "Done"))
        }
    }.flowOn(Dispatchers.IO)

    suspend fun saveFrameToGallery(zip: ZipItem, entryName: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = readEntryBytes(zip, entryName) ?: throw ZipSlideError.FileNotFound(entryName)
                insertImageIntoMediaStore(
                    displayName = entryName.substringAfterLast('/'),
                    subFolder = "ZipSlide",
                    bytes = bytes
                ) ?: throw ZipSlideError.OutOfSpace()
            }
        }

    suspend fun saveFrameToGallery(session: SlideshowZipSession, entryName: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = session.readEntryBytes(entryName) ?: throw ZipSlideError.FileNotFound(entryName)
                insertImageIntoMediaStore(
                    displayName = entryName.substringAfterLast('/'),
                    subFolder = "ZipSlide",
                    bytes = bytes
                ) ?: throw ZipSlideError.OutOfSpace()
            }
        }

    suspend fun shareUri(zip: ZipItem): Uri = withContext(Dispatchers.IO) {
        when (val src = zip.source) {
            is ZipSource.Direct -> {
                val authority = "${app.packageName}.fileprovider"
                runCatching {
                    FileProvider.getUriForFile(app, authority, src.file)
                }.getOrElse {
                    val shareDir = File(app.cacheDir, "share").apply { mkdirs() }
                    val copy = File(shareDir, src.file.name)
                    src.file.inputStream().use { ins ->
                        FileOutputStream(copy).use { out -> ins.copyTo(out) }
                    }
                    FileProvider.getUriForFile(app, authority, copy)
                }
            }

            is ZipSource.Saf -> src.uri
        }
    }

    // =========================================================================================
    // Cache
    // =========================================================================================

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        memCache.evictAll()
        thumbDir.listFiles()?.forEach { it.delete() }
        Unit
    }

    suspend fun cacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        thumbDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    suspend fun regenerateAll() {
        clearCache()
        rescanNow()
    }

    // =========================================================================================
    // Helpers
    // =========================================================================================

    private fun sanitizeEntryPath(name: String): String? {
        val parts = name.replace('\\', '/').split('/')
            .filter { it.isNotBlank() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun createNestedDocFile(root: DocumentFile, relativePath: String): DocumentFile? {
        val segments = relativePath.split('/')
        var curr = root
        for (i in 0 until segments.lastIndex) {
            val dirName = segments[i]
            curr = curr.findFile(dirName)?.takeIf { it.isDirectory }
                ?: curr.createDirectory(dirName)
                ?: return null
        }
        val fileName = segments.last()
        curr.findFile(fileName)?.delete()
        val mime = guessMime(fileName)
        return curr.createFile(mime, fileName)
    }

    private fun guessMime(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "heic", "heif" -> "image/heif"
        "avif" -> "image/avif"
        "txt" -> "text/plain"
        "json" -> "application/json"
        else -> "application/octet-stream"
    }

    private fun insertImageIntoMediaStore(
        displayName: String,
        subFolder: String,
        bytes: ByteArray
    ): Uri? {
        val mime = guessMime(displayName)
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$subFolder")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                @Suppress("DEPRECATION")
                val picDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    subFolder
                ).apply { mkdirs() }
                @Suppress("DEPRECATION")
                put(MediaStore.Images.Media.DATA, File(picDir, displayName).absolutePath)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
            } ?: throw ZipSlideError.OutOfSpace()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            }
            uri
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }

    companion object {
        private const val TAG = "ZipRepository"
        private const val MAX_DEPTH = 24
    }
}

class SlideshowZipSession internal constructor(
    private val handle: ZipHandle,
    /** Image entry names, already sorted per the user's sort setting. */
    val imageNames: List<String>,
) : Closeable {
    private val lock = Any()

    @Volatile
    private var closed = false

    fun readEntryBytes(entryName: String): ByteArray? {
        synchronized(lock) {
            if (closed) return null
            return handle.readBytes(entryName)
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            handle.close()
        }
    }
}
