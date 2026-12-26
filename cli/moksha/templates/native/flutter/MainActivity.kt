package applet

import computer.nirvana.moksha.client.ToolkitHost
import computer.nirvana.moksha.runtime.LocalService
import computer.nirvana.moksha.flutter.MokshaPlugin
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.android.RenderMode
import io.flutter.embedding.engine.FlutterEngine

class MainActivity : FlutterFragmentActivity(), ToolkitHost {
    override fun onPostCreate(savedInstanceState: android.os.Bundle?) {
        super.onPostCreate(savedInstanceState)
        computer.nirvana.moksha.runtime.DebugControls.install(this)
    }
    override val configurationHash = Bindings.CONFIG
    override val moduleHash = Bindings.MODULE
    override val restorableScreens = setOf("notes")
    override val services = mapOf("summary" to LocalService { operation, value ->
        require(operation == "count")
        value.toString().length.toString() + " characters saved"
    })
    override fun getRenderMode() = RenderMode.texture
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        io.flutter.plugin.common.MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "applet/settings")
            .setMethodCallHandler { call, result ->
                if (call.method == "accessibility") {
                    computer.nirvana.moksha.runtime.DebugControls.showSettings(this)
                    result.success(null)
                } else result.notImplemented()
            }
        if (!flutterEngine.plugins.has(MokshaPlugin::class.java)) flutterEngine.plugins.add(MokshaPlugin())
    }
}
