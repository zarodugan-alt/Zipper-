package com.example.data.zip

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.LruCache
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.data.db.AppDatabase
import com.example.data.db.ScanCacheDao
import com.example.data.db.ScanCacheEntry
import com.example.data.db.ZipMeta
import com.example.data.db.ZipMetaDao
import com.example.data.model.ExtractProgress
import com.example.data.model.IMAGE_EXT
import com.example.data.model.ScanProgress
import com.example.data.model.Volume
import com.example.data.model.ZipEntryInfo
import com.example.data.model.ZipItem
import com.example.data.model.ZipSlideError
import com.example.data.model.ZipSource
import com.example.data.model.isImageFileName
import com.example.data.model.naturalKey
import com.example.data.settings.AppSettings
import com.example.data.settings.SettingsRepository
import com.example.data.settings.VolumeFilter
import com.example.data.volume.VolumeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class ZipRepository(
    private val app: Application,
    private val settings: SettingsRepository,
    private val metaDao: ZipMetaDao,
    private val volumes: VolumeRepository,
    private val scanCacheDao: ScanCacheDao = AppDatabase.get(app).scanCacheDao(),
) {

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val thumbDispatcher = Dispatchers.IO.limitedParallelism(4)

    private val thumbDir: File by lazy {
        File(app.filesDir, "thumbs").apply { mkdirs() }
    }

    private val safTempDir: File by lazy {
        File(app.cacheDir, "saf_zips").apply { mkdirs() }
    }

    private val maxMemKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 8L).toInt().coerceAtLeast(4096)
    private val memCache = object : LruCache<String, Bitmap>(maxMemKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    private data class InFlightDecode(
        val deferred: Deferred<Bitmap?>,
        var waiters: Int = 0
    )

    private val inFlightMutex = Mutex()
    private val inFlight = mutableMapOf<String, InFlightDecode>()

    private val _scanProgress = MutableStateFlow<ScanProgress>(ScanProgress.Idle)
    val scanProgressFlow: Flow<ScanProgress> = _scanProgress

    init {
        // Invalidate thumbnail cache when thumbnailPx changes in settings
        repoScope.launch {
            settings.settings
                .map { it.thumbnailPx }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    clearCache()
                }
        }
    }

    // --- scan ---

    fun scan(): Flow<ScanProgress> = scan(targetVolumeId = null)

    fun scanVolume(volumeId: String): Flow<ScanProgress> = scan(targetVolumeId = volumeId)

    private fun scan(targetVolumeId: String?): Flow<ScanProgress> = flow {
        val startMs = System.currentTimeMillis()
        try {
            val currentSettings = settings.settings.first()
            val discovered = volumes.currentVolumes()
            val allVolumes = buildScanTargets(discovered, currentSettings)

            val targetVolumes = allVolumes.filter { vol ->
                if (targetVolumeId != null) {
                    vol.id == targetVolumeId
                } else {
                    when (currentSettings.volumeFilter) {
                        VolumeFilter.ALL -> true
                        VolumeFilter.INTERNAL -> vol.id == "primary"
                        VolumeFilter.SD -> vol.id.startsWith("sdcard")
                        VolumeFilter.USB -> vol.id.startsWith("usb")
                    }
                }
            }.filter { it.isMounted && it.isReadable }

            if (targetVolumes.isEmpty()) {
                val done = ScanProgress.Done(total = 0, elapsedMs = System.currentTimeMillis() - startMs)
                _scanProgress.value = done
                emit(done)
                return@flow
            }

            val existingByPath = scanCacheDao.getAll().associateBy { it.path }
            val totalVols = targetVolumes.size
            val doneVols = AtomicInteger(0)
            val foundCount = AtomicInteger(0)

            val initialProgress = ScanProgress.Scanning(0, totalVols, 0)
            _scanProgress.value = initialProgress
            emit(initialProgress)

            val liveByVolume = coroutineScope {
                targetVolumes.map { vol ->
                    async(scanDispatcher) {
                        val entries = scanSingleVolume(
                            volume = vol,
                            appSettings = currentSettings,
                            existingByPath = existingByPath,
                            onBatch = { batch ->
                                scanCacheDao.upsertAll(batch)
                                val totalFound = foundCount.addAndGet(batch.size)
                                val prog = ScanProgress.Scanning(doneVols.get(), totalVols, totalFound)
                                _scanProgress.value = prog
                            }
                        )
                        val completed = doneVols.incrementAndGet()
                        _scanProgress.value = ScanProgress.Scanning(completed, totalVols, foundCount.get())
                        vol.id to entries.map { it.path }
                    }
                }.awaitAll()
            }

            // Prune missing files ONLY for volumes that were mounted and actually scanned.
            // Unmounted volumes' scan_cache rows remain untouched.
            for ((volId, livePaths) in liveByVolume) {
                val existingForVol = scanCacheDao.pathsForVolume(volId)
                val liveSet = livePaths.toHashSet()
                val stale = existingForVol.filter { it !in liveSet }
                for (stalePath in stale) {
                    scanCacheDao.deleteByPath(stalePath)
                }
            }

            // Also honor pruneMissing if all mounted volumes were scanned cleanly
            val allRemaining = scanCacheDao.getAll()
            sweepThumbnailCache(allRemaining, currentSettings.thumbnailPx)

            val done = ScanProgress.Done(
                total = foundCount.get(),
                elapsedMs = System.currentTimeMillis() - startMs
            )
            _scanProgress.value = done
            emit(done)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val failed = ScanProgress.Failed(t)
            _scanProgress.value = failed
            emit(failed)
        }
    }.flowOn(Dispatchers.IO)

    suspend fun rescanNow() {
        scan().collect { }
    }

    suspend fun rescanVolumeNow(volumeId: String) {
        scanVolume(volumeId).collect { }
    }

    fun observeCached(): Flow<List<ZipItem>> {
        return combine(
            scanCacheDao.observeAll(),
            metaDao.observeAll(),
            volumes.observeVolumes(),
            settings.settings
        ) { cacheEntries, metas, currentVolumes, currentSettings ->
            val metaByPath = metas.associateBy { it.path }
            val volumeById = currentVolumes.associateBy { it.id }

            cacheEntries.map { entry ->
                val meta = metaByPath[entry.path]
                val vol = volumeById[entry.volumeId]
                val isSaf = entry.path.startsWith("content://")
                val source = if (isSaf) {
                    ZipSource.Saf(Uri.parse(entry.path), entry.fileName)
                } else {
                    ZipSource.Direct(File(entry.path))
                }

                // Check whether custom SAF root or mounted volume is currently mounted/readable
                val isMounted = when {
                    vol != null -> vol.isMounted && vol.isReadable
                    isSaf -> currentSettings.customScanRoots.any { rootStr ->
                        entry.path.startsWith(rootStr) ||
                            runCatching {
                                DocumentFile.fromSingleUri(app, Uri.parse(entry.path))?.exists() == true
                            }.getOrDefault(false)
                    }
                    else -> false
                }

                ZipItem(
                    path = entry.path,
                    displayName = entry.fileName,
                    source = source,
                    volumeId = entry.volumeId,
                    sizeBytes = entry.sizeBytes,
                    lastModified = entry.lastModified,
                    imageCount = entry.imageCount,
                    hasCover = entry.hasCover,
                    isEncrypted = entry.isEncrypted,
                    isCorrupt = entry.isCorrupt,
                    favorite = meta?.favorite == true,
                    isVolumeMounted = isMounted,
                    lastFrameIndex = meta?.lastFrameIndex ?: 0,
                    watchCount = meta?.watchCount ?: 0
                )
            }
        }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
    }

    suspend fun getZipItem(path: String): ZipItem? = withContext(Dispatchers.IO) {
        val entry = scanCacheDao.getByPath(path) ?: return@withContext null
        val meta = metaDao.get(path)
        val vol = volumes.volumeFor(path)
        val isSaf = path.startsWith("content://")
        val source = if (isSaf) {
            ZipSource.Saf(Uri.parse(path), entry.fileName)
        } else {
            ZipSource.Direct(File(path))
        }
        ZipItem(
            path = entry.path,
            displayName = entry.fileName,
            source = source,
            volumeId = entry.volumeId,
            sizeBytes = entry.sizeBytes,
            lastModified = entry.lastModified,
            imageCount = entry.imageCount,
            hasCover = entry.hasCover,
            isEncrypted = entry.isEncrypted,
            isCorrupt = entry.isCorrupt,
            favorite = meta?.favorite == true,
            isVolumeMounted = vol?.let { it.isMounted && it.isReadable } ?: isSaf,
            lastFrameIndex = meta?.lastFrameIndex ?: 0,
            watchCount = meta?.watchCount ?: 0
        )
    }

    // --- thumbnail ---

    suspend fun thumbnail(zip: ZipItem, px: Int): Bitmap? {
        if (zip.isCorrupt || zip.isEncrypted) return null
        currentCoroutineContext().ensureActive()

        val hash = thumbHash(zip.path, zip.lastModified, zip.sizeBytes, px)

        // 1. Memory cache
        memCache.get(hash)?.let { return it }

        // 2. Disk cache
        val diskFile = thumbFile(hash)
        if (diskFile.exists() && diskFile.length() > 0L) {
            val decoded = withContext(thumbDispatcher) {
                runCatching { BitmapFactory.decodeFile(diskFile.absolutePath) }.getOrNull()
            }
            if (decoded != null) {
                memCache.put(hash, decoded)
                return decoded
            }
        }

        // 3. Dedupe in-flight requests with cancellation-aware ref counting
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

        return try {
            entry.deferred.await()
        } finally {
            withContext(NonCancellable) {
                inFlightMutex.withLock {
                    entry.waiters--
                    if (entry.waiters <= 0) {
                        if (inFlight[hash] === entry) {
                            inFlight.remove(hash)
                        }
                        if (entry.deferred.isActive) {
                            entry.deferred.cancel()
                        }
                    }
                }
            }
        }
    }

    private suspend fun generateAndCacheThumbnail(
        zip: ZipItem,
        px: Int,
        hash: String,
        diskFile: File
    ): Bitmap? {
        currentCoroutineContext().ensureActive()

        val bytes = when (val src = zip.source) {
            is ZipSource.Direct -> readCoverBytesFromDirect(src.file)
            is ZipSource.Saf -> readCoverBytesFromSaf(src.uri)
        } ?: return null

        currentCoroutineContext().ensureActive()
        val bitmap = decodeSampled(bytes, px) ?: return null

        currentCoroutineContext().ensureActive()
        // Atomic write: .tmp then rename
        val tmpFile = File(thumbDir, "$hash.jpg.tmp")
        val wrote = runCatching {
            FileOutputStream(tmpFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
            if (diskFile.exists()) diskFile.delete()
            tmpFile.renameTo(diskFile)
        }.getOrDefault(false)
        if (!wrote && tmpFile.exists()) {
            tmpFile.delete()
        }

        memCache.put(hash, bitmap)
        return bitmap
    }

    // --- entries ---

    suspend fun listEntries(zip: ZipItem): List<ZipEntryInfo> = withContext(Dispatchers.IO) {
        when (val src = zip.source) {
            is ZipSource.Direct -> {
                if (!src.file.exists()) throw ZipSlideError.FileNotFound(zip.path)
                if (!src.file.canRead()) throw ZipSlideError.PermissionDenied(zip.path)
                try {
                    ZipFile(src.file).use { zf ->
                        zf.entries().asSequence()
                            .filter { !it.name.startsWith("__MACOSX/") }
                            .map { entry ->
                                ZipEntryInfo(
                                    name = entry.name,
                                    isDirectory = entry.isDirectory,
                                    sizeBytes = entry.size.coerceAtLeast(0L),
                                    compressedSize = entry.compressedSize.coerceAtLeast(0L)
                                )
                            }
                            .toList()
                    }
                } catch (ze: ZipException) {
                    if (ze.message?.contains("encrypted", ignoreCase = true) == true) {
                        throw ZipSlideError.EncryptedZip(zip.path)
                    }
                    throw ZipSlideError.CorruptZip(zip.path, ze)
                }
            }

            is ZipSource.Saf -> {
                val input = app.contentResolver.openInputStream(src.uri)
                    ?: throw ZipSlideError.SafAccessLost(src.uri)
                try {
                    ZipInputStream(input).use { zis ->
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
                    }
                } catch (ze: ZipException) {
                    if (ze.message?.contains("encrypted", ignoreCase = true) == true) {
                        throw ZipSlideError.EncryptedZip(zip.path)
                    }
                    throw ZipSlideError.CorruptZip(zip.path, ze)
                }
            }
        }
    }

    suspend fun listImageEntries(zip: ZipItem): List<ZipEntryInfo> = withContext(Dispatchers.IO) {
        val natural = settings.settings.first().naturalSort
        val entries = listEntries(zip)
            .filter { !it.isDirectory }
            .filter { !it.name.substringAfterLast('/').startsWith(".") }
            .filter { isImageFileName(it.name) }

        if (natural) {
            entries.sortedWith(compareBy { naturalKey(it.name) })
        } else {
            entries.sortedWith(compareBy { it.name.lowercase() })
        }
    }

    // --- reads ---

    suspend fun readEntry(zip: ZipItem, entryName: String, targetPx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            val bytes = when (val src = zip.source) {
                is ZipSource.Direct -> {
                    ZipFile(src.file).use { zf ->
                        val entry = zf.getEntry(entryName) ?: return@withContext null
                        zf.getInputStream(entry).use { it.readBytes() }
                    }
                }

                is ZipSource.Saf -> {
                    val input = app.contentResolver.openInputStream(src.uri) ?: return@withContext null
                    ZipInputStream(input).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (entry.name == entryName) {
                                return@use zis.readBytes()
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                        null
                    } ?: return@withContext null
                }
            }
            currentCoroutineContext().ensureActive()
            decodeSampled(bytes, targetPx)
        }

    /**
     * Opens a single ZipFile handle for the duration of a slideshow session so frames are
     * never reopened per page turn. For SAF URIs, stages a local temp copy once.
     */
    suspend fun openSlideshowSession(zip: ZipItem): SlideshowZipSession = withContext(Dispatchers.IO) {
        when (val src = zip.source) {
            is ZipSource.Direct -> {
                if (!src.file.exists()) throw ZipSlideError.FileNotFound(zip.path)
                if (!src.file.canRead()) throw ZipSlideError.PermissionDenied(zip.path)
                val zf = try {
                    ZipFile(src.file)
                } catch (ze: ZipException) {
                    throw ZipSlideError.CorruptZip(zip.path, ze)
                }
                SlideshowZipSession(zipFile = zf, tempFileToDelete = null)
            }

            is ZipSource.Saf -> {
                val temp = File(safTempDir, "slide_${zip.path.hashCode().toUInt().toString(16)}.zip")
                val input = app.contentResolver.openInputStream(src.uri)
                    ?: throw ZipSlideError.SafAccessLost(src.uri)
                input.use { ins ->
                    FileOutputStream(temp).use { out -> ins.copyTo(out) }
                }
                val zf = try {
                    ZipFile(temp)
                } catch (ze: ZipException) {
                    temp.delete()
                    throw ZipSlideError.CorruptZip(zip.path, ze)
                }
                SlideshowZipSession(zipFile = zf, tempFileToDelete = temp)
            }
        }
    }

    suspend fun readEntryFromSession(
        session: SlideshowZipSession,
        entryName: String,
        targetPx: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val bytes = session.readEntryBytes(entryName) ?: return@withContext null
        currentCoroutineContext().ensureActive()
        decodeSampled(bytes, targetPx)
    }

    // --- writes ---

    suspend fun rename(zip: ZipItem, newName: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = newName.trim()
            require(trimmed.isNotEmpty()) { "Filename cannot be empty." }
            val finalName = if (trimmed.endsWith(".zip", ignoreCase = true)) trimmed else "$trimmed.zip"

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

                    // Update caches and Room
                    invalidateThumb(zip.path, zip.lastModified, zip.sizeBytes)
                    val oldCache = scanCacheDao.getByPath(zip.path)
                    scanCacheDao.deleteByPath(zip.path)
                    if (oldCache != null) {
                        scanCacheDao.upsert(
                            oldCache.copy(
                                path = target.canonicalPath,
                                fileName = target.name,
                                lastModified = target.lastModified(),
                                sizeBytes = target.length()
                            )
                        )
                    }
                    val oldMeta = metaDao.get(zip.path)
                    if (oldMeta != null) {
                        metaDao.delete(zip.path)
                        metaDao.upsert(oldMeta.copy(path = target.canonicalPath))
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
                        src.file.inputStream().use { it.copyTo(out) }
                    }

                    is ZipSource.Saf -> {
                        val ins = app.contentResolver.openInputStream(src.uri)
                            ?: throw ZipSlideError.SafAccessLost(src.uri)
                        ins.use { it.copyTo(out) }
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

        val folderName = zip.displayName.removeSuffix(".zip").removeSuffix(".ZIP").ifBlank { "extracted" }
        val targetFolder = destRoot.findFile(folderName)?.takeIf { it.isDirectory }
            ?: destRoot.createDirectory(folderName)
            ?: throw ZipSlideError.ReadOnly(destDirUri.toString())

        val entries = listEntries(zip).filter { !it.isDirectory }
        val total = entries.size.coerceAtLeast(1)

        when (val src = zip.source) {
            is ZipSource.Direct -> {
                ZipFile(src.file).use { zf ->
                    entries.forEachIndexed { idx, info ->
                        currentCoroutineContext().ensureActive()
                        emit(ExtractProgress(idx, total, info.name))
                        val safeName = sanitizeEntryPath(info.name) ?: return@forEachIndexed
                        val outFile = createNestedDocFile(targetFolder, safeName)
                            ?: throw ZipSlideError.ReadOnly(destDirUri.toString())
                        val entry = zf.getEntry(info.name) ?: return@forEachIndexed
                        app.contentResolver.openOutputStream(outFile.uri)?.use { out ->
                            zf.getInputStream(entry).use { ins -> ins.copyTo(out) }
                        } ?: throw ZipSlideError.ReadOnly(destDirUri.toString())
                    }
                }
            }

            is ZipSource.Saf -> {
                val input = app.contentResolver.openInputStream(src.uri)
                    ?: throw ZipSlideError.SafAccessLost(src.uri)
                var done = 0
                ZipInputStream(input).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        currentCoroutineContext().ensureActive()
                        if (!entry.isDirectory && !entry.name.startsWith("__MACOSX/")) {
                            emit(ExtractProgress(done, total, entry.name))
                            val safeName = sanitizeEntryPath(entry.name)
                            if (safeName != null) {
                                val outFile = createNestedDocFile(targetFolder, safeName)
                                    ?: throw ZipSlideError.ReadOnly(destDirUri.toString())
                                app.contentResolver.openOutputStream(outFile.uri)?.use { out ->
                                    zis.copyTo(out)
                                } ?: throw ZipSlideError.ReadOnly(destDirUri.toString())
                            }
                            done++
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        }
        emit(ExtractProgress(entries.size, entries.size, "Done"))
    }.flowOn(Dispatchers.IO)

    fun extractToGallery(zip: ZipItem): Flow<ExtractProgress> = flow {
        val images = listImageEntries(zip)
        val total = images.size
        if (total == 0) {
            emit(ExtractProgress(0, 0, ""))
            return@flow
        }
        val albumName = zip.displayName.removeSuffix(".zip").removeSuffix(".ZIP")
            .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
            .ifBlank { "ZipSlide" }

        when (val src = zip.source) {
            is ZipSource.Direct -> {
                ZipFile(src.file).use { zf ->
                    images.forEachIndexed { idx, info ->
                        currentCoroutineContext().ensureActive()
                        emit(ExtractProgress(idx, total, info.name))
                        val entry = zf.getEntry(info.name) ?: return@forEachIndexed
                        val bytes = zf.getInputStream(entry).use { it.readBytes() }
                        insertImageIntoMediaStore(
                            displayName = info.name.substringAfterLast('/'),
                            subFolder = "ZipSlide/$albumName",
                            bytes = bytes
                        )
                    }
                }
            }

            is ZipSource.Saf -> {
                val imageNames = images.map { it.name }.toSet()
                val input = app.contentResolver.openInputStream(src.uri)
                    ?: throw ZipSlideError.SafAccessLost(src.uri)
                var idx = 0
                ZipInputStream(input).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        currentCoroutineContext().ensureActive()
                        if (!entry.isDirectory && entry.name in imageNames) {
                            emit(ExtractProgress(idx, total, entry.name))
                            val bytes = zis.readBytes()
                            insertImageIntoMediaStore(
                                displayName = entry.name.substringAfterLast('/'),
                                subFolder = "ZipSlide/$albumName",
                                bytes = bytes
                            )
                            idx++
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        }
        emit(ExtractProgress(total, total, "Done"))
    }.flowOn(Dispatchers.IO)

    suspend fun saveFrameToGallery(zip: ZipItem, entryName: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = when (val src = zip.source) {
                    is ZipSource.Direct -> ZipFile(src.file).use { zf ->
                        val entry = zf.getEntry(entryName)
                            ?: throw ZipSlideError.FileNotFound(entryName)
                        zf.getInputStream(entry).use { it.readBytes() }
                    }

                    is ZipSource.Saf -> {
                        val input = app.contentResolver.openInputStream(src.uri)
                            ?: throw ZipSlideError.SafAccessLost(src.uri)
                        ZipInputStream(input).use { zis ->
                            var entry = zis.nextEntry
                            while (entry != null) {
                                if (entry.name == entryName) return@use zis.readBytes()
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                            null
                        } ?: throw ZipSlideError.FileNotFound(entryName)
                    }
                }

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
                    // Fallback: stage into app cacheDir/share so FileProvider always succeeds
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

    // --- cache ---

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

    suspend fun warmMissingThumbnails(onProgress: ((Int, Int) -> Unit)? = null) =
        withContext(Dispatchers.IO) {
            val px = settings.settings.first().thumbnailPx
            val cached = observeCached().first()
                .filter { it.hasCover && it.isVolumeMounted && !it.isCorrupt && !it.isEncrypted }
            val pending = cached.filter { item ->
                val hash = thumbHash(item.path, item.lastModified, item.sizeBytes, px)
                !thumbFile(hash).exists()
            }
            val total = pending.size
            pending.forEachIndexed { idx, item ->
                currentCoroutineContext().ensureActive()
                runCatching { thumbnail(item, px) }
                onProgress?.invoke(idx + 1, total)
            }
        }

    // --- internal helpers ---

    private fun buildScanTargets(discovered: List<Volume>, appSettings: AppSettings): List<Volume> {
        val list = discovered.toMutableList()
        val knownSafs = list.mapNotNull { it.safUri?.toString() }.toSet()
        for (rawUri in appSettings.customScanRoots) {
            if (rawUri in knownSafs) continue
            val uri = Uri.parse(rawUri)
            val doc = DocumentFile.fromTreeUri(app, uri)
            val isReadable = doc?.exists() == true && doc.canRead()
            val label = doc?.name?.takeIf { it.isNotBlank() } ?: "Custom Folder"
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
        return list
    }

    private suspend fun scanSingleVolume(
        volume: Volume,
        appSettings: AppSettings,
        existingByPath: Map<String, ScanCacheEntry>,
        onBatch: suspend (List<ScanCacheEntry>) -> Unit
    ): List<ScanCacheEntry> {
        val allEntries = ArrayList<ScanCacheEntry>()
        val batch = ArrayList<ScanCacheEntry>(50)

        suspend fun emitEntry(entry: ScanCacheEntry) {
            allEntries.add(entry)
            batch.add(entry)
            if (batch.size >= 50) {
                onBatch(batch.toList())
                batch.clear()
            }
        }

        val root = volume.root
        if (root != null && root.canRead()) {
            walkDirectDirectory(
                dir = root,
                depth = 0,
                maxDepth = if (appSettings.includeSubfolders) 8 else 0,
                showHidden = appSettings.showHidden
            ) { file ->
                currentCoroutineContext().ensureActive()
                val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                val size = file.length()
                val mtime = file.lastModified()
                val cached = existingByPath[canonical]
                val entry = if (cached != null && cached.sizeBytes == size && cached.lastModified == mtime) {
                    cached.copy(volumeId = volume.id)
                } else {
                    inspectDirectZip(file, canonical, volume.id, size, mtime)
                }
                emitEntry(entry)
            }
        } else if (volume.safUri != null) {
            val tree = DocumentFile.fromTreeUri(app, volume.safUri)
            if (tree != null && tree.canRead()) {
                walkSafDirectory(
                    dir = tree,
                    depth = 0,
                    maxDepth = if (appSettings.includeSubfolders) 8 else 0,
                    showHidden = appSettings.showHidden
                ) { docFile ->
                    currentCoroutineContext().ensureActive()
                    val path = docFile.uri.toString()
                    val size = docFile.length()
                    val mtime = docFile.lastModified()
                    val cached = existingByPath[path]
                    val entry = if (cached != null && cached.sizeBytes == size && cached.lastModified == mtime) {
                        cached.copy(volumeId = volume.id)
                    } else {
                        inspectSafZip(docFile, volume.id, size, mtime)
                    }
                    emitEntry(entry)
                }
            }
        }

        if (batch.isNotEmpty()) {
            onBatch(batch.toList())
            batch.clear()
        }
        return allEntries
    }

    private suspend fun walkDirectDirectory(
        dir: File,
        depth: Int,
        maxDepth: Int,
        showHidden: Boolean,
        onZipFound: suspend (File) -> Unit
    ) {
        currentCoroutineContext().ensureActive()
        val children = dir.listFiles() ?: return
        for (child in children) {
            val name = child.name
            if (child.isDirectory) {
                if (depth >= maxDepth) continue
                if (name == "Android" || name == ".thumbnails") continue
                if (!showHidden && name.startsWith(".")) continue
                walkDirectDirectory(child, depth + 1, maxDepth, showHidden, onZipFound)
            } else if (child.isFile && name.endsWith(".zip", ignoreCase = true)) {
                if (!showHidden && name.startsWith(".")) continue
                onZipFound(child)
            }
        }
    }

    private suspend fun walkSafDirectory(
        dir: DocumentFile,
        depth: Int,
        maxDepth: Int,
        showHidden: Boolean,
        onZipFound: suspend (DocumentFile) -> Unit
    ) {
        currentCoroutineContext().ensureActive()
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            val name = child.name ?: continue
            if (child.isDirectory) {
                if (depth >= maxDepth) continue
                if (name == "Android" || name == ".thumbnails") continue
                if (!showHidden && name.startsWith(".")) continue
                walkSafDirectory(child, depth + 1, maxDepth, showHidden, onZipFound)
            } else if (child.isFile && name.endsWith(".zip", ignoreCase = true)) {
                if (!showHidden && name.startsWith(".")) continue
                onZipFound(child)
            }
        }
    }

    private fun inspectDirectZip(
        file: File,
        canonicalPath: String,
        volumeId: String,
        sizeBytes: Long,
        lastModified: Long
    ): ScanCacheEntry {
        var imageCount = 0
        var hasCover = false
        var isEncrypted = false
        var isCorrupt = false

        try {
            ZipFile(file).use { zf ->
                val all = zf.entries().asSequence()
                    .filter { !it.isDirectory }
                    .filter { !it.name.startsWith("__MACOSX/") }
                    .filter { !it.name.substringAfterLast('/').startsWith(".") }
                    .toList()

                val images = all.filter { isImageFileName(it.name) }
                imageCount = images.size
                hasCover = resolveCoverEntry(zf) != null

                // Probe first image (or first entry) to detect encryption or broken stream
                val probe = images.firstOrNull() ?: all.firstOrNull()
                if (probe != null) {
                    try {
                        zf.getInputStream(probe).use { it.read() }
                    } catch (ze: ZipException) {
                        if (ze.message?.contains("encrypted", ignoreCase = true) == true) {
                            isEncrypted = true
                        } else {
                            isCorrupt = true
                        }
                    }
                }
            }
        } catch (ze: ZipException) {
            if (ze.message?.contains("encrypted", ignoreCase = true) == true) {
                isEncrypted = true
            } else {
                isCorrupt = true
            }
        } catch (_: Throwable) {
            isCorrupt = true
        }

        return ScanCacheEntry(
            path = canonicalPath,
            volumeId = volumeId,
            fileName = file.name,
            sizeBytes = sizeBytes,
            lastModified = lastModified,
            imageCount = imageCount,
            hasCover = hasCover,
            isEncrypted = isEncrypted,
            isCorrupt = isCorrupt,
            scannedAt = System.currentTimeMillis()
        )
    }

    private fun inspectSafZip(
        doc: DocumentFile,
        volumeId: String,
        sizeBytes: Long,
        lastModified: Long
    ): ScanCacheEntry {
        val fileName = doc.name ?: "archive.zip"
        var imageCount = 0
        var hasCover = false
        var isEncrypted = false
        var isCorrupt = false

        try {
            val ins = app.contentResolver.openInputStream(doc.uri)
            if (ins == null) {
                isCorrupt = true
            } else {
                ZipInputStream(ins).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory &&
                            !entry.name.startsWith("__MACOSX/") &&
                            !entry.name.substringAfterLast('/').startsWith(".") &&
                            isImageFileName(entry.name)
                        ) {
                            imageCount++
                            hasCover = true
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        } catch (ze: ZipException) {
            if (ze.message?.contains("encrypted", ignoreCase = true) == true) {
                isEncrypted = true
            } else {
                isCorrupt = true
            }
        } catch (_: Throwable) {
            isCorrupt = true
        }

        return ScanCacheEntry(
            path = doc.uri.toString(),
            volumeId = volumeId,
            fileName = fileName,
            sizeBytes = sizeBytes,
            lastModified = lastModified,
            imageCount = imageCount,
            hasCover = hasCover,
            isEncrypted = isEncrypted,
            isCorrupt = isCorrupt,
            scannedAt = System.currentTimeMillis()
        )
    }

    private fun readCoverBytesFromDirect(file: File): ByteArray? = runCatching {
        ZipFile(file).use { zf ->
            val cover = resolveCoverEntry(zf) ?: return@use null
            zf.getInputStream(cover).use { it.readBytes() }
        }
    }.getOrNull()

    private fun readCoverBytesFromSaf(uri: Uri): ByteArray? = runCatching {
        val input = app.contentResolver.openInputStream(uri) ?: return@runCatching null
        val candidates = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory &&
                    !name.startsWith("__MACOSX/") &&
                    !name.substringAfterLast('/').startsWith(".") &&
                    isImageFileName(name)
                ) {
                    val base = name.substringAfterLast('/')
                    if (base.equals("1.jpg", ignoreCase = true)) {
                        return@use zis.readBytes()
                    }
                    // Keep up to a reasonable number of candidate metadata/bytes for fallback
                    if (candidates.size < 24 || base.startsWith("1.")) {
                        candidates.add(name to zis.readBytes())
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
            pickCoverFromMemory(candidates)
        }
    }.getOrNull()

    private fun pickCoverFromMemory(candidates: List<Pair<String, ByteArray>>): ByteArray? {
        if (candidates.isEmpty()) return null
        fun pick(exactName: String): ByteArray? =
            candidates
                .filter { it.first.substringAfterLast('/').equals(exactName, ignoreCase = true) }
                .minByOrNull { it.first.count { c -> c == '/' } }
                ?.second

        pick("1.jpg")?.let { return it }
        pick("1.jpeg")?.let { return it }
        pick("1.png")?.let { return it }
        pick("1.webp")?.let { return it }
        pick("1.gif")?.let { return it }

        candidates.firstOrNull {
            val base = it.first.substringAfterLast('/')
            base.startsWith("1.") && base.substringAfterLast('.').lowercase() in IMAGE_EXT
        }?.let { return it.second }

        return candidates.minWithOrNull(compareBy { naturalKey(it.first) })?.second
    }

    /**
     * Exact 1.jpg cover resolution algorithm per spec Section 5.2.
     */
    internal fun resolveCoverEntry(zf: ZipFile): ZipEntry? {
        val candidates = zf.entries().asSequence()
            .filter { !it.isDirectory }
            .filter { !it.name.startsWith("__MACOSX/") }
            .filter { !it.name.substringAfterLast('/').startsWith(".") }
            .toList()

        fun pick(exactName: String): ZipEntry? =
            candidates
                .filter { it.name.substringAfterLast('/').equals(exactName, ignoreCase = true) }
                .minByOrNull { it.name.count { c -> c == '/' } } // shallowest

        pick("1.jpg")?.let { return it }
        pick("1.jpeg")?.let { return it }
        pick("1.png")?.let { return it }
        pick("1.webp")?.let { return it }
        pick("1.gif")?.let { return it }

        // fallback: any image starting with "1."
        candidates.firstOrNull {
            val base = it.name.substringAfterLast('/')
            base.startsWith("1.") && base.substringAfterLast('.').lowercase() in IMAGE_EXT
        }?.let { return it }

        // final fallback: natural-sorted first image
        return candidates
            .filter { it.name.substringAfterLast('.').lowercase() in IMAGE_EXT }
            .minWithOrNull(compareBy { naturalKey(it.name) })
    }

    internal fun decodeSampled(bytes: ByteArray, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > targetPx || bounds.outHeight / sample > targetPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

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
        val validNames = HashSet<String>(entries.size * 2)
        val pxSet = setOf(currentPx, 192, 256, 384, 512, 768, 1024)
        for (entry in entries) {
            for (px in pxSet) {
                val hash = thumbHash(entry.path, entry.lastModified, entry.sizeBytes, px)
                validNames.add("$hash.jpg")
            }
        }
        thumbDir.listFiles()?.forEach { file ->
            if (file.name !in validNames) {
                file.delete()
            }
        }
    }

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
}

class SlideshowZipSession(
    private val zipFile: ZipFile,
    private val tempFileToDelete: File?
) : Closeable {
    private val lock = Any()
    @Volatile
    private var closed = false

    fun readEntryBytes(entryName: String): ByteArray? {
        return synchronized(lock) {
            if (closed) return@synchronized null
            val entry = zipFile.getEntry(entryName) ?: return@synchronized null
            zipFile.getInputStream(entry).use { it.readBytes() }
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return@synchronized
            closed = true
            runCatching { zipFile.close() }
            tempFileToDelete?.delete()
        }
    }
}
