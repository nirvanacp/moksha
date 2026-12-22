package computer.nirvana.moksha

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.util.Log
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.util.function.Consumer

/**
 * The one GeckoRuntime of the process, for applets whose websites run in GeckoView. It starts the
 * first time such an applet needs it and stays for the life of the process, shared by every window.
 * An install where no applet uses GeckoView never starts it.
 */
object GeckoEngine {
    /** The engine id stored in an applet's engine choice and in profile deletion entries. */
    const val ID: String = "gecko"

    /** The built-in extension that gives the page agent its bridge; see `assets/moksha-gecko/`. */
    private const val EXTENSION = "resource://android/assets/moksha-gecko/"
    private const val EXTENSION_ID = "gecko@computer.nirvana.moksha"
    private var runtime: GeckoRuntime? = null
    private var extension: WebExtension? = null

    /** Pages waiting for the extension, which installs once per process, with what each runs if it fails. */
    private val pending = mutableListOf<Pair<Consumer<WebExtension>, Runnable>>()

    /** A blank session `warm` opens so the content process starts before any page; the first page closes it. */
    private var primer: GeckoSession? = null

    /**
     * The runtime, created on first use. Text follows Android's font size and pages follow its dark
     * theme. Pages load over HTTPS only, as WebView's cleartext block keeps them: Gecko upgrades an
     * `http:` load to HTTPS and shows its error page when the site has none.
     */
    @JvmStatic
    fun runtime(context: Context): GeckoRuntime {
        runtime?.let { return it }
        val debuggable =
            (context.getApplicationInfo().flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return GeckoRuntime.create(
            context.getApplicationContext(), GeckoRuntimeSettings.Builder()
                .remoteDebuggingEnabled(debuggable)
                .consoleOutput(debuggable)
                .automaticFontSizeAdjustment(true)
                .preferredColorScheme(GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM)
                .loginAutofillEnabled(false)
                .allowInsecureConnections(GeckoRuntimeSettings.HTTPS_ONLY)
                .build()
        ).also { runtime = it }
    }

    /**
     * Runs `ready` on the main thread with the bridge extension, installing it first if needed. A page
     * loads nothing before then, since its documents could start without their bridge. When the
     * install fails, every waiting page's `failed` runs instead, and the next page tries again.
     */
    @JvmStatic
    fun extension(context: Context, ready: Consumer<WebExtension>, failed: Runnable) {
        extension?.let { ready.accept(it); return }
        pending.add(ready to failed)
        if (pending.size != 1) return

        fun complete(installed: WebExtension?) {
            extension = installed
            val listeners = pending.toList()
            pending.clear()
            for ((success, failure) in listeners) {
                if (installed == null) failure.run() else success.accept(installed)
            }
        }

        runtime(context).webExtensionController.ensureBuiltIn(EXTENSION, EXTENSION_ID)
            .accept({ installed -> complete(installed) }, { error ->
                Log.e("Moksha", "The GeckoView bridge did not install", error)
                complete(null)
            })
    }

    /**
     * Starts the runtime, opens a blank session so the content process starts too, and installs the
     * bridge extension, if the runtime does not exist yet. `ready` runs once the extension is
     * installed, or not at all when the install fails. Main thread.
     */
    @JvmStatic
    fun warm(context: Context, ready: Runnable) {
        if (runtime != null) return
        val engine = runtime(context)
        primer = GeckoSession().apply {
            open(engine)
            load(GeckoSession.Loader().uri("about:blank"))
        }
        extension(context, Consumer { ready.run() }, Runnable { closePrimer() })
    }

    /** A page opened its own session, or memory runs low: the blank session closes. */
    @JvmStatic
    fun closePrimer() {
        primer?.close()
        primer = null
    }

    /** Whether the runtime exists in this process. */
    @JvmStatic
    fun started(): Boolean {
        return runtime != null
    }

    /** The system changed its font size or dark theme; a runtime that has not started has nothing to update. */
    @JvmStatic
    fun configurationChanged(configuration: Configuration) {
        runtime?.configurationChanged(configuration)
    }
}
