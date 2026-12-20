package computer.nirvana.moksha

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import computer.nirvana.moksha.ui.Ui
import org.json.JSONArray
import org.json.JSONObject

/** The host decides what to do. Route each command to the window that owns it. */
internal class Router(private val runtime: MokshaRuntime) {
    companion object {
        private const val TAG = "MokshaRouter"
        const val OPEN_APPLET = "computer.nirvana.moksha.OPEN_APPLET"
        const val APPLET_SCHEME = "hacklet-applet"

        @JvmStatic fun appletIntent(context: Context, appletId: String): Intent =
            Intent(context, AppletActivity::class.java).setAction(OPEN_APPLET)
                .setData(Uri.Builder().scheme(APPLET_SCHEME).opaquePart(appletId).build())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)

        @JvmStatic fun appletId(intent: Intent?): String? =
            intent?.data?.takeIf { it.scheme == APPLET_SCHEME }?.schemeSpecificPart?.takeIf { it.isNotEmpty() }
    }

    private var manager: Shell? = null
    private var recent: Shell? = null
    private val applets = mutableMapOf<String, Shell>()
    private var flowWindow: Shell? = null
    private var flowShown = false
    private var entries = JSONArray()
    private var updatesCheckedAt = 0L
    private val exports = LogExports(runtime.app, ::start)

    fun attach(shell: Shell) {
        val id = shell.window()
        if (id == null) manager = shell else applets[id] = shell
        shell.updateApplets(entries, updatesCheckedAt)
    }

    fun detach(shell: Shell) {
        if (manager === shell) manager = null
        shell.window()?.let { applets.remove(it, shell) }
        if (recent === shell) recent = null
        if (flowWindow === shell) flowWindow = null
    }

    fun resumed(shell: Shell) { recent = shell }
    fun askWaitingFeature() { recent?.askWaitingFeature() }
    fun refreshDiagnostics() = windows().forEach { it.refreshPages() }
    fun reloadOpenApplet(id: String) { applets[id]?.menu("reload") }

    fun saveNextExport(appletId: String) = exports.saveNext(appletId)

    // Only one flow can run. Its window owns replies until the final empty progress.
    fun flowStarted(shell: Shell) {
        if (flowWindow != null) return
        flowWindow = shell
        flowShown = false
    }

    fun flowRefused() {
        if (!flowShown) flowWindow = null
    }

    private fun flowPage(): Shell? {
        flowShown = true
        return flowWindow ?: messageWindow(null)
    }

    private fun settingsPage(): Shell? {
        val shell = flowPage()
        if (shell?.window() == null || manager == null) return shell
        flowWindow = manager
        openManager()
        return manager
    }

    private fun progress(message: String?) {
        if (message != null) flowPage()?.showProgress(message)
        else {
            (flowWindow ?: messageWindow(null))?.showProgress(null)
            flowWindow = null
            flowShown = false
        }
    }

    fun privacyChanged(appletId: String) {
        applets[appletId]?.let { Shell.applyPrivacy(it.activity(), appletId) }
    }

    private fun windows() = applets.values.toList() + listOfNotNull(manager)
    private fun messageWindow(id: String?) = id?.let(applets::get) ?: recent ?: manager ?: applets.values.firstOrNull()
    private fun applet(id: String, type: String): Shell? =
        applets[id].also { if (it == null) Log.w(TAG, "Dropped $type for a closed applet") }

    fun showError(appletId: String?, message: String) {
        val shell = messageWindow(appletId)
        if (shell != null) shell.showError(message) else Log.w(TAG, "No window to display the error")
    }

    private fun later(event: JSONObject) {
        runtime.main.post { runtime.send(event) }
    }

    private fun openManager() =
        start(Intent(runtime.app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun start(intent: Intent) {
        val from = recent?.activity()?.takeUnless { it.isFinishing || it.isDestroyed } ?: runtime.app
        try {
            from.startActivity(intent)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not start window", error)
        }
    }

    private fun closeAppletWindow(id: String) {
        val activities = runtime.app.getSystemService(ActivityManager::class.java) ?: return
        for (task in activities.appTasks) {
            try {
                if (id == appletId(task.taskInfo?.baseIntent)) task.finishAndRemoveTask()
            } catch (_: IllegalArgumentException) {
                // The task ended while the list was read.
            }
        }
    }

    private fun updateApplets(items: JSONArray, checkedAt: Long, showLauncher: Boolean) {
        entries = items
        updatesCheckedAt = checkedAt
        runtime.shortcuts.update(items)
        runtime.notifications.sync(items)
        runtime.drawer.sync(items)
        applets.values.toList().forEach { it.updateApplets(items, checkedAt) }
        if (showLauncher) manager?.showLauncher(items, checkedAt)
        else manager?.updateApplets(items, checkedAt)
    }

    private fun trimCaches() {
        AppletIcons.trimMemory()
        GeckoEngine.closePrimer()
        for (window in windows()) if (window.trimWebCache()) return
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) null else getString(key)

    fun execute(command: JSONObject): Unit = with(command) {
        val type = getString("type")
        val id = text("appletId")
        fun named(): Shell? = if (id == null) manager else applet(id, type)
        fun view(): Shell? = applet(getJSONObject("view").getString("appletId"), type)
        when (type) {
            "updateApplets" -> updateApplets(getJSONArray("applets"), optLong("updatesCheckedAt"), false)
            "showLauncher" -> updateApplets(getJSONArray("applets"), optLong("updatesCheckedAt"), true)
            "showApplet" -> {
                val appletId = getString("appletId")
                val name = getString("name")
                val accent = Ui.str(command, "accent")
                val icon = Ui.str(command, "icon")
                applet(appletId, type)?.showApplet(appletId, name, accent, icon)
                runtime.shortcuts.opened(appletId, name, accent, icon)
                DebugLog.opened(appletId)
            }
            "preconnect" -> {
                val appletId = getString("appletId")
                applet(appletId, type)?.preconnect(appletId, getString("origin"))
            }
            "createView" -> view()?.createView(getJSONObject("view"), getString("url"), getJSONArray("origins"), text("startScript"))
            "discardView" -> view()?.discardView(getJSONObject("view"))
            "restoreView" -> view()?.restoreView(getJSONObject("view"), getString("url"), getJSONArray("origins"), text("startScript"))
            "destroyView" -> view()?.destroyView(getJSONObject("view"))
            "loadUrl" -> view()?.loadUrl(getJSONObject("view"), getString("url"), optString("mode", "push"), optBoolean("sameDocument", false), text("linkHint"))
            "revealContext" -> view()?.revealContext(getJSONObject("view"), getString("title"))
            "historyGo" -> view()?.historyGo(getJSONObject("view"), getInt("delta"))
            "probeRenderer" -> view()?.probeRenderer(getJSONObject("view"), getLong("token"))
            "terminateRenderer" -> view()?.terminateRenderer(getJSONObject("view"))
            "showRendererReload" -> view()?.showRendererReload(getJSONObject("view"), getBoolean("recoverable"))
            "reload" -> view()?.reload(getJSONObject("view"))
            "postMessage" -> view()?.postMessage(getJSONObject("view"), getString("payload"))
            "input" -> view()?.input(getJSONObject("view"), getLong("token"), getJSONArray("events"))
            "sendOutbound" -> Outbound.start(runtime, command)
            "cancelOutbound" -> Outbound.cancel(getLong("requestId"))
            "cancelMedia" -> Gallery.cancel(getLong("saveId"))
            "hapticsTick" -> applet(getString("appletId"), type)?.hapticsTick(getString("kind"))
            "setBars" -> applet(getString("appletId"), type)?.setBars(getString("status"), getString("navigation"), getBoolean("darkIcons"))
            "secretInfo" -> UserActions.IO.execute { later(Secrets.info(runtime.app, command)) }
            "userAction" -> {
                val token = getLong("token")
                val window = applet(getString("appletId"), type)
                if (window != null) window.userAction(token, optJSONObject("view"), getJSONObject("action"))
                else later(UserActions.done(token, "NOT_FOUND", "The applet's window is closed", null))
            }
            "sendFiles" -> {
                val token = getLong("token")
                val window = view()
                if (window != null) window.sendFiles(getJSONObject("view"), token, getJSONArray("files"))
                else later(UserActions.sent(token, "CONTEXT_REPLACED", "The applet's window is closed"))
            }
            "releaseFiles" -> applets.get(getString("appletId"))?.releaseFiles(getJSONArray("ids"))
            "showWindow" -> view()?.showWindow(getJSONObject("view"), getString("url"))
            "revealForeground" -> named()?.revealForeground()
            "setActivity" -> view()?.setActivity(getJSONObject("view"), getString("level"))
            "setLight" -> view()?.setLight(getJSONObject("view"), getBoolean("on"))
            "coverContext" -> named()?.coverContext()
            "moveTaskToBack" -> named()?.activity()?.moveTaskToBack(true)
            "showError" -> {
                if (id == null) flowRefused()
                showError(id, getString("message"))
            }
            "showInfo" -> {
                if (id == null) flowRefused()
                messageWindow(id)?.showInfo(getString("title"), getString("message"))
            }
            "showStatus" -> messageWindow(id)?.showStatus(getString("kind"), optJSONObject("applet"), getString("details"))
            "chooseApplet" -> messageWindow(null)?.chooseApplet(getString("url"), getJSONArray("applets"), optBoolean("external"))
            "showProgress" -> progress(text("message"))
            "showRepositoryApplets" -> settingsPage()?.showRepositoryApplets(command)
            "showImportReview" -> settingsPage()?.showImportReview(command)
            "showInstalled" -> settingsPage()?.showInstalled(command)
            "serviceRequest" -> runtime.services.request(command)
            "gitBranch" -> runtime.fetcher.gitBranch(command)
            "fetch" -> runtime.fetcher.fetch(command)
            "wake" -> runtime.wake(getLong("delayMs"))
            "forgetApplet" -> {
                val appletId = getString("appletId")
                UserActions.IO.execute { Secrets.erase(runtime.app, appletId) }
                runtime.services.forget(appletId)
                runtime.shortcuts.forget(appletId)
                runtime.notifications.forget(appletId)
                windows().forEach { it.forgetProfile(appletId) }
                Shell.forgetApplet(runtime.app, appletId)
            }
            "logExported" -> exports.deliver(getString("appletId"), text("path"))
            "logDeleted" -> {
                DebugLog.deleted(getString("appletId"))
                windows().forEach { it.refreshPages() }
            }
            "startAppletWindow" -> start(appletIntent(runtime.app, getString("appletId")))
            "trimCaches" -> trimCaches()
            "openManager" -> openManager()
            "postNotification" -> runtime.notifications.post(getString("appletId"), getString("id"), getString("title"), text("body"), text("url"))
            "closeAppletWindow" -> closeAppletWindow(getString("appletId"))
            else -> throw IllegalArgumentException("Unknown command $type")
        }
    }
}
