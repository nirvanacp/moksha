package computer.nirvana.moksha.runtime

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.webkit.MimeTypeMap
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** A picked file as a website receives it. The name says nothing about the original. */
internal class PageFile(val name: String, val mime: String, val size: Long, private val same: (java.io.InputStream) -> Boolean = { true },
                        private val source: () -> java.io.InputStream) {
    constructor(name: String, mime: String, bytes: ByteArray) : this(name, mime, bytes.size.toLong(), source = { bytes.inputStream() })

    val parts = ((size + PART - 1) / PART).toInt()
    fun open() = source()
    /** Whether what was read from [input], which [open] gave, is still the file that was lent. Ask it after the last part. */
    fun intact(input: java.io.InputStream) = same(input)

    companion object {
        /** A larger message would hold its whole length in memory twice. */
        const val PART = 2 * 1024 * 1024
    }
}

/** The files of one step, and whether every grant they came from still stands. Ask it on the main thread. */
internal class Lent(val files: List<PageFile>, val live: () -> Boolean)

/** A file the app made, as it was when it was offered. Another one under the same name is not it. */
internal class OwnFile private constructor(private val file: File, private val mark: List<Any>) {
    val size = mark.last() as Long
    val extension = file.extension.lowercase()

    @Throws(IOException::class)
    fun open(): FileInputStream {
        val input = file.inputStream()
        if (!same(input)) {
            input.close()
            throw IOException("Changed")
        }
        return input
    }

    /** A file written to while it was read keeps its place, but not its time. */
    fun same(input: java.io.InputStream) = try { input is FileInputStream && mark(Os.fstat(input.fd)) == mark } catch (_: ErrnoException) { false } catch (_: IOException) { false }

    companion object {
        /** Android 8.0 tells the time of a change only to the second. */
        private fun mark(stat: android.system.StructStat): List<Any> = listOf(stat.st_dev, stat.st_ino,
            if (Build.VERSION.SDK_INT >= 27) stat.st_mtim.run { tv_sec to tv_nsec } else stat.st_mtime, stat.st_size)

        fun of(file: File): OwnFile? = try { OwnFile(file, mark(Os.stat(file.path))) } catch (_: ErrnoException) { null }
    }
}

/**
 * Reads picked files for an `attachFiles` step. A still image is encoded again, which drops its
 * location and other metadata and keeps large photos within what a website takes.
 */
internal class PageFiles(private val resolver: ContentResolver) {
    companion object {
        const val MAX_BYTES = 16 * 1024 * 1024
        /** Files the app made are sent in parts, so they may be larger than picked ones. */
        const val MAX_OFFERED = 256L * 1024 * 1024
        private const val SOURCE_BYTES = 32 * 1024 * 1024
        private const val EDGE = 4096
        /** What one decoded photo may take. Turning one upright needs this twice. */
        private const val PIXELS = 12_600_000L
        private val PHOTOS = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")
    }

    /** A file the app made itself. It is sent as it is. */
    @Throws(IOException::class)
    fun own(file: OwnFile, index: Int): PageFile {
        if (file.size <= 0) throw IOException("Unreadable")
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension) ?: "application/octet-stream"
        return PageFile("file-${index + 1}.${file.extension}", mime, file.size, file::same, file::open)
    }

    /** Reads one file of at most [limit] bytes as the website gets it. Any other outcome is an [IOException]. */
    @Throws(IOException::class)
    fun read(uri: Uri, index: Int, limit: Int): PageFile = try {
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        // A photo is encoded again and usually shrinks. Any other file goes out as it is.
        val most = if (mime in PHOTOS) SOURCE_BYTES else limit
        val source = resolver.openInputStream(uri)?.use { bytes(it, most) } ?: throw IOException("Unreadable")
        if (mime in PHOTOS && !animated(source)) photo(source, index, limit)
        else {
            if (source.size > limit) throw IOException("Too large")
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
            PageFile("file-${index + 1}.$extension", mime, source)
        }
    } catch (error: RuntimeException) {
        // The app that owns the file, or the image decoder, can fail in any way it likes.
        throw IOException("Unreadable", error)
    } catch (error: OutOfMemoryError) {
        throw IOException("Too large", error)
    }

    private fun bytes(input: java.io.InputStream, limit: Int): ByteArray {
        val out = Limited(limit)
        input.copyTo(out, 64 * 1024)
        return out.toByteArray()
    }

    /** Refuses the first byte past [limit], before it takes memory for it. */
    private class Limited(private val limit: Int) : ByteArrayOutputStream() {
        override fun write(value: Int) {
            if (count >= limit) throw IOException("Too large")
            super.write(value)
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            if (length > limit - count) throw IOException("Too large")
            super.write(buffer, offset, length)
        }
    }

    /** An animated WebP says so in its extended header, and one frame of it would not be the file picked. */
    private fun animated(source: ByteArray) = source.size > 20 &&
        String(source, 12, 4, Charsets.ISO_8859_1) == "VP8X" && source[20].toInt() and 2 != 0

    private fun photo(source: ByteArray, index: Int, limit: Int): PageFile {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, options)
        val width = options.outWidth
        val height = options.outHeight
        if (width <= 0 || height <= 0) throw IOException("Not an image")
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(width, height) / options.inSampleSize > EDGE ||
            (width / options.inSampleSize).toLong() * (height / options.inSampleSize) > PIXELS) options.inSampleSize *= 2
        var bitmap = BitmapFactory.decodeByteArray(source, 0, source.size, options) ?: throw IOException("Not an image")
        try {
            bitmap = upright(bitmap, source)
            val out = Limited(limit)
            val alpha = bitmap.hasAlpha()
            if (!bitmap.compress(if (alpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out))
                throw IOException("Not encoded")
            return PageFile("photo-${index + 1}.${if (alpha) "png" else "jpg"}",
                if (alpha) "image/png" else "image/jpeg", out.toByteArray())
        } finally {
            bitmap.recycle()
        }
    }

    private fun upright(bitmap: Bitmap, source: ByteArray): Bitmap {
        val matrix = Matrix()
        val orientation = try {
            ExifInterface(ByteArrayInputStream(source)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)
        } catch (_: IOException) { 0 }
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also { bitmap.recycle() }
    }
}
