package computer.nirvana.moksha

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * A page module's resource block for one document of a hidden website: `image` through WebView's
 * image switch, so lifting it loads the images the document already references; `media` and
 * `font` by request, from the file extension or the headers WebView's loaders send; `urls` as
 * globs on the whole URL, where `*` matches any run of characters. Immutable, so WebView's
 * network thread reads it without a lock.
 */
class NetBlock private constructor(
    val images: Boolean,
    private val media: Boolean,
    private val fonts: Boolean,
    private val globs: List<String>
) {
    private val urls = globs.map { it.split('*') }

    /** Whether a subresource request of the hidden page is blocked. Images are left to the image switch. */
    fun blocks(request: WebResourceRequest): Boolean {
        val uri = request.url
        if (uri.scheme != "https" && uri.scheme != "http") return false
        val url = uri.toString()
        if (urls.any { matches(url, it) }) return true
        if (!media && !fonts) return false
        val extension = uri.path.orEmpty().substringAfterLast('/').substringAfterLast('.', "").lowercase()
        val accept = header(request, "Accept")
        if (fonts && (extension in FONTS || accept.startsWith("font/") || accept.startsWith("application/font"))) return true
        // Chromium's media loader asks for a byte range with no compression.
        return media && (extension in MEDIA || accept.startsWith("video/") || accept.startsWith("audio/") ||
            header(request, "Range").isNotEmpty() && header(request, "Accept-Encoding").startsWith("identity;q=1"))
    }

    fun describe(): String = listOfNotNull("image".takeIf { images }, "media".takeIf { media }, "font".takeIf { fonts })
        .toString() + " " + globs

    companion object {
        /** The start of the network script's messages on the bridge; the page agent's messages never start so. */
        const val MESSAGE = PageBridge.MESSAGE + "net."
        const val BLOCK = "moksha.net.block"
        const val DOCUMENT = "moksha.net.document"
        const val HOLD_MEDIA = "moksha.net.holdMedia"
        const val SHOWN = "{\"type\":\"moksha.media.shown\"}"
        const val COVERED = "{\"type\":\"moksha.media.covered\"}"

        @JvmField val NONE = NetBlock(images = false, media = false, fonts = false, globs = emptyList())
        private val MEDIA = setOf(
            "mp4", "m4v", "m4s", "m4a", "mov", "webm", "mkv", "ogg", "ogv", "oga",
            "opus", "mp3", "aac", "wav", "flac", "m3u8", "mpd", "ts"
        )
        private val FONTS = setOf("woff", "woff2", "ttf", "otf", "eot")

        private const val GLOBS_MAX = 64
        private const val GLOB_CHARS_MAX = 512
        private const val GLOB_STARS_MAX = 8

        /** The rule in [message], or null when its patterns are past what the network script accepts. */
        fun of(message: JSONObject): NetBlock? {
            if ((message.optJSONArray("urls")?.length() ?: 0) > GLOBS_MAX) return null
            val kinds = strings(message.optJSONArray("types"))
            val globs = strings(message.optJSONArray("urls")).filter { it.isNotEmpty() }
            if (globs.any { glob -> glob.length > GLOB_CHARS_MAX || glob.count { it == '*' } > GLOB_STARS_MAX }) return null
            val block = NetBlock("image" in kinds, "media" in kinds, "font" in kinds, globs)
            return if (block.images || block.media || block.fonts || globs.isNotEmpty()) block else NONE
        }

        private fun strings(values: JSONArray?) = (0 until (values?.length() ?: 0)).map { values!!.optString(it) }

        /** Whether [url] is the [parts] of a glob in order, with anything between them. The first find of each part is enough. */
        private fun matches(url: String, parts: List<String>): Boolean {
            if (parts.size == 1) return url == parts[0]
            val last = parts.last()
            if (!url.startsWith(parts[0]) || !url.endsWith(last)) return false
            val end = url.length - last.length
            var at = parts[0].length
            for (index in 1 until parts.lastIndex) {
                val found = url.indexOf(parts[index], at)
                if (found < 0) return false
                at = found + parts[index].length
            }
            return at <= end
        }

        private fun header(request: WebResourceRequest, name: String) = request.requestHeaders.orEmpty().entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty().lowercase()

        /** The answer to a blocked request: no content, as if the server had nothing. */
        fun empty() = WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(),
            ByteArrayInputStream(ByteArray(0)))
    }
}
