package computer.nirvana.moksha.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.annotation.ColorInt
import kotlin.math.abs

/**
 * What the applet's header says while a page is in front, and the colours it uses. The visit is over
 * when the site moves on to the address in [until].
 */
data class SheetStyle(val title: String = "", val detail: String = "", @ColorInt val color: Int? = null,
                      @ColorInt val accent: Int? = null, val until: String = "")

/**
 * Puts one page in front of the applet: the site this window drives, or a link in a browser of its
 * own. A page arrives only once it has painted. The applet slides down and stays one tap away.
 */
class WebsiteStage(private val activity: Activity, private val controls: BrowserControls,
                   private val layer: BrowserLayer, @ColorInt private val background: Int,
                   private val profile: String?, private val host: Host) : AutoCloseable {
    interface Host {
        /** The site itself came to the front or left it. Links do not count. */
        fun site(visible: Boolean)
        /** How far down the applet's surface sits, in pixels, and whether it is on its way. */
        fun moved(offset: Float, open: Boolean, moving: Boolean)
        /** Whether Back belongs to the page, or to a page that is still opening. */
        fun engaged(active: Boolean)
        /** The site did not open. Returns true when the host already explains why. */
        fun explained(): Boolean
    }

    private inner class Visit(val link: LinkPage?, var style: SheetStyle) {
        val waiting = mutableListOf<(Boolean) -> Unit>()
        val page: WebView? get() = link?.view ?: if (layer.available) layer.page else null
        val load: PageLoad? get() = if (link != null) link.load else layer.load
        val address: String get() = link?.location ?: page?.url.orEmpty()
        /** The caller no longer wants the page. One that is already in front stays there. */
        fun abandon(done: (Boolean) -> Unit) {
            if (waiting.remove(done) && waiting.isEmpty() && opening === this) cancel()
        }
        fun finish(shown: Boolean) {
            val current = waiting.toList()
            waiting.clear()
            current.forEach { it(shown) }
        }
    }

    private val chrome = controls.chrome
    private val sheet = layer.sheet
    private var opening: Visit? = null
    private var shown: Visit? = null
    /** Still visible behind the sheet that is closing over it. */
    private var leaving: Visit? = null
    private var failed: Visit? = null
    private var fullscreen: Pair<View, (() -> Unit)?>? = null
    private var closed = false
    private var top = 0

    val siteShown get() = shown?.let { it.link == null } == true
    /** Some of the site can still be seen, also while the applet returns over it. */
    val siteVisible get() = siteShown || leaving?.let { it.link == null } == true
    val active get() = opening != null || shown != null || failed != null

    init {
        sheet.moved = {
            chrome.follow(sheet.position)
            report()
        }
        sheet.returned = { cover() }
        layer.loading = { if (shown?.link == null && opening?.link == null) refresh() }
        layer.lost = { lostSite() }
        layer.arrived = { address -> if (siteShown && shown?.style?.until == address) cover() }
        controls.edges = { arrange() }
    }

    private fun report() =
        host.moved(sheet.translationY, sheet.open, if (sheet.open) sheet.position < 1f else sheet.position > 0f)

    private fun look(style: SheetStyle) = Look((style.color ?: background) or 0xff000000.toInt(), style.accent)
    private fun name(address: String) = Uri.parse(address).host.orEmpty().removePrefix("www.")

    /**
     * Bring the site to the front. Without [wait] it comes as it is, even while it loads. The result
     * gives up on a page that is still opening.
     */
    fun site(style: SheetStyle, wait: Boolean, done: (Boolean) -> Unit = {}): () -> Unit {
        check(!closed && layer.available)
        if (siteShown) {
            done(true)
            return {}
        }
        val same = opening?.takeIf { it.link == null }
        if (same != null && wait) {
            if (style != SheetStyle()) same.style = style
            same.waiting.add(done)
            return { same.abandon(done) }
        }
        val visit = Visit(null, style)
        same?.let {
            visit.waiting.addAll(it.waiting)
            it.waiting.clear()
        }
        visit.waiting.add(done)
        cancel()
        if (wait) begin(visit) else present(visit)
        return { visit.abandon(done) }
    }

    /** Answers false for anything but a web address. The result gives up on a page that is still opening. */
    fun link(url: String, style: SheetStyle, done: (Boolean) -> Unit): () -> Unit {
        check(!closed)
        val address = LinkPage.address(url)
        if (address == null || profile == null) {
            done(false)
            return {}
        }
        if (shown != null) cover()
        cancel()
        val page = LinkPage(activity, profile, address, links)
        page.view.setBackgroundColor(look(style).paper)
        page.frame.setBackgroundColor(look(style).paper)
        hide(page.view)
        // Behind everything, so an earlier page keeps its place until the sheet has covered it.
        layer.root.addView(page.frame, 0, FrameLayout.LayoutParams(-1, -1))
        val visit = Visit(page, style)
        visit.waiting.add(done)
        page.start()
        begin(visit)
        return { visit.abandon(done) }
    }

    private val links = object : LinkPage.Owner {
        override fun loading(page: LinkPage) {
            if ((shown ?: opening)?.link === page) refresh()
        }
        override fun lost(page: LinkPage) = drop(page)
        override fun file(page: LinkPage) {
            val visit = listOfNotNull(opening, shown).firstOrNull { it.link === page } ?: return
            if (visit === opening) fail(visit) else refresh()
        }
        override fun fullscreen(view: View?, done: (() -> Unit)?) {
            leaveFullscreen()
            if (view == null || shown?.link == null) {
                done?.invoke()
                return
            }
            fullscreen = view to done
            controls.addView(view, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun leaveFullscreen(): Boolean {
        val current = fullscreen ?: return false
        fullscreen = null
        controls.removeView(current.first)
        current.second?.invoke()
        return true
    }

    private fun drop(page: LinkPage) {
        val visit = listOfNotNull(opening, shown, leaving, failed).firstOrNull { it.link === page } ?: return page.close()
        when (visit) {
            opening -> {
                opening = null
                chrome.show(WebsiteChrome.Mode.HIDDEN, "", look(visit.style), null)
                chrome.progress(null)
                visit.finish(false)
                page.close()
                host.engaged(active)
            }
            shown -> cover()
            leaving -> settleBack()
            else -> dismiss()
        }
    }

    private fun begin(visit: Visit) {
        val load = checkNotNull(visit.load)
        opening = visit
        host.engaged(true)
        load.await { ready ->
            if (opening !== visit) return@await
            if (ready && visit.page != null) present(visit) else fail(visit)
        }
        if (opening !== visit) return
        refresh()
        controls.postDelayed({
            if (opening === visit) chrome.show(WebsiteChrome.Mode.OPENING, name(visit.address.ifEmpty { "" })
                .ifEmpty { activity.getString(R.string.moksha_page) }, look(visit.style), actions(visit))
            arrange()
        }, 350)
    }

    private fun fail(visit: Visit) {
        opening = null
        chrome.progress(null)
        if (visit.link != null || !host.explained()) {
            failed = visit
            chrome.show(if (visit.link?.file == null) WebsiteChrome.Mode.FAILED else WebsiteChrome.Mode.FILE,
                name(visit.address), look(visit.style), actions(visit))
            arrange()
            controls.postDelayed({ if (failed === visit) dismiss() }, 8000)
        } else chrome.show(WebsiteChrome.Mode.HIDDEN, "", look(visit.style), null)
        host.engaged(active)
        visit.finish(false)
    }

    /** Remove the notice about a link that did not open. */
    private fun dismiss() {
        val visit = failed ?: return
        failed = null
        visit.link?.close()
        if (opening == null && shown == null) chrome.show(WebsiteChrome.Mode.HIDDEN, "", look(visit.style), null)
        host.engaged(active)
    }

    private fun cancel() {
        dismiss()
        val visit = opening ?: return
        opening = null
        chrome.show(WebsiteChrome.Mode.HIDDEN, "", look(visit.style), null)
        chrome.progress(null)
        visit.link?.close()
        host.engaged(active)
        visit.finish(false)
    }

    private fun hide(page: WebView) {
        page.isFocusable = false
        page.isFocusableInTouchMode = false
        page.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun present(visit: Visit) {
        opening = null
        dismiss()
        val previous = shown
        if (previous != null) release(previous)
        settleBack()
        val page = checkNotNull(visit.page)
        shown = visit
        if (visit.link != null) {
            visit.link.frame.bringToFront()
            sheet.bringToFront()
        }
        val look = look(visit.style)
        layer.root.setBackgroundColor(look.paper)
        sheet.visibility = View.VISIBLE
        sheet.describe(visit.style.title, visit.style.detail, look)
        if (visit.link == null) layer.focus(true) else {
            layer.leaveApplet()
            page.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            page.isFocusable = true
            page.isFocusableInTouchMode = true
            page.requestFocus()
        }
        chrome.show(WebsiteChrome.Mode.PAGE, name(visit.address), look, actions(visit))
        chrome.follow(sheet.position)
        arrange()
        watchScroll(page)
        host.engaged(true)
        if (visit.link == null) host.site(true)
        sheet.move(true)
        refresh()
        controls.lift(true)
        visit.finish(true)
    }

    /** The controls make way when a finger moves up, even on a page that keeps its own scrolling or has none. */
    @SuppressLint("ClickableViewAccessibility")
    private fun watchScroll(page: WebView) {
        val slop = activity.dp(6)
        val assisted = activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        page.setOnScrollChangeListener { _, _, y, _, before ->
            if (assisted.isTouchExplorationEnabled) return@setOnScrollChangeListener
            if (y <= 0 || before - y > slop) chrome.tuck(false)
            else if (y - before > slop) chrome.tuck(true)
        }
        var from = 0f
        page.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) from = event.y
            else if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount == 1 &&
                !assisted.isTouchExplorationEnabled && abs(event.y - from) > slop * 2) {
                chrome.tuck(event.y < from)
                from = event.y
            }
            false
        }
    }

    /**
     * Input stops at once. The page stays behind the sheet until that has settled, and only then does
     * the host hear that the site has left, because until then the person can still see it.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun release(visit: Visit) {
        shown = null
        leaveFullscreen()
        visit.page?.setOnScrollChangeListener(null)
        visit.page?.setOnTouchListener { _, _ -> true }
        if (visit.link == null) {
            if (layer.available) layer.focus(false) else layer.returnToApplet()
        } else {
            hide(visit.link.view)
            layer.returnToApplet()
        }
        leaving = visit
    }

    /** Return to the applet. A page still opening is given up. */
    fun cover(animate: Boolean = true) {
        cancel()
        val visit = shown
        if (visit == null) {
            if (!animate && leaving != null) {
                sheet.reset()
                settleBack()
            }
            return
        }
        activity.currentFocus?.let {
            val keyboard = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            keyboard.hideSoftInputFromWindow(it.windowToken, 0)
        }
        settleBack()
        release(visit)
        chrome.progress(null)
        chrome.show(WebsiteChrome.Mode.HIDDEN, "", look(visit.style), null)
        controls.lift(false)
        sheet.tucked = false
        host.engaged(false)
        if (animate) sheet.move(false) { if (leaving === visit) settleBack() }
        else {
            sheet.reset()
            settleBack()
        }
    }

    private fun settleBack() {
        val visit = leaving ?: return
        leaving = null
        if (visit.link != null) return visit.link.close()
        if (layer.available) {
            layer.page.setOnTouchListener(null)
            place(layer.page, 0, 0)
        }
        host.site(false)
    }

    /** Nothing arrives or moves in a window that is out of sight. */
    fun stopped() {
        if (closed) return
        cancel()
        if (leaving != null) cover(animate = false)
        shown?.link?.view?.onPause()
    }

    fun started() {
        if (!closed) shown?.link?.view?.onResume()
    }

    private fun lostSite() {
        if ((opening ?: failed)?.link == null) cancel()
        if (siteVisible) cover(animate = false)
    }

    /** Back closes what is on top, as the close control does. Returns false when nothing here can use it. */
    fun back(): Boolean {
        if (leaveFullscreen()) return true
        if (opening != null || shown == null && failed != null) {
            cancel()
            return true
        }
        if (shown == null) return false
        cover()
        return true
    }

    private fun refresh() {
        val visit = shown ?: opening ?: return
        val look = look(visit.style)
        val load = visit.load
        chrome.tint(look)
        chrome.progress(if (load?.busy != true) null else ({
            visit.page?.takeIf { (shown === visit || opening === visit) && load.busy }?.progress
        }))
        if (shown === visit) {
            chrome.show(if (visit.link?.file == null) WebsiteChrome.Mode.PAGE else WebsiteChrome.Mode.FILE,
                name(visit.address), look, actions(visit))
            chrome.follow(sheet.position)
        }
    }

    private fun place(page: WebView, top: Int, bottom: Int) {
        val layout = page.layoutParams as FrameLayout.LayoutParams
        if (layout.topMargin == top && layout.bottomMargin == bottom) return
        layout.topMargin = top
        layout.bottomMargin = bottom
        page.layoutParams = layout
    }

    @Suppress("DEPRECATION")
    private fun arrange() {
        if (closed || !controls.isAttachedToWindow) return
        val insets = controls.rootWindowInsets ?: return
        val at = IntArray(2)
        controls.getLocationInWindow(at)
        val below = (controls.rootView.height - at[1] - controls.height).coerceAtLeast(0)
        top = (insets.systemWindowInsetTop - at[1]).coerceAtLeast(0)
        val typing: Boolean
        val keyboard: Int
        val bar: Int
        if (Build.VERSION.SDK_INT >= 30) {
            typing = insets.isVisible(WindowInsets.Type.ime())
            keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
            bar = insets.getInsets(WindowInsets.Type.systemBars()).bottom
        } else {
            keyboard = insets.systemWindowInsetBottom
            bar = insets.stableInsetBottom
            typing = keyboard > bar + activity.dp(80)
        }
        val navigation = (bar - below).coerceAtLeast(0)
        sheet.inset(navigation)
        val visit = shown
        if (visit != null) {
            sheet.tucked = typing
            chrome.visibility = if (typing) View.INVISIBLE else View.VISIBLE
            visit.page?.let {
                place(it, top, if (typing) (keyboard - below).coerceAtLeast(navigation) else sheet.peek - sheet.overlap)
            }
            chrome.edges(top, sheet.peek)
        } else {
            chrome.visibility = View.VISIBLE
            // Clear the bottom navigation that most applets have.
            chrome.edges(top, navigation + activity.dp(64))
        }
        controls.lift(visit != null)
    }

    private fun actions(visit: Visit) = object : WebsiteChrome.Actions {
        override fun close() {
            if (shown === visit && visit.link?.file != null) {
                visit.link.file = null
                refresh()
            } else if (shown === visit) cover() else if (opening === visit) cancel() else if (failed === visit) dismiss()
        }

        override fun reload() {
            val page = visit.page ?: return
            if (failed === visit) {
                failed = null
                // A slow page may still arrive. Only one that failed needs another request.
                if (visit.link != null) visit.link.start() else if (visit.load?.busy != true) {
                    visit.load?.requested()
                    page.reload()
                }
                begin(visit)
            } else page.reload()
        }

        override fun file() {
            val address = visit.link?.file ?: return
            visit.link.file = null
            if (failed === visit) dismiss() else refresh()
            start(Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE))
        }

        // The address leaves this window only when the person chooses one of these.
        override fun share() = start(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, visit.address), null))

        override fun browser() = start(Intent(Intent.ACTION_VIEW, Uri.parse(visit.address))
            .addCategory(Intent.CATEGORY_BROWSABLE))

        override fun copy() {
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(name(visit.address), visit.address))
            // Newer versions of Android confirm a copy themselves.
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(activity, R.string.moksha_copied, Toast.LENGTH_SHORT).show()
        }

        private fun start(intent: Intent) {
            try {
                activity.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(activity, R.string.moksha_missing, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun close() {
        if (closed) return
        cover(animate = false)
        dismiss()
        closed = true
        sheet.moved = null
        sheet.returned = null
        layer.loading = null
        layer.lost = null
        layer.arrived = null
        controls.edges = null
    }
}
