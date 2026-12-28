package computer.nirvana.moksha.browser.engine

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.view.View
import computer.nirvana.moksha.ipc.RuntimeTarget
import java.io.File
import java.io.FileNotFoundException
import java.util.function.BiFunction

/**
 * GeckoView from the installed Moksha, running in this applet's own processes with this applet's own
 * data. The applet carries none of the engine. It loads one class from Moksha, whose name and calls
 * never change, and passes it framework types only, so either app can be updated without the other.
 */
object MokshaEngine {
    enum class State {
        READY,
        /** This build names no Moksha to trust. */
        UNNAMED,
        MISSING,
        /** Something else holds Moksha's package name. */
        UNTRUSTED,
        /** The installed Moksha does not speak this applet's contract. */
        OUTDATED,
        FAILED
    }

    /** Raise this only for a change that an installed Moksha cannot answer. Moksha keeps answering earlier ones. */
    private const val CONTRACT = 1
    private const val ENTRY = "computer.nirvana.moksha.engine.Entry"

    private class Loaded(val provider: Context, val entry: BiFunction<String, Array<Any?>, Any?>)

    private var loaded: Loaded? = null
    private var started = false
    private var broken = false
    /** A page has loaded something, so what fails afterwards is that page and not the engine. */
    private var proven = false

    /** The one Moksha this build trusts, by package and signing certificate. Null when the build names none. */
    fun trusted(assets: AssetManager): RuntimeTarget? {
        val policy = try {
            assets.open("moksha-runtime.txt").bufferedReader().use { it.readLines() }
        } catch (_: FileNotFoundException) {
            return null
        }
        require(policy.size == 2 && policy[0] in setOf("developer", "release"))
        return RuntimeTarget(policy[0] == "developer", policy[1])
    }

    /**
     * Whether pages can run in GeckoView now. Moksha can be installed or removed while the applet runs,
     * so only a loaded engine is remembered. Android ends this process before it replaces that code.
     */
    @Synchronized fun state(context: Context): State {
        if (broken) return State.FAILED
        if (loaded != null) return State.READY
        return try {
            val target = trusted(context.assets) ?: return State.UNNAMED
            target.verify(context.packageManager)
            val provider = context.createPackageContext(target.name,
                Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
            // Android names the directory after the instruction set, and one process runs only one.
            fun libraries(owner: Context) = File(owner.applicationInfo.nativeLibraryDir).name
            check(libraries(provider) == libraries(context)) { "Moksha runs another instruction set" }
            val type = try {
                provider.classLoader.loadClass(ENTRY)
            } catch (_: ClassNotFoundException) {
                return State.OUTDATED
            }
            @Suppress("UNCHECKED_CAST")
            val entry = type.getDeclaredConstructor().newInstance() as BiFunction<String, Array<Any?>, Any?>
            if (entry.apply("supports", arrayOf(CONTRACT)) != true) return State.OUTDATED
            loaded = Loaded(provider, entry)
            State.READY
        } catch (_: PackageManager.NameNotFoundException) {
            State.MISSING
        } catch (_: SecurityException) {
            State.UNTRUSTED
        } catch (error: Exception) {
            failed(error)
        } catch (error: LinkageError) {
            failed(error)
        }
    }

    private fun failed(error: Throwable): State {
        Log.e("Moksha", "GeckoView did not load from Moksha", error)
        return State.FAILED
    }

    /** One call into Moksha's engine, which [state] loaded. */
    fun call(name: String, vararg args: Any?): Any? = checkNotNull(loaded) { "GeckoView is not loaded" }
        .entry.apply(name, arrayOf(*args))

    /** Whether GeckoView runs in this process. A failed start is not tried again before the applet restarts. */
    fun start(context: Context): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (broken) return false
        if (started) return true
        if (state(context) != State.READY) return false
        try {
            call("start", context.applicationContext, loaded!!.provider, Slots.names, Slots.ISOLATED,
                Screens.started, Screens.resumed)
            started = true
        } catch (error: Exception) {
            failed(error)
        } catch (error: LinkageError) {
            failed(error)
        }
        broken = !started
        return started
    }

    /**
     * [events] receives what the page does. The view answers the page calls until `dispose`. Null when
     * the page did not open. An engine that fails before any page loaded is not tried again either.
     */
    fun page(context: Context, profile: String, origin: String, code: String, desktop: Boolean,
             events: BiFunction<String, Array<Any?>, Any?>): View? {
        if (!start(context)) return null
        val heard = BiFunction<String, Array<Any?>, Any?> { event, values ->
            if (event == "started") proven = true
            if (event == "unavailable") broken = true
            events.apply(if (event == "unavailable") "lost" else event, values)
        }
        return try {
            call("page", context, profile, origin, code, desktop, heard) as View
        } catch (error: Exception) {
            unopened(error)
        } catch (error: LinkageError) {
            unopened(error)
        }
    }

    private fun unopened(error: Throwable): View? {
        failed(error)
        if (!proven) broken = true
        return null
    }

    fun remove(context: Context, profile: String): Boolean {
        if (!start(context)) return false
        return call("remove", profile) as Boolean
    }

    fun configurationChanged(configuration: Configuration) {
        if (started) call("configuration", configuration)
    }

    internal fun service(stub: android.app.Service, name: String): android.app.Service {
        check(state(stub) == State.READY) { "GeckoView is not available" }
        return call("service", stub, loaded!!.provider, name) as android.app.Service
    }

    /** Null until a page has started the engine, because a copied picture lives in that process. */
    internal fun clipboard(): android.content.ContentProvider? =
        if (started) call("clipboard") as android.content.ContentProvider else null

    /** The screens already in front when the engine starts. It counts the later ones itself. */
    internal object Screens : Application.ActivityLifecycleCallbacks {
        var started = 0
            private set
        var resumed = 0
            private set
        override fun onActivityStarted(activity: Activity) { started++ }
        override fun onActivityResumed(activity: Activity) { resumed++ }
        override fun onActivityPaused(activity: Activity) { resumed-- }
        override fun onActivityStopped(activity: Activity) { started-- }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
