package computer.nirvana.moksha

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.ValueCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.ui.Connections
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import java.util.function.LongConsumer
import org.json.JSONObject

/** A window owns its shell, picker and callbacks. Only the process runtime survives it. */
internal abstract class WindowActivity : Activity(), Shell.Owner {
    companion object {
        private const val PERMISSION_BASE = 46100
        private const val PERMISSION_COUNT = 100
    }

    @JvmField var runtime: MokshaRuntime? = null
    @JvmField var shell: Shell? = null
    @JvmField var export: GeneratedFiles? = null
    private var selection: FileSelection? = null
    private var picking = false
    private var registered = false
    private var backCallback: OnBackInvokedCallback? = null
    private var pending: Consumer<MutableSet<String>?>? = null
    private var held = linkedSetOf<String>()
    private var request = 0

    abstract fun window(): String?

    override fun onCreate(savedInstanceState: Bundle?) {
        Brand.init(this)
        setTheme(Brand.style())
        super.onCreate(savedInstanceState)
        followSplash()
    }

    private fun followSplash() {
        if (Build.VERSION.SDK_INT >= 33) splashScreen.setSplashScreenTheme(Brand.splashStyle(this is AppletActivity))
    }

    fun createWindow(): Boolean {
        Perf.mark("createWindow")
        WebFeatures.startUp(this)
        if (!Perf.span("engineWait").use { WebFeatures.supported() }) {
            Shell.unsupported(this)
            return false
        }
        val process = MokshaApp.runtime(this)
        runtime = process
        val error = Perf.span("ensureStarted").use { process.ensureStarted() }
        selection = FileSelection(this)
        val current = Perf.span("shell").use { Shell(this, this, window()) }
        shell = current
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = OnBackInvokedCallback { back() }
            backCallback = callback
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        }
        if (error != null) current.showError(error)
        if (!process.attached()) return false
        process.router.attach(current)
        registered = true
        return true
    }

    override fun send(event: JSONObject) {
        if (registered) runtime?.send(event)
    }

    private fun back() {
        if (shell?.back() == true) return
        if (registered) send(MokshaRuntime.windowEvent("back", window())) else moveTaskToBack(true)
    }

    override fun launcherShown() { runtime?.launcherShown() }
    override fun pickAppletFile() = Unit
    override fun pickAppletFolder() = Unit
    override fun privacyChanged(appletId: String) {
        if (registered) runtime?.router?.privacyChanged(appletId)
    }

    override fun connections(): Connections.Store = checkNotNull(runtime).services
    override fun storageSize(result: LongConsumer) { runtime?.storageSize(result) }

    override fun chooseFiles(request: Requests.FileRequest, valid: BooleanSupplier): Boolean {
        val picker = selection ?: return false
        picker.open(request, valid)
        return true
    }

    override fun chooseAppletFiles(accept: Array<String>, multiple: Boolean,
                                   callback: ValueCallback<Array<Uri>>, valid: BooleanSupplier) {
        val picker = selection
        if (picker == null) callback.onReceiveValue(null)
        else picker.openForApplet(accept, multiple, callback, valid)
    }

    override fun cancelInvalidFiles() { selection?.cancelIfInvalid() }

    // Give each request its own code so a late answer cannot complete the next request.
    override fun requestPermissions(permissions: Array<String>, granted: Consumer<MutableSet<String>?>) {
        finishPermissions(emptyArray(), intArrayOf())
        val (available, needed) = permissions.partition { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        held = available.toCollection(linkedSetOf())
        if (needed.isEmpty()) return granted.accept(held)
        pending = granted
        request = (request + 1) % PERMISSION_COUNT
        requestPermissions(needed.toTypedArray(), PERMISSION_BASE + request)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val index = requestCode - PERMISSION_BASE
        if (index !in 0 until PERMISSION_COUNT) super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        else if (index == request) finishPermissions(permissions, grantResults)
    }

    private fun finishPermissions(permissions: Array<out String>, results: IntArray) {
        val callback = pending ?: return
        pending = null
        if (results.isEmpty()) return callback.accept(null)
        for (index in 0 until minOf(permissions.size, results.size)) {
            if (results[index] == PackageManager.PERMISSION_GRANTED) held.add(permissions[index])
        }
        callback.accept(held)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (export?.result(requestCode, resultCode, data) == true) return
        if (selection?.result(requestCode, resultCode, data) != true) super.onActivityResult(requestCode, resultCode, data)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        if (shell == null) super.onBackPressed() else back()
    }

    override fun onStart() {
        super.onStart()
        shell?.visibilityChanged(true)
    }

    override fun onStop() {
        shell?.visibilityChanged(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        shell?.followTheme()
        followSplash()
        if (registered && !picking) runtime?.windowResumed(checkNotNull(shell))
        picking = false
    }

    override fun onPause() {
        // Keep the website session active behind the system picker.
        picking = selection?.pending() == true
        if (registered && !picking) runtime?.windowSuspended(checkNotNull(shell))
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        shell?.appearanceChanged()
    }

    open fun windowClosing() = Unit

    override fun onDestroy() {
        if (registered) {
            val current = checkNotNull(shell)
            if (picking) runtime?.windowSuspended(current)
            windowClosing()
            runtime?.router?.detach(current)
            registered = false
        }
        if (Build.VERSION.SDK_INT >= 33) backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        backCallback = null
        finishPermissions(emptyArray(), intArrayOf())
        selection?.cancel()
        selection = null
        shell?.destroy()
        shell = null
        super.onDestroy()
    }
}
