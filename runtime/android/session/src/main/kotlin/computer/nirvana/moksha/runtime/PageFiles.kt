package computer.nirvana.moksha.runtime

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.webkit.MimeTypeMap
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** A picked file as a website receives it. The name says nothing about the original. */
internal class PageFile(val name: String, val mime: String, val size: Long, private val source: () -> java.io.InputStream) {
    constructor(name: String, mime: String, bytes: ByteArray) : this(name, mime, bytes.size.toLong(), { bytes.inputStream() })

    val parts = ((size + PART - 1) / PART).toInt()
    fun open() = source()

    companion object {
        /** A larger message would hold its whole length in memory twice. */
        const val PART = 2 * 1024 * 1024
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
        private val PHOTOS = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")
    }

    /** A file the app made itself. It is sent as it is. */
    @Throws(IOException::class)
    fun own(file: File, index: Int): PageFile {
        val size = file.length()
        if (!file.isFile || size <= 0) throw IOException("Unreadable")
        val extension = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
        return PageFile("file-${index + 1}.$extension", mime, size, file::inputStream)
    }

    @Throws(IOException::class)
    fun read(uri: Uri, index: Int): PageFile {
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val source = resolver.openInputStream(uri)?.use(::bytes) ?: throw IOException("Unreadable")
        if (mime in PHOTOS && !animated(source)) return photo(source, index)
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
        return PageFile("file-${index + 1}.$extension", mime, source)
    }

    private fun bytes(input: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return out.toByteArray()
            if (out.size() + count > SOURCE_BYTES) throw IOException("Too large")
            out.write(buffer, 0, count)
        }
    }

    /** An animated WebP says so in its extended header, and one frame of it would not be the file picked. */
    private fun animated(source: ByteArray) = source.size > 20 &&
        String(source, 12, 4, Charsets.ISO_8859_1) == "VP8X" && source[20].toInt() and 2 != 0

    private fun photo(source: ByteArray, index: Int): PageFile {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException("Not an image")
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > EDGE) options.inSampleSize *= 2
        val decoded = BitmapFactory.decodeByteArray(source, 0, source.size, options) ?: throw IOException("Not an image")
        val upright = upright(decoded, source)
        val out = ByteArrayOutputStream()
        val alpha = upright.hasAlpha()
        val encoded = upright.compress(if (alpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out)
        upright.recycle()
        if (!encoded) throw IOException("Not encoded")
        return PageFile("photo-${index + 1}.${if (alpha) "png" else "jpg"}", if (alpha) "image/png" else "image/jpeg", out.toByteArray())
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
