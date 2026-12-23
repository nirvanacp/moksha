package computer.nirvana.moksha.service

import android.app.Activity
import android.graphics.Insets
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import computer.nirvana.moksha.R
import computer.nirvana.moksha.ipc.Badge
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Settings for each installed Lite applet: the badge on its icon, and its access when the user allowed it. */
class AccessActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        setTheme(Brand.style())
        super.onCreate(state)
        title = "Applets that use Moksha"
    }

    override fun onResume() {
        super.onResume()
        showing = this
        refresh()
    }

    override fun onPause() {
        showing = null
        super.onPause()
    }

    private fun refresh() {
        val grants = Grants(this)
        val allowed = grants.packages()
        val names = (allowed + Badge.applets(this)).distinct().sorted()
        val page = Kit.Page(this, null)
        page.add(Kit.backTitle(this, "Back", ::finish, "Applets that use Moksha",
            "These applets run on the copy of Moksha on this phone. Their sign-ins and data stay in each applet."))
        if (names.isEmpty()) page.inset(Kit.empty(this, R.drawable.ns_shield, "No applets yet",
            "An applet with a small Moksha badge on its icon asks for access when you open it.", null, null), 0)
        for (name in names) {
            page.add(Kit.section(this, label(name)))
            val card = page.card()
            card.add(Kit.Row(this).title(name).subtitleLines(2).build())
            Badge.shown(packageManager, name)?.let { shown ->
                card.add(Controls.switchRow(this, 0, 0, getString(R.string.badge), getString(R.string.badge_detail),
                    pending[name]?.shown ?: shown, null) { on -> if (on != null) badge(name, on) })
            }
            if (name !in allowed) continue
            val revoke = Controls.secondary(this, getString(R.string.revoke, name)) {
                grants.revoke(name)
                refresh()
            }
            revoke.filterTouchesWhenObscured = true
            page.inset(revoke, 10)
        }
        pad(page.root)
        setContentView(page.root)
        Brand.applySystemBars(this)
    }

    private fun badge(name: String, shown: Boolean) {
        val context = applicationContext
        val change = Change(shown)
        pending[name] = change
        queues.getOrPut(name) { Executors.newSingleThreadExecutor() }.execute {
            val changed = runCatching { Badge.set(context, name, shown) }.isSuccess
            main.post {
                // A later tap on the same switch decides what it shows.
                if (pending[name] !== change) return@post
                pending.remove(name)
                if (changed) return@post
                Toast.makeText(context, R.string.badge_failed, Toast.LENGTH_LONG).show()
                showing?.refresh()
            }
        }
    }

    /** An applet chooses its own label, so the package name always appears with it. */
    private fun label(name: String): String = runCatching {
        packageManager.getApplicationInfo(name, 0).loadLabel(packageManager).toString()
    }.getOrDefault("Applet")

    private fun pad(root: View) = root.setOnApplyWindowInsetsListener { view, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val bars: Insets = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        } else {
            @Suppress("DEPRECATION")
            view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
        }
        insets
    }

    private class Change(val shown: Boolean)

    /** Used on the main thread. These outlive a rotation, which replaces the activity during a change. */
    private companion object {
        val main = Handler(Looper.getMainLooper())
        val pending = mutableMapOf<String, Change>()
        /** One thread per applet keeps quick taps in order, and an applet that hangs delays only itself. */
        val queues = mutableMapOf<String, Executor>()
        var showing: AccessActivity? = null
    }
}
