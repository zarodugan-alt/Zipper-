package com.example.ui.components

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val unit = 1024
    if (bytes < unit) return "$bytes B"
    val exp = (ln(bytes.toDouble()) / ln(unit.toDouble())).toInt().coerceAtMost(4)
    val pre = "KMGT"[exp - 1]
    return String.format(Locale.US, "%.1f %sB", bytes / unit.toDouble().pow(exp), pre)
}

fun formatTimestamp(ms: Long): String {
    if (ms <= 0L) return "Unknown"
    val fmt = SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault())
    return fmt.format(Date(ms))
}

fun volumeBadgeLabel(volumeId: String): String = when {
    volumeId == "primary" -> "Internal"
    volumeId.startsWith("sdcard") -> "SD"
    volumeId.startsWith("usb") -> "USB"
    volumeId.startsWith("saf") -> "SAF"
    else -> volumeId
}
