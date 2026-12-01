package com.example.data.volume

import android.Manifest
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.example.data.model.Volume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.io.File

/**
 * Discovers storage volumes (internal, SD cards, USB OTG drives and SAF folder grants).
 *
 * Discovery touches the filesystem and the content resolver, so it never runs on the main
 * thread: the constructor only registers a receiver and schedules discovery on IO.
 */
class VolumeRepository(private val app: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mountEvents = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** null until the first discovery has completed. */
    private val volumesFlow = MutableStateFlow<List<Volume>?>(null)

    private val mediaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            scope.launch {
                volumesFlow.value = discoverVolumes()
                mountEvents.tryEmit(Unit)
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(
            app,
            mediaReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        scope.launch { volumesFlow.value = discoverVolumes() }
    }

    fun observeVolumes(): Flow<List<Volume>> = volumesFlow.filterNotNull()

    /** Synchronously re-discovers volumes. Call from a background thread. */
    fun currentVolumes(): List<Volume> {
        val fresh = discoverVolumes()
        volumesFlow.value = fresh
        return fresh
    }

    /** Fire-and-forget refresh; safe to call from the main thread. */
    fun refreshVolumes() {
        scope.launch { volumesFlow.value = discoverVolumes() }
    }

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(app, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun persistTreePermission(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, flags)
        }.onFailure {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        refreshVolumes()
    }

    fun volumeFor(path: String): Volume? {
        val list = volumesFlow.value ?: currentVolumes()
        return list
            .filter { vol ->
                val rootPath = vol.root?.absolutePath
                (rootPath != null && (path == rootPath || path.startsWith("$rootPath/"))) ||
                    (vol.safUri != null && path.startsWith(vol.safUri.toString()))
            }
            .maxByOrNull { it.root?.absolutePath?.length ?: it.safUri?.toString()?.length ?: 0 }
    }

    fun onMountChanged(): Flow<Unit> = mountEvents.asSharedFlow()

    private data class RawRoot(
        val root: File,
        val storageVolume: StorageVolume?,
        val isPrimary: Boolean,
    )

    private fun discoverVolumes(): List<Volume> {
        val storageManager = app.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val persistedSafUris = runCatching {
            app.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .map { it.uri }
        }.getOrDefault(emptyList())

        // ---- 1. Collect candidate roots from every API we have ----
        val roots = LinkedHashMap<String, RawRoot>()
        // Deduplicate on the canonical path so symlinked aliases of one card
        // (e.g. /storage/sdcard1 -> /storage/1234-ABCD) don't list every archive twice.
        val canonicalSeen = HashSet<String>()
        fun addRoot(file: File?, sv: StorageVolume?, primary: Boolean) {
            if (file == null) return
            val key = file.absolutePath.trimEnd('/')
            if (key.isEmpty() || roots.containsKey(key)) return
            val canonical = runCatching { File(key).canonicalPath }.getOrDefault(key)
            if (!canonicalSeen.add(canonical)) return
            roots[key] = RawRoot(File(key), sv, primary)
        }

        val primaryRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        addRoot(primaryRoot, storageManager?.let { sm -> primaryRoot?.let { runCatching { sm.getStorageVolume(it) }.getOrNull() } }, true)

        // API 30+: StorageVolume exposes its directory directly — the most reliable source.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageManager != null) {
            runCatching { storageManager.storageVolumes }.getOrNull().orEmpty().forEach { sv ->
                addRoot(sv.directory, sv, sv.isPrimary)
            }
        }

        // All APIs: every StorageVolume (SD cards, USB OTG). Before API 30 there is no public
        // directory getter, so fall back to the hidden getPath() and finally /storage/<UUID>.
        if (storageManager != null) {
            runCatching { storageManager.storageVolumes }.getOrNull().orEmpty().forEach { sv ->
                if (sv.isPrimary) return@forEach
                val dir = storageVolumeDirectory(sv)
                    ?: sv.uuid?.let { File("/storage/$it") }?.takeIf { it.exists() }
                addRoot(dir, sv, false)
            }
        }

        // All APIs: climb from app-specific external dirs (…/Android/data/<pkg>/files -> root).
        runCatching { app.getExternalFilesDirs(null) }.getOrNull().orEmpty().forEach { appDir ->
            if (appDir == null) return@forEach
            val root = climbParents(appDir, 4) ?: return@forEach
            val sv = storageManager?.let { runCatching { it.getStorageVolume(root) }.getOrNull() }
            addRoot(root, sv, sv?.isPrimary == true)
        }

        // Last resort: list /storage directly. Some OEM builds (and SD cards mounted after
        // boot) are missing from the APIs above but are plainly visible here.
        runCatching { File("/storage").listFiles() }.getOrNull().orEmpty()
            .filter { it.isDirectory && it.name !in IGNORED_STORAGE_DIRS && it.canRead() }
            .sortedBy { it.name }
            .forEach { dir ->
                val sv = storageManager?.let { runCatching { it.getStorageVolume(dir) }.getOrNull() }
                if (sv?.isPrimary == true) return@forEach
                addRoot(dir, sv, false)
            }

        // ---- 2. Turn roots into Volumes ----
        // Without all-files access a root may report canRead() yet list only media files,
        // so direct walking is only trusted when the permission is actually held.
        val hasAll = hasAllFilesAccess()
        val result = ArrayList<Volume>()
        var sdCount = 0
        for ((_, raw) in roots) {
            val root = raw.root
            val sv = raw.storageVolume
            val isPrimary = raw.isPrimary || (primaryRoot != null && root.absolutePath == primaryRoot.absolutePath)
            val state = if (sv != null) {
                sv.state
            } else {
                runCatching { Environment.getExternalStorageState(root) }.getOrElse { Environment.MEDIA_UNKNOWN }
            }
            val isMounted = state == Environment.MEDIA_MOUNTED ||
                state == Environment.MEDIA_MOUNTED_READ_ONLY ||
                (state == Environment.MEDIA_UNKNOWN && root.exists())
            val canReadDirect = hasAll && root.exists() && root.canRead()

            if (isPrimary) {
                val matchingSaf = findMatchingSafUri(persistedSafUris, isPrimary = true, uuid = null)
                result.add(
                    0,
                    Volume(
                        id = "primary",
                        label = "Internal storage",
                        root = root,
                        safUri = matchingSaf,
                        isRemovable = false,
                        isMounted = isMounted,
                        isReadable = canReadDirect || matchingSaf != null,
                        permissionPath = when {
                            canReadDirect -> "Direct"
                            matchingSaf != null -> "SAF"
                            else -> "None"
                        }
                    )
                )
                continue
            }

            val desc = runCatching { sv?.getDescription(app) }.getOrNull()
            val uuid = sv?.uuid ?: root.name
            val isUsb = root.absolutePath.contains("usb", ignoreCase = true) ||
                (desc?.contains("usb", ignoreCase = true) == true) ||
                (desc?.contains("otg", ignoreCase = true) == true)

            val id = when {
                isUsb -> "usb:$uuid"
                sdCount == 0 -> {
                    sdCount++
                    "sdcard"
                }
                else -> {
                    sdCount++
                    "sdcard:$uuid"
                }
            }
            val label = when {
                !desc.isNullOrBlank() -> desc
                isUsb -> "USB drive"
                else -> "SD card"
            }

            val matchingSaf = findMatchingSafUri(persistedSafUris, isPrimary = false, uuid = uuid)
            result.add(
                Volume(
                    id = id,
                    label = label,
                    root = root,
                    safUri = matchingSaf,
                    isRemovable = sv?.isRemovable ?: true,
                    isMounted = isMounted,
                    isReadable = canReadDirect || matchingSaf != null,
                    permissionPath = when {
                        canReadDirect -> "Direct"
                        matchingSaf != null -> "SAF"
                        else -> "None"
                    }
                )
            )
        }

        // ---- 3. Standalone persisted SAF trees not mapped to a volume above ----
        val mappedSafs = result.mapNotNull { it.safUri?.toString() }.toSet()
        for (safUri in persistedSafUris) {
            if (safUri.toString() in mappedSafs) continue
            val doc = runCatching { DocumentFile.fromTreeUri(app, safUri) }.getOrNull()
            val label = runCatching { doc?.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Custom folder"
            val id = "saf:${safUri.toString().hashCode().toUInt().toString(16)}"
            val canRead = runCatching { doc?.canRead() == true }.getOrDefault(false)
            result.add(
                Volume(
                    id = id,
                    label = label,
                    root = null,
                    safUri = safUri,
                    isRemovable = false,
                    isMounted = canRead,
                    isReadable = canRead,
                    permissionPath = if (canRead) "SAF" else "None"
                )
            )
        }

        return result
    }

    private fun findMatchingSafUri(
        uris: List<Uri>,
        isPrimary: Boolean,
        uuid: String?
    ): Uri? {
        for (uri in uris) {
            val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: continue
            // Only whole-volume grants ("primary:" / "XXXX-XXXX:") map onto a volume.
            if (isPrimary && docId.equals("primary:", ignoreCase = true)) {
                return uri
            }
            if (!isPrimary && !uuid.isNullOrBlank() && docId.equals("$uuid:", ignoreCase = true)) {
                return uri
            }
        }
        return null
    }

    private fun storageVolumeDirectory(sv: StorageVolume): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return sv.directory
        return runCatching {
            val path = sv.javaClass.getMethod("getPath").invoke(sv) as? String
            path?.let { File(it) }?.takeIf { it.exists() }
        }.getOrNull()
    }

    private fun climbParents(file: File, levels: Int): File? {
        var curr: File? = file
        repeat(levels) {
            curr = curr?.parentFile ?: return null
        }
        return curr
    }

    private companion object {
        /** /storage entries that are never a separate removable volume. */
        val IGNORED_STORAGE_DIRS = setOf("emulated", "self", "enc_emulated", "knox-emulated", "container")
    }
}
