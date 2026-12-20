package computer.nirvana.moksha.runtime

import android.os.Looper
import computer.nirvana.moksha.contracts.Versions
import java.io.Closeable
import org.json.JSONObject

/** One transport per embedded renderer. Only the trusted APK loader supplies configuration. */
class RendererBridge private constructor(
    private var handle: String,
    private val recoveryKeys: Map<String, String>,
) : Closeable {
    companion object {
        init { System.loadLibrary("moksha_host") }

        @JvmStatic private external fun clock(): Long
        fun startRequest(): Long = clock()
        @JvmStatic private external fun exchange(handle: String, message: String, started: Long): String

        @JvmStatic private external fun observe(handle: String, context: String, message: String): String

        private fun checkThread() {
            check(Looper.myLooper() == Looper.getMainLooper()) { "Renderer must use its host thread" }
        }

        @JvmStatic fun attach(configuration: String): RendererBridge =
            attach(configuration, emptySet(), null)

        /** The APK owner opts in to individual screens. Configuration changes invalidate old keys. */
        internal fun attach(configuration: String, safeScreens: Set<String>, saved: String?): RendererBridge {
            checkThread()
            require(configuration.length in 1..Versions.MAX_BYTES)
            val id = exchange("", configuration, clock())
            require(id.matches(Regex("[0-9a-f]{32}"))) { "Embedded renderer registration failed" }
            val keys = mutableMapOf<String, String>()
            try {
                if (safeScreens.isNotEmpty()) {
                    val routes = JSONObject(configuration).getJSONArray("routes")
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    val build = digest.digest(configuration.toByteArray())
                    for (index in 0 until routes.length()) {
                        val name = routes.getString(index)
                        if (name !in safeScreens) continue
                        digest.update(build)
                        keys[name] = android.util.Base64.encodeToString(
                            digest.digest(name.toByteArray()), android.util.Base64.NO_WRAP)
                    }
                }
                val bridge = RendererBridge(id, keys)
                val screen = keys.entries.firstOrNull { it.value == saved }?.key
                if (screen != null) {
                    val request = JSONObject().put("kind", "restore").put("screen", screen)
                    check(!JSONObject(bridge.reportBrowser("", request.toString())).has("transportError"))
                }
                return bridge
            } catch (failure: Exception) {
                exchange(id, "", clock())
                throw failure
            }
        }
    }

    internal fun checkpoint(): String? {
        if (recoveryKeys.isEmpty()) return null
        val state = JSONObject(reportBrowser("", """{"kind":"checkpoint"}"""))
        return recoveryKeys[state.optString("screen")]
    }

    private val ports = mutableMapOf<String, WebsitePort>()
    internal val activeSubscriptions: Int get() = subscriptions.size
    private val subscriptions = mutableMapOf<String, Pair<String, JSONObject>>()

    internal fun bind(context: String, port: WebsitePort) {
        check(context !in ports)
        subscriptions.values.filter { it.first == context }.forEach { port.watch(it.second) }
        ports[context] = port
    }

    internal var routeChanged: ((JSONObject) -> Unit)? = null
    private var session = ""

    internal fun revoke(id: String): JSONObject? {
        val ticket = subscriptions.remove(id)?.second ?: return null
        return JSONObject().put("contract", Versions.SDK_CONTRACT).put("kind", "event").put("operation", "status")
            .put("session", session).put("stream", id).put("id", "$id/revoked")
            .put("lifetime", ticket.getString("lifetime"))
            .put("body", JSONObject().put("code", "ownerChanged").put("recovery", "login"))
    }

    internal fun detach(context: String, port: WebsitePort) {
        ports.remove(context, port)
    }

    internal fun stopAccounts(files: WindowFiles) {
        checkThread()
        ports.values.toList().forEach { it.stop(files) }
    }

    internal fun resumeAccounts() {
        checkThread()
        ports.values.toList().forEach { it.start() }
    }

    internal fun lockAccounts(context: String? = null) {
        checkThread()
        if (context == null) ports.values.toList().forEach { it.lockAccount() }
        else ports[context]?.lockAccount()
    }

    private fun retirePorts() {
        ports.values.toList().forEach { it.close() }
        subscriptions.clear()
    }

    fun request(frame: String): String = request(frame, startRequest())

    /** Capture startRequest before dispatching to the main thread. */
    internal fun request(frame: String, started: Long): String {
        checkThread()
        check(handle.isNotEmpty()) { "Renderer retired" }
        require(frame.length in 1..Versions.MAX_BYTES)
        val raw = exchange(handle, frame, started)
        val response = JSONObject(raw)
        // A stale caller can receive contextReplaced while the real owner is still live.
        if (response.optString("transportError") == "serviceFailure") {
            close()
            return raw
        }
        if (response.optString("kind") != "reply") return raw
        when (response.getString("operation")) {
            "observe" -> {
                session = response.getString("session")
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
            "navigate" -> routeChanged?.invoke(response.getJSONObject("body"))
            "back" -> if (response.getJSONObject("body").getBoolean("handled")) {
                routeChanged?.let { notify ->
                    val route = JSONObject(reportBrowser("", """{"kind":"currentRoute"}"""))
                    if (!route.has("transportError") && route.opt("name") is String &&
                        route.optJSONObject("parameters") != null) notify(route)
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
        exchange(handle, "", clock())
        handle = ""
    }
}
