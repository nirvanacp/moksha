package computer.nirvana.moksha.runtime

import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.*
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import computer.nirvana.moksha.NetBlock
import computer.nirvana.moksha.PageBridge
import computer.nirvana.moksha.WebViewSites
import computer.nirvana.moksha.contracts.Versions
import org.json.JSONObject
import java.security.MessageDigest

/** APK build inputs. Read and check assets off the UI thread before creating a browser. */
class EmbeddedAssets private constructor(
    val configuration: String, val applet: String, private val module: String, private val agent: String,
    private val packaged: Set<String>, private val schema: String, private val manifest: JSONObject
) {
    fun bindServices(context: android.content.Context, supplied: Map<String, LocalService>): Map<String, LocalService> {
        require(packaged.none { it in supplied })
        return supplied + packaged.associateWith { PackagedServelet(context, applet, it) }
    }

    companion object {
        private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

        private val HANDLE = Regex("[0-9a-f]{32}")

        /** The browser profile's name. Without a handle it is the one that every applet already has. */
        internal fun profile(applet: String, handle: String?): String {
            if (handle == null) return "moksha-" + digest(applet.toByteArray()).take(32)
            require(HANDLE.matches(handle)) { "A profile handle is 32 lowercase hexadecimal digits" }
            return "moksha-" + digest("$applet\u0000profile\u0000$handle".toByteArray()).take(32)
        }

        /** Links to other websites open here, apart from the applet's own session. */
        private fun links(profile: String) = "$profile-links"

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
            val names = (0 until declared.length()).map(declared::getString).toSet()
            require(names.size == declared.length() && names.containsAll(services))
            val packaged = names - services
            for (name in packaged) {
                assets.open(PackagedServelet.digestAsset(name)).use { require(it.available() == 64) }
                assets.open(PackagedServelet.asset(name)).use {
                    require(it.available() in 1..PackagedServelet.MAX_MODULE)
                }
            }
            val contexts = manifest.getJSONArray("contexts")
            val ids = (0 until contexts.length()).map { contexts.getJSONObject(it).getString("id") }.toSet()
            val owners = mutableMapOf<String, String>()
            for (group in listOf("commands", "feeds")) {
                val specs = manifest.getJSONObject(group)
                for (name in specs.keys()) {
                    val spec = specs.getJSONObject(name)
                    val context = spec.getString("context")
                    require(context in ids)
                    if (group == "commands") {
                        require(spec.getString("actionClass") in setOf("once", "toggle"))
                        if (spec.has("evidenceReader")) require(spec.getString("evidenceReader").isNotBlank())
                    }
                    if (group == "commands" || spec.optString("cache") == "private") {
                        val reader = spec.getString("accountReader")
                        require(reader.isNotBlank() && owners.getOrPut(context) { reader } == reader)
                    }
                }
            }
            val name = manifest.getString("pageModule")
            require(name.endsWith(".js"))
            val agent = read(assets, name, 4 * 1024 * 1024, moduleHash)
            require(agent.isNotBlank())
            // The network script comes first, so that it copies the website's earliest responses.
            val net = assets.open("moksha-webview/net.js").use { it.readBytes().decodeToString() }
            val script = PageBridge.of(agent).script(net) + "\n;\n" + agent
            return EmbeddedAssets(config, manifest.getString("appletId"), script, agent, packaged, configurationHash + moduleHash, manifest)
        }
    }

    /**
     * The ordinary profile has no handle, so it cannot be erased here. False when something remains,
     * such as GeckoView's data while Moksha, whose code erases it, is not installed.
     */
    fun removeProfile(context: android.content.Context, handle: String): Boolean {
        check(Looper.myLooper() != Looper.getMainLooper())
        val name = profile(applet, handle)
        val erased = java.util.concurrent.FutureTask {
            if (EnginePage.inUse("gecko-$name")) return@FutureTask false
            val gecko = EnginePage.erase(context, "gecko-$name")
            // Each is tried, so that one a page still uses does not keep the other.
            listOf(name, links(name)).map { WebViewSites.delete(context, it) }.all { it } && gecko
        }
        Handler(Looper.getMainLooper()).post(erased)
        return erased.get() && LaunchCache.erase(context, applet, name) &&
            LaunchCache.erase(context, applet, "gecko-$name")
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    fun mount(window: EmbeddedRuntime.Window, context: String, container: FrameLayout,
              foreground: View, background: Int, failure: (String) -> Unit): EmbeddedSite =
        mount(window, context, container, foreground, background, SiteOptions(), failure)

    fun mount(window: EmbeddedRuntime.Window, context: String, container: FrameLayout,
              foreground: View, background: Int, options: SiteOptions,
              failure: (String) -> Unit): EmbeddedSite =
        attach(window, context, container, foreground, background, options, false, failure)

    fun mountPreview(window: EmbeddedRuntime.Window, context: String, host: FrameLayout,
                     failure: (String) -> Unit): EmbeddedSite =
        attach(window, context, host, View(host.context), android.graphics.Color.BLACK, SiteOptions(), true, failure)

    private fun attach(window: EmbeddedRuntime.Window, context: String, container: FrameLayout,
                       foreground: View, background: Int, options: SiteOptions, preview: Boolean,
                       failure: (String) -> Unit): EmbeddedSite {
        check(window.configuration == configuration)
        val contexts = manifest.getJSONArray("contexts")
        val entry = (0 until contexts.length()).map(contexts::getJSONObject).single { it.getString("id") == context }
        val url = entry.getString("startUrl")
        val uri = Uri.parse(url)
        require(uri.scheme == "https" && uri.userInfo == null && uri.host != null)
        val origin = "https://" + uri.encodedAuthority
        val origins = manifest.getJSONArray("origins")
        require((0 until origins.length()).any { origins.getString(it) == origin })
        val gecko = when (window.engine) {
            BrowserEngine.WEBVIEW -> false
            BrowserEngine.GECKO -> true
        }
        if (!gecko) check(WebViewSites.profilesSupported()) { "Isolated WebView profiles unavailable" }
        val name = profile(applet, window.profile)
        val profile = if (gecko) "gecko-$name" else name
        fun specs(group: String): Map<String, JSONObject> {
            val entries = manifest.getJSONObject(group)
            return entries.keys().asSequence().associateWith(entries::getJSONObject)
                .filterValues { it.getString("context") == context }
        }
        val commands = specs("commands")
        if (preview) require(entry.optBoolean("lazy") && commands.isEmpty())
        val privateFeed = specs("feeds").values.firstOrNull { it.optString("cache") == "private" }
        val reader = (commands.values.firstOrNull() ?: privateFeed)?.getString("accountReader")
        val site = EmbeddedSite(window, context, url)
        fun changed(url: String) {
            // Rules, media and waiting moves belonged to the document that is going away.
            site.clearRules()
            window.actions[context]?.endWaiting()
            site.port?.navigating(window.nextGeneration(context))
            window.online(context)
            val target = Uri.parse(url)
            if (target.scheme != "https" || target.encodedAuthority != uri.encodedAuthority)
                if (preview) failure("unavailable") else window.show(context, null) {}
        }
        val navigation = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                if (preview && request.isForMainFrame && (request.url.scheme != "https" ||
                    request.url.encodedAuthority != uri.encodedAuthority)) {
                    failure("unavailable")
                    true
                } else request.url.scheme != "https" || request.url.userInfo != null

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                changed(url)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    // A retry may repeat a safe read only. Never resubmit a form.
                    val failed = request.url
                    val retry = if (request.method == "GET" && failed.scheme == "https" &&
                        failed.userInfo == null && failed.encodedAuthority != null) failed.toString() else url
                    window.offline(context) { window.load(context, view, retry) }
                    failure("unavailable")
                }
            }
        }
        fun harden(page: WebView) = page.settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            javaScriptEnabled = true
            domStorageEnabled = true
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
        }
        fun bind(page: View) {
            val gate = reader?.let { OwnerGate(profile, context, origin, it) { window.files.clear(context) } }
            gate?.changed = { epoch, verified ->
                window.signal?.invoke("account", JSONObject().put("context", context)
                    .put("ownerEpoch", epoch.toString()).put("verified", verified))
            }
            val lend: (suspend (List<String>) -> Lent?)? = if (window.engine.supportsPageFiles && window.files.enabled && commands.isNotEmpty()) {
                { handles -> window.files.forPage(context, handles) }
            } else null
            val port = WebsitePort(page, window.bridge, context, window.nextGeneration(context), origin,
                module, window::deliver, failure, gate, profile, commands.keys,
                hidden = { window.visible && !page.isFocusable && !window.inSight(context) && page.isAttachedToWindow && page.isShown },
                readable = { window.visible && !window.inSight(context) && page.isAttachedToWindow && page.isShown },
                dispatchInput = if (commands.isEmpty()) null else { events, current ->
                    computer.nirvana.moksha.Input.dispatch(page, events, current)
                }, network = site::network,
                files = lend, routeKeys = routeKeys(manifest))
            site.port = port
            window.ports[context] = port
            val feeds = specs("feeds").filterValues { it.has("launchFields") }
            if (feeds.isNotEmpty()) {
                window.launches[context] = LaunchFeeds(page.context, applet, schema, feeds,
                    if (feeds.values.any { it.optString("cache") == "private" }) checkNotNull(gate)
                    else OwnerGate(profile, context, origin, "public") {})
            }
            if (gate != null) {
                val store = ReceiptStore(page.context.applicationContext, applet, gate)
                window.actions[context] = SiteActions(context, commands, gate, ActionLane(gate, store), port)
            }
        }
        val factory: ((computer.nirvana.moksha.browser.BrowserPage.Events) -> View)? = if (!gecko) null else { events ->
            lateinit var page: EnginePage
            page = EnginePage(container.context, profile, origin, agent, options.desktop, events, ::changed) { retry ->
                window.offline(context) { window.load(context, page.view, retry ?: url) }
                failure("unavailable")
            }
            try {
                bind(page.view)
                page.view
            } catch (error: Throwable) {
                page.dispose()
                throw error
            }
        }
        site.layer = window.mount(context, container, foreground, background, options = options, factory = factory, configure = { page ->
            WebViewCompat.setProfile(page, profile)
            window.cookies = WebViewCompat.getProfile(page).cookieManager
            harden(page)
            options.desktop?.let { DesktopSite.apply(page, it, origin) }
            bind(page)
        }, retire = {
            window.launches.remove(context)?.close()
            window.actions.remove(context)?.close()
            window.ports.remove(context)
            site.port?.close()
            site.port = null
            site.silence()
        }, onLost = { failure("contextReplaced") }, recoveryUrl = url, navigation = navigation,
            links = if (!preview && window.engine.supportsOutsideLinks) links(profile) else null, popups = { page ->
                WebViewCompat.setProfile(page, profile)
                harden(page)
                options.desktop?.let { DesktopSite.apply(page, it, null) }
            })
        site.layer.onUncovered = site::tellMedia
        return site
    }

    private fun routeKeys(manifest: JSONObject): Set<String>? {
        val routes = manifest.optJSONArray("websiteRoutes")?.takeIf { it.length() > 0 } ?: return null
        return (0 until routes.length()).flatMap { index ->
            val query = routes.getJSONObject(index).optJSONArray("query")
            (0 until (query?.length() ?: 0)).map { checkNotNull(query).getString(it) }
        }.toSet()
    }
}

class EmbeddedSite internal constructor(
    private val window: EmbeddedRuntime.Window, private val context: String, private val url: String
) {
    internal var port: WebsitePort? = null
    internal lateinit var layer: computer.nirvana.moksha.browser.BrowserLayer
    private var speaker: DocumentReply? = null
    private var held: DocumentReply? = null
    /** Documents that were replaced. What they sent can still arrive afterwards. */
    private val replaced = java.util.Collections.newSetFromMap(java.util.WeakHashMap<DocumentReply, Boolean>())

    /**
     * A message of the network script. A new document starts without rules, and only it sets them
     * until it is replaced. A message that says nothing sensible leaves the rules as they are.
     */
    internal fun network(raw: String, channel: DocumentReply) {
        val message = try { JSONObject(raw) } catch (_: org.json.JSONException) { return }
        val type = message.optString("type")
        if (type == NetBlock.DOCUMENT) {
            if (channel in replaced) return
            clearRules()
            speaker = channel
            return
        }
        if (channel !== speaker) return
        when (type) {
            NetBlock.BLOCK -> layer.blocking = NetBlock.of(message) ?: return
            NetBlock.HOLD_MEDIA -> {
                held = channel.takeIf { message.optBoolean("on") }
                tellMedia()
            }
        }
    }

    internal fun clearRules() {
        silence()
        layer.blocking = NetBlock.NONE
    }

    /** The document that spoke is gone, and its rules go with the page. */
    internal fun silence() {
        speaker?.let(replaced::add)
        speaker = null
        held = null
    }

    @SuppressLint("RequiresFeature") // The channel exists only where the feature does.
    internal fun tellMedia() {
        held?.postMessage(if (layer.uncovered) NetBlock.SHOWN else NetBlock.COVERED)
    }

    fun start() = window.load(context, layer.surface, url)
    fun reveal(show: Boolean) = window.reveal(context, show)
}
