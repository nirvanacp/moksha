package applet

import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import com.facebook.react.ReactActivity
import com.facebook.react.defaults.DefaultReactActivityDelegate
import computer.nirvana.moksha.client.ToolkitHost
import computer.nirvana.moksha.runtime.LocalService

/** Hosts the React Native screen in index.js. Most apps never need to change this file. */
class MainActivity : ReactActivity(), ToolkitHost {
    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        computer.nirvana.moksha.runtime.DebugControls.install(this)
    }
    override val configurationHash = Bindings.CONFIG
    override val moduleHash = Bindings.MODULE
    override val restorableScreens = emptySet<String>()
    override val services = emptyMap<String, LocalService>()
    override fun getMainComponentName() = "App"
    override fun createReactActivityDelegate() = object : DefaultReactActivityDelegate(this, mainComponentName) {
        override fun getLaunchOptions() = Bundle().apply {
            putFloat("topInset", topInset() / resources.displayMetrics.density)
        }
    }

    /** The space the status bar and a camera cutout take, in pixels. index.js keeps its content below it. */
    private fun topInset(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return windowManager.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id == 0) 0 else resources.getDimensionPixelSize(id)
    }
}
