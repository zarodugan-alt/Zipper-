package com.example.data.volume

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.example.data.model.Volume
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class VolumeRepository(private val app: Application) {

    private val mountEvents = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private val volumesFlow = MutableStateFlow<List<Volume>>(emptyList())

    private val mediaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshVolumes()
            mountEvents.tryEmit(Unit)
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(
            app,
            mediaReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        refreshVolumes()
    }

    fun observeVolumes(): Flow<List<Volume>> = volumesFlow.asStateFlow()

    fun currentVolumes(): List<Volume> {
        val fresh = discoverVolumes()
        volumesFlow.value = fresh
        return fresh
    }

    fun refreshVolumes() {
        volumesFlow.value = discoverVolumes()
    }

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            val primary = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
            primary != null && primary.canRead()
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
        val canonical = runCatching { File(path).canonicalPath }.getOrElse { path }
        return volumesFlow.value
            .filter { vol ->
                val rootPath = vol.root?.let { f ->
                    runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
                }
                (rootPath != null && (canonical == rootPath || canonical.startsWith("$rootPath/"))) ||
                    (vol.safUri != null && path.startsWith(vol.safUri.toString()))
            }
            .maxByOrNull { it.root?.absolutePath?.length ?: it.safUri?.toString()?.length ?: 0 }
    }

    fun onMountChanged(): Flow<Unit> = mountEvents.asSharedFlow()

    private fun discoverVolumes(): List<Volume> {
        val seenCanonical = LinkedHashSet<String>()
        val result = ArrayList<Volume>()
        val storageManager = app.getSystemService(Context.STORAGE_SERVICE) as? StorageManager

        val persistedSafUris = app.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri }

        // 1. Primary internal storage
        val primaryRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val primaryCanonical = primaryRoot?.let { safeCanonical(it) }
        if (primaryRoot != null && primaryCanonical != null) {
            seenCanonical.add(primaryCanonical)
            val mounted = Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED ||
                Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED_READ_ONLY
            val matchingSaf = findMatchingSafUri(persistedSafUris, isPrimary = true, uuid = null)
            val canReadDirect = primaryRoot.exists() && primaryRoot.canRead()
            result.add(
                Volume(
                    id = "primary",
                    label = "Internal storage",
                    root = primaryRoot,
                    safUri = matchingSaf,
                    isRemovable = false,
                    isMounted = mounted,
                    isReadable = canReadDirect || matchingSaf != null,
                    permissionPath = when {
                        canReadDirect -> "Direct"
                        matchingSaf != null -> "SAF"
                        else -> "None"
                    }
                )
            )
        }

        // 2. Discover external storage roots via getExternalFilesDirs(null) climbing 4 parents
        val externalAppDirs = runCatching { app.getExternalFilesDirs(null) }.getOrNull().orEmpty()
        var sdCount = 0
        for (appDir in externalAppDirs) {
            if (appDir == null) continue
            val root = climbParents(appDir, 4) ?: continue
            val canonical = safeCanonical(root) ?: continue
            if (!seenCanonical.add(canonical)) continue

            val storageVol = storageManager?.getStorageVolume(root)
            val state = runCatching { Environment.getExternalStorageState(root) }
                .getOrElse { Environment.MEDIA_MOUNTED }
            val isMounted = state == Environment.MEDIA_MOUNTED ||
                state == Environment.MEDIA_MOUNTED_READ_ONLY

            val desc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching { storageVol?.getDescription(app) }.getOrNull()
            } else null
            val uuid = storageVol?.uuid ?: root.name
            val isUsb = canonical.contains("usb", ignoreCase = true) ||
                (desc?.contains("usb", ignoreCase = true) == true)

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
                isUsb -> "USB ($uuid)"
                else -> "SD card"
            }

            val matchingSaf = findMatchingSafUri(persistedSafUris, isPrimary = false, uuid = uuid)
            val canReadDirect = root.exists() && root.canRead()
            result.add(
                Volume(
                    id = id,
                    label = label,
                    root = root,
                    safUri = matchingSaf,
                    isRemovable = storageVol?.isRemovable ?: true,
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

        // 3. Add any standalone persisted SAF tree URIs not mapped to above volumes
        val mappedSafs = result.mapNotNull { it.safUri?.toString() }.toSet()
        for (safUri in persistedSafUris) {
            if (safUri.toString() in mappedSafs) continue
            val doc = DocumentFile.fromTreeUri(app, safUri)
            val label = doc?.name?.takeIf { it.isNotBlank() } ?: "Custom Folder"
            val id = "saf:${safUri.toString().hashCode().toUInt().toString(16)}"
            val canRead = doc?.exists() == true && doc.canRead()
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
            if (isPrimary && docId.startsWith("primary:", ignoreCase = true)) {
                return uri
            }
            if (!isPrimary && !uuid.isNullOrBlank() && docId.startsWith("$uuid:", ignoreCase = true)) {
                return uri
            }
        }
        return null
    }

    private fun climbParents(file: File, levels: Int): File? {
        var curr: File? = file
        repeat(levels) {
            curr = curr?.parentFile ?: return null
        }
        return curr
    }

    private fun safeCanonical(file: File): String? =
        runCatching { file.canonicalPath }.getOrNull() ?: file.absolutePath
}
