package com.example.data.db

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
    val volumeId: String,          // "primary" | "sdcard" | "usb:XXXX"
    val fileName: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val imageCount: Int,
    val hasCover: Boolean,         // 1.jpg present
    val isEncrypted: Boolean,
    val isCorrupt: Boolean,
    val scannedAt: Long
)
