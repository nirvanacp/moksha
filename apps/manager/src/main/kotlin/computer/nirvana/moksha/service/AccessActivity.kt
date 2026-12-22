package computer.nirvana.moksha.service

import android.app.Activity
import android.graphics.Insets
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit

/** Lists the Lite applets the user allowed, and takes that access away again. */
class AccessActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        setTheme(Brand.style())
        super.onCreate(state)
        title = "Applets that use Moksha"
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val grants = Grants(this)
        val names = grants.packages()
        val page = Kit.Page(this, null)
        page.add(Kit.backTitle(this, "Back", ::finish, "Applets that use Moksha",
            "These applets run on the copy of Moksha on this phone. Their sign-ins and data stay in each applet."))
        if (names.isEmpty()) page.inset(Kit.empty(this, R.drawable.ns_shield, "No applets yet",
            "An applet with a small Moksha badge on its icon asks for access when you open it.", null, null), 0)
        for (name in names) {
            page.add(Kit.section(this, label(name)))
            page.card().add(Kit.Row(this).title(name).subtitleLines(2).build())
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
}
