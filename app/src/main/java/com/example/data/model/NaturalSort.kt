package com.example.data.model

val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif")

/** Archive extensions ZipSlide treats as image ZIPs (".cbz" is a plain ZIP used for comics). */
val ARCHIVE_EXT = setOf("zip", "cbz")

/**
 * Natural sort key: lowercases and left-pads every run of digits to 10 characters so that
 * "2.jpg" < "10.jpg". Hand-rolled (no regex) because it runs for every item on every sort.
 */
fun naturalKey(s: String): String {
    val sb = StringBuilder(s.length + 16)
    var i = 0
    val n = s.length
    while (i < n) {
        val c = s[i]
        if (c in '0'..'9') {
            var j = i
            while (j < n && s[j] in '0'..'9') j++
            val runLen = j - i
            repeat((10 - runLen).coerceAtLeast(0)) { sb.append('0') }
            sb.append(s, i, j)
            i = j
        } else {
            sb.append(c.lowercaseChar())
            i++
        }
    }
    return sb.toString()
}

fun isImageFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in IMAGE_EXT

fun isArchiveFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in ARCHIVE_EXT

/** "Holiday 2024.zip" -> "Holiday 2024" */
fun archiveBaseName(name: String): String {
    val ext = name.substringAfterLast('.', "")
    return if (ext.lowercase() in ARCHIVE_EXT) name.dropLast(ext.length + 1) else name
}

/** True when an entry is a real, visible image (skips macOS resource forks and dot-files). */
fun isVisibleImageEntry(name: String, isDirectory: Boolean): Boolean {
    if (isDirectory) return false
    if (name.startsWith("__MACOSX/") || name.contains("/__MACOSX/")) return false
    val base = name.substringAfterLast('/')
    if (base.startsWith(".")) return false
    return isImageFileName(base)
}
