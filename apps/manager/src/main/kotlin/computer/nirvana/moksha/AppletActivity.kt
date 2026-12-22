package computer.nirvana.moksha

import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** One document task and Recents entry for each applet. */
internal class AppletActivity : WindowActivity() {
    companion object { const val EXTRA_URL = "url" }
    private var appletId: String? = null
    private var awaitingResume = false

    override fun window() = appletId

    public override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = Router.appletId(intent) ?: return finishAndRemoveTask()
        appletId = id
        Shell.applyPrivacy(this, id)
        Handler(Looper.getMainLooper()).post {
            if (!isDestroyed) Shell.warmEngine(this, id, "window")
        }
        if (!createWindow()) return
        computer.nirvana.moksha.runtime.DebugControls.attach(
            this, computer.nirvana.moksha.settings.Brand.themed(this), id, false
        ) { shell?.debugMenu(id) }
        awaitingResume = savedInstanceState == null && Perf.activateEarly()
        val preconnect = Perf.preconnect()
        val earlyLink = awaitingResume || preconnect
        // A restored task retains the original launch intent. Never replay that link.
        if (savedInstanceState == null && earlyLink) openLink(intent)
        send(Bridge.event("appletWindowCreated").put("appletId", id).put("restored", savedInstanceState != null)
            .put("preconnect", preconnect).put("activateEarly", awaitingResume))
        if (savedInstanceState == null && !earlyLink) openLink(intent)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onRetainCustomNonConfigurationInstance(): Any? = shell?.retainBars()

    override fun onResume() {
        awaitingResume = false
        super.onResume()
    }

    override fun onStop() {
        if (awaitingResume) {
            awaitingResume = false
            send(MokshaRuntime.windowEvent("suspended", appletId))
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    private fun openLink(intent: Intent) {
        val url = intent.getStringExtra(EXTRA_URL) ?: return
        val current = shell ?: return
        intent.removeExtra(EXTRA_URL)
        current.openUrl(url, appletId, false)
    }

    @Suppress("DEPRECATION")
    fun describeTask(name: String, accent: String?, icon: String?) {
        setTaskDescription(ActivityManager.TaskDescription(name,
            AppletIcons.taskIcon(name, accent, icon), AppletIcons.accentColor(accent)))
    }

    override fun windowClosing() {
        send(Bridge.event("appletWindowClosed").put("appletId", appletId).put("finished", isFinishing))
    }
}
