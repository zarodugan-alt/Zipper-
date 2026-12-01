package com.example.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "zip_meta")
data class ZipMeta(
    @PrimaryKey val path: String,
    val favorite: Boolean = false,
    val lastFrameIndex: Int = 0,
    val watchCount: Int = 0,
    val updatedAt: Long = 0L
)

@Entity(tableName = "scan_cache")
data class ScanCacheEntry(
    @PrimaryKey val path: String,
    val volumeId: String,          // "primary" | "sdcard" | "usb:XXXX" | "saf:XXXX"
    val fileName: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val imageCount: Int,
    val hasCover: Boolean,
    val isEncrypted: Boolean,
    val isCorrupt: Boolean,
    val scannedAt: Long,
    /** False while the file has been discovered but not yet opened & inspected. */
    @ColumnInfo(defaultValue = "1") val inspected: Boolean = true,
    /** Resolved cover entry name inside the archive (null = none / unknown). */
    val coverEntry: String? = null,
)
