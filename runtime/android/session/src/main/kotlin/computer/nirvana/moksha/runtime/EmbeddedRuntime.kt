package computer.nirvana.moksha.runtime

import android.app.Activity
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import computer.nirvana.moksha.browser.BrowserControls
import computer.nirvana.moksha.browser.InPlace
import computer.nirvana.moksha.browser.R
import computer.nirvana.moksha.browser.SheetStyle
import computer.nirvana.moksha.browser.SourcePanel
import computer.nirvana.moksha.browser.WebsiteStage
import computer.nirvana.moksha.browser.BrowserPage
import computer.nirvana.moksha.browser.navigate
import computer.nirvana.moksha.browser.engine.MokshaEngine
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import computer.nirvana.moksha.browser.BrowserLayer
import java.io.Closeable

/** Application-owned configuration. No reference from here to an Activity or attached window. */
class EmbeddedRuntime @JvmOverloads constructor(
    private val configuration: String, safeScreens: Set<String>,
    services: Map<String, LocalService> = emptyMap()
) {
    private val services = services.toMap()
    private val recoverable = safeScreens.toSet()

    /** Each distinct window slot has independent navigation and renderer authority. */
    @JvmOverloads fun attach(activity: Activity, slot: String, remote: RemoteRenderer? = null,
                             profile: String? = null): Window {
        check(Looper.myLooper() == Looper.getMainLooper())
        require(activity is SavedStateRegistryOwner)
        require(activity.lifecycle.currentState != Lifecycle.State.DESTROYED)
        require(slot.matches(Regex("[A-Za-z0-9_.-]{1,80}")))
        DebugControls.ensureEntry(activity)
        val registry = activity.savedStateRegistry
        val key = "computer.nirvana.moksha.window.$slot"
        val engine = MokshaSettings.engine(activity).let {
            if (it == BrowserEngine.GECKO && !MokshaEngine.start(activity)) BrowserEngine.WEBVIEW else it
        }
        val saved = registry.consumeRestoredStateForKey(key)
            ?.takeIf { it.getString("engine", "webview") == engine.id }?.getString("route")
        val run = DebugRuns.current(activity.packageName)
        // A recording names the expected engine when it starts. This is the one that opened.
        run?.event(DebugLayer.RUNTIME, DebugStage.OPEN, engine = engine.debug)
        val bridge = try {
            RendererBridge.attach(configuration, recoverable, saved, remote)
        } catch (fault: Throwable) {
            run?.event(DebugLayer.RUNTIME, DebugStage.FAILED)
            throw fault
        }
        // Claim the slot before allocating window resources. A duplicate must
        // leave the original window's provider intact.
        try {
            registry.registerSavedStateProvider(key) {
                Bundle().apply { putString("engine", engine.id); bridge.checkpoint()?.let { putString("route", it) } }
            }
        } catch (error: Throwable) {
            bridge.close()
            throw error
        }
        val window = try {
            val documents = AppDocuments(activity, configuration, services)
            try {
                Window(activity, key, bridge, configuration, documents, profile, engine)
            } catch (error: Throwable) {
                documents.close()
                throw error
            }
        } catch (error: Throwable) {
            registry.unregisterSavedStateProvider(key)
            bridge.close()
            throw error
        }
        try {
            activity.registerComponentCallbacks(window)
            activity.lifecycle.addObserver(window)
            MokshaSettings.opened(activity, engine)
            run?.event(DebugLayer.RUNTIME, DebugStage.READY)
            return window
        } catch (error: Throwable) {
            window.close()
            throw error
        }
    }

    class Window internal constructor(
        private var owner: SavedStateRegistryOwner?,
        private val key: String,
        internal val bridge: RendererBridge,
        internal val configuration: String,
        private val documents: AppDocuments,
        internal val profile: String?,
        internal val engine: BrowserEngine
    ) : DefaultLifecycleObserver, android.content.ComponentCallbacks2, Closeable {
        private val packageName = (owner as Activity).packageName
        fun diagnostics() = DebugRuns.current(packageName)

        // Only configuration positions can leave the renderer. Never retain names or parameters.
        private val indices by lazy {
            val config = org.json.JSONObject(configuration)
            val contexts = config.getJSONArray("contexts")
            val routes = config.getJSONArray("routes")
            (0 until contexts.length()).associateBy { contexts.getJSONObject(it).getString("id") } to
                (0 until routes.length()).associateBy { routes.getString(it) }
        }
        private var requestRun: DebugRuns.Run? = null
        private var requestOp = 0
        private fun browserEvent(context: String, stage: DebugStage) {
            diagnostics()?.event(DebugLayer.RENDERER, stage, context = indices.first[context])
        }
        internal val visible get() = owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true

        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) =
            MokshaEngine.configurationChanged(newConfig)
        @Deprecated("Android now calls onTrimMemory")
        override fun onLowMemory() = files.trim()
        override fun onTrimMemory(level: Int) = files.trim()

        // Each window uses one profile. Keep the browser's jar inside WebView
        // and never read or copy individual cookies.
        internal var cookies: android.webkit.CookieManager? = null
        fun flushProfile(done: (Boolean) -> Unit = {}) {
            val jar = cookies ?: return done(false)
            val main = android.os.Handler(Looper.getMainLooper())
            java.util.concurrent.CompletableFuture.runAsync { jar.flush() }
                .whenComplete { _, error -> main.post { done(error == null) } }
        }

        override fun onStart(owner: LifecycleOwner) {
            if (closed) return
            layers.values.forEach { it.stage.started() }
            bridge.resumeAccounts()
        }

        override fun onStop(owner: LifecycleOwner) {
            if (closed) return
            layers.values.toList().forEach { it.stage.stopped() }
            flushProfile()
            bridge.stopAccounts(files)
            files.trim()
        }

        private inner class Surface(val context: String, val controls: BrowserControls, val layer: BrowserLayer,
                                    background: Int, links: String?, autoplay: Boolean) : Closeable, WebsiteStage.Host {
            var offline = false
            private var back: OnBackPressedCallback? = null
            val stage = WebsiteStage(owner as Activity, controls, layer, background, links, this, autoplay)

            override fun site(visible: Boolean) {
                if (visible) bridge.lockAccounts(context) else ports[context]?.settled()
                browserEvent(context, if (visible) DebugStage.REVEAL else DebugStage.COVER)
                presentation?.invoke(context, visible)
            }

            override fun explained() = offline

            override fun moved(offset: Float, open: Boolean, moving: Boolean) {
                placement?.invoke(context, offset, when {
                    open -> if (moving) Placement.LEAVING else Placement.AWAY
                    moving -> Placement.RETURNING
                    else -> Placement.COVERING
                })
                // A toolkit keeps every context's notice above its own views, so another context's page would be under it.
                for (surface in layers.values) surface.controls.behind(layers.values.any { it !== surface && it.stage.uncovered })
            }

            /** Registered last while a page is in front, so it is asked before the applet's own handlers. */
            override fun engaged(active: Boolean) {
                if (active == (back != null)) return
                if (!active) {
                    back?.remove()
                    back = null
                    return
                }
                val dispatcher = (owner as? OnBackPressedDispatcherOwner)?.onBackPressedDispatcher ?: return
                back = object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        stage.back()
                    }
                }.also(dispatcher::addCallback)
            }

            override fun close() {
                controls.hide()
                stage.close()
                back?.remove()
                back = null
                (controls.parent as? ViewGroup)?.removeView(controls)
                layer.close()
            }
        }
        val files = WindowFiles(owner as Activity, org.json.JSONObject(configuration)
            .getJSONArray("capabilities").let { names -> (0 until names.length()).map(names::getString).toSet() })
        internal val launches = java.util.concurrent.ConcurrentHashMap<String, LaunchFeeds>()

        fun launchRequest(context: String, privateRows: Boolean): LaunchRequest? =
            launches[context]?.request(privateRows)

        internal val actions = mutableMapOf<String, SiteActions>()
        internal val ports = mutableMapOf<String, WebsitePort>()

        fun setAudioMuted(context: String, muted: Boolean): Boolean {
            check(Looper.myLooper() == Looper.getMainLooper())
            return layers[context]?.stage?.setAudioMuted(muted) ?: false
        }

        fun place(context: String, place: PagePlace): Boolean {
            check(Looper.myLooper() == Looper.getMainLooper())
            val surface = layers[context] ?: return false
            // A page that has crashed can still be put away.
            if (!surface.layer.available && place != PagePlace.COVERED) return false
            surface.stage.place(when (place) {
                PagePlace.COVERED -> InPlace.NO
                PagePlace.PICTURE -> InPlace.PICTURE
                PagePlace.TOUCH -> InPlace.TOUCH
            })
            return true
        }

        fun control(context: String, name: String, arguments: String, done: (String?) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            require(arguments.length <= computer.nirvana.moksha.contracts.Versions.MAX_BYTES / 2)
            val input = org.json.JSONObject(arguments)
            ports[context]?.control(name, input, done) ?: done(null)
        }

        fun accountScope(context: String, done: (String?) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            actions[context]?.scope(done) ?: done(null)
        }

        fun verifyAccount(context: String, done: (Boolean) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val run = diagnostics()
            val verified: (Boolean) -> Unit = {
                run?.event(DebugLayer.RUNTIME, if (it) DebugStage.VERIFIED else DebugStage.REVOKED)
                done(it)
            }
            actions[context]?.verify(verified) ?: verified(false)
        }

        fun revision(context: String, command: String, target: String, done: (String?) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            actions[context]?.revision(command, target, done) ?: done(null)
        }

        fun action(identity: Submission, arguments: String?, consume: Boolean, done: (String?, String?) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val site = actions[identity.context] ?: return done(null, "unavailable")
            val run = diagnostics()
            val op = run?.operation() ?: 0
            fun receipt(status: String) {
                val stage = when (status) {
                    "pending" -> DebugStage.PENDING
                    "confirmed" -> DebugStage.CONFIRMED
                    "cancelled" -> DebugStage.CANCELLED
                    "uncertain" -> DebugStage.UNCERTAIN
                    else -> DebugStage.FAILED
                }
                run?.event(DebugLayer.RENDERER, stage, op, context = indices.first[identity.context])
                signal?.invoke("action", org.json.JSONObject().put("submissionId", identity.submissionId)
                    .put("attemptId", identity.attemptId).put("status", status))
            }
            if (arguments != null) receipt("pending")
            val finish: (ActionLane.Result) -> Unit = { result ->
                if (arguments != null) {
                    result.status?.let(::receipt)
                    result.fault?.let { signal?.invoke("status", org.json.JSONObject().put("code", it).put("recovery", "none")) }
                }
                done(result.status, result.fault)
            }
            if (arguments == null) site.inspect(identity, consume, finish)
            else site.submit(identity, arguments, finish)
        }

        fun cancel(identity: Submission): Boolean {
            check(Looper.myLooper() == Looper.getMainLooper())
            return actions[identity.context]?.cancel(identity) == true
        }

        private val layers = mutableMapOf<String, Surface>()
        private val generations = mutableMapOf<String, Long>()

        /** Every document of a context gets a higher number, also after the context is mounted again. */
        internal fun nextGeneration(context: String): Long =
            ((generations[context] ?: 0L) + 1).also { generations[context] = it }

        private val lazy by lazy {
            val entries = org.json.JSONObject(configuration).getJSONArray("contexts")
            (0 until entries.length()).map(entries::getJSONObject).filter { it.optBoolean("lazy") }
                .map { it.getString("id") }.toSet()
        }

        /** Retire one lazy context's page. Its profile, receipts and subscriptions stay for the next mount. */
        fun unmount(context: String): Boolean {
            check(Looper.myLooper() == Looper.getMainLooper())
            require(context in lazy) { "Only a lazy context can be unmounted" }
            val surface = layers[context] ?: return true
            // A page that has crashed is not on screen, whatever place it had.
            val seen = surface.layer.available && surface.layer.uncovered
            if (surface.stage.engaged || seen || actions[context]?.busy == true) return false
            layers.remove(context)
            surface.close()
            asked.remove(context)
            return true
        }
        val closed get() = owner == null
        private var eventSink: ((String) -> Unit)? = null
        private var retired: (() -> Unit)? = null

        /** Only the SDK transport binds here. A window has exactly one endpoint. */
        fun connect(events: (String) -> Unit, onClosed: () -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            check(!closed && eventSink == null)
            eventSink = events
            retired = onClosed
        }

        internal fun deliver(event: org.json.JSONObject) {
            if (!closed) eventSink?.invoke(event.toString())
        }

        fun exchange(frame: String, started: Long, result: java.util.concurrent.CompletableFuture<String>,
                     run: DebugRuns.Run? = null, op: Int = 0) {
            check(!closed && eventSink != null)
            requestRun = run
            requestOp = op
            try {
                bridge.submit(frame, started, { response ->
                    if (closed || result.isCancelled) result.cancel(false)
                    else if (response.length < 64 && org.json.JSONObject(response).has("dispatch"))
                        documents.dispatch(frame, started, result)
                    else result.complete(response)
                }, { result.completeExceptionally(it) })
            } finally {
                requestRun = null
                requestOp = 0
            }
        }

        internal fun mount(
            context: String,
            container: FrameLayout,
            foreground: View,
            background: Int,
            configure: (WebView) -> Unit,
            retire: () -> Unit,
            onLost: () -> Unit = {},
            recover: ((WebView) -> Unit)? = null,
            recoveryUrl: String? = null,
            navigation: android.webkit.WebViewClient? = null,
            links: String? = null,
            popups: ((WebView) -> Unit)? = null,
            factory: ((BrowserPage.Events) -> View)? = null,
            options: SiteOptions = SiteOptions()
        ): BrowserLayer {
            check(Looper.myLooper() == Looper.getMainLooper())
            val activity = checkNotNull(owner) as Activity
            val previous = layers[context]
            check(previous?.layer?.closed != false)
            previous?.close()
            require(container.childCount == 0)
            val controls = BrowserControls(activity)
            container.addView(controls, -1, -1)
            try {
                val mediaOrigin = startUrls[context]?.takeIf { options.protectedMedia && it.scheme == "https" }
                    ?.let { "https://" + it.rawAuthority }
                val layer = BrowserLayer.attach(activity, controls.content, foreground, background,
                    configure, retire, navigation, popups, mediaOrigin, factory) {
                    controls.hide()
                    if (recoveryUrl != null || recover != null) {
                        fun retry() {
                            val active = layers[context]?.layer ?: return
                            if (active.closed || active.available) return
                            browserEvent(context, DebugStage.RETRY)
                            // No page of this engine can open again, so the applet reopens on WebView.
                            if (engine == BrowserEngine.GECKO && MokshaEngine.state(activity) != MokshaEngine.State.READY)
                                return activity.recreate()
                            try {
                                active.replace()
                            } catch (_: RuntimeException) {
                                // replace retires the failed view, including a view that cannot inherit mute.
                                if (!active.closed && !active.available) {
                                    controls.show(R.string.moksha_lost, R.string.moksha_retry, ::retry)
                                }
                                return
                            }
                            if (recoveryUrl != null) load(context, active.surface, recoveryUrl)
                            else recover?.invoke(active.page)
                        }
                        controls.show(R.string.moksha_lost, R.string.moksha_retry, ::retry)
                    }
                    browserEvent(context, DebugStage.CRASH)
                    onLost()
                }
                layers[context] = Surface(context, controls, layer, background, links, options.autoplay)
                return layer
            } catch (failure: Throwable) {
                container.removeView(controls)
                throw failure
            }
        }

        /** Mirror website presentation when a toolkit owns the Activity's foreground view. */
        var signal: ((String, org.json.JSONObject) -> Unit)? = null
            set(value) {
                field = value
                bridge.routeChanged = if (value == null) null else { route ->
                    diagnostics()?.let { run ->
                        run.event(DebugLayer.RENDERER, DebugStage.NAVIGATE, run.operation(),
                            parent = if (run === requestRun) requestOp else 0,
                            route = indices.second[route.optString("name")])
                    }
                    value("route", route)
                }
            }

        var presentation: ((String, Boolean) -> Unit)? = null

        /** Where the applet's surface sits while a page is in front, for a toolkit that draws it elsewhere. */
        var placement: ((String, Float, Placement) -> Unit)? = null

        private val startUrls by lazy {
            val entries = org.json.JSONObject(configuration).getJSONArray("contexts")
            indices.first.mapValues { (_, index) -> java.net.URI(entries.getJSONObject(index).getString("startUrl")) }
        }

        /** A path with an optional query, which can only name an address on the packaged origin. */
        private fun rooted(path: String): Boolean {
            if (path.length !in 1..8192 || !path.startsWith("/") || path.startsWith("//") ||
                path.any { it == '\\' || it.isWhitespace() || it.isISOControl() }) return false
            val relative = try { java.net.URI(path) } catch (_: java.net.URISyntaxException) { return false }
            if (relative.isAbsolute || relative.rawAuthority != null || relative.rawFragment != null) return false
            return true
        }

        /**
         * Move a single-page site to [path] without loading a document. True means that it arrived and
         * the account there is proven. A newer move ends this one, and so does calling the
         * result. A caller may fall back to [loadPath] only for a still-current request.
         */
        fun openPath(context: String, path: String, back: Boolean, wanted: () -> Boolean, done: (Boolean) -> Unit): () -> Unit {
            check(Looper.myLooper() == Looper.getMainLooper())
            val site = actions[context]
            if (!rooted(path) || site == null || layers[context]?.layer?.available != true) {
                done(false)
                return {}
            }
            return site.open(path, back, wanted, done)
        }

        /** Only a root-relative GET on the origin packaged for this context. */
        fun loadPath(context: String, path: String): Boolean {
            check(Looper.myLooper() == Looper.getMainLooper())
            if (!rooted(path)) return false
            val surface = layers[context] ?: return false
            if (!surface.layer.available) return false
            val base = startUrls[context] ?: return false
            if (base.scheme != "https" || base.host == null || base.rawUserInfo != null) return false
            val url = "https://" + base.rawAuthority + path
            load(context, surface.layer.surface, url)
            return true
        }

        /** Every address goes through here, so that nobody mistakes the document before it for the new one. */
        internal fun load(context: String, page: View, url: String) {
            ports[context]?.requested()
            asked.merge(context, 1L, Long::plus)
            layers[context]?.layer?.takeIf { it.available && it.surface === page }?.load?.requested(url)
            page.navigate(url)
        }

        private val asked = java.util.concurrent.ConcurrentHashMap<String, Long>()
        /** Counts the pages asked for, because the same address can be asked for twice. */
        fun asked(context: String): Long = asked[context] ?: 0L

        /** The site covers the applet or still shows behind its returning sheet. */
        internal fun inSight(context: String) = layers[context]?.stage?.siteVisible == true

        /** Change what is in front now, whatever the document has reached. */
        fun reveal(context: String, show: Boolean) {
            check(Looper.myLooper() == Looper.getMainLooper())
            if (!show) return cover(context)
            val surface = checkNotNull(layers[context])
            surface.settled()
            surface.stage.site(SheetStyle(), wait = false)
        }

        /** Return to the applet. Account checks work again by the time [done] runs. */
        fun cover(context: String, done: (() -> Unit)? = null) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val surface = checkNotNull(layers[context])
            surface.settled()
            surface.stage.cover(done = done)
        }

        /** Hands the page controls and the notice to a toolkit whose own views cover the panel they live in. */
        fun controls(context: String): View = checkNotNull(layers[context]).controls.release()

        private fun Surface.settled() {
            if (!offline) return
            offline = false
            controls.hide()
        }

        private fun style(sheet: WebsiteSheet?, context: String? = null): SheetStyle {
            if (sheet == null) return SheetStyle()
            val base = context?.let { startUrls[it] }?.takeIf { sheet.until.startsWith("/") }
            val until = if (base == null) "" else "https://" + base.rawAuthority.orEmpty() + sheet.until
            return SheetStyle(sheet.title, sheet.detail, sheet.color, sheet.accent, until)
        }

        /** Bring the site to the front once the document it is loading has painted. The result gives up on it. */
        fun show(context: String, sheet: WebsiteSheet?, wanted: () -> Boolean = { true },
                 done: (Boolean) -> Unit): () -> Unit {
            check(Looper.myLooper() == Looper.getMainLooper())
            val surface = checkNotNull(layers[context])
            check(surface.layer.available)
            // Account work stops when the person asks for the site, not only when it arrives.
            bridge.lockAccounts(context)
            // An unreachable site keeps its notice and retry in view.
            if (!surface.offline || surface.layer.load?.failed != true) surface.settled()
            return surface.stage.site(style(sheet, context), wait = true, wanted, done)
        }

        /** Open any web page over the applet, apart from the applet's own site and session. */
        fun openLink(context: String, url: String, sheet: WebsiteSheet?, wanted: () -> Boolean = { true },
                     done: (Boolean) -> Unit): () -> Unit {
            check(Looper.myLooper() == Looper.getMainLooper())
            return checkNotNull(layers[context]).stage.link(url, style(sheet), wanted, done)
        }

        fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel?, readerSize: Int,
                     wanted: () -> Boolean, done: (Boolean) -> Unit): () -> Unit {
            check(Looper.myLooper() == Looper.getMainLooper())
            val source = panel?.let {
                if (it is ExpandableLinkPanel) SourcePanel(it.view, it::compact, it::back, it::expand, it::isExpanded)
                else SourcePanel(it.view, it::compact, it::back)
            }
            return checkNotNull(layers[context]).stage.link(url, style(sheet), source, readerSize, wanted, done)
        }

        /** Keep the foreground usable. The host supplies a fresh read, never a replay of a pending write. */
        fun offline(context: String, retryRead: Runnable) {
            val surface = checkNotNull(layers[context])
            // A link that is open does not depend on the site.
            if (surface.stage.siteShown) surface.stage.cover()
            surface.offline = true
            browserEvent(context, DebugStage.ERROR)
            surface.controls.show(R.string.moksha_offline, R.string.moksha_retry) {
                surface.offline = false
                if (surface.layer.available) {
                    browserEvent(context, DebugStage.RETRY)
                    retryRead.run()
                }
            }
        }

        fun online(context: String) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val surface = checkNotNull(layers[context])
            if (surface.layer.available && surface.offline) {
                surface.offline = false
                surface.controls.hide()
            }
        }

        override fun onDestroy(owner: LifecycleOwner) = close()

        override fun close() {
            check(Looper.myLooper() == Looper.getMainLooper())
            val current = owner ?: return
            owner = null
            presentation = null
            placement = null
            signal = null
            cookies = null
            files.close()
            documents.close()
            eventSink = null
            val notify = retired
            retired = null
            (current as Activity).unregisterComponentCallbacks(this)
            current.lifecycle.removeObserver(this)
            current.savedStateRegistry.unregisterSavedStateProvider(key)
            var failure: Throwable? = null
            for (resource in layers.values.toList() + bridge) {
                try {
                    resource.close()
                } catch (error: Throwable) {
                    if (failure == null) failure = error else failure.addSuppressed(error)
                }
            }
            layers.clear()
            notify?.invoke()
            failure?.let { throw it }
        }
    }
}
