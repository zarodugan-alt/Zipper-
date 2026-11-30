package com.example.data.model

import android.net.Uri

sealed class ZipSlideError : Exception() {
    class PermissionDenied(val path: String) : ZipSlideError()
    class FileNotFound(val path: String) : ZipSlideError()
    class CorruptZip(val path: String, override val cause: Throwable) : ZipSlideError()
    class EncryptedZip(val path: String) : ZipSlideError()
    class ReadOnly(val path: String) : ZipSlideError()
    class OutOfSpace : ZipSlideError()
    class SafAccessLost(val uri: Uri) : ZipSlideError()
}

fun ZipSlideError.toUserMessage(): String = when (this) {
    is ZipSlideError.PermissionDenied -> "Storage permission is required to access this file."
    is ZipSlideError.FileNotFound -> "Archive not found: ${path.substringAfterLast('/')}"
    is ZipSlideError.CorruptZip -> "Archive appears corrupted: ${path.substringAfterLast('/')}"
    is ZipSlideError.EncryptedZip -> "Password-protected ZIP archives are not supported."
    is ZipSlideError.ReadOnly -> "This folder is read-only."
    is ZipSlideError.OutOfSpace -> "Not enough free storage space to complete this operation."
    is ZipSlideError.SafAccessLost -> "Folder access permission expired. Please re-select the folder."
}
