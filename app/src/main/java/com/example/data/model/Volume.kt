package com.example.data.model

import android.net.Uri
import java.io.File

data class Volume(
    val id: String,          // "primary" | "sdcard" | "usb:XXXX-XXXX"
    val label: String,       // "Internal storage" | "SD card" | "USB"
    val root: File?,         // null if SAF-only
    val safUri: Uri?,        // non-null if only accessible via SAF
    val isRemovable: Boolean,
    val isMounted: Boolean,
    val isReadable: Boolean,
    val permissionPath: String = when {
        root != null && root.canRead() -> "Direct"
        safUri != null -> "SAF"
        else -> "None"
    }
)
