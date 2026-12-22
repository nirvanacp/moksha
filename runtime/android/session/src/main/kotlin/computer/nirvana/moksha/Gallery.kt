package computer.nirvana.moksha

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.function.Consumer
import kotlin.concurrent.Volatile
import kotlin.math.min

/** One foreground gallery save. Only a published row produces a saved event. */
class Gallery private constructor(
    private val resolver: ContentResolver,
    private val token: Long,
    private val action: JSONObject,
    private val send: Consumer<JSONObject?>
) : Runnable {
    private val connection = PublicHttps()

    @Volatile
    private var cancelled = false

    private fun event(received: Long?, reason: String?) {
        try {
            val event =
                JSONObject().put("type", "mediaResult").put("saveId", token).put("received", received)
                    .put("reason", reason)
            if (received != null && connection.length >= 0) event.put("total", connection.length)
            send.accept(event)
        } catch (impossible: JSONException) {
            throw IllegalStateException(impossible)
        }
    }

    @Throws(IOException::class)
    private fun extension(video: Boolean, stream: BufferedInputStream): String? {
        stream.mark(16)
        val bytes = ByteArray(12)
        var used = 0
        while (used < bytes.size) {
            val n = stream.read(bytes, used, bytes.size - used)
            if (n < 0) return null
            used += n
        }
        stream.reset()
        val signature = String(bytes, StandardCharsets.ISO_8859_1)
        if (video) return if (connection.type == "video/mp4" && signature.startsWith(
                "ftyp",
                4
            )
        ) "mp4" else null
        when (connection.type) {
            "image/jpeg" -> return if (signature.startsWith("\u00ff\u00d8\u00ff")) "jpg" else null
            "image/png" -> return if (signature.startsWith("\u0089PNG\r\n\u001a\n")) "png" else null
            "image/gif" -> return if (signature.startsWith("GIF87a") || signature.startsWith("GIF89a")) "gif" else null
            "image/webp" -> return if (signature.startsWith("RIFF") && signature.startsWith(
                    "WEBP",
                    8
                )
            ) "webp" else null

            else -> return null
        }
    }

    @androidx.annotation.RequiresApi(29)
    override fun run() {
        var row: Uri? = null
        var reason: String? = "network"
        try {
            if (cancelled) return
            val source = URI(action.getString("url"))
            val video = "video" == action.getString("mediaKind")
            var path = source.getRawPath()
            if (source.getRawQuery() != null) path += "?" + source.getRawQuery()
            val response = connection.open(
                source, "GET", path, emptyMap(), null,
                (if (video) 512L else 32L) * 1024 * 1024
            )
            if (response == null || connection.status != 200) {
                reason = "http"
                return
            }
            val input = BufferedInputStream(response)
            val ext = extension(video, input)
            if (ext == null) {
                reason = "type"
                return
            }
            var base = action.getString("name").replaceFirst("\\.[^.]*$".toRegex(), "")
                .replace("[^a-zA-Z0-9_-]+".toRegex(), "_")
            if (base.isEmpty()) base = "media"
            val values = ContentValues()
            values.put(
                MediaStore.MediaColumns.DISPLAY_NAME,
                base.substring(0, min(base.length, 90)) + "." + ext
            )
            values.put(MediaStore.MediaColumns.MIME_TYPE, connection.type)
            values.put(MediaStore.MediaColumns.IS_PENDING, 1)
            if (cancelled) return
            reason = "storage"
            row = resolver.insert(
                if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values
            )
            if (row == null) return
            resolver.openOutputStream(row).use { out ->
                if (out == null) return
                val buffer = ByteArray(65536)
                var count: Long = 0
                var last: Long = 0
                while (!cancelled) {
                    reason = "network"
                    val n = input.read(buffer)
                    reason = "storage"
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    count += n.toLong()
                    if (count - last >= 262144) {
                        event(count, null)
                        last = count
                    }
                }
                if (cancelled) return
                event(count, null)
            }
            synchronized(this) {
                if (cancelled) return
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (resolver.update(row, values, null, null) != 1) return
                row = null
                active.remove(token, this)
                reason = null
            }
        } catch (ignored: PublicHttps.TooLarge) {
            reason = "too-large"
        } catch (ignored: SocketTimeoutException) {
            reason = "timeout"
        } catch (ignored: Exception) { /* Keep only the operation's fixed reason. */
        } finally {
            connection.close()
            if (row != null) {
                try {
                    resolver.delete(row, null, null)
                } catch (ignored: RuntimeException) {
                    reason = "storage"
                }
            }
            active.remove(token, this)
            event(null, if (cancelled) "cancelled" else reason)
        }
    }

    companion object {
        private val active: ConcurrentHashMap<Long, Gallery> = ConcurrentHashMap()
        private val pool: ExecutorService = Executors.newFixedThreadPool(3)
        @androidx.annotation.RequiresApi(29)
        @JvmStatic fun start(
            resolver: ContentResolver,
            token: Long,
            action: JSONObject,
            send: Consumer<JSONObject?>
        ) {
            val job = Gallery(resolver, token, action, send)
            active.put(token, job)
            pool.execute(job)
        }

        fun cancel(token: Long) {
            val job: Gallery? = active.get(token)
            if (job != null) synchronized(job) {
                if (active.get(token) != job) return
                job.cancelled = true
                job.connection.close()
            }
        }
    }
}
