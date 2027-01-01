package computer.nirvana.moksha.runtime

import android.app.Activity
import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.view.View
import android.widget.FrameLayout
import computer.nirvana.moksha.client.Transport
import computer.nirvana.moksha.contracts.FailureCode
import org.json.JSONObject
import java.util.ServiceLoader
import java.util.concurrent.CompletableFuture

class ProviderFailure(val code: FailureCode, cause: Throwable? = null) : IllegalStateException(code.name, cause)

/** Only providers packaged by the app build are eligible. Resolve on the asset worker. */
interface RuntimeProvider {
    fun prepare(assets: AssetManager, configurationHash: String, moduleHash: String, services: Set<String>): AppletAssets

    companion object {
        fun load(assets: AssetManager, configurationHash: String, moduleHash: String, services: Set<String>): AppletAssets {
            val type = RuntimeProvider::class.java
            val provider = try {
                val entries = ServiceLoader.load(type, type.classLoader).iterator()
                if (!entries.hasNext()) throw ProviderFailure(FailureCode.unavailable)
                val first = entries.next()
                if (entries.hasNext()) throw ProviderFailure(FailureCode.incompatible)
                first
            } catch (error: java.util.ServiceConfigurationError) {
                throw ProviderFailure(FailureCode.incompatible, error)
            }
            return provider.prepare(assets, configurationHash, moduleHash, services)
        }
    }
}

/** Suspend the startup watchdog only during an explicit consent or recovery prompt. */
interface InteractiveOpening {
    val waitingForUser: Boolean
    val lastResumeUptime: Long
}

interface AppletAssets {
    val applet: String
    val capabilities: List<String>
    val initialContexts: List<String>

    /** Start on main. Never wait for a remote handshake here. The provider retires any
     * resources if cancellation wins the race to complete this future. */
    fun attach(activity: Activity, slot: String, restore: Set<String>,
               services: Map<String, LocalService>): CompletableFuture<RuntimeWindow>

    /** The same, in a separate browser profile. A provider without profiles must refuse a named one. */
    fun attach(activity: Activity, slot: String, restore: Set<String>, services: Map<String, LocalService>,
               profile: String?): CompletableFuture<RuntimeWindow> {
        if (profile != null) throw ProviderFailure(FailureCode.incompatible)
        return attach(activity, slot, restore, services)
    }

    /**
     * Erases a named browser profile and the rows kept for it. False while a page still uses it, so
     * do this at process start, before opening a session. Call it off the main thread.
     */
    fun removeProfile(context: Context, profile: String): Boolean = throw ProviderFailure(FailureCode.incompatible)
}

/** Choices for one mounted page. The applet makes them. The page and the manifest cannot. */
data class SiteOptions @JvmOverloads constructor(
    /**
     * The page may start sound and video without a touch inside it, but only while it is in place.
     * Use it for a player that the applet's own buttons start.
     */
    val autoplay: Boolean = false,
    /** Lays the page out as a desktop browser would. Null keeps the phone layout. */
    val desktop: DesktopPage? = null,
    /** Ask on the visible site before granting a protected media ID to its HTTPS start origin. */
    val protectedMedia: Boolean = false
)

/** How a page takes part in the applet's own layout. A visit to the site is separate from this. */
enum class PagePlace {
    /** Under the applet's views. */
    COVERED,
    /** Drawn where it is mounted. Touches and focus stay with the applet, so commands keep working. */
    PICTURE,
    /** Drawn where it is mounted, and the person uses it directly. Commands are refused meanwhile. */
    TOUCH
}

/**
 * The applet's header while a page is in front of it. Name what the person was reading, so they can
 * see where closing the page returns them. Colours follow the applet's theme.
 *
 * [until] is a path on the applet's own site, with its query. The applet comes back by itself when the
 * site moves on to that path, such as after sign-in. Links ignore it.
 */
data class WebsiteSheet @JvmOverloads constructor(
    val title: String, val detail: String = "", val color: Int? = null, val accent: Int? = null,
    val until: String = ""
)

/**
 * Applet controls for one outside link. Supply a fresh, unattached, wrap-content view.
 * The runtime adds the handle and navigation inset. All calls run on the main thread.
 * A plain panel resizes the page whenever its height changes. Use [ExpandableLinkPanel]
 * for a discussion or menu that should overlay the page without moving the article.
 * Bind the controls to the source item, never to the outside page or its current address.
 */
interface LinkPanel {
    val view: View
    /** Make more room for reading on downward scroll. Restore the controls on reverse scroll. */
    fun compact(short: Boolean)
    /** Return true only when Back closed something inside the panel, such as a discussion. */
    fun back(): Boolean
}

/** A panel with more content above its summary. Keep an accessible control in the view too. */
interface ExpandableLinkPanel : LinkPanel {
    /** True while a discussion or menu overlays the article. Called during layout on the main thread. */
    fun isExpanded(): Boolean
    /** Open the discussion on an upward handle drag. Do nothing if it is already open. */
    fun expand()
}

/**
 * Lays a website out as a desktop browser would, for what a site offers only there. The page is fitted
 * to the screen and can be zoomed. Its website sees the installed engine as a desktop browser.
 */
data class DesktopPage @JvmOverloads constructor(val widthCssPx: Int = 1280) {
    init { require(widthCssPx in 960..1600) { "A desktop page is 960 to 1600 CSS pixels wide" } }
}

/** The applet's surface slides away from a page and back over it. */
enum class Placement { COVERING, LEAVING, AWAY, RETURNING }

/** Optional capability. Older providers must never fall back to an interactive mount. */
interface PreviewWindow {
    fun mountPreview(context: String, host: FrameLayout, failure: (String) -> Unit)
}

/** Optional. A provider without custom controls can still present the ordinary return header. */
interface LinkPanelWindow {
    fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel?, readerSize: Int,
                 wanted: () -> Boolean, done: (Boolean) -> Unit): () -> Unit
}

/** Activity-local operations. Closing the transport retires this window and its file grants. */
interface RuntimeWindow {
    val transport: Transport
    val files: RuntimeFiles
    val closed: Boolean
    var signal: ((String, JSONObject) -> Unit)?
    var presentation: ((String, Boolean) -> Unit)?
    fun mount(context: String, container: FrameLayout, foreground: View, color: Int, error: (String) -> Unit)
    /** The same with choices. A provider that does not know them must refuse any but the usual ones. */
    fun mount(context: String, container: FrameLayout, foreground: View, color: Int, options: SiteOptions,
              error: (String) -> Unit) {
        if (options != SiteOptions()) throw ProviderFailure(FailureCode.incompatible)
        mount(context, container, foreground, color, error)
    }
    /**
     * Retires a lazy context's page and frees its renderer. The browser profile and receipts stay, and
     * the context can be mounted again. False while its page is in front or in place, or an action runs in it.
     */
    fun unmount(context: String): Boolean
    fun loadPath(context: String, path: String): Boolean
    /**
     * Moves the site within its document, or back to [path], and answers whether the account is
     * proven there. A newer move or calling the result ends this one, and it never starts once
     * [wanted] is false.
     */
    fun openPath(context: String, path: String, back: Boolean, wanted: () -> Boolean, done: (Boolean) -> Unit): () -> Unit
    /** Change only this context's local browser audio. False means output is unconfirmed. */
    fun setAudioMuted(context: String, muted: Boolean): Boolean = false
    /** Returns false for a context without a page. */
    fun place(context: String, place: PagePlace): Boolean = false
    /** Runs one of the page module's controls and answers with its JSON, or null when it could not run. */
    fun control(context: String, name: String, arguments: String, done: (String?) -> Unit) = done(null)
    /** Where a toolkit's own foreground belongs while a page is in front, in pixels down from its place. */
    var placement: ((String, Float, Placement) -> Unit)?
    /**
     * Answers once the page has painted and is in front, or false when it could not be shown. Calling
     * the result gives up on a page that is still opening, and nothing opens once [wanted] is false.
     */
    fun show(context: String, sheet: WebsiteSheet?, wanted: () -> Boolean, done: (Boolean) -> Unit): () -> Unit
    fun openLink(context: String, url: String, sheet: WebsiteSheet?, wanted: () -> Boolean,
                 done: (Boolean) -> Unit): () -> Unit
    /** How many pages the applet has asked for here. Any thread may read it. */
    fun asked(context: String): Long
    /** Answers once the applet covers the page and account checks work again. */
    fun cover(context: String, done: () -> Unit)
    /** The page controls and the notice, for a toolkit that keeps them above its own views. */
    fun controls(context: String): View
    fun verifyAccount(context: String, done: (Boolean) -> Unit)
    /**
     * The same check. Answers with an opaque name for the account that was read, or null. The name is
     * the same for that account in this profile every time, and differs in every other profile.
     */
    fun accountScope(context: String, done: (String?) -> Unit) = done(null)
    /** Asks the browser to write this profile's session to disk. Android does not say when it has. */
    fun flushProfile(done: (Boolean) -> Unit) = done(false)
    fun revision(context: String, command: String, target: String, done: (String?) -> Unit)
    fun action(identity: Submission, arguments: String?, consume: Boolean, done: (String?, String?) -> Unit)
    fun cancel(identity: Submission): Boolean
    fun diagnostic(): ((DebugStage, Long) -> Unit)?
}

class FileFailure(val code: FailureCode) : RuntimeException(code.name)

interface RuntimeFiles {
    fun grantForHandle(handle: String): FileGrant?
    fun pick(types: List<String>, multiple: Boolean): CompletableFuture<List<FileGrant>>
    /** Lends the app's own private files to the pages of [context], unchanged. */
    fun offer(context: String, files: List<java.io.File>): CompletableFuture<List<FileGrant>>
    fun canDeliver(grant: FileGrant): Boolean
    fun preview(grant: FileGrant, width: Int, height: Int): CompletableFuture<Bitmap>
    fun release(grant: FileGrant): CompletableFuture<Boolean>
}
