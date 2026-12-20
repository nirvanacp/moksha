package computer.nirvana.moksha

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.SharedPreferences
import android.content.SharedPreferences.Editor
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.Trace
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.webkit.ValueCallback
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import computer.nirvana.moksha.SitePolicy.mayShowUi
import computer.nirvana.moksha.SitePolicy.mayUse
import computer.nirvana.moksha.WebFeatures.providerVersion
import computer.nirvana.moksha.WebViewSites.Companion.canPreconnect
import computer.nirvana.moksha.WebViewSites.Companion.defaultProfile
import computer.nirvana.moksha.WebViewSites.Companion.delete
import computer.nirvana.moksha.WebViewSites.Companion.profile
import computer.nirvana.moksha.WebViewSites.Companion.profilesSupported
import computer.nirvana.moksha.WebViewSites.Companion.ui
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.SettingsApp
import computer.nirvana.moksha.settings.Sheets
import computer.nirvana.moksha.ui.Connections
import computer.nirvana.moksha.ui.CreateApplet
import computer.nirvana.moksha.ui.MokshaMenu
import computer.nirvana.moksha.ui.Notices
import computer.nirvana.moksha.ui.Splash
import computer.nirvana.moksha.ui.Tokens
import computer.nirvana.moksha.ui.Ui
import computer.nirvana.moksha.ui.WebsiteBar
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.InputStream
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import java.util.function.IntConsumer
import java.util.function.LongConsumer
import java.util.function.Predicate
import java.util.function.Supplier

/**
 * One window's view tree. The manager window (`window` null) shows Home and the Moksha pages;
 * an applet window shows the applet container (hidden contexts, foreground, splash, the revealed
 * context with its website bar, Moksha button) and the Moksha pages above both. It executes
 * commands and reports user input; it holds no applet policy.
  */
internal class Shell(
    private val activity: Activity, private val owner: Owner,
    /** The applet this window belongs to, or null for the manager. */
    private val window: String?
) : Views.Listener, Ui.Actions {
    /** The activity services the shell needs. */
    internal interface Owner {
        fun send(event: JSONObject)
        fun launcherShown()
        fun chooseFiles(request: Requests.FileRequest, valid: BooleanSupplier): Boolean
        fun cancelInvalidFiles()

        /** Opens the system picker for the applet UI's `files.pick`; `callback` gets null when nothing usable was picked. */
        fun chooseAppletFiles(
            accept: Array<String>,
            multiple: Boolean,
            callback: ValueCallback<Array<Uri>>,
            valid: BooleanSupplier
        )

        /** The applet's "Hide in recent apps" choice changed; its window applies it. */
        fun privacyChanged(appletId: String)

        /** Opens the system picker for a bundle file, with its release record if the user picks one. */
        fun pickAppletFile()

        /** Opens the system folder picker for a folder with a built applet. */
        fun pickAppletFolder()
        fun connections(): Connections.Store
        fun storageSize(result: LongConsumer)

        /**
         * Asks Android for these permissions, skipping those already held, and reports the granted
         * ones on the main thread, or null when the request was interrupted before the user answered.
          */
        fun requestPermissions(
            permissions: Array<String>,
            granted: Consumer<MutableSet<String>?>
        )
    }

    /** The shared sign-in, and the profiles of applets that keep their own, by applet id. */
    private val sites: SiteData
    private val profiles: MutableMap<String?, SiteData?> = HashMap<String?, SiteData?>()

    /** The applets' own screens' profile, made on first use; never listed or cleared as a website's. */
    private var uiSites: SiteData? = null
    private val state: SharedPreferences
    private val views: Views
    private var tokens: Tokens
    private val root: FrameLayout
    private val applet: FrameLayout
    private val sources: FrameLayout
    private val foreground: FrameLayout
    private val splash: Splash
    private val revealed: Views.Revealed

    /** Shows the revealed context's popup in place of the context, which keeps running behind it. */
    private val popupSheet: Views.PopupSheet
    private val bar: WebsiteBar
    private val menu: View
    private val barrier: View

    /** The website bar with the revealed context or popup: the layer that slides up on reveal and fades on cover. */
    private val website: LinearLayout

    /** Lands the running reveal or cover motion in its final state, or null when none runs. */
    private var motionEnd: Runnable? = null

    /** Changes with every motion, so a late callback of an ended one does nothing. */
    private var motionToken = 0

    /** The cover's fade has begun. */
    private var fading = false
    private val ui: Ui

    /** Moksha, the manager window's content; null in an applet window. */
    private val settingsApp: SettingsApp?
    private val connections: Connections
    private val notices: Notices
    private val pages: MutableMap<String?, Views.Page> = HashMap<String?, Views.Page>()

    /** The saved history of each discarded context page, by view, until the host restores the page. */
    private val discarded: MutableMap<String?, Any?> = HashMap<String?, Any?>()

    /** The applet UI's user actions, the tap that allows them, and its picked files. */
    private val actions: UserActions

    /** Hidden pages' open JavaScript dialogs by token, until answered or closed. */
    private val dialogs: MutableMap<Long?, PendingDialog?> = HashMap<Long?, PendingDialog?>()

    /** The website downloads of this window. */
    private val downloads: Downloads
    private var revealedPage: Views.Page? = null

    /** The applet's own page drew its first frame with content, so it may show. */
    private var foregroundReady = false

    /** The one window the revealed context opened, or null. */
    private var popup: Views.Page? = null

    /** The website question being asked, or null. */
    private var asking: Asking? = null

    /** Dismisses the open website sign-in prompt and cancels it, or null. */
    private var cancelAuth: Runnable? = null
    private var appletId: String? = null
    private var appletName: String? = null

    /** The user chose View website, so the next revealed context is their choice, not the applet's. */
    private var websiteChosen = false
    private var customView: Requests.FullScreen? = null

    /** The container `customView` shows in, which records the user's touches on it, or null. */
    private var customFrame: Views.Revealed? = null
    private var visualState = 0

    /** Dialogs `destroy` closes: messages, choosers and settings prompts. */
    private val dialogsShown: MutableList<Dialog> = ArrayList<Dialog>()

    /** The window is gone; dismiss listeners no longer navigate. */
    private var destroyed = false

    /** The host's progress message for flows that have no page of their own. */
    private var progress: AlertDialog? = null
    private var progressText: TextView? = null

    @JvmRecord
    private data class Bars(
        val entry: String?,
        val status: Int,
        val navigation: Int,
        val darkIcons: Boolean
    )

    private var bars: Bars? = null
    private var retainedBars: Bars? = null
    private var foregroundEntry: String? = null

    fun retainBars(): Any? {
        return bars
    }

    fun setBars(status: String?, navigation: String?, dark: Boolean) {
        bars = Bars(foregroundEntry, Color.parseColor(status), Color.parseColor(navigation), dark)
        applySystemBars()
    }

    fun browserToolbarColor(): Int {
        return if (appletBars()) bars!!.status else tokens.surface
    }

    private fun appletBars(): Boolean {
        return bars != null && inFront && foregroundReady && !destroyed && foregroundPage() != null && revealedPage == null && popup == null && customView == null && ui.pages.top() == null
    }

    /** The manager window keeps Moksha's light bars; an applet window follows the appearance. */
    private fun applySystemBars() {
        if (settingsApp != null) Brand.applySystemBars(activity)
        else if (appletBars()) tokens.applySystemBars(
            activity,
            bars!!.status,
            bars!!.navigation,
            bars!!.darkIcons
        )
        else tokens.applySystemBars(activity)
        root.invalidate()
    }

    private fun clearForeground() {
        actions.clear()
        bars = null
        foregroundEntry = null
        foregroundReady = false
        applySystemBars()
    }

    /** The applet this window belongs to, or null for the manager. */
    fun window(): String? {
        return window
    }

    fun activity(): Activity {
        return activity
    }

    // -----------------------------------------------------------------------------------------
    // Commands
    fun showLauncher(applets: JSONArray, updatesCheckedAt: Long) {
        destroyAll()
        deleteProfiles()
        ui.applets = applets
        ui.updatesCheckedAt = updatesCheckedAt
        appletId = null
        applet.setVisibility(View.GONE)
        if (settingsApp != null) settingsApp.render()
        ui.pages.refresh()
        owner.launcherShown()
    }

    /** New launcher entries while an applet is open: the menu and open pages read them. */
    fun updateApplets(applets: JSONArray, updatesCheckedAt: Long) {
        ui.applets = applets
        ui.updatesCheckedAt = updatesCheckedAt
        if (settingsApp != null) settingsApp.refresh()
        ui.pages.refresh()
    }

    /** Every URL the open applet's pages have visited, for clearing cookies set on deeper paths. */
    override fun visitedUrls(): List<String> {
        val urls = mutableListOf<String>()
        for (page in pages.values) {
            urls.addAll(page.tab.history().urls)
        }
        return urls
    }

    fun showApplet(id: String?, name: String, accent: String?, icon: String?) {
        destroyAll()
        ui.pages.clear()
        appletId = id
        appletName = name
        if (settingsApp != null) settingsApp.hide()
        applet.setVisibility(View.VISIBLE)
        splash.show(name, accent, icon)
        if (activity is AppletActivity) activity.describeTask(name, accent, icon)
        askWaitingFeature()
    }

    @Throws(JSONException::class)
    fun createView(ref: JSONObject, url: String, origins: JSONArray, startScript: String?) {
        discarded.remove(key(ref))
        openView(ref, url, origins, startScript, null)
    }

    /** The host discarded the context's page to free memory: the view goes, its history stays here. */
    fun discardView(ref: JSONObject) {
        val page = pages.get(key(ref))
        if (page == null) return
        val state = page.tab.saveState()
        destroyView(ref)
        if (state != null) discarded.put(key(ref), state)
    }

    /** Opens a discarded context's page again at its saved history, or at `url` when none was saved. */
    @Throws(JSONException::class)
    fun restoreView(ref: JSONObject, url: String, origins: JSONArray, startScript: String?) {
        openView(ref, url, origins, startScript, discarded.remove(key(ref)))
    }

    @Throws(JSONException::class)
    private fun openView(
        ref: JSONObject,
        url: String,
        origins: JSONArray,
        startScript: String?,
        state: Any?
    ) {
        destroyView(ref)
        // The foreground is Moksha's own page in its own profile and renderer; only websites change sign-in.
        val site =
            (if ("foreground" == ref.optString("role")) uiSites() else sitesFor(ref.optString("appletId")))
        val page = (if (Perf.trace()) Perf.span("document", ref.optString("role")) else null).use {
            views.document(ref, set(origins), startScript, site)
        }
        Perf.level(page, "awake")
        pages.put(key(ref), page)
        if (DebugLog.any) {
            DebugLog.log(
                ref.optString("appletId"),
                "view.create",
                "role",
                ref.optString("role"),
                "profile",
                site.profile,
                "engine",
                if (page.tab is GeckoPage) GeckoEngine.ID else WebViewSites.ENGINE
            )
        }
        if (page.isForeground()) {
            // The host's entry URL identifies both the applet and its installed revision.
            // Consume this handoff once. A later reload starts with the shell palette.
            foregroundEntry = url
            if (retainedBars != null && url == retainedBars!!.entry) bars = retainedBars
            retainedBars = null
            foregroundReady = false
            page.tab.view().setVisibility(View.INVISIBLE)
            foreground.addView(page.tab.view(), FrameLayout.LayoutParams(-1, -1))
        } else {
            sources.addView(page.tab.view(), FrameLayout.LayoutParams(-1, -1))
        }
        if (state != null) page.tab.restore(state, url)
        else page.tab.load(url)
    }

    fun destroyView(ref: JSONObject) {
        val page = pages.remove(key(ref))
        if (page == null) return
        Perf.level(page, "absent")
        // A page still moving in or out lands first.
        if (motionEnd != null && page.tab.view().getParent() === revealed) finishMotion()
        if (DebugLog.any) {
            page.tab.logConsoleCounts()
            DebugLog.log(ref.optString("appletId"), "view.destroy", "role", ref.optString("role"))
        }
        closeDialogs(page)
        endGrant(page, false)
        downloads.drop(page)
        if (page == revealedPage) dropRevealed()
        else if (popup != null && popup!!.opener == page) closePopup()
        if (page.isForeground()) clearForeground()
        page.destroy()
    }

    /**
     * `push` first lets the page follow its own link to the URL, and loads the URL when the page
     * shows no such link or does not take the click. `replace` swaps the current history entry
     * through the page, falling back to a push when it cannot run script. `sameDocument` asks the
     * page to route to the URL itself, falling back to a load; see `WebsitePage.route`. `linkHint` is
     * the applet's `absent` or `present` for the route's link step, or null.
      */
    fun loadUrl(
        ref: JSONObject,
        url: String,
        mode: String?,
        sameDocument: Boolean,
        linkHint: String?
    ) {
        val page = pages.get(key(ref))
        if (page == null) return
        page.tab.afterRestore(Runnable {
            if (sameDocument) page.tab.route(url, "replace" == mode, linkHint)
            else if ("replace" == mode) page.tab.replace(url)
            else page.tab.followLink(url)
        })
    }

    /**
     * Moves through the context's history in the page. When neither the page nor the engine can
     * move, the host hears `historyUnmoved` so a Back can fall through.
      */
    fun historyGo(ref: JSONObject, delta: Int) {
        val page = pages.get(key(ref))
        if (page == null) return
        page.tab.afterRestore(Runnable {
            page.tab.go(delta, Runnable {
                try {
                    owner.send(Bridge.event("historyUnmoved").put("view", page.ref))
                } catch (ignored: JSONException) { /* Unreachable for these values. */
                }
            })
        })
    }

    fun probeRenderer(ref: JSONObject, token: Long) {
        val page = pages.get(key(ref))
        if (page == null || page.probe == null) return
        page.restartTap = actions.currentTap()
        page.probe?.restart(token)
    }

    private fun reloadOnly(page: Views.Page): Boolean {
        return (page.tab as? WebViewPage)?.reloadOnly(false) ?: true
    }

    override fun rendererUnresponsive(page: Views.Page) {
        if (pages.get(key(page.ref)) != page || page.rendererBlocked()) return
        try {
            owner.send(
                Bridge.event("rendererUnresponsive").put("view", page.ref)
                    .put("reloadOnly", reloadOnly(page))
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    override fun rendererProbed(page: Views.Page, token: Long, responsive: Boolean?) {
        var responsive = responsive
        if (pages.get(key(page.ref)) != page || page.rendererBlocked() || page.terminationPending()) responsive =
            null
        // The host dispatches termination synchronously. Only a timed-out retry from a
        // foreground tap may skip automatic backoff, and it still cannot interrupt a shown page.
        page.retrying = java.lang.Boolean.FALSE == responsive && page.tab is WebViewPage
                && !page.isRevealed() && actions.consumeTap(page.restartTap)
        try {
            owner.send(
                Bridge.event("rendererProbed").put("view", page.ref).put("token", token)
                    .put("responsive", responsive)
                    .put("reloadOnly", responsive == null || reloadOnly(page))
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        } finally {
            page.retrying = false
        }
    }

    fun terminateRenderer(ref: JSONObject) {
        val page = pages.get(key(ref))
        if (page == null || !page.isContext() || page.terminationPending()) return
        // Only WebView can report a process loss. If termination fails, recreating
        // the view would put it straight back in the blocked renderer.
        if (reloadOnly(page) || !(page.tab as WebViewPage).terminateRenderer(page.retrying)) showRendererReload(
            ref,
            false
        )
    }

    fun showRendererReload(ref: JSONObject, recoverable: Boolean) {
        val page = pages.get(key(ref))
        if (page == null || !page.isContext() || page.reloadPrompt != null || page.terminationPending()) return
        page.reloadPrompt = show(
            Brand.dialog(activity).setTitle("Website not responding")
                .setMessage("Reload the website or give it more time?")
                .setPositiveButton(
                    "Reload",
                    DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                        if (pages.get(key(ref)) != page || page.reloadPrompt !== d || page.reloadPrompt?.isShowing != true) return@OnClickListener
                        if (page.terminationPending()) return@OnClickListener
                        // Recheck every other view at tap time. Only this page may be visible.
                        val tab = page.tab
                        if (recoverable && tab is WebViewPage && !tab.reloadOnly(true) && tab.terminateRenderer(
                                true
                            )
                        ) return@OnClickListener
                        page.tab.reload()
                        page.probe?.recheckAfterPrompt()
                    })
                .setNegativeButton(
                    "Wait",
                    DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                        if (page.reloadPrompt === d) page.probe?.recheckAfterPrompt()
                    })
        )
        page.reloadPrompt?.setOnDismissListener(DialogInterface.OnDismissListener { d: DialogInterface? ->
            if (page.reloadPrompt === d) page.reloadPrompt = null
        })
    }

    fun reload(ref: JSONObject) {
        val page = pages.get(key(ref))
        if (page == null) return
        page.tab.reload()
    }

    /**
     * Applies the level the host chose for a covered context. The foreground and the page the
     * user is looking at always run in full, and so does a page whose video fills the screen: the
     * level applies when the video closes.
      */
    fun setActivity(ref: JSONObject, level: String) {
        val page = pages.get(key(ref))
        if (page == null || !page.isContext() || page == revealedPage) return
        page.activity = level
        if (customView != null && customView!!.page == page) return
        if (DebugLog.any) {
            page.tab.logConsoleCounts()
            DebugLog.log(
                ref.optString("appletId"),
                "view.activity",
                "role",
                ref.optString("role"),
                "level",
                level
            )
        }
        page.applyActivity(level)
    }

    /**
     * The host makes a covered context light and lifts it before a reveal, so the page the user
     * sees always loads in full. The foreground is never light.
      */
    fun setLight(ref: JSONObject, on: Boolean) {
        val page = pages.get(key(ref))
        if (page == null || !page.isContext() || on && page == revealedPage) return
        if (DebugLog.any) {
            page.tab.logConsoleCounts()
            DebugLog.log(
                ref.optString("appletId"),
                "view.light",
                "role",
                ref.optString("role"),
                "on",
                on
            )
        }
        page.tab.setLight(on)
    }

    /**
     * Runs the applet's own page and, while its window is in front but a website covers it, lets
     * it rest again after `FOREGROUND_PAUSE_MS`. Everything that gives the covered page work
     * calls this first: a message from the host, the window coming to the front, a change of
     * what covers it. WebView freezes a page paused for about a minute, and a frozen page runs no
     * timers and receives no messages, so the page must be running before its work arrives.
      */
    private fun wakeForeground() {
        val web: WebView? = web(foregroundPage())
        if (web == null || !inFront) return
        bar.removeCallbacks(restSoon)
        bar.removeCallbacks(wakeAgain)
        web.onResume()
        if (foregroundCovered() && !Perf.activityOff()) bar.postDelayed(
            restSoon,
            FOREGROUND_PAUSE_MS
        )
    }

    /**
     * Pauses the applet's own page once it has been quiet while covered, or shortly after its
     * window leaves the front, late enough for it to save its state first. A covered page in
     * front wakes again every `FOREGROUND_WAKE_MS`, well before the freeze, so its own timers
     * keep running; a page whose window is behind runs again when the window returns.
      */
    private fun restForeground() {
        val page = foregroundPage()
        val web: WebView? = web(page)
        if (web == null || (inFront && !foregroundCovered())) return
        if (DebugLog.any) DebugLog.log(
            page!!.ref.optString("appletId"),
            "foreground.rest",
            "front",
            inFront
        )
        web.onPause()
        if (inFront) bar.postDelayed(wakeAgain, FOREGROUND_WAKE_MS)
    }

    private val restSoon = Runnable { this.restForeground() }
    private val wakeAgain = Runnable { this.wakeForeground() }

    /**
     * Reparents the context's WebView above the foreground and slides the website layer up over
     * the applet's page, which stays visible under it until the slide ends. Nothing reloads; the
     * page keeps running. A cover still fading lands first.
      */
    fun revealContext(ref: JSONObject, title: String?) {
        val page = pages.get(key(ref))
        if (page == null || !page.isContext()) return
        // The host shows a live applet's revealed context again when its window resumes.
        if (revealedPage == page && motionEnd == null) {
            bar.setTitle(title)
            return
        }
        endGrants()
        finishMotion()
        // A window a hidden context opened with its grant shows over the applet, not over a website.
        if (popup != null && popup!!.opener != revealedPage) closePopup()
        if (revealedPage != null && revealedPage != page) cover(false)
        if (revealedPage == page) {
            bar.setTitle(title)
            return
        }
        if (DebugLog.any) DebugLog.log(
            ref.optString("appletId"),
            "context.reveal",
            "role",
            ref.optString("role")
        )
        // A hidden context's video may be full screen over the applet: its view is in the
        // full-screen frame then, so the video closes and the view is back before it moves.
        closeCustomView()
        val view = page.tab.view()
        detach(view)
        view.setFocusable(true)
        view.setFocusableInTouchMode(true)
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO)
        page.applyActivity("awake")
        revealed.addView(view, FrameLayout.LayoutParams(-1, -1))
        revealed.setVisibility(View.VISIBLE)
        page.tab.setRevealed(true)
        bar.setTitle(title)
        bar.setUrl(page.tab.url())
        val entry = if (appletId == null) null else ui.entry(appletId)
        bar.setReason(appletName, websiteChosen, entry != null && Ui.hasUpdate(entry))
        websiteChosen = false
        bar.setVisibility(View.VISIBLE)
        MokshaMenu.tint(menu, tokens, true)
        actions.cancelActivation()
        revealedPage = page
        val height = website.getHeight()
        if (animated() && height > 0) {
            val token = startMotion(Runnable { this.showForeground() })
            website.setTranslationY(height.toFloat())
            website.animate().translationY(0f).setDuration(REVEAL_MS).setInterpolator(
                DecelerateInterpolator()
            )
                .withEndAction(Runnable { if (token == motionToken) finishMotion() })
        }
        showForeground()
    }

    /**
     * Returns the revealed WebView to the hidden contexts. The applet's page shows under the
     * website layer first; once it has drawn, or after `COVER_FENCE_MS`, the layer fades out and
     * the WebView moves back. The page counts as covered at once: the host's next level and light
     * apply to it while it fades. A reveal still sliding lands first.
      */
    fun coverContext() {
        cover(true)
    }

    private fun cover(animate: Boolean) {
        endGrants()
        finishMotion()
        val page = revealedPage
        if (page == null) return
        if (DebugLog.any) DebugLog.log(
            page.ref.optString("appletId"),
            "context.cover",
            "role",
            page.role
        )
        closeCustomView()
        cancelPrompts()
        closePopup()
        revealedPage = null
        stopCapture(page)
        val view = page.tab.view()
        view.clearFocus()
        view.setFocusable(false)
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        page.tab.setRevealed(false)
        owner.cancelInvalidFiles()
        val web: WebView? = web(foregroundPage())
        if (!animate || !animated() || web == null || !foregroundReady || !inFront || website.getHeight() == 0) {
            returnToSources(page)
            return
        }
        val token = startMotion(Runnable { returnToSources(page) })
        showForeground()
        val gecko = page.tab is GeckoPage
        web.postVisualStateCallback(token.toLong(), object : WebView.VisualStateCallback() {
            override fun onComplete(id: Long) {
                fadeCover(id.toInt(), gecko)
            }
        })
        bar.postDelayed(Runnable { fadeCover(token, gecko) }, COVER_FENCE_MS)
    }

    /**
     * Fades the website layer off the applet's page. GeckoView draws to its own surface, which a
     * parent's alpha does not fade, so a Gecko page slides down instead.
      */
    private fun fadeCover(token: Int, gecko: Boolean) {
        if (token != motionToken || motionEnd == null || fading) return
        fading = true
        val motion =
            website.animate().setDuration(COVER_MS).setInterpolator(AccelerateInterpolator())
        if (gecko) motion.translationY(website.getHeight().toFloat())
        else motion.alpha(0f)
        motion.withEndAction(Runnable { if (token == motionToken) finishMotion() })
    }

    /** Hides the website layer, unless another page is revealed, and puts the page back with the hidden contexts. */
    @SuppressLint("AccessibilityFocus")
    private fun returnToSources(page: Views.Page) {
        if (customView != null && customView!!.page == page) closeCustomView()
        val view = page.tab.view()
        detach(view)
        if (revealedPage == null) {
            revealed.setVisibility(View.GONE)
            bar.setVisibility(View.GONE)
            MokshaMenu.tint(menu, tokens, false)
        }
        showForeground()
        // The page stays awake under the applet until the host sends its next level.
        if (pages.containsValue(page)) sources.addView(view, FrameLayout.LayoutParams(-1, -1))
        menu.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    /** Starts a motion whose final state `end` sets. Returns its token. */
    private fun startMotion(end: Runnable?): Int {
        motionEnd = end
        fading = false
        return ++motionToken
    }

    /** Ends the running reveal or cover motion at once: the layer is reset and the motion's final state set. */
    private fun finishMotion() {
        val end = motionEnd
        if (end == null) return
        motionEnd = null
        fading = false
        motionToken++
        website.animate().cancel()
        website.setAlpha(1f)
        website.setTranslationY(0f)
        end.run()
    }

    /** Hides the revealed container and forgets its page, leaving the WebView detached. */
    private fun dropRevealed() {
        closePopup()
        if (revealedPage != null) revealed.removeView(revealedPage!!.tab.view())
        revealedPage = null
        revealed.setVisibility(View.GONE)
        bar.setVisibility(View.GONE)
        MokshaMenu.tint(menu, tokens, false)
        showForeground()
    }

    fun hapticsTick(kind: String) {
        if (!inFront || !foregroundReady || foregroundCovered() || customView != null || ui.pages.top() != null) return
        val feedback: Int
        when (kind) {
            "light" -> feedback = HapticFeedbackConstants.VIRTUAL_KEY
            "medium" -> feedback = HapticFeedbackConstants.LONG_PRESS
            "selection" -> feedback = HapticFeedbackConstants.CLOCK_TICK
            else -> return
        }
        applet.performHapticFeedback(feedback)
    }

    /**
     * Shows the applet's own page once it is ready, and only while no website covers it. The
     * website bar with a revealed context or a popup fills the applet container. A WebView that
     * is only invisible still counts as a visible page to its engine, which keeps asking for
     * frames it never gets, so the covered page is also paused while it is quiet: its
     * `visibilityState` becomes "hidden" and its animations stop. A paused page runs scripts and
     * receives messages only until WebView freezes it, about a minute later, so the pause never
     * lasts that long (see `wakeForeground`). The page runs and is shown again in the same pass
     * that removes the website, before the next frame is drawn.
      */
    private fun showForeground() {
        applySystemBars()
        val page = foregroundPage()
        val web: WebView? = web(page)
        if (web == null) return
        val covered = foregroundCovered()
        wakeForeground()
        val visibility = if (foregroundReady && !covered) View.VISIBLE else View.INVISIBLE
        if (web.getVisibility() == visibility) return
        if (DebugLog.any) DebugLog.log(
            page!!.ref.optString("appletId"),
            "foreground.shown",
            "shown",
            visibility == View.VISIBLE
        )
        web.setVisibility(visibility)
    }

    /** A website covers the applet's page; not while one moves in or out over it. */
    private fun foregroundCovered(): Boolean {
        if (motionEnd != null) return false
        return revealed.getVisibility() == View.VISIBLE || popupSheet.getVisibility() == View.VISIBLE
    }

    fun postMessage(ref: JSONObject, payload: String) {
        val page = pages.get(key(ref))
        if (page == null) return
        // The covered applet page may be paused; it runs before its message arrives.
        if (page.isForeground() && foregroundCovered()) wakeForeground()
        if (!Perf.trace()) {
            page.post(payload)
            return
        }
        if (page.isForeground() && !page.emitTraced && payload.contains("\"name\":\"page.emit\"") && payload.contains(
                "\"kind\":\"snapshot\""
            )
        ) {
            page.emitTraced = true
            Perf.mark("firstEmit")
            Perf.log("firstEmit " + ref.optString("appletId"))
        }
        Trace.beginSection("moksha.shell.postMessage")
        try {
            page.post(payload)
        } finally {
            Trace.endSection()
        }
    }

    /**
     * Dispatches the page agent's trusted input to a hidden context, then reports `inputDone`.
     * A revealed context gets none, since input there would count as the user's own gesture.
      */
    fun input(ref: JSONObject, token: Long, events: JSONArray) {
        val page = pages.get(key(ref))
        var refusal: String? = null
        if (page == null || !page.isContext()) refusal = "The page is gone"
        else if (page.isRevealed()) refusal = "Trusted input goes only to a hidden page"
        else {
            try {
                page.tab.input(events)
                page.trustedInputAt = SystemClock.uptimeMillis()
            } catch (refused: Input.Refused) {
                refusal = refused.message
            }
        }
        val message = refusal
        if (DebugLog.any) DebugLog.log(
            ref.optString("appletId"),
            "input.trusted",
            "role",
            ref.optString("role"),
            "events",
            events.length(),
            "ok",
            message == null
        )
        // Answered after this command batch, since the host is still handling the event that sent it.
        bar.post(Runnable {
            try {
                owner.send(
                    Bridge.event("inputDone").put("view", ref).put("token", token)
                        .put("ok", message == null)
                        .put("message", if (message == null) JSONObject.NULL else message)
                )
            } catch (ignored: JSONException) { /* Unreachable for these values. */
            }
        })
    }

    /** Carries out a user action for the applet UI, after checking its tap. `view` is the context it concerns, or null. */
    fun userAction(token: Long, view: JSONObject?, action: JSONObject) {
        val appletId = appletId
        if (appletId == null) {
            val refusal = UserActions.done(token, "NOT_FOUND", "The applet is not open", null)
            bar.post(Runnable { owner.send(refusal) })
            return
        }
        actions.run(appletId, token, view, action)
    }

    override fun blobMessage(page: Views.Page, payload: String) {
        downloads.message(page, payload)
    }

    override fun blobBytes(page: Views.Page, bytes: ByteArray) {
        downloads.bytes(page, bytes)
    }

    /**
     * Lets hidden context `view` use `kind` once within `SitePolicy.GRANT_MS`, after the tap the caller used.
     * A new grant replaces an unused one. Returns the `userActionDone` answer.
      */
    fun grant(token: Long, view: JSONObject?, kind: String?): JSONObject {
        val page = if (view == null) null else pages.get(key(view))
        if (page == null || !page.isContext()) return UserActions.done(
            token,
            "NOT_FOUND",
            "The website is gone",
            null
        )
        try {
            if (page.isRevealed()) return UserActions.done(
                token,
                null,
                null,
                JSONObject().put("granted", true).put("expiresInMs", 0)
            )
            endGrant(page, false)
            if (DebugLog.any) DebugLog.log(
                page.ref.optString("appletId"),
                "grant.start",
                "role",
                page.role,
                "grant",
                kind
            )
            page.grant = kind
            page.grantUntil = SystemClock.uptimeMillis() + SitePolicy.GRANT_MS
            page.grantExpiry = Runnable { if (page.grant != null) endGrant(page, false) }
            bar.postDelayed(page.grantExpiry, SitePolicy.GRANT_MS)
            return UserActions.done(
                token,
                null,
                null,
                JSONObject().put("granted", true).put("expiresInMs", SitePolicy.GRANT_MS)
            )
        } catch (error: JSONException) {
            throw IllegalStateException(error)
        }
    }

    /** A page used its grant: it ends as used. A window grant leaves the page `SitePolicy.GRANT_MS` to show the window the host may still ask for. */
    override fun useGrant(page: Views.Page) {
        if (page.grant == null) return
        if (SitePolicy.WINDOW == page.grant) page.windowUntil = SystemClock.uptimeMillis() + SitePolicy.GRANT_MS
        endGrant(page, true)
    }

    /** Ends the page's grant, if any, and tells the host after the command batch under way. */
    private fun endGrant(page: Views.Page, used: Boolean) {
        val grant = page.grant
        if (grant == null) return
        page.grant = null
        page.grantUntil = 0
        if (page.grantExpiry != null) bar.removeCallbacks(page.grantExpiry)
        page.grantExpiry = null
        if (DebugLog.any) DebugLog.log(
            page.ref.optString("appletId"),
            "grant.end",
            "role",
            page.role,
            "grant",
            grant,
            "used",
            used
        )
        bar.post(Runnable {
            try {
                owner.send(
                    Bridge.event("grantEnded").put("view", page.ref).put("grant", grant)
                        .put("used", used)
                )
            } catch (ignored: JSONException) { /* Unreachable for these values. */
            }
        })
    }

    /** What the user sees changed, so no hidden page keeps the grant their tap gave. */
    private fun endGrants() {
        for (page in pages.values) endGrant(page, false)
    }

    /** Posts picked files to the page agent of `ref`'s page, for its `attachFiles`. */
    fun sendFiles(ref: JSONObject, token: Long, files: JSONArray) {
        actions.send(pages.get(key(ref)), token, files)
    }

    /** The applet let go of these picked files. */
    fun releaseFiles(ids: JSONArray) {
        actions.release(ids)
    }

    override fun pickedFile(id: String?): WebResourceResponse {
        return actions.preview(id)
    }

    /** A context page's JavaScript dialog: the page waits until `result` is answered. */
    private class PendingDialog(
        val page: Views.Page,
        val kind: String?,
        val message: String?,
        val defaultValue: String?,
        val result: Requests.DialogResult
    ) {
        /** Moksha's dialog that shows it over the applet UI. */
        var shown: Dialog? = null

        /** OK, with a prompt's `value` (its default when null), or Cancel. */
        fun answer(accept: Boolean, value: String?) {
            if (!accept) result.cancel()
            else if ("prompt" == kind) result.confirm(if (value != null) value else if (defaultValue != null) defaultValue else "")
            else result.confirm(null)
        }
    }

    /** Shows dialog `token` over the applet UI, titled with the page's origin; the website stays hidden. */
    private fun showDialog(token: Long, dialog: PendingDialog) {
        var field: EditText? = null
        val builder: MaterialAlertDialogBuilder = Brand.dialog(activity)
            .setTitle(Views.origin(dialog.page.tab.url().toString()))
            .setMessage(dialog.message)
        if ("prompt" == dialog.kind) {
            val form = LinearLayout(activity)
            form.setPadding(tokens.dp(24f), tokens.dp(8f), tokens.dp(24f), 0)
            field = authField("", InputType.TYPE_CLASS_TEXT)
            if (dialog.defaultValue != null) field.setText(dialog.defaultValue)
            form.addView(field, LinearLayout.LayoutParams(-1, -2))
            builder.setView(form)
        }
        val input = field
        builder.setPositiveButton(
            "OK",
            DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                closeDialog(
                    token,
                    true,
                    if (input == null) null else input.getText().toString()
                )
            })
        if ("alert" != dialog.kind) builder.setNegativeButton(
            "Cancel",
            DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                closeDialog(
                    token,
                    false,
                    null
                )
            })
        builder.setOnCancelListener(DialogInterface.OnCancelListener { d: DialogInterface? ->
            closeDialog(
                token,
                false,
                null
            )
        })
        dialog.shown = builder.show()
    }

    /** Ends dialog `token` with the user's answer, or cancels it, and tells the host its calls' deadlines run again. */
    private fun closeDialog(token: Long, accept: Boolean, value: String?) {
        val dialog = dialogs.remove(token)
        if (dialog == null) return
        if (dialog.shown != null) dialog.shown!!.dismiss()
        dialog.page.dialog(false)
        dialog.answer(accept, value)
        // Sent after the current command batch, since a destroyView that closes it runs inside one.
        bar.post(Runnable {
            try {
                owner.send(
                    Bridge.event("jsDialogClosed").put("view", dialog.page.ref)
                        .put("token", token)
                )
            } catch (ignored: JSONException) { /* Unreachable for these values. */
            }
        })
    }

    /** The page navigated or is going away: its open dialogs are cancelled. */
    private fun closeDialogs(page: Views.Page) {
        page.reloadPrompt?.dismiss()
        val open: MutableList<Long?> = ArrayList<Long?>()
        for (entry in dialogs.entries) if (entry.value!!.page == page) open.add(entry.key)
        for (token in open) closeDialog(token!!, false, null)
    }

    /** Shows the foreground once its first frame with applet content is ready to draw. */
    fun revealForeground() {
        Perf.mark("uiReady")
        val page = foregroundPage()
        val web: WebView? = web(page)
        if (web == null) return
        web.postVisualStateCallback(
            (++visualState).toLong(),
            object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (pages.get(key(page!!.ref)) != page) return
                    foregroundReady = true
                    showForeground()
                    splash.hide()
                    Perf.mark("splashHidden")
                }
            })
    }

    /** A running flow's message; null ends it. Moksha shows the add flow's own; others get a dialog. */
    fun showProgress(message: String?) {
        if (settingsApp != null && settingsApp.progress(message) && message != null) return
        if (message == null) {
            if (progress != null) progress!!.dismiss()
            progress = null
            progressText = null
            return
        }
        if (progress != null) {
            progressText!!.setText(message)
            return
        }
        val row = LinearLayout(activity)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.setPadding(tokens.dp(24f), tokens.dp(20f), tokens.dp(24f), tokens.dp(8f))
        val spinner =
            CircularProgressIndicator(activity)
        spinner.setIndeterminate(true)
        spinner.setIndicatorColor(tokens.primary)
        row.addView(spinner, LinearLayout.LayoutParams(-2, -2))
        progressText = tokens.text(message, Tokens.Type.BODY_LARGE, tokens.onSurface)
        val textLayout = LinearLayout.LayoutParams(0, -2, 1f)
        textLayout.setMarginStart(tokens.dp(16f))
        row.addView(progressText, textLayout)
        progress = Brand.dialog(activity).setView(row).setCancelable(false)
            .setNegativeButton(
                "Cancel",
                DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                    progress = null
                    progressText = null
                    owner.send(Bridge.event("cancelFlow"))
                }).show()
    }

    /*
     * The add, review and install pages are Moksha pages. The Router hands them to the
     * manager window; an applet window that still gets one (no manager window exists) ends the
     * flow and opens Moksha, where the user starts it again.
      */
    fun showRepositoryApplets(command: JSONObject) {
        dismissProgress()
        if (settingsApp != null) settingsApp.repositoryApplets(command)
        else leaveFlow(true)
    }

    fun showImportReview(command: JSONObject) {
        dismissProgress()
        if (settingsApp != null) settingsApp.review(command)
        else leaveFlow(true)
    }

    fun showInstalled(command: JSONObject) {
        dismissProgress()
        if (settingsApp != null) settingsApp.installed(command)
        else leaveFlow(false)
    }

    /** An applet window got a flow page: it cancels the flow unless it already ended, and opens Moksha. */
    private fun leaveFlow(cancel: Boolean) {
        if (cancel) owner.send(Bridge.event("cancelFlow"))
        goHome()
    }

    private fun dismissProgress() {
        if (progress != null) progress!!.dismiss()
        progress = null
        progressText = null
    }

    fun showError(message: String?) {
        dismissProgress()
        erasingDone()
        if (settingsApp != null && settingsApp.error(message)) return
        show(
            Brand.dialog(activity).setTitle("Moksha").setMessage(message)
                .setPositiveButton("Close", null)
                .setOnDismissListener(DialogInterface.OnDismissListener { d: DialogInterface? -> leaveIfEmpty() })
        )
    }

    /** An applet window whose applet did not start has nothing to show after its message: Moksha opens instead. */
    private fun leaveIfEmpty() {
        if (!destroyed && window != null && appletId == null && ui.pages.top() == null) goHome()
    }

    /**
     * The host answers an erase with a message ("Data cleared", or an error), and a removal with
     * new launcher entries; Moksha stops showing the applet as erasing on either.
      */
    private fun erasingDone() {
        if (settingsApp == null) return
        settingsApp.data().erasingDone()
        settingsApp.refresh()
    }

    /** "Go to Home" in an applet window opens the Moksha list; the manager already shows it. */
    override fun goHome() {
        if (window == null) return
        try {
            activity.startActivity(Intent(activity, MainActivity::class.java))
        } catch (error: RuntimeException) {
            activity.moveTaskToBack(true)
        }
    }

    /**
     * Opens a Moksha page for an applet ("info" or "report") from the Moksha menu. An
     * applet window starts the manager with the request as extras; the manager window shows its
     * launcher and goes there itself.
      */
    private fun openSettings(page: String?, id: String?) {
        if (window == null) {
            if (settingsApp == null) return
            settingsApp.openLink(page, id)
            menu("home")
            return
        }
        val intent = Intent(
            activity,
            MainActivity::class.java
        ).putExtra(MainActivity.EXTRA_SETTINGS, page)
            .putExtra(MainActivity.EXTRA_SETTINGS_APPLET, id)
        try {
            activity.startActivity(intent)
        } catch (error: RuntimeException) {
            activity.moveTaskToBack(true)
        }
    }

    /** A deep link into Moksha the manager received; it shows once the launcher does. */
    fun openSettingsLink(page: String?, id: String?) {
        if (settingsApp != null) settingsApp.openLink(page, id)
    }

    /** Update checks from the Updates page answer with a short toast; anything else gets a dialog. */
    fun showInfo(title: String?, message: String?) {
        erasingDone()
        if (settingsApp != null && settingsApp.showsUpdates()) {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
            return
        }
        show(
            Brand.dialog(activity).setTitle(title).setMessage(message)
                .setPositiveButton("Close", null)
        )
    }

    /**
     * An applet that cannot open, an applet whose page stopped, or an import this version of Moksha cannot run.
     * `entry` is the applet's launcher entry; `details` is the host's text, used when the entry has no mismatches.
      */
    fun showStatus(kind: String, entry: JSONObject?, details: String?) {
        when (kind) {
            "rendererLost" -> notices.stopped(entry)
            "importReceived" -> notices.imported(entry, details)
            else -> notices.cantRun(entry, details)
        }
    }

    override fun openExternal(url: String?) {
        val intent = Handoff.intent(url)
        if (intent == null || !handOff(intent)) showError("No app can open " + url)
    }

    /**
     * Only the shown website downloads, since Android reports no tap for a download. The request
     * carries the site's cookies, so a signed-in file arrives instead of a sign-in page.
      */
    override fun download(
        page: Views.Page,
        url: String,
        userAgent: String?,
        disposition: String?,
        mimeType: String?
    ) {
        if (!mayUse(page, SitePolicy.DOWNLOAD)) return
        useGrant(page)
        // A window that only started a download has nothing to show.
        if (page == popup && page.tab.history().size == 0) bar.post(Runnable { if (page == popup) closePopup() })
        downloads.start(page, url, userAgent, disposition, mimeType)
    }

    /** The same policy as `download`, for a response the engine already holds; a refused one is closed. */
    override fun downloadResponse(
        page: Views.Page,
        url: String,
        body: InputStream,
        disposition: String?,
        mimeType: String?,
        length: Long
    ) {
        if (!mayUse(page, SitePolicy.DOWNLOAD)) {
            Downloads.close(body)
            return
        }
        useGrant(page)
        if (page == popup && page.tab.history().size == 0) bar.post(Runnable { if (page == popup) closePopup() })
        downloads.saveResponse(page, url, body, disposition, mimeType, length)
    }

    /** Downloads `url` with the page's cookies through DownloadManager; false when it couldn't start. */
    fun startDownload(
        page: Views.Page,
        url: String?,
        userAgent: String?,
        mimeType: String?,
        name: String?
    ): Boolean {
        return downloads.startDownload(page, url ?: return false, userAgent, mimeType, name ?: return false)
    }

    /**
     * Starts another app. Its activity, such as a browser or an app's own sign-in tab, gets a task
     * of its own instead of sitting on top of the applet's; the share chooser stays in the applet's.
      */
    override fun handOff(intent: Intent): Boolean {
        if (Intent.ACTION_CHOOSER != intent.getAction()) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            activity.startActivity(intent)
            return true
        } catch (error: RuntimeException) {
            // A page names the target: no app, or an activity that is not exported or needs a permission.
            return false
        }
    }

    /**
     * System Back: a fullscreen video, then the top Moksha page, then the popup's own history and
     * the popup itself. Returns whether the shell used it. The host does not track popup history,
     * so the popup's native goBack is enough.
      */
    fun back(): Boolean {
        if (closeCustomView()) return true
        if (ui.pages.back()) return true
        if (settingsApp != null && settingsApp.back()) return true
        if (popup == null) return false
        if (popup!!.tab.canGoBack()) popup!!.tab.goBack()
        else closePopup()
        return true
    }

    /** Removes the popup and shows its opener again. Returns whether one was open. */
    private fun closePopup(): Boolean {
        val page = popup
        if (page == null) return false
        popup = null
        closeCustomView()
        cancelPrompts()
        popupSheet.removeView(page.tab.view())
        popupSheet.setVisibility(View.GONE)
        page.destroy()
        owner.cancelInvalidFiles()
        if (revealedPage != null) {
            revealed.setVisibility(View.VISIBLE)
            revealedPage!!.tab.setRevealed(true)
            bar.setUrl(revealedPage!!.tab.url())
        } else {
            bar.setVisibility(View.GONE)
            MokshaMenu.tint(menu, tokens, false)
        }
        showForeground()
        return true
    }

    /** Closes a fullscreen video. Returns whether one was showing, so Back stays local to the shell. */
    fun closeCustomView(): Boolean {
        if (customView == null) return false
        val screen = customView
        removeCustomView()
        screen!!.exit()
        return true
    }

    /** The window is going away: every dialog it still shows closes with it. */
    fun destroy() {
        destroyed = true
        if (settingsApp != null) settingsApp.destroy()
        destroyAll()
        dismissProgress()
        for (dialog in dialogsShown) dialog.dismiss()
        dialogsShown.clear()
    }

    /** Shows `builder`'s dialog and keeps it, so `destroy` can close it. */
    private fun show(builder: MaterialAlertDialogBuilder): Dialog {
        dialogsShown.removeIf { dialog: Dialog? -> !dialog!!.isShowing() }
        val dialog: Dialog = builder.show()
        dialogsShown.add(dialog)
        return dialog
    }

    /** Ends the open applet's pages and the questions about them. */
    private fun destroyAll() {
        endGrants()
        finishMotion()
        downloads.destroy()
        if (featureDialog != null) {
            // Its dismiss listener runs later and asks no further question for this one.
            val dialog = featureDialog
            featureDialog = null
            dialog!!.dismiss()
        }
        closeCustomView()
        cancelPrompts()
        dropRevealed()
        owner.cancelInvalidFiles()
        clearForeground()
        for (page in pages.values) closeDialogs(page)
        for (page in pages.values) page.destroy()
        pages.clear()
        discarded.clear()
    }

    // -----------------------------------------------------------------------------------------
    // View reports
    override fun documentStarted(page: Views.Page, url: String?) {
        if (pages.get(key(page.ref)) != page) return
        if (page.isForeground()) {
            bars = null
            applySystemBars()
        }
        closeDialogs(page)
        endGrant(page, false)
        page.windowUntil = 0
        try {
            owner.send(
                Bridge.event("documentStarted").put("view", page.ref).put("url", url)
            )
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
    }

    override fun documentMessage(page: Views.Page, payload: String?) {
        if (pages.get(key(page.ref)) != page) return
        val trace = Perf.trace()
        if (trace && !page.bridgeTraced) {
            page.bridgeTraced = true
            Perf.mark(page.role + ".firstBridge")
        }
        if (trace) Trace.beginSection("moksha.shell.documentMessage")
        try {
            owner.send(
                Bridge.event("documentMessage").put("view", page.ref)
                    .put("payload", payload)
            )
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        } finally {
            if (trace) Trace.endSection()
        }
    }

    override fun contextNavigated(page: Views.Page, committed: Views.Committed) {
        if (pages.get(key(page.ref)) != page) return
        markOpened(activity, page.ref.optString("appletId"))
        if (page == revealedPage) bar.setUrl(committed.url)
        try {
            owner.send(
                Bridge.event("contextNavigated").put("view", page.ref)
                    .put("url", committed.url)
                    .put("index", committed.index).put("size", committed.size)
                    .put("canGoBack", committed.canGoBack())
                    .put("canGoForward", committed.canGoForward())
                    .put("sameDocument", committed.sameDocument).put("reload", committed.reload)
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    /** The dead WebView goes now; the host decides what the applet shows. A popup only closes. */
    override fun rendererGone(page: Views.Page) {
        if (page == popup) {
            closePopup()
            return
        }
        if (pages.get(key(page.ref)) != page) return
        pages.remove(key(page.ref))
        if (page.tab is WebViewPage && customView != null && customView!!.page == page) removeCustomView()
        closeDialogs(page)
        endGrant(page, false)
        downloads.drop(page)
        if (page == revealedPage) dropRevealed()
        else if (popup != null && popup!!.opener == page) closePopup()
        if (page.isForeground()) clearForeground()
        page.destroy()
        try {
            owner.send(
                Bridge.event("rendererGone").put("view", page.ref)
                    .put("reloadRequested", page.reloadRequested)
                    .put("sharedReload", page.sharedReload)
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    override fun showFullScreen(screen: Requests.FullScreen) {
        closeCustomView()
        customView = screen
        applySystemBars()
        screen.view.setBackgroundColor(Color.BLACK)
        // The page's view leaves the revealed container, so this one records a real touch on the
        // full-screen website, which lets its own Share button share once.
        customFrame = Views.Revealed(activity)
        customFrame!!.touched = Runnable { screen.page.touchedAt = SystemClock.uptimeMillis() }
        customFrame!!.addView(screen.view, FrameLayout.LayoutParams(-1, -1))
        root.addView(customFrame, FrameLayout.LayoutParams(-1, -1))
        // A hidden context's video plays over the applet, so its page runs as a shown one.
        if (screen.page != revealedPage) screen.page.applyActivity("awake")
    }

    override fun hideFullScreen() {
        if (customView == null) return
        removeCustomView()
    }

    private fun removeCustomView() {
        val page = customView!!.page
        customFrame!!.removeView(customView!!.view)
        root.removeView(customFrame)
        customFrame = null
        customView = null
        applySystemBars()
        // The page's level comes back a moment later, so a resting page still runs the exit's
        // fullscreenchange, which pauses its video and takes its full-screen styles away.
        bar.postDelayed(Runnable {
            if (destroyed || (customView != null && customView!!.page == page) || page == revealedPage || page.activity == null || pages.get(
                    key(page.ref)
                ) != page
            ) return@Runnable
            page.activity?.let(page::applyActivity)
        }, FULL_SCREEN_EXIT_MS)
    }

    override fun chooseFiles(page: Views.Page, request: Requests.FileRequest): Boolean {
        if (DebugLog.any) DebugLog.log(
            page.ref.optString("appletId"),
            "files.pick",
            "role",
            page.role
        )
        return owner.chooseFiles(
            request,
            BooleanSupplier { (page == popup || pages.get(key(page.ref)) == page) && mayShowUi(page) })
    }

    /**
     * The opener keeps running behind the sheet, so `window.opener.postMessage` still reaches it,
     * but it is no longer shown: its prompts and fullscreen video close and its capture stops. A
     * hidden opener's sheet shows over the applet with the website bar, and Done or Back returns
     * to the applet.
      */
    override fun openWindow(opener: Views.Page): Views.Page? {
        if (!mayOpenWindow(opener)) return null
        opener.windowUntil = 0
        endGrants()
        closePopup()
        closeCustomView()
        cancelPrompts()
        stopCapture(opener)
        popup = views.popup(opener)
        popupSheet.addView(popup!!.tab.view(), FrameLayout.LayoutParams(-1, -1))
        popupSheet.setVisibility(View.VISIBLE)
        revealed.setVisibility(View.GONE)
        opener.tab.setRevealed(false)
        popup!!.tab.setRevealed(true)
        owner.cancelInvalidFiles()
        if (opener != revealedPage) {
            bar.setTitle(appletName)
            bar.setReason(appletName, true, false)
            bar.setVisibility(View.VISIBLE)
            MokshaMenu.tint(menu, tokens, true)
        }
        bar.setUrl(popup!!.tab.url())
        showForeground()
        return popup
    }

    /** The revealed context, or a hidden one that used its window grant in the last `SitePolicy.GRANT_MS`. */
    private fun mayOpenWindow(opener: Views.Page): Boolean {
        return opener == revealedPage || (opener.isContext() && SystemClock.uptimeMillis() < opener.windowUntil)
    }

    /** A tapped link asks for a new window; the host decides where it goes. */
    override fun windowRequested(page: Views.Page, url: String?) {
        if (!mayOpenWindow(page)) return
        try {
            owner.send(
                Bridge.event("windowRequested").put("view", page.ref).put("url", url)
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    /**
     * No applet uses the link's website: it opens in a popup sheet over the context that asked,
     * in the same sign-in. A context the user has since left gets no sheet.
      */
    fun showWindow(ref: JSONObject, url: String) {
        val page = pages.get(key(ref))
        if (page == null) return
        val window = openWindow(page)
        if (window != null) window.tab.load(url)
    }

    /** `window.close()` arrives inside the popup's own callback, so the view goes after it returns. */
    override fun closeWindow(page: Views.Page?) {
        bar.post(Runnable { if (page == popup) closePopup() })
    }

    override fun popupNavigated(page: Views.Page?, url: String?) {
        if (page == popup) bar.setUrl(url)
    }

    /** One website question: the dialog, then Android's own request. Answers once. */
    private inner class Asking(val result: Consumer<MutableSet<String?>?>) {
        var dialog: Dialog? = null
        var done: Boolean = false

        fun finish(allowed: MutableSet<String?>?) {
            if (done) return
            done = true
            if (asking == this) asking = null
            if (dialog != null) dialog!!.dismiss()
            result.accept(allowed)
        }
    }

    /**
     * Moksha asks once per site and remembers the answer in `SiteGrants`; Android then asks for
     * its own permission if Moksha doesn't hold it yet. A refusal at either step refuses the site.
     * The Moksha dialog names only the permissions the site has not been answered for, and its
     * answer leaves the earlier ones as they were.
      */
    override fun askSite(
        page: Views.Page,
        origin: String,
        permissions: MutableList<String>,
        allowed: Consumer<MutableSet<String?>?>
    ) {
        cancelPrompts()
        val grants = page.site.grants()
        // A blocked permission stays blocked; the site still gets the others it asked for.
        val open: MutableList<String> = ArrayList<String>()
        val fresh: MutableList<String> = ArrayList<String>()
        for (permission in permissions) {
            val grant = grants.get(origin, permission)
            if (java.lang.Boolean.FALSE == grant) continue
            open.add(permission)
            if (grant == null) fresh.add(permission)
        }
        if (open.isEmpty()) {
            allowed.accept(mutableSetOf<String?>())
            return
        }
        val ask: Asking = Asking(allowed)
        asking = ask
        if (fresh.isEmpty()) {
            askAndroid(ask, grants, origin, open)
            return
        }
        val earlier: MutableList<String> = ArrayList<String>(open)
        earlier.removeAll(fresh)
        ask.dialog = Brand.dialog(activity)
            .setTitle(Ui.host(origin) + " wants to use your " + permissionNames(fresh))
            .setMessage("Only while you're looking at it. You can reset this in Settings, Sites & sign-ins.")
            .setPositiveButton(
                "Allow",
                DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                    for (permission in fresh) grants.set(origin, permission, true)
                    askAndroid(ask, grants, origin, open)
                })
            .setNegativeButton(
                "Don't allow",
                DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                    for (permission in fresh) grants.set(origin, permission, false)
                    if (earlier.isEmpty()) ask.finish(mutableSetOf<String?>())
                    else askAndroid(ask, grants, origin, earlier)
                })
            .setOnCancelListener(DialogInterface.OnCancelListener { d: DialogInterface? ->
                ask.finish(
                    mutableSetOf<String?>()
                )
            })
            .show()
    }

    /**
     * Android's own request. A permission Android refuses loses its Moksha grant too, so the
     * site asks in Moksha again instead of showing an allowed grant that has no effect. When
     * Android refuses for good, it no longer asks, so Moksha points to Android's settings. An
     * interrupted request refuses this time and keeps the grants. A question already cancelled,
     * because the user left the website, ignores Android's late answer.
      */
    private fun askAndroid(
        ask: Asking,
        grants: SiteGrants,
        origin: String,
        permissions: MutableList<String>
    ) {
        val android: MutableList<String?> = ArrayList<String?>()
        for (permission in permissions) for (name in androidPermissions(permission)) android.add(
            name
        )
        owner.requestPermissions(
            android.filterNotNull().toTypedArray(),
            Consumer { granted: MutableSet<String>? ->
                if (ask.done) return@Consumer
                if (granted == null) {
                    ask.finish(mutableSetOf<String?>())
                    return@Consumer
                }
                val allowed: MutableSet<String?> = LinkedHashSet<String?>()
                val blocked: MutableList<String> = ArrayList<String>()
                for (permission in permissions) {
                    for (name in androidPermissions(permission)) if (granted.contains(name)) {
                        allowed.add(permission)
                        break
                    }
                    if (allowed.contains(permission)) continue
                    grants.forget(origin, permission)
                    if (refusedForGood(permission)) blocked.add(permission)
                }
                ask.finish(allowed)
                if (!blocked.isEmpty()) showAndroidSettings(blocked)
            })
    }

    /** Android refuses without asking once the user denied a permission twice or chose "Don't ask again". */
    private fun refusedForGood(permission: String): Boolean {
        for (name in androidPermissions(permission)) {
            if (activity.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) return false
            if (activity.shouldShowRequestPermissionRationale(name)) return false
        }
        return true
    }

    private fun showAndroidSettings(permissions: MutableList<String>) {
        show(
            Brand.dialog(activity)
                .setTitle(
                    "Android blocks " + appName() + " from using your " + permissionNames(
                        permissions
                    )
                )
                .setMessage("Allow it for " + appName() + " in Android's settings, under Permissions.")
                .setPositiveButton(
                    "Open settings",
                    DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                        openSettings(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", activity.getPackageName(), null)
                            )
                        )
                    })
                .setNegativeButton("Not now", null)
        )
    }

    override fun cancelAsk() {
        if (asking != null) asking!!.finish(mutableSetOf<String?>())
    }

    /** Website prompts belong to the shown website; covering or closing it answers them with a refusal. */
    private fun cancelPrompts() {
        cancelAsk()
        val cancel = cancelAuth
        cancelAuth = null
        if (cancel != null) cancel.run()
    }

    /**
     * A context's JavaScript dialog pauses checks until the user answers.
     * The host only learns that it is open, so the page's calls stop using up their budget.
      */
    override fun jsDialog(
        page: Views.Page,
        kind: String?,
        message: String?,
        defaultValue: String?,
        result: Requests.DialogResult
    ) {
        if (pages.get(key(page.ref)) != page) {
            result.cancel()
            return
        }
        val token: Long = ++nextDialog
        val dialog = PendingDialog(page, kind, message, defaultValue, result)
        page.dialog(true)
        dialogs.put(token, dialog)
        try {
            owner.send(Bridge.event("jsDialog").put("view", page.ref).put("token", token))
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
        showDialog(token, dialog)
    }

    /** A server's own sign-in prompt. Moksha passes the answer on and saves nothing. */
    override fun httpAuth(
        page: Views.Page?,
        handler: Requests.AuthRequest,
        host: String?,
        realm: String?
    ) {
        cancelPrompts()
        val form = LinearLayout(activity)
        form.setOrientation(LinearLayout.VERTICAL)
        form.setPadding(tokens.dp(24f), tokens.dp(8f), tokens.dp(24f), 0)
        val user =
            authField("Username", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL)
        val password = authField(
            "Password",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        form.addView(user, LinearLayout.LayoutParams(-1, -2))
        val below = LinearLayout.LayoutParams(-1, -2)
        below.topMargin = tokens.dp(12f)
        form.addView(password, below)
        val answered = booleanArrayOf(false)
        val cancel = Runnable {
            if (!answered[0]) {
                answered[0] = true
                handler.cancel()
            }
        }
        val dialog: Dialog = Brand.dialog(activity)
            .setTitle("Sign in to " + host)
            .setMessage(if (realm == null || realm.isEmpty()) "The website asks for a username and password." else "The website says: " + realm)
            .setView(form)
            .setPositiveButton(
                "Sign in",
                DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                    cancelAuth = null
                    if (answered[0]) return@OnClickListener
                    answered[0] = true
                    handler.proceed(user.getText().toString(), password.getText().toString())
                })
            .setNegativeButton(
                "Cancel",
                DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                    cancelAuth = null
                    cancel.run()
                })
            .setOnCancelListener(DialogInterface.OnCancelListener { d: DialogInterface? ->
                cancelAuth = null
                cancel.run()
            })
            .show()
        cancelAuth = Runnable {
            dialog.dismiss()
            cancel.run()
        }
    }

    private fun authField(hint: String?, inputType: Int): EditText {
        val field = EditText(activity)
        field.setHint(hint)
        field.setSingleLine(true)
        field.setInputType(inputType)
        tokens.style(field, Tokens.Type.BODY_LARGE, tokens.onSurface)
        field.setHintTextColor(tokens.onSurfaceVariant)
        field.setPadding(tokens.dp(14f), tokens.dp(12f), tokens.dp(14f), tokens.dp(12f))
        field.setBackground(tokens.outlined(tokens.surface, tokens.outline, 12f, false))
        return field
    }

    /**
     * The system changed the font size or switched between light and dark. The activity keeps
     * running (the manifest handles `uiMode` and `fontScale`), so the applet and its pages survive;
     * website pages take the new text zoom and the native views the new colors.
      */
    fun appearanceChanged() {
        // The font size can change without the appearance; website pages rescale either way.
        GeckoEngine.configurationChanged(activity.getResources().getConfiguration())
        for (page in pages.values) page.tab.configurationChanged()
        if (popup != null) popup!!.tab.configurationChanged()
        if (settingsApp != null) settingsApp.configurationChanged()
        followTheme()
    }

    /** Colors follow the Moksha theme, not the system: restyle when another window changed it. */
    fun followTheme() {
        if (tokens.theme != Brand.theme()) restyle()
    }

    /** The person picked another Moksha theme in Settings: every native view takes its colors. */
    override fun themeChanged() {
        restyle()
        if (settingsApp != null) settingsApp.rebuild()
    }

    private fun restyle() {
        // The activity's Material theme takes the new Moksha theme, so widgets and dialogs built from it match.
        activity.getTheme().applyStyle(Brand.style(), true)
        tokens = Tokens(activity)
        ui.tokens = tokens
        root.setBackgroundColor(if (settingsApp != null) Brand.PAGE else tokens.surface)
        barrier.setBackgroundColor(tokens.surface)
        revealed.setBackgroundColor(tokens.surface)
        popupSheet.setBackgroundColor(tokens.surface)
        splash.restyle(tokens)
        bar.restyle(tokens)
        MokshaMenu.tint(menu, tokens, revealedPage != null)
        applySystemBars()
        ui.pages.rebuildAll()
    }

    // -----------------------------------------------------------------------------------------
    // Ui.Actions
    /** Opens an applet, or the offline notice when it can't work without a connection (see `opensNow`). */
    override fun openApplet(id: String?) {
        if (id == null) return
        if (!opensNow(activity, id)) {
            notices.offline(id)
            return
        }
        try {
            owner.send(Bridge.event("openApplet").put("appletId", id))
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
    }

    /**
     * Opens a website link in the applet the user picked, or asks the host which applets use its
     * site when `appletId` is null. `external` marks a link another app shared, so a Back that
     * leaves the applet returns to that app.
      */
    fun openUrl(url: String?, appletId: String?, external: Boolean) {
        if (appletId != null && !opensNow(activity, appletId)) {
            notices.offline(appletId)
            return
        }
        try {
            owner.send(
                Bridge.event("openUrl").put("url", url)
                    .put("appletId", if (appletId == null) JSONObject.NULL else appletId)
                    .put("external", external)
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    /**
     * Every opened link asks first: one "Open in" choice per applet that uses its website, then
     * "Create a new applet". The list has only the second choice when no applet uses the site.
     * Cancel returns to the app that shared the link.
      */
    fun chooseApplet(url: String?, applets: JSONArray, external: Boolean) {
        if (settingsApp != null) {
            chooseAppletSheet(url, applets, external)
            return
        }
        val count = applets.length()
        val choices = arrayOfNulls<String>(count + 1)
        val ids = arrayOfNulls<String>(count)
        for (i in 0..<count) {
            val entry = applets.optJSONObject(i)
            ids[i] = if (entry == null) "" else entry.optString("appletId")
            choices[i] =
                "Open in " + (if (entry == null) ids[i] else entry.optString("name", ids[i].orEmpty()))
        }
        choices[count] = "Create a new applet"
        show(
            Brand.dialog(activity)
                .setTitle(linkTitle(url))
                .setItems(
                    choices,
                    DialogInterface.OnClickListener { d: DialogInterface?, which: Int ->
                        if (which < count) openUrl(url, ids[which], external)
                        else ui.pages.push(
                            CreateApplet.TAG,
                            Supplier { CreateApplet.page(ui, url) },
                            null,
                            false
                        )
                    })
                .setNegativeButton(
                    "Cancel",
                    DialogInterface.OnClickListener { d: DialogInterface?, which: Int ->
                        leaveFor(external)
                    })
                .setOnCancelListener(DialogInterface.OnCancelListener { d: DialogInterface? ->
                    leaveFor(
                        external
                    )
                })
        )
    }

    /** The link chooser as a Moksha action sheet: the applets for its website, then "Create a new applet". */
    private fun chooseAppletSheet(url: String?, applets: JSONArray, external: Boolean) {
        val items: MutableList<Sheets.Item> = ArrayList<Sheets.Item>()
        val repository: String? = repositoryOf(url)
        if (repository != null) {
            items.add(
                Sheets.Item(
                    R.drawable.ns_download_circle,
                    "Add applets from " + repository.replaceFirst("^gitlab:".toRegex(), ""),
                    false,
                    Runnable {
                        ui.pages.clear()
                        settingsApp!!.addFromRepository(repository)
                    })
            )
        }
        for (i in 0..<applets.length()) {
            val entry = applets.optJSONObject(i)
            val id = if (entry == null) "" else entry.optString("appletId")
            val name = if (entry == null) id else entry.optString("name", id)
            items.add(
                Sheets.Item(
                    R.drawable.ns_external,
                    "Open in " + name,
                    false,
                    Runnable { openUrl(url, id, external) })
            )
        }
        items.add(
            Sheets.Item(
                R.drawable.ns_plus, "Create a new applet", false,
                Runnable {
                    ui.pages.push(
                        CreateApplet.TAG,
                        Supplier { CreateApplet.page(ui, url) },
                        null,
                        false
                    )
                })
        )
        Sheets.actions(settingsApp!!.context(), linkTitle(url), items)
            .setOnCancelListener(DialogInterface.OnCancelListener { d: DialogInterface? ->
                leaveFor(external)
            })
    }

    /** "Use another version" from a notice: the versions of the applet's repository, in Moksha. */
    private fun changeVersion(entry: JSONObject) {
        if (settingsApp == null) {
            openSettings(MainActivity.SETTINGS_VERSION, entry.optString("appletId"))
            return
        }
        ui.pages.clear()
        settingsApp.changeVersion(entry)
    }

    /** A cancelled chooser for a link another app shared returns to that app, as Back would. */
    private fun leaveFor(external: Boolean) {
        if (external) activity.moveTaskToBack(true)
    }

    /** Sends an event that starts or continues a repository flow, whose pages come back here. */
    private fun flowEvent(event: JSONObject?) {
        MokshaApp.runtime(activity).router.flowStarted(this)
        owner.send(requireNotNull(event))
    }

    override fun addFromRepository(input: String?) {
        try {
            flowEvent(
                Bridge.event("addFromRepository").put("input", input)
                    .put("credentials", Fetcher.credentials())
            )
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
    }

    override fun pickFile() {
        owner.pickAppletFile()
    }

    override fun pickFolder() {
        owner.pickAppletFolder()
    }

    /** A zip or folder with several applets: which one to review. `cancelled` runs when the user picks none. */
    fun chooseApplet(labels: List<String?>, chosen: IntConsumer, cancelled: Runnable) {
        val context = if (settingsApp != null) settingsApp.context() else Brand.themed(activity)
        val picked = booleanArrayOf(false)
        val items: MutableList<Sheets.Item> = ArrayList<Sheets.Item>()
        for (i in labels.indices) {
            val index = i
            items.add(Sheets.Item(R.drawable.ns_file, labels.get(i), false, Runnable {
                picked[0] = true
                chosen.accept(index)
            }))
        }
        Sheets.actions(context, "Choose an applet", items)
            .setOnDismissListener(DialogInterface.OnDismissListener { d: DialogInterface? -> if (!picked[0]) cancelled.run() })
    }

    override fun chooseCandidate(id: String?, version: String?) {
        try {
            flowEvent(
                Bridge.event("chooseCandidate").put("appletId", id)
                    .put("version", if (version == null) JSONObject.NULL else version)
            )
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
    }

    override fun cancelFlow() {
        owner.send(Bridge.event("cancelFlow"))
    }

    override fun reviewDecision(reviewId: String?, accept: Boolean, replace: String?) {
        try {
            flowEvent(
                Bridge.event("reviewDecision").put("reviewId", reviewId)
                    .put("accept", accept)
                    .put("replace", if (replace == null) JSONObject.NULL else replace)
            )
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    override fun checkUpdates(id: String?, manual: Boolean) {
        try {
            val event = Bridge.event("checkUpdates")
                .put("appletId", if (id == null) JSONObject.NULL else id).put("manual", manual)
                .put("credentials", Fetcher.credentials())
            if (manual) flowEvent(event)
            else owner.send(requireNotNull(event))
        } catch (ignored: JSONException) { /* Unreachable for these values. */
        }
    }

    override fun removeApplet(id: String?) {
        appletEvent("removeApplet", id)
    }

    override fun clearData(id: String?) {
        DebugLog.forget(activity, id)
        appletEvent("clearData", id)
    }

    override fun keepVersion(id: String?) {
        appletEvent("keepVersion", id)
    }

    override fun websiteDataRemoved() {
        owner.send(Bridge.event("websiteDataRemoved"))
    }

    override fun menu(action: String?) {
        try {
            owner.send(MokshaRuntime.windowEvent("menu", window).put("action", action))
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
    }

    override fun connections(): Connections.Store {
        return owner.connections()
    }

    override fun sites(): SiteData {
        return sites
    }

    fun preconnect(id: String, origin: String) {
        if (GeckoEngine.ID == engine(state, id)) return
        try {
            if (canPreconnect()) {
                (sitesFor(id) as WebViewSites).preconnect(origin)
                Perf.mark("preconnect")
            } else {
                Perf.mark("preconnectUnsupported")
            }
        } catch (unavailable: RuntimeException) {
            // A failed hint must never interrupt a normal load.
            Perf.mark("preconnectFailed")
        }
    }

    private fun uiSites(): SiteData {
        if (uiSites == null) uiSites = ui(activity, !Perf.uiProfileOff())
        return uiSites!!
    }

    private fun profileName(appletId: String): String? {
        return profileName(state, appletId)
    }

    /**
     * The applet's own profile when it keeps a separate sign-in, otherwise the shared one, in the
     * engine the applet runs its websites in.
      */
    override fun sitesFor(appletId: String?): SiteData {
        if (appletId == null) return sites
        val gecko = GeckoEngine.ID == engine(state, appletId)
        val separate = separateSignIn(appletId)
        if (!gecko && !separate) return sites
        // Another window may have switched the applet to a new profile or engine, so the cached one must match.
        val name = if (separate) profileName(appletId) else null
        val key = (if (gecko) GeckoEngine.ID else WebViewSites.ENGINE) + ":" + appletId
        var cached = profiles.get(key)
        if (cached == null || name != null && name != cached.profile || name == null && !cached.isDefault()) {
            cached = sites(activity, gecko, name)
            profiles.put(key, cached)
        }
        return cached
    }

    override fun engine(appletId: String?): String {
        if (appletId == null) return WebViewSites.ENGINE
        return engine(state, appletId)
    }

    override fun warmEngine(appletId: String?) {
        warmEngine(activity, appletId, "touch")
    }

    /**
     * Moves the applet's websites to the other engine. Each engine keeps its own sign-ins, so the
     * applet starts signed out there and finds its old sign-ins again when it comes back. An open
     * applet reopens, as it does when its sign-in changes.
      */
    override fun setEngine(appletId: String?, engine: String?) {
        if (appletId == null) return
        if (engine == null) return
        if (engine == engine(appletId)) return
        if (GeckoEngine.ID == engine) state.edit().putString(engineKey(appletId), engine)
            .putBoolean(
                geckoUsedKey(appletId), true
            ).apply()
        else state.edit().remove(engineKey(appletId)).apply()
        forgetProfile(appletId)
        try {
            owner.send(
                MokshaRuntime.windowEvent("menu", appletId).put("action", "reload")
            )
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
        ui.pages.refresh()
    }

    /** True between the window's resume and pause. */
    private var inFront = false

    /** A paused split-screen window stays visible until onStop. */
    private var visible = false

    /** The open engine-switch question, or null. */
    private var featureDialog: Dialog? = null

    override fun featureNeeded(page: Views.Page, feature: EngineFeatures.Feature) {
        featureNeeded(activity, page.ref.optString("appletId"), feature)
        askWaitingFeature()
    }

    fun visibilityChanged(visible: Boolean) {
        this.visible = visible
    }

    override fun windowVisible(): Boolean {
        return visible
    }

    override fun beginActivation(page: Views.Page): (Boolean) -> Boolean {
        val finish = actions.beginActivation()
        return { clicked -> finish(clicked && acceptsActivation(page)) }
    }

    override fun activated(page: Views.Page) {
        if (acceptsActivation(page)) actions.tapped()
    }

    override fun acceptsActivation(page: Views.Page): Boolean =
        page === foregroundPage() && acceptsUserAction()

    fun acceptsUserAction(): Boolean =
        !destroyed && inFront && foregroundReady && revealedPage == null && motionEnd == null &&
            popup == null && customView == null && ui.pages.top() == null && activity.hasWindowFocus()

    override fun windowInFront(): Boolean {
        return inFront
    }

    override fun presentsWebsite(page: Views.Page?): Boolean {
        return page == revealedPage || (customView != null && customView!!.page == page)
    }

    fun frontChanged(front: Boolean) {
        inFront = front
        if (!front) actions.cancelActivation()
        // Revealed and full-screen pages skip setActivity. The host ignores hang reports
        // while suspended, so end the old check even if the page stays revealed.
        for (page in pages.values) {
            page.probe?.windowChanged()
        }
        applySystemBars()
        if (DebugLog.any) DebugLog.log(appletId, "window.front", "front", front)
        bar.removeCallbacks(restSoon)
        bar.removeCallbacks(wakeAgain)
        if (front) wakeForeground()
        else if (!Perf.activityOff()) bar.postDelayed(restSoon, FOREGROUND_PAUSE_MS)
        askWaitingFeature()
    }

    /** Asks about the first feature the applet in front is waiting on, one question at a time. */
    fun askWaitingFeature() {
        if (!inFront || appletId == null || featureDialog != null || activity.isFinishing()) return
        for (waiting in featuresWaiting.entries) {
            if (waiting.key != Companion.featureKey(appletId, waiting.value!!)) continue
            featuresWaiting.remove(waiting.key)
            val to = EngineFeatures.switchTarget(waiting.value ?: return, engine(appletId!!))
            if (to == null) {
                askWaitingFeature()
                return
            }
            featuresAsked.add(waiting.key)
            askSwitch(appletId!!, appletName, waiting.value!!, to, true)
            return
        }
    }

    /** Applet info's "Needs GeckoView on this phone" row: the user asked, so it always shows. */
    override fun offerSeparateSignIn(id: String?) {
        if (id == null) return
        val entry = ui.entry(id)
        val to = EngineFeatures.switchTarget(EngineFeatures.Feature.SEPARATE_SIGN_IN, engine(id))
        if (entry == null || to == null || featureDialog != null) return
        askSwitch(id, entry.optString("name"), EngineFeatures.Feature.SEPARATE_SIGN_IN, to, false)
    }

    private fun askSwitch(
        id: String,
        name: String?,
        feature: EngineFeatures.Feature,
        to: String,
        offerQuiet: Boolean
    ) {
        val gecko = GeckoEngine.ID == to
        val from = if (gecko) "WebView" else "GeckoView"
        val target = if (gecko) "GeckoView" else "Android WebView"
        val title = if (feature == EngineFeatures.Feature.SEPARATE_SIGN_IN)
            "A separate sign-in needs GeckoView on this phone"
        else
            feature.title + " doesn't work in " + from
        val builder = Brand.dialog(activity).setTitle(title)
            .setMessage("Run " + name + " in " + target + " instead? You will need to sign in to its websites again.")
        var quiet: MaterialCheckBox? = null
        if (offerQuiet) {
            quiet = MaterialCheckBox(activity)
            quiet.setText("Don't ask again for this applet")
            val box = FrameLayout(activity)
            box.setPadding(tokens.dp(20f), tokens.dp(8f), tokens.dp(24f), 0)
            box.addView(quiet)
            builder.setView(box)
        }
        val remember = quiet
        featureDialog = builder
            .setNegativeButton("Not now", null)
            .setPositiveButton(
                "Switch to " + target,
                DialogInterface.OnClickListener { dialog: DialogInterface?, which: Int ->
                    setEngine(
                        id,
                        to
                    )
                })
            .setOnDismissListener(DialogInterface.OnDismissListener { dialog: DialogInterface? ->
                if (remember != null && remember.isChecked()) state.edit().putBoolean(
                    engineAskKey(id, feature), true
                ).apply()
                // `destroyAll` already let go of it, and the next applet asks its own questions.
                if (featureDialog !== dialog) return@OnDismissListener
                featureDialog = null
                askWaitingFeature()
            })
            .show()
    }

    override fun addToHomeScreen(appletId: String?) {
        MokshaApp.runtime(activity).shortcuts.pin(
            activity, ui.entry(appletId),
            Runnable {
                showInfo(
                    "Add to home screen",
                    "Your launcher can't add icons. Open the applet from " + appName() + "."
                )
            })
    }

    // -----------------------------------------------------------------------------------------
    // Notifications
    override fun notificationsOn(appletId: String?): Boolean {
        return MokshaApp.runtime(activity).notifications.on(appletId)
    }

    /**
     * Android 13+ asks the user first. When Android refuses for good, or notifications are off
     * for the whole app, Moksha points to Android's notification settings.
      */
    override fun setNotificationsOn(appletId: String?, on: Boolean, result: Consumer<Boolean?>?) {
        if (appletId == null) return
        if (result == null) return
        val notifications = MokshaApp.runtime(activity).notifications
        val entry = ui.entry(appletId)
        if (!on || entry == null) {
            notifications.turnOff(appletId)
            result.accept(false)
            return
        }
        if (Build.VERSION.SDK_INT < 33) {
            turnOnNotifications(entry, result)
            return
        }
        val permission = Manifest.permission.POST_NOTIFICATIONS
        owner.requestPermissions(
            arrayOf<String>(permission),
            Consumer { granted: MutableSet<String>? ->
                if (granted != null && granted.contains(permission)) {
                    turnOnNotifications(entry, result)
                    return@Consumer
                }
                result.accept(false)
                if (granted != null && !activity.shouldShowRequestPermissionRationale(permission)) showNotificationSettings(
                    entry.optString("name")
                )
            })
    }

    private fun turnOnNotifications(entry: JSONObject, result: Consumer<Boolean?>) {
        MokshaApp.runtime(activity).notifications.turnOn(entry)
        result.accept(true)
        if (!NotificationManagerCompat.from(activity)
                .areNotificationsEnabled()
        ) showNotificationSettings(entry.optString("name"))
    }

    /** The launcher label (Moksha, or Moksha Dev), as Android's own settings show it. */
    private fun appName(): String {
        return activity.getString(R.string.app_name)
    }

    private fun showNotificationSettings(name: String?) {
        show(
            Brand.dialog(activity)
                .setTitle("Android blocks notifications from " + appName())
                .setMessage("Allow them for " + appName() + " in Android's settings, so " + name + " can notify you.")
                .setPositiveButton(
                    "Open settings",
                    DialogInterface.OnClickListener { d: DialogInterface?, w: Int ->
                        openSettings(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName())
                        )
                    })
                .setNegativeButton("Not now", null)
        )
    }

    /** Some phones, such as restricted profiles and some vendor builds, lack a settings screen. */
    private fun openSettings(intent: Intent?) {
        try {
            activity.startActivity(intent)
        } catch (error: RuntimeException) {
            showError("This phone has no settings screen for that. Open Android's settings for " + appName() + " yourself.")
        }
    }

    override fun separateSignInAvailable(): Boolean {
        return profilesSupported()
    }

    override fun separateSignIn(appletId: String?): Boolean {
        if (appletId == null) return false
        return (profilesSupported() || GeckoEngine.ID == engine(
            state,
            appletId
        )) && state.getBoolean(
            profileKey(appletId), false
        )
    }

    /**
     * Turning it on starts the applet signed out in a new profile; turning it off returns it to the
     * shared sign-in and deletes its profile once no WebView uses it. An open applet reopens.
      */
    override fun setSeparateSignIn(appletId: String?, on: Boolean) {
        if (appletId == null) return
        if (on == separateSignIn(appletId)) return
        val pending: MutableSet<String?> =
            LinkedHashSet<String?>(state.getStringSet(DELETE_PROFILES, mutableSetOf<String?>()))
        if (on) {
            val name = "applet-" + appletId + "-" + System.currentTimeMillis().toString(36)
            state.edit().putBoolean(profileKey(appletId), true)
                .putString(profileNameKey(appletId), name).apply()
        } else {
            queueDeletion(state, appletId, pending)
            state.edit().remove(profileKey(appletId)).remove(profileNameKey(appletId)).putStringSet(
                DELETE_PROFILES, pending
            ).apply()
        }
        forgetProfile(appletId)
        // Kept page values may show the other sign-in's account.
        appletEvent("websiteDataRemoved", appletId)
        // The applet restarts in its new sign-in wherever it runs; the host ignores this for an applet that is not running.
        try {
            owner.send(
                MokshaRuntime.windowEvent("menu", appletId).put("action", "reload")
            )
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
        ui.pages.refresh()
    }

    /**
     * A new applet starts in its own profile. It has not run yet, so unlike `setSeparateSignIn`
     * there are no kept page values to forget and nothing to reload.
      */
    override fun startSeparateSignIn(appletId: String?) {
        if (appletId == null) return
        if (separateSignIn(appletId) || !profilesSupported()) return
        val name = "applet-" + appletId + "-" + System.currentTimeMillis().toString(36)
        state.edit().putBoolean(profileKey(appletId), true)
            .putString(profileNameKey(appletId), name).apply()
    }

    // -----------------------------------------------------------------------------------------
    // Debug log
    override fun debugLog(appletId: String?): Boolean {
        return DebugLog.on(appletId)
    }

    /** The applet restarts so its pages log, or stop logging, from their first event. */
    override fun setDebugLog(appletId: String?, on: Boolean) {
        if (on == DebugLog.on(appletId)) return
        DebugLog.set(activity, appletId, on)
        try {
            owner.send(
                MokshaRuntime.windowEvent("menu", appletId).put("action", "reload")
            )
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
        ui.pages.refresh()
    }

    override fun debugLogExists(appletId: String?): Boolean {
        return DebugLog.exists(appletId)
    }

    override fun shareDebugLog(appletId: String?) {
        appletEvent("exportLog", appletId)
    }

    /**
     * The host exports the log as for sharing, and the router saves its answer to Downloads.
     * Android 8 and 9 write the public folder only with the storage permission, asked here first.
      */
    override fun saveDebugLog(appletId: String?) {
        if (appletId == null) return
        if (Build.VERSION.SDK_INT >= 29) {
            exportToDownloads(appletId)
            return
        }
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            exportToDownloads(appletId)
            return
        }
        owner.requestPermissions(
            arrayOf<String>(permission),
            Consumer { granted: MutableSet<String>? ->
                if (granted == null || destroyed || activity.isFinishing) return@Consumer
                if (granted.contains(permission)) exportToDownloads(appletId)
                else Toast.makeText(
                    activity,
                    appName() + " needs storage access to save to Downloads",
                    Toast.LENGTH_SHORT
                ).show()
            })
    }

    private fun exportToDownloads(appletId: String) {
        MokshaApp.runtime(activity).router.saveNextExport(appletId)
        appletEvent("exportLog", appletId)
    }

    /** The host deletes the files on its log thread and answers `logDeleted`, which refreshes the page. */
    override fun deleteDebugLog(appletId: String?) {
        appletEvent("deleteLog", appletId)
    }

    /** Rebuilds the open settings pages after something they show changed outside this window. */
    fun refreshPages() {
        if (!destroyed) ui.pages.refresh()
    }

    /** Clears WebView's in-memory cache through one of this window's WebView pages; false when it has none. */
    fun trimWebCache(): Boolean {
        if (destroyed) return false
        for (page in pages.values) {
            if (page.tab is WebViewPage) {
                (page.tab as WebViewPage).web.clearCache(false)
                return true
            }
        }
        return false
    }

    override fun hiddenInRecents(appletId: String?): Boolean {
        if (appletId == null) return false
        return state.getBoolean(privacyKey(appletId), false)
    }

    override fun setHiddenInRecents(appletId: String?, on: Boolean) {
        if (appletId == null) return
        if (on) state.edit().putBoolean(privacyKey(appletId), true).apply()
        else state.edit().remove(privacyKey(appletId)).apply()
        owner.privacyChanged(appletId)
    }

    /** This window lets go of a removed or erased applet's profile. */
    fun forgetProfile(appletId: String?) {
        profiles.remove(WebViewSites.ENGINE + ":" + appletId)
        profiles.remove(GeckoEngine.ID + ":" + appletId)
    }

    /** Deletes the profiles waiting for deletion; one a page still holds waits for the next launcher. */
    private fun deleteProfiles() {
        val pending: MutableSet<String?> =
            LinkedHashSet<String?>(state.getStringSet(DELETE_PROFILES, mutableSetOf<String?>()))
        if (pending.isEmpty()) return
        pending.removeIf { entry -> entry == null || deleteProfile(entry) }
        state.edit().putStringSet(DELETE_PROFILES, pending).apply()
    }

    /** Returns whether the entry's profile is gone. An engine this build does not run keeps its entry. */
    private fun deleteProfile(entry: String): Boolean {
        val prefix = WebViewSites.ENGINE + ":"
        if (entry.startsWith(prefix)) return delete(activity, entry.substring(prefix.length))
        val gecko = GeckoEngine.ID + ":"
        if (entry.startsWith(gecko)) return GeckoSites.delete(
            activity,
            entry.substring(gecko.length)
        )
        if (entry.matches("[a-z]+:.*".toRegex())) return false
        return delete(activity, entry)
    }

    override fun storageSize(result: LongConsumer?) {
        result?.let(owner::storageSize)
    }

    override fun inAppDrawer(appletId: String?): Boolean {
        return MokshaApp.runtime(activity).drawer.has(appletId)
    }

    override fun pinnedToHome(appletId: String?): Boolean {
        return Shortcuts.pinned(activity, appletId)
    }

    override fun openConnections(appletId: String?) {
        connections.open(appletId)
    }

    override fun openSite(appletId: String?, url: String?) {
        openUrl(url, appletId, false)
    }

    private fun appletEvent(type: String, id: String?) {
        try {
            owner.send(Bridge.event(type).put("appletId", id))
        } catch (ignored: JSONException) { /* Unreachable for string values. */
        }
    }

    init {
        if (window != null && activity is AppletActivity && activity.lastCustomNonConfigurationInstance is Bars) retainedBars =
            activity.lastCustomNonConfigurationInstance as Bars
        sites = defaultProfile(activity)
        state = state(activity)
        views = Views(activity, this)
        actions = UserActions(activity, this, owner)
        downloads = Downloads(activity, this)
        tokens = Tokens(activity)
        ui = Ui(activity, tokens, this)
        connections = Connections(ui)
        notices = Notices(ui, Consumer { entry: JSONObject? -> this.changeVersion(entry!!) })

        // Edge-to-edge Android draws transparent bars over the inset margins.
        root = object : FrameLayout(activity) {
            private val paint = Paint()
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                if (!appletBars()) return
                paint.setColor(bars!!.status)
                canvas.drawRect(0f, 0f, getWidth().toFloat(), getPaddingTop().toFloat(), paint)
                paint.setColor(bars!!.navigation)
                canvas.drawRect(
                    0f,
                    (getHeight() - getPaddingBottom()).toFloat(),
                    getWidth().toFloat(),
                    getHeight().toFloat(),
                    paint
                )
                canvas.drawRect(
                    0f,
                    getPaddingTop().toFloat(),
                    getPaddingLeft().toFloat(),
                    getHeight().toFloat(),
                    paint
                )
                canvas.drawRect(
                    (getWidth() - getPaddingRight()).toFloat(),
                    getPaddingTop().toFloat(),
                    getWidth().toFloat(),
                    getHeight().toFloat(),
                    paint
                )
            }
        }
        root.setWillNotDraw(false)
        root.setBackgroundColor(tokens.surface)
        applyInsets(root)

        settingsApp = if (window == null) SettingsApp(activity, ui) else null
        if (settingsApp != null) {
            // The manager window is Moksha, light whatever the system theme.
            settingsApp.hide()
            root.setBackgroundColor(Brand.PAGE)
            root.addView(settingsApp.root, FrameLayout.LayoutParams(-1, -1))
        }

        applet = FrameLayout(activity)
        sources = object : FrameLayout(activity) {
            override fun dispatchTouchEvent(event: MotionEvent?): Boolean {
                return true
            }
        }
        sources.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        sources.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS)
        applet.addView(sources, FrameLayout.LayoutParams(-1, -1))
        barrier = View(activity)
        barrier.setBackgroundColor(tokens.surface)
        barrier.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        applet.addView(barrier, FrameLayout.LayoutParams(-1, -1))
        // A finger lifted on the applet UI allows one user action. The website bar, the revealed
        // website and its popups sit above this container and keep their touches.
        foreground = object : FrameLayout(activity) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_UP && acceptsUserAction()) actions.tapped()
                return super.dispatchTouchEvent(event)
            }
        }
        applet.addView(foreground, FrameLayout.LayoutParams(-1, -1))
        splash = Splash(activity, tokens)
        applet.addView(splash, FrameLayout.LayoutParams(-1, -1))
        // A revealed context sits below the website bar, which grows with the font size; the Moksha button stays on top of both.
        website = LinearLayout(activity)
        website.setOrientation(LinearLayout.VERTICAL)
        bar = WebsiteBar(activity, tokens, Runnable {
            if (!closePopup()) owner.send(
                MokshaRuntime.windowEvent(
                    "websiteDone",
                    window
                )
            )
        })
        bar.setOnUpdate(Runnable {
            if (appletId != null) openSettings(
                MainActivity.SETTINGS_UPDATES,
                appletId
            )
        })
        bar.setVisibility(View.GONE)
        website.addView(bar, LinearLayout.LayoutParams(-1, -2))
        revealed = Views.Revealed(activity)
        // Website input authorizes its own Share only, never a foreground system action.
        revealed.touched = Runnable {
            if (revealedPage != null) revealedPage!!.touchedAt = SystemClock.uptimeMillis()
        }
        revealed.setBackgroundColor(tokens.surface)
        revealed.setVisibility(View.GONE)
        website.addView(revealed, LinearLayout.LayoutParams(-1, 0, 1f))
        popupSheet = Views.PopupSheet(activity)
        popupSheet.setBackgroundColor(tokens.surface)
        popupSheet.setVisibility(View.GONE)
        website.addView(popupSheet, LinearLayout.LayoutParams(-1, 0, 1f))
        applet.addView(website, FrameLayout.LayoutParams(-1, -1))
        menu = MokshaMenu.button(tokens, Runnable { this.openMenu() })
        applet.addView(menu, menuLayout())
        // An applet window shows its container from the start, under the splash, until the applet starts.
        applet.setVisibility(if (window == null) View.GONE else View.VISIBLE)
        root.addView(applet, FrameLayout.LayoutParams(-1, -1))
        root.addView(ui.root(), FrameLayout.LayoutParams(-1, -1))

        ui.pages.onChanged = Runnable { this.applySystemBars() }
        activity.setContentView(root)
        applySystemBars()
    }

    // -----------------------------------------------------------------------------------------
    // The Moksha button and menu
    /** Top end, 6 dp from the edges, inside the website bar's free end while a website shows. */
    private fun menuLayout(): FrameLayout.LayoutParams {
        val layout =
            FrameLayout.LayoutParams(tokens.dp(48f), tokens.dp(48f), Gravity.TOP or Gravity.END)
        layout.setMargins(tokens.dp(6f), tokens.dp(8f), tokens.dp(6f), tokens.dp(6f))
        return layout
    }

    private fun openMenu() {
        if (appletId == null) return
        val url = if (revealedPage != null) revealedUrl() else contextUrl()
        MokshaMenu.show(
            ui,
            if (appletName == null) appletId else appletName,
            ui.entry(appletId),
            url,
            revealedPage != null,
            object : MokshaMenu.Listener {
                override fun onMenuAction(action: MokshaMenu.Action?) { action?.let { menuAction(it) } }
            })
    }

    private fun menuAction(action: MokshaMenu.Action) {
        when (action) {
            MokshaMenu.Action.HOME -> {
                menu("home")
                return
            }

            MokshaMenu.Action.RELOAD -> {
                menu("reload")
                return
            }

            MokshaMenu.Action.VIEW_WEBSITE -> {
                websiteChosen = true
                menu("viewWebsite")
                return
            }

            MokshaMenu.Action.INFO -> {
                if (appletId != null) openSettings(MainActivity.SETTINGS_INFO, appletId)
                return
            }

            MokshaMenu.Action.REPORT -> {
                if (appletId != null) openSettings(MainActivity.SETTINGS_REPORT, appletId)
                return
            }

            MokshaMenu.Action.SERVICES -> {
                if (appletId != null) connections.open(appletId)
                return
            }

            MokshaMenu.Action.OPEN_IN_BROWSER -> {
                val url = revealedUrl()
                if (url != null) openExternal(url)
                return
            }

            MokshaMenu.Action.COPY_LINK -> {
                val url = revealedUrl()
                if (url != null) tokens.copy("Link", url)
                return
            }

            else -> {}
        }
    }

    /** The URL of the applet's first website context, shown in the menu over the applet's own screens. */
    private fun contextUrl(): String? {
        for (page in pages.values) if (page.isContext() && page.tab.url() != null) return page.tab.url()
        return null
    }

    /** What the user sees: the popup while one is open, otherwise the revealed context. */
    private fun revealedUrl(): String? {
        if (popup != null) return popup!!.tab.url()
        return if (revealedPage == null) null else revealedPage!!.tab.url()
    }

    private fun foregroundPage(): Views.Page? {
        for (page in pages.values) if (page.isForeground()) return page
        return null
    }

    fun hasForeground(): Boolean {
        return foregroundPage() != null
    }

    /** The page `ref` names, or null. */
    fun page(ref: JSONObject): Views.Page? {
        return pages.get(key(ref))
    }

    companion object {
        private var nextDialog: Long = 0

        /** Replaces the content with S27; used when the WebView lacks required features. */
        fun unsupported(activity: Activity) {
            val tokens = Tokens(activity)
            val ui = Ui(activity, tokens, null)
            val root = FrameLayout(activity)
            root.setBackgroundColor(tokens.surface)
            applyInsets(root)
            root.addView(
                Notices.webViewTooOld(ui, providerVersion(activity)),
                FrameLayout.LayoutParams(-1, -1)
            )
            activity.setContentView(root)
            tokens.applySystemBars(activity)
        }

        /** Takes the view out of whichever container holds it, so the next `addView` cannot find it with a parent. */
        private fun detach(view: View) {
            if (view.getParent() is ViewGroup) (view.getParent() as ViewGroup).removeView(view)
        }

        /** Whether the user's animator duration scale lets views move; at 0 every reveal and cover is instant. */
        private fun animated(): Boolean {
            return ValueAnimator.areAnimatorsEnabled()
        }

        /**
         * A page the user stops seeing may not keep the camera or microphone they allowed while looking
         * at it. WebView has no call that ends a page's capture, so the page reloads.
          */
        private fun stopCapture(page: Views.Page) {
            if (!page.capturing) return
            page.capturing = false
            page.tab.reload()
        }

        /** The Android permissions behind a `SiteGrants` permission; any one of them is enough. */
        private fun androidPermissions(permission: String): Array<String> {
            when (permission) {
                SiteGrants.CAMERA -> return arrayOf<String>(Manifest.permission.CAMERA)
                SiteGrants.MICROPHONE -> return arrayOf<String>(Manifest.permission.RECORD_AUDIO)
                SiteGrants.LOCATION -> return arrayOf<String>(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )

                else -> return emptyArray()
            }
        }

        private fun permissionNames(permissions: MutableList<String>): String? {
            if (permissions.contains(SiteGrants.CAMERA) && permissions.contains(SiteGrants.MICROPHONE)) return "camera and microphone"
            return if (permissions.isEmpty()) "" else permissions.get(0)
        }

        /**
         * The `owner/name` of a github.com repository link, or `gitlab:group/project` of a gitlab.com
         * project link, or null for any other link.
          */
        fun repositoryOf(url: String?): String? {
            val uri = Uri.parse(url)
            val host = uri.getHost()
            if (host != null && (host.equals(
                    "gitlab.com",
                    ignoreCase = true
                ) || host.equals("www.gitlab.com", ignoreCase = true))
            ) return gitlabProjectOf(uri)
            if (host == null || !(host.equals(
                    "github.com",
                    ignoreCase = true
                ) || host.equals("www.github.com", ignoreCase = true))
            ) return null
            val path = uri.getPathSegments()
            if (path.size < 2) return null
            val name = if (path.get(1).endsWith(".git")) path.get(1)
                .substring(0, path.get(1).length - 4) else path.get(1)
            return if (name.isEmpty()) null else path.get(0) + "/" + name
        }

        /** A gitlab.com link's project, everything before `/-/`, as `gitlab:group/project`; null for fewer than two parts. */
        private fun gitlabProjectOf(uri: Uri): String? {
            val project: MutableList<String> = ArrayList<String>()
            for (part in uri.getPathSegments()) {
                if (part == "-") break
                project.add(part)
            }
            if (project.size < 2) return null
            val last = project.get(project.size - 1)
            if (last.endsWith(".git")) project.set(
                project.size - 1,
                last.substring(0, last.length - 4)
            )
            return "gitlab:" + java.lang.String.join("/", project)
        }

        /** The chooser's title: the link's host, or the link itself when it has none. */
        fun linkTitle(url: String?): String? {
            val host = Uri.parse(url).getHost()
            return if (host == null || host.isEmpty()) url else host
        }

        // -----------------------------------------------------------------------------------------
        // Separate sign-ins
        private const val DELETE_PROFILES = "deleteProfiles"

        private fun profileKey(appletId: String): String {
            return "profile:" + appletId
        }

        private fun profileNameKey(appletId: String): String {
            return "profileName:" + appletId
        }

        private fun state(context: Context): SharedPreferences {
            return context.getSharedPreferences("hacklet-shell", Context.MODE_PRIVATE)
        }

        /** Each time the switch turns on the applet gets a new profile, so an old one that is still being deleted is never reused. */
        private fun profileName(state: SharedPreferences, appletId: String): String? {
            return state.getString(profileNameKey(appletId), "applet-" + appletId)
        }

        /** The same, for work outside a window, such as a cookie import. */
        fun sitesFor(context: Context, appletId: String?): SiteData {
            if (appletId == null) return defaultProfile(context)
            val state: SharedPreferences = state(context)
            val gecko = GeckoEngine.ID == engine(state, appletId)
            val separate =
                (gecko || profilesSupported()) && state.getBoolean(profileKey(appletId), false)
            return sites(context, gecko, if (separate) profileName(state, appletId) else null)
        }

        /** A profile of either engine; a null name is the engine's shared one. */
        private fun sites(context: Context, gecko: Boolean, name: String?): SiteData {
            if (gecko) return if (name == null) GeckoSites.Companion.defaultProfile(context) else GeckoSites.profile(
                context,
                name
            )
            return if (name == null) defaultProfile(context) else profile(context, name)
        }

        // -----------------------------------------------------------------------------------------
        // Website engine
        private fun engineKey(appletId: String): String {
            return "engine:" + appletId
        }

        /** The engine an applet's website contexts run in: `webview` unless the applet was set to `gecko`. */
        private fun engine(state: SharedPreferences, appletId: String): String {
            return state.getString(engineKey(appletId), WebViewSites.ENGINE) ?: WebViewSites.ENGINE
        }

        /** Set once the applet first runs in GeckoView, so removing it also deletes its GeckoView sign-in. */
        private fun geckoUsedKey(appletId: String): String {
            return "engineUsed:" + appletId + ":gecko"
        }

        /** Whether the applet's websites run in GeckoView, or, with a null id, any installed applet's do. */
        fun usesGecko(context: Context, appletId: String?): Boolean {
            val state: SharedPreferences = state(context)
            if (appletId != null) return GeckoEngine.ID == engine(state, appletId)
            for (entry in state.getAll().entries) {
                if (entry.key.startsWith("engine:") && GeckoEngine.ID == entry.value) return true
            }
            return false
        }

        /**
         * Starts GeckoView ahead of an applet that will need it: `appletId`'s, or any installed applet's
         * when null. `trigger` names the cause. Logs `engine.warm` with the time the start held the main
         * thread, and `engine.ready` with the time until the bridge extension installed, to the applet's
         * debug log, or to every log that is on when no applet is named. Main thread, posted by the caller.
          */
        fun warmEngine(context: Context, appletId: String?, trigger: String?) {
            if (GeckoEngine.started() || !usesGecko(context, appletId)) return
            val start = SystemClock.uptimeMillis()
            GeckoEngine.warm(context, Runnable {
                if (DebugLog.any) DebugLog.logTo(
                    appletId,
                    "engine.ready",
                    "trigger",
                    trigger,
                    "ms",
                    SystemClock.uptimeMillis() - start
                )
            })
            if (DebugLog.any) DebugLog.logTo(
                appletId,
                "engine.warm",
                "trigger",
                trigger,
                "ms",
                SystemClock.uptimeMillis() - start
            )
        }

        // -----------------------------------------------------------------------------------------
        // Engine features
        /** Features an applet needed while it was not in front, keyed by applet id and feature; shared by every window. */
        private val featuresWaiting: MutableMap<String?, EngineFeatures.Feature?> =
            LinkedHashMap<String?, EngineFeatures.Feature?>()

        /** Applet and feature pairs already asked about in this process: each is asked at most once. */
        private val featuresAsked: MutableSet<String?> = HashSet<String?>()

        /** How long the applet's page keeps running after its last work while covered or behind. */
        private const val FOREGROUND_PAUSE_MS: Long = 2000

        /** How long the website layer slides up on reveal, and fades on cover. */
        private const val REVEAL_MS: Long = 250
        private const val COVER_MS: Long = 180

        /** The longest a cover waits for the applet's page to draw before the website fades anyway. */
        private const val COVER_FENCE_MS: Long = 400

        /** How long a page that left full screen runs before its activity level comes back. */
        private const val FULL_SCREEN_EXIT_MS: Long = 500

        /** How long a covered applet page stays paused at most: half the time WebView takes to freeze it. */
        private const val FOREGROUND_WAKE_MS: Long = 30000
        private fun featureKey(appletId: String?, feature: EngineFeatures.Feature): String {
            return appletId + "\n" + feature.key
        }

        private fun engineAskKey(appletId: String, feature: EngineFeatures.Feature): String {
            return "engineAsk:" + appletId + ":" + feature.key
        }

        /**
         * The applet ran into a feature its engine lacks. The switch question waits until the applet is
         * in front, and is asked at most once per process; "Don't ask again" keeps it from coming back.
          */
        fun featureNeeded(context: Context, appletId: String?, feature: EngineFeatures.Feature) {
            if (appletId == null || appletId.isEmpty()) return
            val state: SharedPreferences = state(context)
            if (EngineFeatures.switchTarget(
                    feature,
                    engine(state, appletId)
                ) == null || state.getBoolean(
                    engineAskKey(appletId, feature), false
                )
            ) return
            val key: String = featureKey(appletId, feature)
            if (featuresAsked.contains(key)) return
            featuresWaiting.put(key, feature)
        }

        // -----------------------------------------------------------------------------------------
        // Hide in recent apps
        private fun privacyKey(appletId: String): String {
            return "applet-privacy/" + appletId
        }

        fun hiddenInRecents(context: Context, appletId: String): Boolean {
            return state(context).getBoolean(privacyKey(appletId), false)
        }

        /**
         * Android 13+ can leave the Recents card blank on its own. Earlier versions only offer
         * FLAG_SECURE, which also blocks screenshots and screen recording of the window.
          */
        fun applyPrivacy(activity: Activity, appletId: String) {
            val hidden: Boolean = hiddenInRecents(activity, appletId)
            if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!hidden)
            else if (hidden) activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        /** A removed or erased applet's separate sign-in goes with it. */
        fun forgetProfile(context: Context, appletId: String) {
            val state: SharedPreferences = state(context)
            if (!state.getBoolean(profileKey(appletId), false)) return
            val pending: MutableSet<String?> = LinkedHashSet<String?>(
                state.getStringSet(
                    DELETE_PROFILES, mutableSetOf<String?>()
                )
            )
            queueDeletion(state, appletId, pending)
            state.edit().remove(profileKey(appletId)).remove(profileNameKey(appletId)).putStringSet(
                DELETE_PROFILES, pending
            ).apply()
        }

        /** A removed or erased applet's Moksha choices go with it. */
        fun forgetApplet(context: Context, appletId: String) {
            forgetProfile(context, appletId)
            val edit: Editor = state(context).edit()
                .remove(privacyKey(appletId)).remove(engineKey(appletId))
                .remove(geckoUsedKey(appletId)).remove(
                    openedKey(appletId)
                )
            OPENED.remove(appletId)
            DebugLog.forget(context, appletId)
            for (feature in EngineFeatures.Feature.entries) edit.remove(
                engineAskKey(
                    appletId,
                    feature
                )
            )
            edit.apply()
        }

        /**
         * Queues the applet's separate sign-in for deletion in each engine it ran in. GeckoView's is
         * queued only when the applet ever used GeckoView, so deleting it never starts GeckoView for nothing.
          */
        private fun queueDeletion(
            state: SharedPreferences,
            appletId: String,
            pending: MutableSet<String?>
        ) {
            val name: String? = profileName(state, appletId)
            pending.add(deletionEntry(WebViewSites.ENGINE, name))
            if (state.getBoolean(geckoUsedKey(appletId), false)) pending.add(
                deletionEntry(
                    GeckoEngine.ID, name
                )
            )
        }

        /**
         * A profile waiting for deletion is stored as `<engine>:<name>`, so each engine deletes its
         * own. An entry without a prefix was written before engines existed and is a WebView profile.
         */
        private fun deletionEntry(engine: String?, profile: String?): String {
            return engine + ":" + profile
        }

        /**
         * Whether an applet may open now: always with a connection, and without one when it opened
         * before, so its websites' data and its own data are on the phone and it can show them. An
         * applet that never opened has nothing to show offline. Every way in follows this rule: Home,
         * links, and shortcuts and drawer entries through `AppletEntryActivity`.
          */
        fun opensNow(context: Context, appletId: String): Boolean {
            return online(context) || state(context).getBoolean(openedKey(appletId), false)
        }

        private val OPENED: MutableSet<String?> = HashSet<String?>()

        /** A website of the applet loaded, so it has data to open with offline. */
        private fun markOpened(context: Context, appletId: String) {
            if (appletId.isEmpty() || !OPENED.add(appletId)) return
            state(context).edit().putBoolean(openedKey(appletId), true).apply()
        }

        private fun openedKey(appletId: String): String {
            return "opened:" + appletId
        }

        @Suppress("deprecation")
        private fun online(context: Context): Boolean {
            val manager =
                context.getSystemService<ConnectivityManager?>(ConnectivityManager::class.java)
            if (manager == null) return true
            val capabilities = manager.getNetworkCapabilities(manager.getActiveNetwork())
            return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

        /** The page's WebView. Null for no page and for a page of another engine, which the foreground never is. */
        private fun web(page: Views.Page?): WebView? {
            return if (page != null && page.tab is WebViewPage) (page.tab as WebViewPage).web else null
        }

        private fun key(ref: JSONObject): String {
            return ref.optString("appletId") + "\n" + ref.optString("role")
        }

        @Throws(JSONException::class)
        private fun set(values: JSONArray): MutableSet<String?> {
            val result: MutableSet<String?> = LinkedHashSet<String?>()
            for (i in 0..<values.length()) result.add(values.getString(i))
            return result
        }

        @Suppress("deprecation")
        private fun applyInsets(view: View) {
            view.setOnApplyWindowInsetsListener(View.OnApplyWindowInsetsListener { target: View?, insets: WindowInsets? ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars =
                        insets!!.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    target!!.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    return@OnApplyWindowInsetsListener WindowInsets.CONSUMED
                }
                target!!.setPadding(
                    insets!!.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom()
                )
                insets.consumeSystemWindowInsets()
            })
        }
    }
}
