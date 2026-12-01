package com.example.data.model

import android.net.Uri
import java.io.File

sealed interface ZipSource {
    data class Direct(val file: File) : ZipSource
    data class Saf(val uri: Uri, val displayName: String) : ZipSource
}

data class ZipEntryInfo(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressedSize: Long
)

data class ZipItem(
    val path: String,
    val displayName: String,
    val source: ZipSource,
    val volumeId: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val imageCount: Int,
    val hasCover: Boolean,
    val isEncrypted: Boolean,
    val isCorrupt: Boolean,
    val favorite: Boolean,
    val isVolumeMounted: Boolean,
    val lastFrameIndex: Int = 0,
    val watchCount: Int = 0,
    /** False while the archive has been found on disk but not yet opened/inspected. */
    val inspected: Boolean = true,
    /** Entry name of the resolved cover image, cached so thumbnails skip re-resolving. */
    val coverEntry: String? = null,
    /** Last time the user viewed this archive (0 = never). */
    val lastOpenedAt: Long = 0L,
)

sealed interface ScanProgress {
    data object Idle : ScanProgress
    data class Scanning(
        val volumesDone: Int,
        val volumesTotal: Int,
        val found: Int,
        val pending: Int = 0,
    ) : ScanProgress
    data class Done(val total: Int, val elapsedMs: Long) : ScanProgress
    data class Failed(val error: Throwable) : ScanProgress
}

data class ExtractProgress(val done: Int, val total: Int, val currentName: String)
