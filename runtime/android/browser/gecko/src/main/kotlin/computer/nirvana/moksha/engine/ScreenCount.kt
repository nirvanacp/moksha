package computer.nirvana.moksha.engine

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * GeckoView follows Moksha's copy of ProcessLifecycleOwner, which no startup code of the applet knows.
 * Its own observer needs a fragment class that the applet does not have, so the applet's screens are
 * counted here instead.
 */
internal class ScreenCount(app: Application, private var started: Int, private var resumed: Int) :
    Application.ActivityLifecycleCallbacks {
    private val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
    private val main = Handler(Looper.getMainLooper())
    private val settle = Runnable { settle() }

    init {
        process.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        settle()
        app.registerActivityLifecycleCallbacks(this)
    }

    private fun settle() {
        main.removeCallbacks(settle)
        process.currentState = when {
            resumed > 0 -> Lifecycle.State.RESUMED
            started > 0 -> Lifecycle.State.STARTED
            else -> Lifecycle.State.CREATED
        }
    }

    /** A rotation or a change of screen briefly leaves none in front, so leaving waits as that library does. */
    private fun left() {
        main.removeCallbacks(settle)
        main.postDelayed(settle, 700)
    }

    override fun onActivityStarted(activity: Activity) { if (++started == 1) settle() }
    override fun onActivityResumed(activity: Activity) { if (++resumed == 1) settle() }
    override fun onActivityPaused(activity: Activity) { if (--resumed == 0) left() }
    override fun onActivityStopped(activity: Activity) { if (--started == 0) left() }
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
