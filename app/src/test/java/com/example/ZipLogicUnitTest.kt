package com.example

import com.example.data.model.IMAGE_EXT
import com.example.data.model.ZipSlideError
import com.example.data.model.isImageFileName
import com.example.data.model.naturalKey
import com.example.data.model.toUserMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ZipLogicUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `naturalKey sorts numeric filenames naturally`() {
        val input = listOf("10.jpg", "2.jpg", "1.jpg", "20.jpg", "003.png")
        val sorted = input.sortedBy { naturalKey(it) }
        assertEquals(listOf("1.jpg", "2.jpg", "003.png", "10.jpg", "20.jpg"), sorted)
    }

    @Test
    fun `lexicographical sort puts 10 before 2 when naturalSort is off`() {
        val input = listOf("10.jpg", "2.jpg")
        val lexSorted = input.sortedBy { it.lowercase() }
        assertEquals(listOf("10.jpg", "2.jpg"), lexSorted)
    }

    @Test
    fun `isImageFileName matches supported extensions case-insensitively`() {
        assertTrue(isImageFileName("folder/1.JPG"))
        assertTrue(isImageFileName("photo.webp"))
        assertTrue(isImageFileName("frame.heic"))
        assertFalse(isImageFileName("notes.txt"))
        assertFalse(isImageFileName("archive.zip"))
    }

    @Test
    fun `cover resolution precedence matches spec`() {
        val dummy = byteArrayOf(1, 2, 3, 4)

        val rootZip = createZip("root.zip", listOf("0.jpg", "sub/1.jpg", "1.jpg"), dummy)
        ZipFile(rootZip).use { zf -> assertEquals("1.jpg", resolveCover(zf)?.name) }

        val shallowZip = createZip("shallow.zip", listOf("a/b/1.jpg", "sub/1.jpg", "0.jpg"), dummy)
        ZipFile(shallowZip).use { zf -> assertEquals("sub/1.jpg", resolveCover(zf)?.name) }

        val jpegZip = createZip("jpeg.zip", listOf("2.jpg", "1.jpeg"), dummy)
        ZipFile(jpegZip).use { zf -> assertEquals("1.jpeg", resolveCover(zf)?.name) }

        val naturalZip = createZip("natural.zip", listOf("10.jpg", "2.jpg"), dummy)
        ZipFile(naturalZip).use { zf -> assertEquals("2.jpg", resolveCover(zf)?.name) }

        val emptyZip = createZip("empty.zip", listOf("readme.txt", "__MACOSX/._1.jpg"), dummy)
        ZipFile(emptyZip).use { zf -> assertNull(resolveCover(zf)) }
    }

    @Test
    fun `ZipSlideError maps to user-friendly messages`() {
        assertEquals("This folder is read-only.", ZipSlideError.ReadOnly("/sdcard").toUserMessage())
        assertEquals(
            "Password-protected ZIP archives are not supported.",
            ZipSlideError.EncryptedZip("/test.zip").toUserMessage()
        )
    }

    private fun resolveCover(zf: ZipFile): ZipEntry? {
        val candidates = zf.entries().asSequence()
            .filter { !it.isDirectory }
            .filter { !it.name.startsWith("__MACOSX/") }
            .filter { !it.name.substringAfterLast('/').startsWith(".") }
            .toList()

        fun pick(exactName: String): ZipEntry? =
            candidates
                .filter { it.name.substringAfterLast('/').equals(exactName, ignoreCase = true) }
                .minByOrNull { it.name.count { c -> c == '/' } }

        pick("1.jpg")?.let { return it }
        pick("1.jpeg")?.let { return it }
        pick("1.png")?.let { return it }
        pick("1.webp")?.let { return it }
        pick("1.gif")?.let { return it }

        candidates.firstOrNull {
            val base = it.name.substringAfterLast('/')
            base.startsWith("1.") && base.substringAfterLast('.').lowercase() in IMAGE_EXT
        }?.let { return it }

        return candidates
            .filter { it.name.substringAfterLast('.').lowercase() in IMAGE_EXT }
            .minWithOrNull(compareBy { naturalKey(it.name) })
    }

    private fun createZip(name: String, entryNames: List<String>, payload: ByteArray): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for (entry in entryNames) {
                zos.putNextEntry(ZipEntry(entry))
                zos.write(payload)
                zos.closeEntry()
            }
        }
        return file
    }
}
