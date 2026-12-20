package computer.nirvana.moksha.runtime

import android.os.Looper
import computer.nirvana.moksha.contracts.Versions
import java.io.Closeable
import org.json.JSONObject

/** One transport per embedded renderer. Only the trusted APK loader supplies configuration. */
class RendererBridge private constructor(private var handle: String) : Closeable {
    companion object {
        init { System.loadLibrary("moksha_host") }

        @JvmStatic private external fun exchange(handle: String, message: String): String

        @JvmStatic private external fun observe(handle: String, context: String, message: String): String

        private fun checkThread() {
            check(Looper.myLooper() == Looper.getMainLooper()) { "Renderer must use its host thread" }
        }

        @JvmStatic fun attach(configuration: String): RendererBridge {
            checkThread()
            require(configuration.length in 1..Versions.MAX_BYTES)
            val id = exchange("", configuration)
            require(id.matches(Regex("[0-9a-f]{32}"))) { "Embedded renderer registration failed" }
            return RendererBridge(id)
        }
    }

    private val ports = mutableMapOf<String, WebsitePort>()
    private val subscriptions = mutableMapOf<String, Pair<String, JSONObject>>()

    internal fun bind(context: String, port: WebsitePort) {
        check(context !in ports)
        subscriptions.values.filter { it.first == context }.forEach { port.watch(it.second) }
        ports[context] = port
    }

    internal fun detach(context: String, port: WebsitePort) {
        ports.remove(context, port)
    }

    private fun retirePorts() {
        ports.values.toList().forEach { it.close() }
        subscriptions.clear()
    }

    fun request(frame: String): String {
        checkThread()
        check(handle.isNotEmpty()) { "Renderer retired" }
        require(frame.length in 1..Versions.MAX_BYTES)
        val raw = exchange(handle, frame)
        val response = JSONObject(raw)
        if (response.optString("kind") != "reply") return raw
        when (response.getString("operation")) {
            "observe" -> {
                val ticket = response.getJSONObject("body")
                val context = JSONObject(frame).getJSONObject("body").getJSONObject("query").getString("context")
                subscriptions[ticket.getString("subscriptionId")] = context to ticket
                ports[context]?.watch(ticket)
            }
            "refresh" -> {
                val id = JSONObject(frame).getJSONObject("body").getString("subscriptionId")
                subscriptions[id]?.let { ports[it.first]?.refresh(id) }
            }
            "unsubscribe" -> {
                val id = JSONObject(frame).getJSONObject("body").getString("subscriptionId")
                subscriptions.remove(id)?.let { ports[it.first]?.unwatch(id) }
            }
            "acknowledge", "setVisibleRange" -> {
                val id = JSONObject(frame).getJSONObject("body").getString("subscriptionId")
                subscriptions[id]?.let {
                    val port = ports[it.first]
                    if (response.getString("operation") == "acknowledge") port?.schedule(id)
                    else port?.rangeChanged(id)
                }
            }
            "close" -> retirePorts()
        }
        return raw
    }

    internal fun reportBrowser(context: String, message: String): String {
        checkThread()
        check(handle.isNotEmpty())
        require(message.length in 1..Versions.MAX_BYTES)
        return observe(handle, context, message)
    }

    override fun close() {
        checkThread()
        if (handle.isEmpty()) return
        retirePorts()
        exchange(handle, "")
        handle = ""
    }
}
