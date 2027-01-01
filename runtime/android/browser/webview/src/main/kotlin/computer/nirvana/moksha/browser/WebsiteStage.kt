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
import android.text.format.Formatter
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

/** A single visit's source controls. Nothing from the web page is passed to them. */
class SourcePanel(
    val view: View,
    val compact: (Boolean) -> Unit,
    val back: () -> Boolean,
    val expand: (() -> Unit)? = null,
    val isExpanded: () -> Boolean = { false },
)

/**
 * Puts one page in front of the applet: the site this window drives, or a link in a browser of its
 * own. A page arrives only once it has painted. The applet slides down and stays one tap away.
 */
class WebsiteStage(private val activity: Activity, private val controls: BrowserControls,
                   private val layer: BrowserLayer, @ColorInt private val background: Int,
                   private val profile: String?, private val host: Host,
                   private val autoplay: Boolean = false) : AutoCloseable {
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

    /** Someone who asked for a page. [wanted] turns false as soon as they cancel, on any thread. */
    private class Caller(val wanted: () -> Boolean, val done: (Boolean) -> Unit)

    private inner class Visit(val link: LinkPage?, var style: SheetStyle, var panel: SourcePanel? = null) {
        var initialReaderSize = 0
        var enteredReader = false
        val waiting = mutableListOf<Caller>()
        val wanted get() = waiting.any { it.wanted() }
        /** A window the site opened stands in for it until that closes. */
        private val popup get() = if (link == null && shown === this) layer.popup?.takeIf { it.decided } else null
        val page: View? get() = link?.view ?: popup?.view ?: if (layer.available) layer.surface else null
        val load: PageLoad? get() = link?.load ?: popup?.load ?: layer.load
        /** Which of the applet's requests this visit is for. */
        var turn = 0L
        var layout: VisitLayout? = null
        val address: String get() = link?.location ?: page?.address.orEmpty()
        /** The caller no longer wants the page. One that is already in front stays there. */
        fun abandon(caller: Caller) {
            if (waiting.remove(caller) && waiting.isEmpty() && opening === this) cancel()
        }
        fun finish(shown: Boolean) {
            panel = null
            val current = waiting.toList()
            waiting.clear()
            current.forEach { it.done(shown) }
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
    /** Told once the applet covers everything again. */
    private val returning = mutableListOf<() -> Unit>()
    private var closed = false
    private var top = 0

    val siteShown get() = shown?.let { it.link == null } == true
    /** Some of the site can still be seen, also while the applet returns over it. */
    val siteVisible get() = siteShown || leaving?.let { it.link == null } == true
    /** A page is in front, or on its way there. */
    val uncovered get() = sheet.open
    val active get() = opening != null || shown != null || failed != null
    /** The same, or a page can still be seen behind the applet that returns over it. */
    val engaged get() = active || leaving != null

    init {
        sheet.moved = {
            chrome.follow(sheet.position)
            report()
        }
        sheet.returned = { cover() }
        sheet.showControls = { chrome.tuck(false) }
        sheet.resized = { arrange() }
        layer.loading = {
            // Retry would bring up whatever the applet has asked for since.
            if (failed?.let { it.link == null && it.turn != layer.load?.turn } == true) dismiss()
            if (shown?.link == null && opening?.link == null) refresh()
        }
        layer.lost = { lostSite() }
        layer.popped = {
            if (siteShown) {
                layer.popup?.let { watchScroll(it.view) }
                chrome.tuck(false)
                refresh()
                arrange()
            }
        }
        layer.arrived = { address -> if (siteShown && shown?.style?.until == address) cover() }
        controls.edges = { arrange() }
    }

    /** A page in front has the whole window. The applet's layout takes its page back when that one has left. */
    fun place(next: InPlace) {
        check(!closed)
        inPlace = next
        if (shown == null && leaving == null) layer.place(next, autoplay)
    }
    private var inPlace = InPlace.NO

    private fun report() =
        host.moved(sheet.translationY, sheet.open, if (sheet.open) sheet.position < 1f else sheet.position > 0f)

    private fun look(style: SheetStyle) = Look((style.color ?: background) or 0xff000000.toInt(), style.accent)
    private fun name(address: String) = Uri.parse(address).host.orEmpty().removePrefix("www.")

    /**
     * Bring the site to the front. Without [wait] it comes as it is, even while it loads. The result
     * gives up on a page that is still opening.
     */
    fun site(style: SheetStyle, wait: Boolean, wanted: () -> Boolean = { true }, done: (Boolean) -> Unit = {}): () -> Unit {
        check(!closed && layer.available)
        if (siteShown) {
            done(true)
            return {}
        }
        val caller = Caller(wanted, done)
        // One that waits for the applet to return can be about a page that has been replaced since.
        val same = opening?.takeIf { it.link == null && it.turn == layer.load?.turn }
        if (same != null && wait) {
            if (style != SheetStyle()) same.style = style
            same.waiting.add(caller)
            return { same.abandon(caller) }
        }
        val visit = Visit(null, style)
        same?.let {
            visit.waiting.addAll(it.waiting)
            it.waiting.clear()
        }
        visit.waiting.add(caller)
        cancel()
        if (wait) begin(visit) else present(visit)
        return { visit.abandon(caller) }
    }

    /** Requests local browser audio muting or restoration. False means unconfirmed. */
    fun setAudioMuted(muted: Boolean): Boolean {
        if (closed) return false
        val links = listOfNotNull(opening, shown, leaving, failed).mapNotNull { it.link?.view }
        return layer.setAudioMuted(muted, links)
    }

    /** Answers false for anything but a web address. The result gives up on a page that is still opening. */
    fun link(url: String, style: SheetStyle, wanted: () -> Boolean = { true }, done: (Boolean) -> Unit): () -> Unit =
        link(url, style, null, 0, wanted, done)

    fun link(url: String, style: SheetStyle, panel: SourcePanel?, readerSize: Int,
             wanted: () -> Boolean, done: (Boolean) -> Unit): () -> Unit {
        check(!closed)
        val address = LinkPage.address(url)
        if (address == null || profile == null) {
            done(false)
            return {}
        }
        if (shown != null) cover()
        cancel()
        val page = LinkPage(activity, profile, address, links)
        if (!layer.inheritAudioPolicy(page.view)) {
            page.close()
            done(false)
            return {}
        }
        page.view.setBackgroundColor(look(style).paper)
        page.frame.setBackgroundColor(look(style).paper)
        hide(page.view)
        // Behind everything, so an earlier page keeps its place until the sheet has covered it.
        layer.root.addView(page.frame, 0, FrameLayout.LayoutParams(-1, -1))
        val visit = Visit(page, style, panel)
        visit.initialReaderSize = readerSize
        val caller = Caller(wanted, done)
        visit.waiting.add(caller)
        page.start()
        begin(visit)
        return { visit.abandon(caller) }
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
            arrange()
        }
    }

    private fun leaveFullscreen(): Boolean {
        val current = fullscreen ?: return false
        fullscreen = null
        controls.removeView(current.first)
        arrange()
        current.second?.invoke()
        return true
    }

    private fun drop(page: LinkPage) {
        val visit = listOfNotNull(opening, shown, leaving, failed).firstOrNull { it.link === page } ?: return page.close()
        when (visit) {
            opening -> {
                opening = null
                clear(visit)
                visit.finish(false)
                page.close()
                host.engaged(active)
            }
            shown -> cover()
            leaving -> settleBack()
            else -> dismiss()
        }
    }

    /** [again] says so at once, because the person has just pressed the control that this replaces. */
    private fun begin(visit: Visit, again: Boolean = false) {
        val load = checkNotNull(visit.load)
        opening = visit
        visit.turn = load.turn
        host.engaged(true)
        follow(visit, load)
        if (opening !== visit) return
        refresh()
        if (again) announce(visit) else controls.postDelayed({ announce(visit) }, 350)
    }

    private fun announce(visit: Visit) {
        if (opening === visit) chrome.show(WebsiteChrome.Mode.OPENING, name(visit.address)
            .ifEmpty { activity.getString(R.string.moksha_page) }, look(visit.style), actions(visit))
        arrange()
    }

    private fun follow(visit: Visit, load: PageLoad) {
        load.await { outcome ->
            when {
                opening !== visit -> Unit
                outcome == PageLoad.Outcome.REPLACED || load.turn != visit.turn || !visit.wanted -> cancel()
                outcome != PageLoad.Outcome.SHOWN || visit.page == null -> fail(visit)
                // The applet is still on its way back. Let it arrive, then look at the page again.
                leaving != null -> returning.add { if (opening === visit) follow(visit, load) }
                visit.link != null && visit.initialReaderSize in 16..30 && visit.link.canRead ->
                    tryReader(visit, visit.link, load)
                else -> present(visit)
            }
        }
    }

    /** Try once, before the opening animation. A slow or unsuitable page still opens normally. */
    private fun tryReader(visit: Visit, link: LinkPage, load: PageLoad) {
        val size = visit.initialReaderSize
        visit.initialReaderSize = 0
        // A redirect can invalidate the script without returning a result. Recheck the load
        // and caller on either path, just as after any other wait before presentation.
        var pending = true
        fun finish(painted: Boolean) {
            if (!pending || opening !== visit) return
            pending = false
            visit.enteredReader = painted && link.readerSize > 0
            if (!painted) link.exitReader()
            follow(visit, load)
        }
        val timeout = Runnable { finish(false) }
        controls.postDelayed(timeout, 450)
        link.read(size, look(visit.style).dark) { success ->
            if (!pending || opening !== visit) return@read
            if (!success || !visit.wanted) {
                controls.removeCallbacks(timeout)
                finish(false)
                return@read
            }
            // Script completion precedes the frame containing the article. Keep the same deadline.
            link.view.postVisualStateCallback(visit.turn, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    controls.removeCallbacks(timeout)
                    finish(true)
                }
            })
        }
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
        } else clear(visit)
        host.engaged(active)
        visit.finish(false)
    }

    /** Whatever [visit] had to say is over. A page that was already in front gets its own controls back. */
    private fun clear(visit: Visit) {
        chrome.progress(null)
        if (shown != null) refresh() else chrome.show(WebsiteChrome.Mode.HIDDEN, "", look(visit.style), null)
        arrange()
    }

    /** Remove the notice about a link that did not open. */
    private fun dismiss() {
        val visit = failed ?: return
        failed = null
        visit.link?.close()
        if (opening == null) clear(visit)
        host.engaged(active)
    }

    private fun cancel() {
        dismiss()
        val visit = opening ?: return
        opening = null
        clear(visit)
        visit.link?.close()
        host.engaged(active)
        visit.finish(false)
    }

    private fun hide(page: View) {
        page.isFocusable = false
        page.isFocusableInTouchMode = false
        page.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun present(visit: Visit) {
        opening = null
        dismiss()
        val page = checkNotNull(visit.page)
        val look = look(visit.style)
        layer.together {
            // Whoever waits for the applet hears about it only while the applet covers everything.
            if (leaving != null) {
                sheet.reset()
                settleBack()
            }
            val previous = shown
            if (previous != null) {
                release(previous)
                settleBack()
            }
            shown = visit
            visit.layout = VisitLayout.forPage(page)
            if (visit.link != null) {
                visit.link.frame.bringToFront()
                sheet.bringToFront()
            }
            layer.paper = look.paper
            // The layout's own page would keep the sheet away and take the touches meant for this one.
            layer.place(InPlace.NO, autoplay)
            sheet.visibility = View.VISIBLE
            // Measuring a previously compact header can park the applet and clear its focus.
            if (visit.link == null) layer.focus(true) else layer.leaveApplet()
            sheet.describe(visit.style.title, visit.style.detail, look)
            sheet.source(visit.panel)
            if (visit.link != null) {
                page.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                page.isFocusable = true
                page.isFocusableInTouchMode = true
                page.requestFocus()
            }
        }
        val mode = if ((visit.link?.readerSize ?: 0) > 0) WebsiteChrome.Mode.READER else WebsiteChrome.Mode.PAGE
        chrome.show(mode, name(visit.address), look, actions(visit))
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
    private fun watchScroll(page: View) {
        val slop = activity.dp(6)
        val assisted = activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        fun tuck(hide: Boolean) {
            chrome.tuck(hide)
            // Only an outside article can trade its source details for reading space.
            // Login and account screens always retain their complete return header.
            val visit = shown ?: return
            if (visit.link != null && visit.page === page && sheet.compact(hide)) arrange()
        }
        page.setOnScrollChangeListener { _, _, y, _, before ->
            if (assisted.isTouchExplorationEnabled) return@setOnScrollChangeListener
            // At the bottom a taller viewport can reduce scrollY without a reverse gesture.
            // Restore the source on an actual reverse drag or when the page reaches its top.
            if (y <= 0) tuck(false)
            else if (before - y > slop) chrome.tuck(false)
            else if (y - before > slop) tuck(true)
        }
        var from = 0f
        page.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) from = event.y
            else if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount == 1 &&
                !assisted.isTouchExplorationEnabled && abs(event.y - from) > slop * 2) {
                // Reader scrolls its own dialog while the underlying page stays at zero.
                if (event.y < from && page.scrollY == 0 && (shown?.link?.readerSize ?: 0) == 0) chrome.tuck(true)
                else tuck(event.y < from)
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
        layer.closePopup()
        shown = null
        leaveFullscreen()
        visit.page?.setOnScrollChangeListener(null)
        visit.page?.setOnTouchListener { _, _ -> true }
        if (visit.link == null) {
            if (layer.available) layer.focus(false, leaving = true) else layer.returnToApplet()
        } else {
            hide(visit.link.view)
            layer.returnToApplet()
        }
        leaving = visit
    }

    /** Return to the applet. A page still opening is given up. [done] runs once nothing of a page can be seen. */
    fun cover(animate: Boolean = true, done: (() -> Unit)? = null) {
        cancel()
        val visit = shown
        if (visit == null) {
            if (done != null) if (leaving != null) returning.add(done) else done()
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
        // A change to the keyboard inset parks the sheet. Finish it before restoring input focus.
        sheet.tucked = false
        release(visit)
        done?.let(returning::add)
        chrome.progress(null)
        chrome.show(WebsiteChrome.Mode.HIDDEN, "", look(visit.style), null)
        // The next load can start before its opening notice has laid out the controls.
        arrange()
        controls.lift(false)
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
        sheet.source(null)
        if (visit.link == null && layer.available) visit.layout?.restore(layer.surface)
        visit.layout = null
        if (visit.link != null) visit.link.close() else {
            if (layer.available) {
                layer.surface.setOnTouchListener(null)
                place(layer.surface, 0, 0)
            }
            host.site(false)
        }
        if (!layer.closed) layer.place(inPlace, autoplay)
        val current = returning.toList()
        returning.clear()
        current.forEach { it() }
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
        if (opening != null || failed != null) {
            cancel()
            return true
        }
        val visit = shown ?: return false
        if (visit.link == null && layer.closePopup()) return true
        if (visit.link != null && visit.link.file == null && sheet.back()) return true
        closePage(visit)
        return true
    }

    private fun closePage(visit: Visit) {
        val link = visit.link
        when {
            link?.file != null -> decline(link)
            visit.enteredReader -> cover()
            link?.exitReader() == true -> refresh()
            else -> cover()
        }
    }

    private fun decline(link: LinkPage) {
        link.file = null
        refresh()
    }

    private fun refresh() {
        val visit = shown ?: opening ?: return
        val look = look(visit.style)
        val load = visit.load
        chrome.tint(look)
        chrome.progress(if (load?.busy != true) null else ({
            visit.page?.takeIf { (shown === visit || opening === visit) && load.busy }?.percent
        }))
        // Another page that is opening or has failed has the controls for now.
        if (shown === visit && opening == null && failed == null) {
            if (visit.link?.readerSize == 0) visit.enteredReader = false
            val mode = when {
                visit.link?.file != null -> WebsiteChrome.Mode.FILE
                (visit.link?.readerSize ?: 0) > 0 -> WebsiteChrome.Mode.READER
                else -> WebsiteChrome.Mode.PAGE
            }
            chrome.show(mode, name(visit.address), look, actions(visit))
            chrome.follow(sheet.position)
        }
    }

    private fun place(page: View, top: Int, bottom: Int) {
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
        sheet.inset(navigation, top + chrome.requiredHeight)
        val visit = shown
        if (visit != null) {
            sheet.tucked = typing
            chrome.visibility = if (typing || fullscreen != null) View.INVISIBLE else View.VISIBLE
            visit.page?.let {
                val pageTop = if (chrome.visibility == View.VISIBLE) top + chrome.toolbarHeight else top
                place(it, pageTop, if (typing) (keyboard - below).coerceAtLeast(navigation) else sheet.pageBottom)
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
        override val hasPanel get() = shown === visit && sheet.hasPanel
        override val enteredReader get() = visit.enteredReader

        override fun original() {
            if (shown === visit && visit.link?.exitReader() == true) refresh()
        }

        override fun close() {
            if (shown === visit && visit.link == null && layer.closePopup()) return
            when (visit) {
                shown -> closePage(visit)
                opening -> cancel()
                failed -> dismiss()
            }
        }

        override val desktop get() = visit.layout?.takeIf {
            shown === visit && it.page === visit.page && visit.address.startsWith("https://")
        }?.desktop

        override fun switchLayout() {
            if (desktop == null || fullscreen != null || opening != null) return
            visit.layout?.switch()
        }

        override val canRead get() = shown === visit && visit.link?.canRead == true
        override val readerSize get() = visit.link?.readerSize ?: 0

        override fun read(size: Int) {
            val link = visit.link ?: return
            if (!canRead || fullscreen != null || opening != null || failed != null) return
            link.read(size, look(visit.style).dark) { success ->
                if (shown === visit) {
                    refresh()
                    if (!success) Toast.makeText(activity, R.string.moksha_no_article, Toast.LENGTH_SHORT).show()
                }
            }
        }

        override fun reload() {
            val page = visit.page ?: return
            if (failed === visit) {
                failed = null
                // Ask again even if the old request never ended. A page that has not painted has no
                // address of its own to reload yet.
                val target = visit.load?.target
                when {
                    visit.link != null -> visit.link.start()
                    target != null -> {
                        visit.load?.requested(target)
                        page.navigate(target)
                    }
                    else -> page.address?.let {
                        visit.load?.requested(it)
                        page.refreshPage()
                    }
                }
                // The first caller has its answer. This time the person asks.
                val next = Visit(visit.link, visit.style)
                next.waiting.add(Caller({ true }, {}))
                begin(next, again = true)
            } else page.refreshPage()
        }

        override val fileDescription: String?
            get() {
                val offer = visit.link?.file ?: return null
                val title = offer.pdfName ?: return null
                val size = if (offer.bytes > 0) Formatter.formatShortFileSize(activity, offer.bytes) else null
                return listOfNotNull(size, title).joinToString(" · ")
            }

        override val fileHost get() = visit.link?.file?.let { name(it.url) }

        override fun file() {
            val address = visit.link?.file?.url ?: return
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
        sheet.showControls = null
        sheet.resized = null
        layer.loading = null
        layer.lost = null
        layer.popped = null
        layer.arrived = null
        controls.edges = null
    }
}
