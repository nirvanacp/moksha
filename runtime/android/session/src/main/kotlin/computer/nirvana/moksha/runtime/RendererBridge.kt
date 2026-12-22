package computer.nirvana.moksha.runtime

import android.os.Looper
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.contracts.Versions
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.future.await
import org.json.JSONObject

/** A provider supplies exactly one endpoint per Activity window. */
interface RemoteRenderer : Closeable {
    fun invalidate(context: String, message: String): CompletableFuture<String>
    fun abort(error: Throwable)
    fun request(frame: String, timeout: Long): CompletableFuture<String>
    fun browser(context: String, message: String): CompletableFuture<String>
}

internal object ClientLibrary {
    private var loaded: String? = null

    private fun packaged(): String {
        val loader = ClientLibrary::class.java.classLoader as dalvik.system.BaseDexClassLoader
        return if (loader.findLibrary("moksha_local") != null) "moksha_local" else "moksha_host"
    }

    @Synchronized fun load(expected: String? = null) {
        val name = loaded ?: packaged()
        require(expected == null || name == expected)
        if (loaded == null) {
            System.loadLibrary(name)
            loaded = name
        }
        check(loaded == name)
    }
}

class RendererBridge private constructor(
    private var handle: String,
    private val recoveryKeys: Map<String, String>,
    internal val remote: RemoteRenderer? = null,
) : Closeable {
    companion object {

        @JvmStatic private external fun clock(): Long
        fun startRequest(): Long { ClientLibrary.load(); return clock() }
        @JvmStatic private external fun exchange(handle: String, message: String, started: Long): String

        @JvmStatic private external fun observe(handle: String, context: String, message: String): String

        private fun checkThread() {
            check(Looper.myLooper() == Looper.getMainLooper()) { "Renderer must use its host thread" }
        }

        @JvmStatic fun attach(configuration: String): RendererBridge =
            attach(configuration, emptySet(), null)

        /** The APK owner opts in to individual screens. Configuration changes invalidate old keys. */
        internal fun attach(configuration: String, safeScreens: Set<String>, saved: String?, remote: RemoteRenderer? = null): RendererBridge {
            checkThread()
            require(configuration.length in 1..Versions.MAX_BYTES)
            ClientLibrary.load(if (remote == null) "moksha_host" else "moksha_local")
            val id = if (remote == null) exchange("", configuration, clock()) else "remote"
            require(remote != null || id.matches(Regex("[0-9a-f]{32}"))) { "Embedded renderer registration failed" }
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
                val bridge = RendererBridge(id, keys, remote)
                val screen = keys.entries.firstOrNull { it.value == saved }?.key
                if (screen != null) {
                    val request = JSONObject().put("kind", "restore").put("screen", screen)
                    if (remote == null) check(!JSONObject(bridge.reportBrowser("", request.toString())).has("transportError"))
                    else {
                        bridge.lastCheckpoint = saved
                        bridge.restore = remote.browser("", request.toString())
                    }
                }
                return bridge
            } catch (failure: Exception) {
                if (remote == null) exchange(id, "", clock()) else remote.close()
                throw failure
            }
        }
    }

    private var restore: CompletableFuture<String>? = null
    private var revision = 0L
    private var lastCheckpoint: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    internal fun checkpoint(): String? {
        if (remote != null) return lastCheckpoint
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
        check(remote == null)
        return accept(frame, exchange(handle, frame, started))
    }

    internal fun submit(frame: String, started: Long, done: (String) -> Unit, fail: (Throwable) -> Unit) {
        if (remote == null) return done(request(frame, started))
        scope.launch {
            try {
                restore?.let { pending ->
                    try {
                        check(!JSONObject(pending.await()).has("transportError"))
                    } catch (error: Exception) {
                        // A checkpoint is optional. A dead channel will fail the fresh open.
                        if (error is CancellationException) throw error
                        lastCheckpoint = null
                    } finally {
                        if (restore === pending) restore = null
                    }
                }
                val request = JSONObject(frame)
                val timeout = request.getLong("timeoutMs") - (clock() - started)
                if (timeout <= 0) return@launch done("""{"transportError":"deadline"}""")
                val navigation = request.optString("operation") in setOf("navigate", "back")
                val raw = try {
                    remote.request(frame, timeout).await()
                } catch (fault: ProviderFailure) {
                    if (navigation && fault.code in setOf(FailureCode.deadline, FailureCode.uncertainExecution)) {
                        revision++
                        lastCheckpoint = null
                    }
                    throw fault
                }
                val reply = JSONObject(raw)
                if (navigation && reply.optString("transportError") in setOf("deadline", "uncertainExecution")) {
                    revision++
                    lastCheckpoint = null
                }
                val response = accept(frame, raw, reply, request)
                if (reply.optString("kind") == "reply") {
                    val body = reply.optJSONObject("body")
                    when (reply.optString("operation")) {
                        "open" -> saveRoute(body?.optJSONObject("route"))
                        "navigate" -> saveRoute(body)
                        "back" -> if (body?.optBoolean("handled") == true) {
                            // Use one read for both restoration and route listeners. Bound it by
                            // the original budget so a slow optional read cannot stall Back.
                            val version = ++revision
                            lastCheckpoint = null
                            val notify = routeChanged
                            if (notify != null || recoveryKeys.isNotEmpty()) {
                                val lookup = scope.launch readRoute@{
                                    val route = try { JSONObject(report("", """{"kind":"currentRoute"}""")) }
                                    catch (error: Exception) {
                                        if (error is CancellationException) throw error
                                        return@readRoute
                                    }
                                    if (revision == version && route.opt("name") is String &&
                                        route.optJSONObject("parameters") != null) {
                                        saveRoute(route)
                                        if (routeChanged === notify) notify?.invoke(route)
                                    }
                                }
                                // A late reply can still update listeners, but never overwrite a newer navigation.
                                val remaining = request.getLong("timeoutMs") - (clock() - started)
                                withTimeoutOrNull(minOf(remaining / 2, 100L)) { lookup.join() }
                            }
                        }
                    }
                }
                done(response)
            } catch (fault: Exception) { fail(fault) }
        }
    }

    private fun saveRoute(route: JSONObject?) {
        revision++
        lastCheckpoint = route?.takeIf { it.optJSONObject("parameters")?.length() == 0 }
            ?.let { recoveryKeys[it.optString("name")] }
    }

    private fun accept(frame: String, raw: String, response: JSONObject = JSONObject(raw),
                       request: JSONObject? = null): String {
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
                val context = (request ?: JSONObject(frame)).getJSONObject("body").getJSONObject("query").getString("context")
                subscriptions[ticket.getString("subscriptionId")] = context to ticket
                ports[context]?.watch(ticket)
            }
            "refresh" -> {
                val id = (request ?: JSONObject(frame)).getJSONObject("body").getString("subscriptionId")
                subscriptions[id]?.let { ports[it.first]?.refresh(id) }
            }
            "unsubscribe" -> {
                val id = (request ?: JSONObject(frame)).getJSONObject("body").getString("subscriptionId")
                subscriptions.remove(id)?.let { ports[it.first]?.unwatch(id) }
            }
            "acknowledge", "setVisibleRange" -> {
                val id = (request ?: JSONObject(frame)).getJSONObject("body").getString("subscriptionId")
                subscriptions[id]?.let {
                    val port = ports[it.first]
                    if (response.getString("operation") == "acknowledge") port?.schedule(id)
                    else port?.rangeChanged(id)
                }
            }
            "navigate" -> routeChanged?.invoke(response.getJSONObject("body"))
            "back" -> if (remote == null && response.getJSONObject("body").getBoolean("handled")) {
                routeChanged?.let { notify ->
                    scope.launch {
                        val route = runCatching { JSONObject(report("", """{"kind":"currentRoute"}""")) }.getOrNull()
                        if (route != null && !route.has("transportError") && route.opt("name") is String &&
                            route.optJSONObject("parameters") != null && routeChanged === notify) notify(route)
                    }
                }
            }
            "close" -> retirePorts()
        }
        return raw
    }

    internal suspend fun report(context: String, message: String): String =
        remote?.browser(context, message)?.await() ?: reportBrowser(context, message)

    internal fun signal(context: String, message: String) {
        if (remote == null) reportBrowser(context, message)
        // Signals invalidate document or account authority. If delivery cannot be
        // guaranteed, retire the window instead of using potentially stale proof.
        else remote.invalidate(context, message).whenComplete { _, error ->
            if (error != null) remote.abort(error)
        }
    }

    internal fun reportBrowser(context: String, message: String): String {
        checkThread()
        check(handle.isNotEmpty())
        require(message.length in 1..Versions.MAX_BYTES)
        check(remote == null)
        return observe(handle, context, message)
    }

    override fun close() {
        checkThread()
        if (handle.isEmpty()) return
        retirePorts()
        scope.cancel()
        if (remote == null) exchange(handle, "", clock()) else remote.close()
        handle = ""
    }
}
