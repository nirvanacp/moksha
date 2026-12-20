package computer.nirvana.moksha.runtime

import android.app.Activity
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import computer.nirvana.moksha.browser.BrowserLayer
import java.io.Closeable

/** Application-owned configuration. No reference from here to an Activity or attached window. */
class EmbeddedRuntime(private val configuration: String, safeScreens: Set<String>) {
    private val recoverable = safeScreens.toSet()

    /** Each distinct window slot has independent navigation and renderer authority. */
    fun attach(activity: Activity, slot: String): Window {
        check(Looper.myLooper() == Looper.getMainLooper())
        require(activity is SavedStateRegistryOwner)
        require(activity.lifecycle.currentState != Lifecycle.State.DESTROYED)
        require(slot.matches(Regex("[A-Za-z0-9_.-]{1,80}")))
        val registry = activity.savedStateRegistry
        val key = "computer.nirvana.moksha.window.$slot"
        val saved = registry.consumeRestoredStateForKey(key)?.getString("route")
        val bridge = RendererBridge.attach(configuration, recoverable, saved)
        val window = Window(activity, key, bridge)
        try {
            registry.registerSavedStateProvider(key) {
                Bundle().apply { bridge.checkpoint()?.let { putString("route", it) } }
            }
        } catch (error: Throwable) {
            bridge.close()
            throw error
        }
        try {
            activity.lifecycle.addObserver(window)
            return window
        } catch (error: Throwable) {
            window.close()
            throw error
        }
    }

    class Window internal constructor(
        private var owner: SavedStateRegistryOwner?,
        private val key: String,
        internal val bridge: RendererBridge
    ) : DefaultLifecycleObserver, Closeable {
        private val layers = mutableMapOf<String, BrowserLayer>()
        val closed get() = owner == null

        internal fun mount(
            context: String,
            container: FrameLayout,
            foreground: View,
            background: Int,
            configure: (WebView) -> Unit,
            retire: () -> Unit
        ): BrowserLayer {
            check(Looper.myLooper() == Looper.getMainLooper())
            val activity = checkNotNull(owner) as Activity
            check(context !in layers)
            val layer = BrowserLayer.attach(activity, container, foreground, background, configure) {
                layers.remove(context)
                retire()
            }
            layers[context] = layer
            return layer
        }

        fun reveal(context: String, show: Boolean) {
            check(Looper.myLooper() == Looper.getMainLooper())
            checkNotNull(layers[context]).reveal(show)
        }

        override fun onDestroy(owner: LifecycleOwner) = close()

        override fun close() {
            check(Looper.myLooper() == Looper.getMainLooper())
            val current = owner ?: return
            owner = null
            current.lifecycle.removeObserver(this)
            current.savedStateRegistry.unregisterSavedStateProvider(key)
            var failure: Throwable? = null
            for (resource in layers.values.toList() + bridge) {
                try {
                    resource.close()
                } catch (error: Throwable) {
                    if (failure == null) failure = error else failure.addSuppressed(error)
                }
            }
            layers.clear()
            failure?.let { throw it }
        }
    }
}
