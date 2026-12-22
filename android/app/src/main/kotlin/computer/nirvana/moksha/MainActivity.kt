package computer.nirvana.moksha

import android.content.Intent
import android.os.Bundle

/** Manager window. Legacy files are never opened. */
internal class MainActivity : WindowActivity() {
    companion object {
        const val NATIVE_BUILD = "Hosted bundles are retired. Install a Standalone or Lite APK from the developer. Your earlier data stays on this device."
        const val EXTRA_OFFLINE = "offlineApplet"
        const val EXTRA_SETTINGS = "settingsPage"
        const val EXTRA_SETTINGS_APPLET = "settingsApplet"
        const val SETTINGS_INFO = "info"
        const val SETTINGS_REPORT = "report"
        const val SETTINGS_UPDATES = "updates"
        const val SETTINGS_VERSION = "version"

        /** Remove sentence punctuation but keep balanced URL brackets. */
        @JvmStatic fun trimLink(link: String): String {
            var end = link.length
            while (end > 0) {
                val last = link[end - 1]
                val bracket = ")]}".indexOf(last)
                if (bracket >= 0) {
                    val head = link.substring(0, end - 1)
                    if (head.count { it == "([{"[bracket] } > head.count { it == last }) break
                } else if (last !in ".,;:!?>'\"") break
                end--
            }
            return link.substring(0, end)
        }
    }

    override fun window(): String? = null

    public override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!createWindow()) return
        send(Bridge.event("managerAttached"))
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            runtime?.main?.post { openedFile(intent) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runtime?.main?.post { openedFile(this.intent) }
    }

    override fun pickAppletFile() { shell?.showError(NATIVE_BUILD) }
    override fun pickAppletFolder() { shell?.showError(NATIVE_BUILD) }

    private fun openedFile(incoming: Intent) {
        val current = shell ?: return
        if (runtime?.attached() != true) return
        fun consume() = setIntent(Intent(this, MainActivity::class.java))
        incoming.getStringExtra(EXTRA_OFFLINE)?.let {
            consume()
            if (!Shell.opensNow(this, it)) current.openApplet(it)
            return
        }
        val page = incoming.getStringExtra(EXTRA_SETTINGS)
        val id = incoming.getStringExtra(EXTRA_SETTINGS_APPLET)
        if (page != null && id != null) {
            consume()
            current.openSettingsLink(page, id)
            return
        }
        if (incoming.action == Intent.ACTION_VIEW || incoming.action == Intent.ACTION_SEND) {
            consume()
            current.showError(NATIVE_BUILD)
        }
    }
}
