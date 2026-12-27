package computer.nirvana.moksha.flutter

import android.app.Activity
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.client.ToolkitBridge
import computer.nirvana.moksha.client.ToolkitHost
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class MokshaPlugin : FlutterPlugin, ActivityAware, MethodChannel.MethodCallHandler {
    private var channel: MethodChannel? = null
    private var activity: Activity? = null
    private var bridge: ToolkitBridge? = null
    private var generation = 0L

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel = MethodChannel(binding.binaryMessenger, "moksha/session")
        channel!!.setMethodCallHandler(this)
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activity = binding.activity
        channel?.invokeMethod("attached", null)
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        val owner = activity
        if (call.method == "close") {
            retire()
            return result.success(null)
        }
        if (owner !is ToolkitHost) return result.error("unavailable", null, null)
        if (call.method == "showSettings") {
            computer.nirvana.moksha.runtime.MokshaSettings.show(owner)
            return result.success(null)
        }
        val payload = call.arguments as? String ?: return result.error("invalidInput", null, null)
        if (call.method == "open") {
            // A Dart hot restart keeps the plugin but loses its previous listeners.
            retire()
            val token = generation
            try {
                bridge = ToolkitBridge(owner, owner) { event ->
                    if (generation == token) channel?.invokeMethod("event", event)
                }
            } catch (_: RuntimeException) {
                return result.error("unavailable", null, null)
            }
        }
        val current = bridge ?: return result.error("contextReplaced", null, null)
        current.request(call.method, payload).whenComplete { answer, failure ->
            when {
                current !== bridge -> result.error("contextReplaced", null, null)
                failure != null -> result.error((failure as? ClientFailure)?.code?.name ?: "unavailable", null, null)
                else -> result.success(answer)
            }
        }
    }

    private fun retire() {
        generation++
        val old = bridge
        bridge = null
        old?.close()
    }

    override fun onDetachedFromActivity() {
        retire()
        activity = null
        channel?.invokeMethod("detached", null)
    }

    override fun onDetachedFromActivityForConfigChanges() = onDetachedFromActivity()
    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) = onAttachedToActivity(binding)
    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
        activity = null
        retire()
    }
}
