package computer.nirvana.moksha.runtime

import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.net.Uri
import android.view.View
import android.webkit.*
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import computer.nirvana.moksha.WebViewSites
import computer.nirvana.moksha.contracts.Versions
import org.json.JSONObject
import java.security.MessageDigest

/** APK build inputs. Read and check assets off the UI thread before creating a browser. */
class EmbeddedAssets private constructor(
    val configuration: String, val applet: String, private val module: String
) {
    companion object {
        private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

        private fun read(assets: AssetManager, name: String, limit: Int, hash: String): String {
            require(name.matches(Regex("[a-zA-Z0-9_-]+[.](json|js)")))
            val bytes = assets.open(name).use { input ->
                require(input.available() in 1..limit)
                input.readBytes()
            }
            require(bytes.size in 1..limit && digest(bytes) == hash)
            return bytes.decodeToString(throwOnInvalidSequence = true)
        }

        @JvmStatic fun load(assets: AssetManager, configurationHash: String, moduleHash: String,
                            services: Set<String>): EmbeddedAssets {
            val config = read(assets, "moksha.json", Versions.MAX_BYTES, configurationHash)
            val manifest = JSONObject(config)
            val declared = manifest.getJSONArray("services")
            require(services.size == declared.length() &&
                (0 until declared.length()).map(declared::getString).toSet() == services)
            val name = manifest.getString("pageModule")
            require(name.endsWith(".js"))
            val script = read(assets, name, 4 * 1024 * 1024, moduleHash)
            require(script.isNotBlank())
            return EmbeddedAssets(config, manifest.getString("appletId"), script)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    fun mount(window: EmbeddedRuntime.Window, context: String, container: FrameLayout,
              foreground: View, background: Int, failure: (String) -> Unit): EmbeddedSite {
        check(window.configuration == configuration)
        val contexts = JSONObject(configuration).getJSONArray("contexts")
        val entry = (0 until contexts.length()).map(contexts::getJSONObject).single { it.getString("id") == context }
        val url = entry.getString("startUrl")
        val uri = Uri.parse(url)
        require(uri.scheme == "https" && uri.userInfo == null && uri.host != null)
        val origin = "https://" + uri.encodedAuthority
        check(WebViewSites.profilesSupported()) { "Isolated WebView profiles unavailable" }
        val profile = "moksha-" + digest(applet.toByteArray()).take(32)
        val site = EmbeddedSite(window, context, url)
        val navigation = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https" || request.url.userInfo != null

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                site.port?.navigating(++site.generation)
                window.online(context)
                val target = Uri.parse(url)
                if (target.scheme != "https" || target.encodedAuthority != uri.encodedAuthority)
                    window.reveal(context, true)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    window.offline(context) { view.loadUrl(url) }
                    failure("unavailable")
                }
            }
        }
        site.layer = window.mount(context, container, foreground, background, configure = { page ->
            WebViewCompat.setProfile(page, profile)
            page.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                javaScriptEnabled = true
                domStorageEnabled = true
                setGeolocationEnabled(false)
                mediaPlaybackRequiresUserGesture = true
            }
            site.port = WebsitePort(page, window.bridge, context, ++site.generation, origin,
                module, window::deliver, failure, profile = profile)
        }, retire = {
            site.port?.close()
            site.port = null
        }, onLost = { failure("contextReplaced") }, recover = { it.loadUrl(url) }, navigation = navigation)
        return site
    }
}

class EmbeddedSite internal constructor(
    private val window: EmbeddedRuntime.Window, private val context: String, private val url: String
) {
    internal var generation = 0L
    internal var port: WebsitePort? = null
    internal lateinit var layer: computer.nirvana.moksha.browser.BrowserLayer
    fun start() = layer.page.loadUrl(url)
    fun reveal(show: Boolean) = window.reveal(context, show)
}
