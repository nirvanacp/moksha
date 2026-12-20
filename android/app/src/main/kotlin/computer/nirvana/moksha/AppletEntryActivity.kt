package computer.nirvana.moksha

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

/** Isolate launcher CLEAR_TASK flags from the applet's existing document task. */
class AppletEntryActivity : Activity() {
    companion object { const val APPLET_ID = "computer.nirvana.moksha.APPLET_ID" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Exported drawer aliases select their own applet. Disregard untrusted extras and data.
        val alias = intent.component?.takeUnless { it.className == javaClass.name }
        val id = if (alias == null) Router.appletId(intent) else aliasApplet(alias)
        if (id != null) {
            val destination = if (Shell.opensNow(this, id)) {
                Router.appletIntent(this, id).apply {
                    if (alias == null) this@AppletEntryActivity.intent.getStringExtra(AppletActivity.EXTRA_URL)
                        ?.let { putExtra(AppletActivity.EXTRA_URL, it) }
                }
            } else Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OFFLINE, id)
            startActivity(destination)
        }
        finish()
    }

    private fun aliasApplet(component: ComponentName): String? = try {
        packageManager.getActivityInfo(component, PackageManager.GET_META_DATA).metaData?.getString(APPLET_ID)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
