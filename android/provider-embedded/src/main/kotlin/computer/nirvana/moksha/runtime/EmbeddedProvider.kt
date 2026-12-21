package computer.nirvana.moksha.runtime

import android.app.Activity
import android.content.res.AssetManager
import android.view.View
import android.widget.FrameLayout
import computer.nirvana.moksha.client.EmbeddedTransport
import org.json.JSONObject
import java.util.concurrent.CompletableFuture

class EmbeddedProvider : RuntimeProvider {
    override fun prepare(assets: AssetManager, configurationHash: String, moduleHash: String, services: Set<String>): AppletAssets =
        Prepared(EmbeddedAssets.load(assets, configurationHash, moduleHash, services))

    private class Prepared(private val assets: EmbeddedAssets) : AppletAssets {
        private val configuration get() = assets.configuration
        override val applet get() = assets.applet

        private val manifest = JSONObject(configuration)
        override val initialContexts = manifest.getJSONArray("contexts").let { sites ->
            (0 until sites.length()).map { sites.getJSONObject(it) }
                .filterNot { it.optBoolean("lazy") }.map { it.getString("id") }
        }
        override val capabilities = manifest.getJSONArray("capabilities").let { values ->
            List(values.length()) { values.getString(it) }
        }

        override fun attach(activity: Activity, slot: String, restore: Set<String>,
                            services: Map<String, LocalService>): CompletableFuture<RuntimeWindow> {
            val runtime = EmbeddedRuntime(configuration, restore, assets.bindServices(activity, services))
            return CompletableFuture.completedFuture(Attached(assets, runtime.attach(activity, slot)))
        }
    }

    private class Attached(private val assets: EmbeddedAssets, private val window: EmbeddedRuntime.Window) : RuntimeWindow {
        override val transport = EmbeddedTransport(window)
        override val files get() = window.files
        override val closed get() = window.closed
        override var signal: ((String, JSONObject) -> Unit)?
            get() = window.signal
            set(value) { window.signal = value }
        override var presentation: ((String, Boolean) -> Unit)?
            get() = window.presentation
            set(value) { window.presentation = value }

        override fun mount(context: String, container: FrameLayout, foreground: View, color: Int, error: (String) -> Unit) {
            assets.mount(window, context, container, foreground, color, error).start()
        }

        override fun loadPath(context: String, path: String) = window.loadPath(context, path)
        override fun reveal(context: String, visible: Boolean) = window.reveal(context, visible)
        override fun verifyAccount(context: String, done: (Boolean) -> Unit) = window.verifyAccount(context, done)
        override fun revision(context: String, command: String, target: String, done: (String?) -> Unit) =
            window.revision(context, command, target, done)
        override fun action(identity: Submission, arguments: String?, consume: Boolean, done: (String?, String?) -> Unit) =
            window.action(identity, arguments, consume, done)
        override fun cancel(identity: Submission) = window.cancel(identity)
        override fun diagnostic(): ((DebugStage, Long) -> Unit)? {
            val run = window.diagnostics() ?: return null
            return { stage, elapsed -> run.event(DebugLayer.UI, stage, duration = elapsed) }
        }
    }
}
