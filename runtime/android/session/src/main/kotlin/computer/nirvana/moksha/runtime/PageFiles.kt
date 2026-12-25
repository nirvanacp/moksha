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
import java.io.IOException

/** A picked file as a website receives it. The name says nothing about the original. */
internal class PageFile(val name: String, val mime: String, val bytes: ByteArray)

/** Files ready to send, and whether the person's permission for all of them still holds. */
internal class PickedFiles(val files: List<PageFile>, val live: () -> Boolean)

/**
 * Reads picked files for an `attachFiles` step. A still image is encoded again, which drops its
 * location and other metadata and keeps large photos within what a website takes.
 */
internal class PageFiles(private val resolver: ContentResolver) {
    companion object {
        const val MAX_BYTES = 16 * 1024 * 1024
        private const val SOURCE_BYTES = 32 * 1024 * 1024
        private const val EDGE = 4096
        /** What one decoded photo may take. Turning one upright needs this twice. */
        private const val PIXELS = 12_600_000L
        private val PHOTOS = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")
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
