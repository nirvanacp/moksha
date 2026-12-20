package computer.nirvana.moksha

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.core.content.pm.PackageInfoCompat
import androidx.webkit.WebViewCompat
import java.io.File
import java.io.IOException
import java.util.function.LongConsumer
import org.json.JSONObject

/** Process-owned services and the lifecycle shared by manager and applet windows. */
internal class MokshaRuntime(@JvmField val app: Application) : NativeBridge.StorageResults {
    companion object {
        private const val TICK_MS = 1000L
        private const val BUNDLE_MAX_BYTES = 64L * 1024 * 1024
        private const val COOKIE_MAX_BYTES = 4L * 1024 * 1024

        @JvmStatic fun windowEvent(type: String, appletId: String?): JSONObject =
            Bridge.event(type).put("appletId", appletId ?: JSONObject.NULL)
    }

    @JvmField val main = Handler(Looper.getMainLooper())
    @JvmField val files = Files(app)
    @JvmField val services = ServiceClient(app, files, ::send)
    @JvmField val fetcher = Fetcher(app, ::send)
    @JvmField val shortcuts = Shortcuts(app)
    @JvmField val notifications = Notifications(app)
    @JvmField val drawer = DrawerEntries(app)
    @JvmField val router = Router(this)
    private val bridge = Bridge(router)
    private val debuggable = (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    private val importing = mutableSetOf<String>()
    private var started = false
    private var attached = false
    private var setupError: String? = null
    private var resumedWindows = 0
    private val tick = Runnable { tick() }
    private val scan = Runnable { scanImports() }

    /** The first window attaches the process. A failed native load affects every window. */
    fun ensureStarted(): String? {
        if (started) return if (attached) takeError() else "Native setup failed: $setupError"
        started = true
        WebView.setWebContentsDebuggingEnabled(debuggable)
        try {
            NativeBridge.attach(this)
            Perf.span("configureStorage").use {
                val result = NativeBridge.configureStorage(app.filesDir.absolutePath)
                if (result != "ok") setupError = "Storage setup failed: $result"
            }
        } catch (error: LinkageError) {
            return failed(error)
        } catch (error: RuntimeException) {
            return failed(error)
        }
        try {
            Perf.span("stageBundledApplets").use { files.stageBundledApplets() }
        } catch (error: IOException) {
            setupError = "Bundled applets could not be prepared: ${error.message}"
        }
        fetcher.directory().listFiles()?.forEach { discard(it) }
        attached = true
        send(Bridge.event("attach")
            .put("filesDir", app.filesDir.absolutePath).put("cacheDir", app.cacheDir.absolutePath)
            .put("debuggable", debuggable).put("activityOff", Perf.activityOff())
            .put("lightOff", Perf.lightOff()).put("storeOff", Perf.storeOff())
            .put("websiteFirst", Perf.websiteFirst()).put("lightRegistry", Perf.lightRegistry())
            .put("device", device()))
        DebugLog.start(this)
        return takeError()
    }

    private fun failed(error: Throwable): String {
        setupError = error.toString()
        return "Native setup failed: $setupError"
    }

    private fun takeError() = setupError.also { setupError = null }
    fun attached() = attached

    private fun device(): JSONObject {
        val data = JSONObject().put("model", Build.MODEL).put("androidRelease", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT)
        try {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            data.put("appVersion", info.versionName).put("appCode", PackageInfoCompat.getLongVersionCode(info))
            WebViewCompat.getCurrentWebViewPackage(app)?.let {
                data.put("webviewPackage", it.packageName).put("webviewVersion", it.versionName)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            // Optional diagnostic fields.
        } catch (_: RuntimeException) {
            // Some devices have no WebView provider.
        }
        return data
    }

    fun send(event: JSONObject) {
        if (attached) bridge.send(event)
    }

    override fun receive(result: String) = send(Bridge.event("storageCompleted").put("payload", result))
    override fun receiveEvent(eventJson: String) = send(JSONObject(eventJson))

    fun windowResumed(shell: Shell) {
        shell.frontChanged(true)
        if (!attached) return
        resumedWindows++
        router.resumed(shell)
        Perf.span("resumed").use { send(windowEvent("resumed", shell.window())) }
        main.post(scan)
        tick()
    }

    fun windowSuspended(shell: Shell) {
        shell.frontChanged(false)
        if (!attached) return
        resumedWindows = (resumedWindows - 1).coerceAtLeast(0)
        send(windowEvent("suspended", shell.window()))
        if (resumedWindows == 0) main.removeCallbacks(tick)
    }

    private fun tick() {
        main.removeCallbacks(tick)
        if (resumedWindows == 0) return
        send(Bridge.event("tick"))
        main.postDelayed(tick, TICK_MS)
    }

    fun trimMemory(level: Int) = send(Bridge.event("trimMemory").put("level", level))

    fun wake(delayMs: Long) {
        main.postDelayed({ send(Bridge.event("tick")) }, delayMs.coerceAtLeast(0))
    }

    fun launcherShown() {
        main.post(scan)
        main.post {
            send(Bridge.event("checkUpdates").put("appletId", JSONObject.NULL)
                .put("manual", false).put("credentials", Fetcher.credentials()))
        }
    }

    private fun scanImports() {
        if (!attached) return
        files.serviceImports().forEach { services.importCredential(it) }
        files.cookieImports().forEach(::importCookies)
        files.bundledImports().forEach { importBundle(it, "bundled") }
        files.bundleImports().forEach { importBundle(it, "bundle") }
    }

    private fun discard(file: File) {
        if (file.exists() && !file.delete()) file.deleteOnExit()
    }

    private fun importCookies(file: File) {
        try {
            val receipt = try {
                check(debuggable) { "Cookie imports need a debug build" }
                val data = JSONObject(files.read(file, COOKIE_MAX_BYTES))
                val id = if (data.isNull("appletId")) null else data.getString("appletId")
                val site = Shell.sitesFor(app, id)
                if (site is GeckoSites) {
                    Shell.featureNeeded(app, id, EngineFeatures.Feature.SIGN_IN_IMPORT)
                    router.askWaitingFeature()
                }
                JSONObject().put("ok", true).put("count", site.importCookies(data))
            } catch (error: Exception) {
                JSONObject().put("ok", false).put("error", error.message.toString())
            }
            files.receipt(file, receipt)
        } finally {
            discard(file)
        }
    }

    /** Read once, off the UI thread. Remove the input before dispatch to prevent crash loops. */
    private fun importBundle(file: File, kind: String) {
        if (!importing.add(file.absolutePath)) return
        val record = Files.releaseRecord(file)
        fetcher.background {
            var release: String? = null
            var problem: String? = null
            val payload = try {
                val data = files.read(file, BUNDLE_MAX_BYTES)
                if (kind == "bundled" && record.isFile) release = files.read(record, 1024L * 1024)
                data
            } catch (error: IOException) {
                problem = error.message.toString()
                null
            } catch (error: OutOfMemoryError) {
                problem = error.message.toString()
                null
            } finally {
                discard(file)
                if (kind == "bundled") discard(record)
            }
            fetcher.post {
                importing.remove(file.absolutePath)
                if (payload != null) {
                    send(Bridge.event("importFound").put("kind", kind).put("path", file.absolutePath)
                        .put("payload", payload).put("release", release))
                } else if (kind == "bundle") {
                    files.receipt(file, JSONObject().put("ok", false).put("error", problem))
                } else {
                    router.showError(null, "A bundled applet could not be read: $problem")
                }
            }
        }
    }

    fun storageSize(result: LongConsumer) {
        fetcher.background {
            val bytes = Files.size(app.filesDir)
            fetcher.post { result.accept(bytes) }
        }
    }
}
