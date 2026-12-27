package computer.nirvana.moksha.react

import android.os.Handler
import android.os.Looper
import com.facebook.react.BaseReactPackage
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.module.model.ReactModuleInfo
import com.facebook.react.module.model.ReactModuleInfoProvider
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.client.ToolkitBridge
import computer.nirvana.moksha.client.ToolkitHost

class MokshaPackage : BaseReactPackage() {
    override fun getModule(name: String, reactContext: ReactApplicationContext): NativeModule? =
        if (name == "Moksha") MokshaModule(reactContext) else null

    override fun getReactModuleInfoProvider() = ReactModuleInfoProvider {
        mapOf("Moksha" to ReactModuleInfo("Moksha", MokshaModule::class.java.name, false, false, false, true))
    }
}

internal class MokshaModule(private val context: ReactApplicationContext) :
    NativeMokshaSpec(context), LifecycleEventListener {
    private val main = Handler(Looper.getMainLooper())
    private var bridge: ToolkitBridge? = null
    private var owner: String? = null
    @Volatile private var disposed = false

    init { context.addLifecycleEventListener(this) }
    override fun getName() = "Moksha"

    override fun request(token: String, operation: String, input: String, promise: Promise) {
        main.post {
            if (disposed) return@post promise.reject("contextReplaced", "Session ended")
            if (operation == "showSettings") {
                val activity = context.currentActivity
                if (activity !is ToolkitHost) return@post promise.reject("unavailable", "No applet Activity")
                computer.nirvana.moksha.runtime.MokshaSettings.show(activity)
                return@post promise.resolve("{}")
            }
            if (operation == "open") {
                val activity = context.currentActivity
                if (activity !is ToolkitHost) return@post promise.reject("unavailable", "No applet Activity")
                retire()
                owner = token
                try {
                    bridge = ToolkitBridge(activity, activity) { event ->
                        if (!disposed && owner == token) emitOnEvent(token + "\n" + event)
                    }
                } catch (_: RuntimeException) {
                    retire()
                    return@post promise.reject("unavailable", "Unable to attach")
                }
            }
            val current = bridge
            if (current == null || token != owner) return@post promise.reject("contextReplaced", "Session ended")
            if (operation == "close") {
                retire()
                return@post promise.resolve("{}")
            }
            current.request(operation, input).whenComplete { answer, failure ->
                when {
                    disposed || current !== bridge -> promise.reject("contextReplaced", "Session ended")
                    failure != null -> promise.reject((failure as? ClientFailure)?.code?.name ?: "unavailable", "Request failed")
                    else -> promise.resolve(answer)
                }
            }
        }
    }

    private fun retire() {
        val previous = bridge
        bridge = null
        owner = null
        previous?.close()
    }

    override fun onHostResume() { if (!disposed) emitOnEvent("attached") }
    override fun onHostPause() = Unit
    override fun onHostDestroy() {
        if (!disposed) emitOnEvent("detached")
        retire()
    }
    override fun invalidate() {
        disposed = true
        context.removeLifecycleEventListener(this)
        main.post { retire() }
        super.invalidate()
    }
}
