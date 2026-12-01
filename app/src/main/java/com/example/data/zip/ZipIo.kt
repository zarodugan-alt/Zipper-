package com.example.data.zip

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.ParcelFileDescriptor
import com.example.data.model.IMAGE_EXT
import com.example.data.model.isVisibleImageEntry
import com.example.data.model.naturalKey
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * An open archive plus whatever must be released with it (a SAF file descriptor or a staged
 * temp copy). Entry list is read once at open time.
 */
class ZipHandle internal constructor(
    val zip: ZipFile,
    val entries: List<ZipEntry>,
    private val pfd: ParcelFileDescriptor?,
    private val tempFile: File?,
) : Closeable {

    private val byName: Map<String, ZipEntry> by lazy { entries.associateBy { it.name } }

    /** Visible image entry names in archive order. */
    val imageNames: List<String> by lazy {
        entries.filter { isVisibleImageEntry(it.name, it.isDirectory) }.map { it.name }
    }

    fun has(name: String): Boolean = byName.containsKey(name)

    fun readBytes(name: String): ByteArray? {
        val entry = byName[name] ?: zip.getEntry(name) ?: return null
        return zip.getInputStream(entry).use { it.readBytes() }
    }

    fun openStream(name: String): InputStream? {
        val entry = byName[name] ?: zip.getEntry(name) ?: return null
        return zip.getInputStream(entry)
    }

    override fun close() {
        runCatching { zip.close() }
        runCatching { pfd?.close() }
        tempFile?.delete()
    }
}

internal object ZipIo {

    private val CP437: Charset? = runCatching { Charset.forName("IBM437") }.getOrNull()

    /**
     * Opens [file] as a ZIP. Archives created by older Windows tools store names in CP437
     * rather than UTF-8; Java's ZipFile rejects those, so we retry with CP437.
     */
    fun open(file: File, pfd: ParcelFileDescriptor? = null, tempFile: File? = null): ZipHandle {
        val utf = tryOpen(file, null)
        if (utf != null) return ZipHandle(utf.first, utf.second, pfd, tempFile)
        val cs = CP437 ?: throw ZipException("Unsupported entry name encoding")
        val legacy = tryOpen(file, cs) ?: throw ZipException("Unsupported entry name encoding")
        return ZipHandle(legacy.first, legacy.second, pfd, tempFile)
    }

    /** Returns null only for name-encoding failures; other errors propagate. */
    private fun tryOpen(file: File, charset: Charset?): Pair<ZipFile, List<ZipEntry>>? {
        val zf = try {
            if (charset == null) ZipFile(file) else ZipFile(file, ZipFile.OPEN_READ, charset)
        } catch (iae: IllegalArgumentException) {
            return null
        } catch (ze: ZipException) {
            if (isNameEncodingError(ze)) return null
            throw ze
        }
        return try {
            val list = ArrayList<ZipEntry>()
            val e = zf.entries()
            while (e.hasMoreElements()) list.add(e.nextElement())
            zf to list
        } catch (iae: IllegalArgumentException) {
            runCatching { zf.close() }
            null
        }
    }

    private fun isNameEncodingError(ze: ZipException): Boolean {
        val msg = ze.message?.lowercase() ?: return false
        return "bad entry name" in msg || "malformed" in msg
    }

    fun isEncryptedError(t: Throwable): Boolean =
        t.message?.contains("encrypted", ignoreCase = true) == true

    /**
     * Streams every entry of a ZIP that cannot be opened randomly (e.g. a SAF provider that only
     * hands out pipes). Retries with CP437 names when UTF-8 decoding fails.
     */
    fun <T> stream(open: () -> InputStream?, block: (ZipInputStream) -> T): T? {
        return try {
            open()?.let { ins -> ZipInputStream(ins).use(block) }
        } catch (iae: IllegalArgumentException) {
            val cs = CP437 ?: throw ZipException("Unsupported entry name encoding")
            open()?.let { ins -> ZipInputStream(ins, cs).use(block) }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Cover resolution
    // ---------------------------------------------------------------------------------------

    /**
     * Cover precedence: shallowest 1.jpg, then 1.jpeg / 1.png / 1.webp / 1.gif, then any
     * "1.<image>" file, then the naturally-first image.
     */
    fun resolveCoverName(imageNames: List<String>): String? {
        if (imageNames.isEmpty()) return null

        fun pick(exact: String): String? =
            imageNames
                .filter { it.substringAfterLast('/').equals(exact, ignoreCase = true) }
                .minByOrNull { n -> n.count { it == '/' } }

        pick("1.jpg")?.let { return it }
        pick("1.jpeg")?.let { return it }
        pick("1.png")?.let { return it }
        pick("1.webp")?.let { return it }
        pick("1.gif")?.let { return it }

        imageNames.firstOrNull {
            val base = it.substringAfterLast('/')
            base.startsWith("1.") && base.substringAfterLast('.').lowercase() in IMAGE_EXT
        }?.let { return it }

        return imageNames.minWithOrNull(compareBy { naturalKey(it) })
    }

    // ---------------------------------------------------------------------------------------
    // Decoding
    // ---------------------------------------------------------------------------------------

    /** Scale for grid thumbnails: fill [targetPx] on the short side, cap very tall strips. */
    fun thumbScale(targetPx: Int): (Int, Int) -> Float = { w, h ->
        val short = min(w, h).toFloat()
        val long = max(w, h).toFloat()
        min(1f, min(targetPx / short, (targetPx * 3f) / long))
    }

    /** Scale for full-screen frames: fit the screen, keep tall strips readable. */
    fun frameScale(screenLong: Int, screenShort: Int): (Int, Int) -> Float = { w, h ->
        val short = min(w, h).toFloat()
        val long = max(w, h).toFloat()
        val aspect = long / short
        if (aspect > 2.6f) {
            min(1f, min(screenShort / short, MAX_TEXTURE / long))
        } else {
            min(1f, min(screenLong / long, MAX_TEXTURE / long))
        }
    }

    /**
     * Decodes [bytes] at exactly the requested scale in one allocation: power-of-two
     * subsampling during decode plus density scaling for the remainder.
     */
    fun decode(bytes: ByteArray, scaleFor: (Int, Int) -> Float, hardware: Boolean): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null

        val scale = scaleFor(w, h).coerceIn(0.001f, 1f)
        var sample = 1
        while (1f / (sample * 2) >= scale) sample *= 2

        fun options(useHardware: Boolean) = BitmapFactory.Options().apply {
            inSampleSize = sample
            val sampledLong = max(w, h) / sample
            val targetLong = (max(w, h) * scale).roundToInt().coerceAtLeast(1)
            if (sampledLong > targetLong) {
                inScaled = true
                inDensity = sampledLong
                inTargetDensity = targetLong
            }
            if (useHardware && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                inPreferredConfig = Bitmap.Config.HARDWARE
            }
        }

        val first = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options(hardware))
        }.getOrNull()
        if (first != null || !hardware) return first
        return runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options(false))
        }.getOrNull()
    }

    private const val MAX_TEXTURE = 4096f
}
