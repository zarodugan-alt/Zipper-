package com.example.data.model

private val DIGITS = Regex("(\\d+)")

val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif")

fun naturalKey(s: String): String =
    s.lowercase().replace(DIGITS) { it.value.padStart(10, '0') }

fun isImageFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in IMAGE_EXT
