package computer.nirvana.moksha.browser

import android.app.Activity
import android.app.AlertDialog
import android.webkit.PermissionRequest
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.ColorInt
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import computer.nirvana.moksha.NetBlock

/** Whether a page is part of the applet's own layout, and who gets its touches. */
enum class InPlace { NO, PICTURE, TOUCH }

/** One window owns both surfaces. Covering keeps the document laid out and running. */
class BrowserLayer private constructor(
    activity: Activity,
    private val lifecycle: Lifecycle,
    private val foreground: View,
    @ColorInt background: Int,
    private val configure: (WebView) -> Unit,
    private val navigation: WebViewClient?,
    private val onLost: () -> Unit,
    private val retire: () -> Unit,
    private val popups: ((WebView) -> Unit)?,
    private val factory: ((BrowserPage.Events) -> View)?,
    private val mediaOrigin: String?
) : DefaultLifecycleObserver, AutoCloseable {
    companion object {
        /** How long the window has to be still, in milliseconds, before a covered site may take part in a frame. */
        private const val STILL = 500L

        fun attach(
            activity: Activity,
            container: FrameLayout,
            foreground: View,
            @ColorInt background: Int,
            configure: (WebView) -> Unit,
            retire: () -> Unit,
            navigation: WebViewClient? = null,
            popups: ((WebView) -> Unit)? = null,
            mediaOrigin: String? = null,
            factory: ((BrowserPage.Events) -> View)? = null,
            onLost: () -> Unit = {}
        ): BrowserLayer {
            checkMain()
            require(activity is LifecycleOwner) { "The host Activity must own its lifecycle" }
            val lifecycle = activity.lifecycle
            require(lifecycle.currentState != Lifecycle.State.DESTROYED)
            require(container.childCount == 0 && foreground.parent == null && foreground !== container)
            require(background ushr 24 == 255) { "The foreground must have an opaque backing" }
            val layer = BrowserLayer(activity, lifecycle, foreground, background, configure, navigation, onLost, retire, popups, factory, mediaOrigin)
            try {
                container.addView(layer.root, -1, -1)
                lifecycle.addObserver(layer)
                return layer
            } catch (error: Throwable) {
                layer.close()
                throw error
            }
        }

        private fun checkMain() = check(Looper.myLooper() == Looper.getMainLooper())
    }

    val root: FrameLayout = object : FrameLayout(activity) {
        // The sheet has its own backing, so while it covers everything nothing is painted under it.
        override fun dispatchDraw(canvas: Canvas) {
            if (!sheet.covers) canvas.drawColor(paper)
            super.dispatchDraw(canvas)
        }

        /**
         * The applet shares its frames with the site, so a covered site that has painted is not drawn.
         * It stays laid out and visible to itself, and its scripts and slower frames go on.
         */
        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
            if (child !== active) return super.drawChild(canvas, child, drawingTime)
            val leave = sheet.covers && load?.busy != true
            // The last frame drawn before the cover may still leave one waiting.
            if (leave && !left) await()
            left = leave
            if (!leave) return super.drawChild(canvas, child, drawingTime)
            if (!taking) return false
            val saved = canvas.save()
            canvas.clipRect(0, 0, 1, 1)
            return super.drawChild(canvas, child, drawingTime).also { canvas.restoreToCount(saved) }
        }

        /**
         * WebView asks for every screen refresh until its last frame is drawn. A site that is left out would
         * keep the main thread busy with that. So once the window has been still for a moment, one pixel of
         * the frame is drawn under the sheet. While the applet moves, its frames stay its own.
         */
        private var taking = false
        private var left = false
        private var waiting = false
        private var drawn = 0L
        private val watch = ViewTreeObserver.OnDrawListener { drawn = SystemClock.uptimeMillis() }
        private val take = object : Runnable {
            override fun run() {
                if (taking) {
                    // The pixel is drawn, so the site is left out again.
                    taking = false
                    invalidate()
                    if (waiting) postDelayed(this, STILL)
                    return
                }
                val wait = drawn + STILL - SystemClock.uptimeMillis()
                if (wait > 0) { postDelayed(this, wait); return }
                waiting = false
                if (!left) return
                taking = true
                invalidate()
                postOnAnimation(next)
            }
        }
        /** The frame that draws the pixel comes first, then the one after it leaves the site out. */
        private val next: Runnable = Runnable { postOnAnimation(take) }

        private fun await() {
            if (waiting) return
            waiting = true
            if (!taking) postDelayed(take, STILL)
        }

        override fun onDescendantInvalidated(child: View, target: View) {
            // Forwarding every covered WebView frame also updates 'drawn', postponing the
            // idle draw indefinitely. Loading and uncovering invalidate the root themselves.
            if (child === active && left && sheet.covers && load?.busy != true) {
                await()
                if (!taking) return
            }
            super.onDescendantInvalidated(child, target)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            viewTreeObserver.addOnDrawListener(watch)
        }

        override fun onDetachedFromWindow() {
            viewTreeObserver.removeOnDrawListener(watch)
            removeCallbacks(take)
            removeCallbacks(next)
            taking = false
            left = false
            waiting = false
            super.onDetachedFromWindow()
        }

        // Input that a command sends goes to the page itself, so it does not pass through here.
        override fun onInterceptTouchEvent(event: android.view.MotionEvent) = inPlace == InPlace.PICTURE
    }
    /** What shows where neither the site nor the applet does. */
    internal var paper = background
        set(value) {
            field = value
            root.invalidate()
        }
    /** Kept across a replaced document. A visit to the site covers it for a while. */
    @Volatile internal var inPlace = InPlace.NO
        private set
    private var audioMuted = false

    internal fun setAudioMuted(muted: Boolean, links: List<WebView>): Boolean {
        checkMain()
        if (factory != null || closed || !WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) return false
        audioMuted = muted
        val pages = (listOfNotNull(active as? WebView, popup?.view) + links).distinct()
        var confirmed = pages.isNotEmpty()
        for (view in pages) {
            if (!applyAudioPolicy(view)) confirmed = false
        }
        return confirmed
    }

    private fun applyAudioPolicy(view: WebView): Boolean = try {
        WebViewCompat.setAudioMuted(view, audioMuted)
        WebViewCompat.isAudioMuted(view) == audioMuted
    } catch (_: RuntimeException) {
        false
    }

    internal fun inheritAudioPolicy(view: WebView): Boolean = !audioMuted || applyAudioPolicy(view)

    private var autoplay = false
    internal val sheet = AppletSheet(activity, foreground, background)
    private var active: View? = null
    /** Follows the active document. A replacement document starts over. */
    var load: PageLoad? = null
        private set
    internal var loading: (() -> Unit)? = null
    internal var lost: (() -> Unit)? = null
    /** The address of each new document, after any redirects. */
    internal var arrived: ((String) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    /** The window the site opened, in front of the site. There is one at a time. */
    internal var popup: SitePopup? = null
        private set
    /** The popup opened, went on to another page or closed. */
    internal var popped: (() -> Unit)? = null
    /** What the document asked not to load while the applet covers it. */
    @Volatile var blocking = NetBlock.NONE
        set(value) {
            field = value
            applyImages()
        }
    /** The site is in front of the applet, and not only a part of its layout. */
    @Volatile private var front = false
    /** The applet is on its way back over the site, which can still be seen until it arrives. */
    @Volatile private var leaving = false
    /** The person can see the site, in front or in its place in the applet's layout. */
    val uncovered get() = front || leaving || inPlace != InPlace.NO
    private var together = false
    var onUncovered: (() -> Unit)? = null
    val page: WebView get() = surface as WebView
    val surface: View get() = checkNotNull(active) { "No active browser document" }
    val available: Boolean get() = active != null
    var closed = false
        private set
    private var lastFocus: View? = null

    init {
        try {
            root.addView(sheet, -1, -1)
            replace()
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    /** Explicit recovery starts a fresh document. Never restore a form submission or replay input. */
    fun replace() {
        checkMain()
        check(!closed && active == null)
        lateinit var next: View
        val events = object : BrowserPage.Events {
            override fun started(url: String) {
                if (active !== next) return
                load?.started()
                arrived?.invoke(url)
            }
            override fun committed() { if (active === next) load?.committed() }
            override fun finished() { if (active === next) load?.finished() }
            override fun failed() { if (active === next) load?.failed() }
            override fun lost() {
                if (active !== next) return
                lost?.invoke()
                sheet.visibility = View.VISIBLE
                if (!sheet.open) sheet.requestFocus()
                lastFocus = null
                detach(next, lost = true)
                if (!closed) onLost()
            }
        }
        next = factory?.invoke(events) ?: object : WebView(root.context) {
            // Some services read views marked as not important too, so a site covered by the applet or
            // by its own window has nothing to give.
            override fun getAccessibilityNodeProvider() = if ((front || inPlace == InPlace.TOUCH) && popup?.decided != true) super.getAccessibilityNodeProvider() else null
        }
        // Reset while active is null so the setter cannot read settings before profile selection.
        blocking = NetBlock.NONE
        active = next
        front = false
        leaving = false
        val progress = PageLoad(next) {
            if (next === active) {
                root.invalidate()
                loading?.invoke()
            }
        }
        load = progress
        try {
            if (next is WebView) {
                // The caller installs its profile and settings before the first other WebView call.
                configure(next)
                check(inheritAudioPolicy(next)) { "Could not mute replacement browser" }
                next.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                        if (view !== active) return
                        cancelMedia()
                        progress.started()
                        navigation?.onPageStarted(view, url, favicon)
                        arrived?.invoke(url)
                    }

                    override fun onPageCommitVisible(view: WebView, url: String) = progress.committed()
                    override fun onPageFinished(view: WebView, url: String) = progress.finished()

                    // Runs on WebView's network thread.
                    override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest) =
                        if (!uncovered && !request.isForMainFrame && blocking.blocks(request)) NetBlock.empty() else null

                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) =
                        view !== active || navigation?.shouldOverrideUrlLoading(view, request) == true

                    override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest,
                                                 error: android.webkit.WebResourceError) {
                        if (view !== active) return
                        // The host explains the failure first, so whoever waits for this page knows that.
                        navigation?.onReceivedError(view, request, error)
                        if (request.isForMainFrame) progress.failed()
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (view !== active) return true
                        events.lost()
                        return true
                    }
                }
                if (popups != null) openWindows(next, popups)
            }
            root.addView(next, 0, FrameLayout.LayoutParams(-1, -1))
            next.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            next.isFocusable = false
            next.isFocusableInTouchMode = false
            // A page of its own can still be in front or on its way out. The sheet belongs to that one.
            if (!sheet.open && !sheet.hasFocus()) sheet.requestFocus()
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) resumePage(false)
            if (inPlace != InPlace.NO) place(inPlace, autoplay)
        } catch (error: Throwable) {
            if (active === next) detach(next, lost = false)
            throw error
        }
    }

    /**
     * Only a tap on a site the person can see opens a window. A link loads in place, as it does
     * without windows, because it has nothing to report back. The site may open something else when
     * a link is tapped, so the window stays unseen until it asks for that link or for another page.
     */
    private fun openWindows(site: WebView, configure: (WebView) -> Unit) {
        site.settings.setSupportMultipleWindows(true)
        site.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val resource = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                val origin = mediaOrigin
                if (origin == null || !request.resources.contentEquals(arrayOf(resource)) ||
                    mediaRequest != null || !canRequestMedia(site, request, origin)) {
                    request.deny()
                    return
                }
                mediaRequest = request
                showMediaPrompt()
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (mediaRequest === request) cancelMedia(deny = false)
            }

            override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, result: Message): Boolean {
                // Only a person looking at the site may send it elsewhere or open a window.
                if (view !== active || closed || popup != null || !gesture || !front ||
                    !view.isAttachedToWindow || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return false
                val hit = view.hitTestResult
                val link = hit.extra?.takeIf { hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE && secure(it) }
                val next = SitePopup(root.context, configure, windows, link)
                if (!inheritAudioPolicy(next.view)) {
                    next.close()
                    return false
                }
                popup = next
                next.view.setBackgroundColor(android.graphics.Color.WHITE)
                next.view.visibility = View.INVISIBLE
                root.addView(next.view, root.indexOfChild(view) + 1, FrameLayout.LayoutParams(view.layoutParams as FrameLayout.LayoutParams))
                if (next.decided) showPopup(next)
                (result.obj as WebView.WebViewTransport).webView = next.view
                result.sendToTarget()
                return true
            }
        }
    }

    private var mediaRequest: PermissionRequest? = null
    private var mediaDialog: AlertDialog? = null

    private fun canRequestMedia(site: WebView, request: PermissionRequest, origin: String): Boolean {
        if (closed || site !== active || popup != null || !site.isAttachedToWindow) return false
        val top = Uri.parse(site.url ?: return false)
        return top.scheme == "https" && request.origin.scheme == "https" &&
            "https://" + top.encodedAuthority == origin &&
            "https://" + request.origin.encodedAuthority == origin
    }

    // A player can ask while its first document is still behind the applet.
    private fun showMediaPrompt() {
        val request = mediaRequest ?: return
        if (!front || mediaDialog != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val site = active as? WebView ?: return cancelMedia()
        val origin = mediaOrigin ?: return cancelMedia()
        if (!site.isShown || !canRequestMedia(site, request, origin)) return cancelMedia()
        val resource = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
        mediaDialog = AlertDialog.Builder(root.context)
            .setMessage(root.context.getString(R.string.moksha_protected_media, origin))
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancelMedia() }
            .setPositiveButton(R.string.moksha_allow_once) { _, _ ->
                if (mediaRequest !== request) return@setPositiveButton
                mediaRequest = null
                mediaDialog = null
                if (front && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    canRequestMedia(site, request, origin)) request.grant(arrayOf(resource))
                else request.deny()
            }
            .setOnCancelListener { cancelMedia() }
            .show()
    }

    private fun cancelMedia(deny: Boolean = true) {
        val request = mediaRequest ?: return
        mediaRequest = null
        mediaDialog?.dismiss()
        mediaDialog = null
        if (deny) request.deny()
    }

    private fun secure(link: String) = Uri.parse(link).let {
        it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrEmpty() && it.userInfo == null
    }

    /** The keyboard belongs to the window that had it, so it must not stay up for the next one. */
    private fun hideKeyboard() {
        root.context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun applyImages() {
        val settings = (active as? WebView)?.settings ?: return
        val block = blocking.images && !uncovered
        if (settings.blockNetworkImage != block) settings.blockNetworkImage = block
    }

    private val windows = object : SitePopup.Owner {
        override fun loading(popup: SitePopup) {
            if (popup === this@BrowserLayer.popup) popped?.invoke()
        }
        override fun decided(popup: SitePopup, link: String?) {
            if (popup !== this@BrowserLayer.popup) return
            if (link == null) {
                showPopup(popup)
                return
            }
            closePopup()
            (active as? WebView)?.loadUrl(link)
        }
        override fun ended(popup: SitePopup) {
            // The browser is still inside the callback that ended it.
            if (popup === this@BrowserLayer.popup) closePopup() else main.post(popup::close)
        }
    }

    /** Until this the site keeps the person's touches, focus and keyboard. */
    private fun showPopup(popup: SitePopup) {
        hideKeyboard()
        active?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        popup.view.visibility = View.VISIBLE
        popup.view.requestFocus()
        popped?.invoke()
    }

    /** Return to the site that opened the window. Answers false when there is none. */
    internal fun closePopup(): Boolean {
        val current = popup ?: return false
        hideKeyboard()
        popup = null
        current.view.visibility = View.GONE
        main.post(current::close)
        active?.takeIf { it.isFocusable }?.let {
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            it.requestFocus()
        }
        popped?.invoke()
        return true
    }

    private fun detach(view: View, lost: Boolean) {
        cancelMedia(deny = !lost)
        closePopup()
        active = null
        load?.close()
        load = null
        root.removeView(view)
        try {
            retire()
        } finally {
            if (view is WebView) {
                if (!lost) {
                    view.webChromeClient = null
                    view.stopLoading()
                }
                view.destroy()
            } else view.browserPage?.dispose()
        }
    }

    /** Uncover the whole window at once, without the applet's header. */
    fun reveal(show: Boolean) {
        checkMain()
        check(!closed && available)
        focus(show)
        sheet.reset()
        sheet.visibility = if (show) View.GONE else View.VISIBLE
        if (!show && !sheet.hasFocus()) sheet.requestFocus()
    }

    /**
     * Draw the page where the applet mounted it. It takes no part in focus unless the person uses it
     * directly, so nothing here moves the applet's own focus to a page.
     */
    internal fun place(next: InPlace, autoplay: Boolean) {
        checkMain()
        check(!closed)
        inPlace = next
        leaving = false
        this.autoplay = autoplay
        val page = active ?: return
        val used = next == InPlace.TOUCH
        if (!used && page.hasFocus()) page.clearFocus()
        page.isFocusable = used
        page.isFocusableInTouchMode = used
        page.importantForAccessibility = if (used) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (page is WebView) page.settings.mediaPlaybackRequiresUserGesture = !autoplay || next == InPlace.NO
        sheet.visibility = if (next == InPlace.NO) View.VISIBLE else View.GONE
        root.invalidate()
        shown()
    }

    /** What [change] does to the page counts once, so its media does not stop between two of its places. */
    internal fun together(change: () -> Unit) {
        together = true
        try { change() } finally { together = false }
        shown()
    }

    private fun shown() {
        if (together) return
        applyImages()
        active?.browserPage?.revealed(uncovered)
        onUncovered?.invoke()
    }

    /**
     * Input and accessibility follow the surface in front. Its movement is a separate concern. A site
     * that is [leaving] counts as uncovered until [place] says where it goes.
     */
    internal fun focus(show: Boolean, leaving: Boolean = false) {
        val page = surface
        if (show && !page.isFocusable) leaveApplet()
        page.importantForAccessibility = if (show) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        page.isFocusable = show
        page.isFocusableInTouchMode = show
        front = show
        if (show) showMediaPrompt() else if (mediaDialog != null) cancelMedia()
        this.leaving = leaving
        shown()
        if (show) page.requestFocus() else returnToApplet()
    }

    internal fun leaveApplet() {
        lastFocus = sheet.findFocus()
    }

    internal fun returnToApplet() {
        if (lastFocus?.takeIf { it.isShown }?.requestFocus() != true) sheet.requestFocus()
        lastFocus = null
    }

    // In split screen a paused Activity may still be visible and processing
    // a website action. Pause only the browser belonging to a stopped window.
    private fun resumePage(started: Boolean) {
        val view = active
        if (view is WebView) { if (started) view.onResume() else view.onPause() }
        else view?.browserPage?.active(started)
    }

    override fun onStart(owner: LifecycleOwner) {
        resumePage(true)
        popup?.view?.onResume()
    }

    override fun onResume(owner: LifecycleOwner) = showMediaPrompt()

    override fun onPause(owner: LifecycleOwner) {
        if (mediaDialog != null) cancelMedia()
    }

    override fun onStop(owner: LifecycleOwner) {
        resumePage(false)
        popup?.view?.onPause()
    }

    override fun onDestroy(owner: LifecycleOwner) = close()

    override fun close() {
        checkMain()
        if (closed) return
        closed = true
        lifecycle.removeObserver(this)
        lastFocus = null
        try {
            active?.let { detach(it, lost = false) }
        } finally {
            (root.parent as? ViewGroup)?.removeView(root)
            sheet.reset()
            sheet.removeView(foreground)
            root.removeAllViews()
        }
    }
}
