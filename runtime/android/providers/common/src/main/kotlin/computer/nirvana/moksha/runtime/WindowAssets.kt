package computer.nirvana.moksha.runtime

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import computer.nirvana.moksha.client.EmbeddedTransport
import org.json.JSONObject

internal abstract class WindowAssets(protected val assets: EmbeddedAssets) : AppletAssets {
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

    override fun removeProfile(context: Context, profile: String) = assets.removeProfile(context, profile)

}

internal class Attached(private val assets: EmbeddedAssets, private val window: EmbeddedRuntime.Window) :
    RuntimeWindow, PreviewWindow, LinkPanelWindow {
    override val transport = EmbeddedTransport(window)
    override val files get() = window.files
    override val closed get() = window.closed
    override var signal: ((String, JSONObject) -> Unit)?
        get() = window.signal
        set(value) { window.signal = value }
    override var presentation: ((String, Boolean) -> Unit)?
        get() = window.presentation
        set(value) { window.presentation = value }

    override fun mount(context: String, container: FrameLayout, foreground: View, color: Int, error: (String) -> Unit) =
        mount(context, container, foreground, color, SiteOptions(), error)
    override fun mount(context: String, container: FrameLayout, foreground: View, color: Int, options: SiteOptions,
                       error: (String) -> Unit) {
        assets.mount(window, context, container, foreground, color, options, error).start()
    }
    override fun mountPreview(context: String, host: FrameLayout, failure: (String) -> Unit) {
        val site = assets.mountPreview(window, context, host, failure)
        try {
            site.start()
        } catch (error: Throwable) {
            window.unmount(context)
            throw error
        }
    }
    override fun setAudioMuted(context: String, muted: Boolean) = window.setAudioMuted(context, muted)
    override fun place(context: String, place: PagePlace) = window.place(context, place)
    override fun control(context: String, name: String, arguments: String, done: (String?) -> Unit) =
        window.control(context, name, arguments, done)

    override fun unmount(context: String) = window.unmount(context)

    override fun loadPath(context: String, path: String) = window.loadPath(context, path)
    override fun openPath(context: String, path: String, back: Boolean, wanted: () -> Boolean, done: (Boolean) -> Unit) =
        window.openPath(context, path, back, wanted, done)
    override var placement: ((String, Float, Placement) -> Unit)?
        get() = window.placement
        set(value) { window.placement = value }
    override fun show(context: String, sheet: WebsiteSheet?, wanted: () -> Boolean, done: (Boolean) -> Unit) =
        window.show(context, sheet, wanted, done)
    override fun openLink(context: String, url: String, sheet: WebsiteSheet?, wanted: () -> Boolean,
                          done: (Boolean) -> Unit) = window.openLink(context, url, sheet, wanted, done)
    override fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel?, readerSize: Int,
                          wanted: () -> Boolean, done: (Boolean) -> Unit) =
        window.openLink(context, url, sheet, panel, readerSize, wanted, done)
    override fun asked(context: String) = window.asked(context)
    override fun cover(context: String, done: () -> Unit) = window.cover(context, done)
    override fun controls(context: String) = window.controls(context)
    override fun verifyAccount(context: String, done: (Boolean) -> Unit) = window.verifyAccount(context, done)
    override fun accountScope(context: String, done: (String?) -> Unit) = window.accountScope(context, done)
    override fun flushProfile(done: (Boolean) -> Unit) = window.flushProfile(done)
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
