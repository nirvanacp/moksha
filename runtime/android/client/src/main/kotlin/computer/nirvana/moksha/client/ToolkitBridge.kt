package computer.nirvana.moksha.client

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import computer.nirvana.moksha.contracts.*
import computer.nirvana.moksha.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.Closeable
import java.util.concurrent.CompletableFuture

/** Trust roots and services come from the installed APK, never from a script or channel. */
interface ToolkitHost {
    val configurationHash: String
    val moduleHash: String
    val services: Map<String, LocalService> get() = emptyMap()
    val restorableScreens: Set<String> get() = emptySet()
}

/** One instance per toolkit engine attachment. All entry points and event delivery run on main. */
class ToolkitBridge(private val activity: Activity, private val host: ToolkitHost,
                    private val event: (String) -> Unit) : Closeable, DefaultLifecycleObserver {
    private val main = Handler(Looper.getMainLooper())
    private val lifecycle = (activity as LifecycleOwner).lifecycle
    private val panels = mutableMapOf<String, FrameLayout>()
    /** The page controls of every panel. They stay above the toolkit, which hides the panels. */
    private val controls = FrameLayout(activity)
    private val pending = mutableSetOf<CompletableFuture<String>>()
    private val actions = mutableMapOf<Submission, Action>()
    private val watches = mutableMapOf<String, FeedClient.Watch>()
    private val streams = mutableMapOf<String, Stream>()
    private val services = host.services.toMap()
    private val content = checkNotNull(activity.findViewById<FrameLayout>(android.R.id.content))
    private var session: NativeSession? = null
    private var opening = false
    private var startup: CompletableFuture<*>? = null
    private var closed = false
    private var shown: String? = null
    private val views = mutableMapOf<View, Int>()
    private var spot = Placement.COVERING

    private val layout = android.view.ViewTreeObserver.OnGlobalLayoutListener { syncPanels() }

    // Toolkits may replace their root with setContentView while the site is visible.
    private fun syncPanels() {
        if (closed) return
        for (panel in panels.values) {
            if (panel.parent == null) content.addView(panel, 0)
        }
        order()
        val front = panels[shown] ?: return
        views.keys.removeIf { it.parent !== content }
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if (foreground(child) && views.putIfAbsent(child, child.visibility) == null) {
                // A root that appears while a page is in front has nothing to slide away.
                child.visibility = View.INVISIBLE
            }
        }
        if (spot == Placement.AWAY && content.getChildAt(content.childCount - 2) !== front) {
            front.bringToFront()
            controls.bringToFront()
        }
    }

    private fun foreground(child: View) = child !== controls && child !in panels.values

    private fun order() {
        if (panels.isEmpty()) return
        if (controls.parent == null) content.addView(controls, FrameLayout.LayoutParams(-1, -1))
        else if (content.getChildAt(content.childCount - 1) !== controls) controls.bringToFront()
    }

    /** The toolkit's views ride on the applet's surface, which the panel moves underneath them. */
    private fun place(context: String, offset: Float, next: Placement) {
        val panel = panels[context] ?: return
        val leaving = next == Placement.LEAVING || next == Placement.AWAY
        if (leaving && shown != context) {
            shown?.let { other ->
                session?.cover(other)
                settle()
            }
            shown = context
            for (i in 0 until content.childCount) {
                val child = content.getChildAt(i)
                if (foreground(child)) views.putIfAbsent(child, child.visibility)
            }
        }
        if (shown != context) return
        val before = spot
        spot = next
        panel.importantForAccessibility = if (leaving) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (next == Placement.AWAY) {
            views.keys.forEach { it.visibility = View.INVISIBLE }
            syncPanels()
        } else if (before == Placement.AWAY || (!leaving && before == Placement.LEAVING)) restore()
        for (view in views.keys) {
            view.translationY = offset
            // The panel's own header takes over as these views go.
            view.alpha = (1f - 2.5f * offset / panel.height.coerceAtLeast(1)).coerceIn(0f, 1f)
        }
        if (next == Placement.COVERING) settle()
    }

    private fun restore() {
        for ((view, visibility) in views) {
            view.visibility = visibility
            view.bringToFront()
        }
        order()
    }

    private fun settle() {
        restore()
        for (view in views.keys) {
            view.translationY = 0f
            view.alpha = 1f
        }
        views.clear()
        shown = null
        spot = Placement.COVERING
    }

    init {
        check(Looper.myLooper() == main.looper)
        content.viewTreeObserver.addOnGlobalLayoutListener(layout)
        lifecycle.addObserver(this)
    }

    private fun emit(type: String, value: Any, id: String? = null) {
        if (!closed) event(JSONObject().put("type", type).put("value", value).put("id", id).toString())
    }

    private fun present(context: String, visible: Boolean) {
        emit("website", JSONObject().put("context", context).put("visible", visible))
    }

    private fun sheet(body: JSONObject): WebsiteSheet? {
        val value = body.optJSONObject("sheet") ?: return null
        fun color(name: String) = if (value.isNull(name)) null else value.getLong(name).toInt()
        return WebsiteSheet(value.getString("title"), value.optString("detail"), color("color"), color("accent"),
            value.optString("until"))
    }

    private fun mount(client: NativeSession, context: String) {
        if (panels.containsKey(context)) return
        val panel = FrameLayout(activity)
        panel.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        panels[context] = panel
        content.addView(panel, 0, FrameLayout.LayoutParams(-1, -1))
        try {
            client.mount(context, panel, View(activity), Color.WHITE) { code ->
                emit("browser", JSONObject().put("context", context).put("code", code))
            }
            controls.addView(client.controls(context), FrameLayout.LayoutParams(-1, -1))
            order()
        } catch (failure: Exception) {
            content.removeView(panel)
            panels.remove(context)
            throw failure
        }
    }

    private fun open(body: JSONObject): CompletableFuture<JSONObject> {
        if (body.getInt("contract") != Versions.SDK_CONTRACT) return failed(FailureCode.incompatible)
        if (opening || session != null) return failed(FailureCode.conflict)
        opening = true
        val result = CompletableFuture<JSONObject>()
        val assets = activity.applicationContext.assets
        val config = host.configurationHash
        val module = host.moduleHash
        val restore = host.restorableScreens.toSet()
        val loading = CompletableFuture.supplyAsync { RuntimeProvider.load(assets, config, module, services.keys) }
        startup = loading
        loading.whenComplete { loaded, error -> main.post {
                startup = null
                if (closed || error != null) {
                    opening = false
                    val failure = generateSequence(error) { it.cause }.take(12).filterIsInstance<ProviderFailure>().firstOrNull()
                    result.completeExceptionally(ClientFailure(if (closed) FailureCode.contextReplaced
                        else failure?.code ?: FailureCode.invalidInput))
                    return@post
                }
                val attaching = NativeSession.open(activity, "toolkit", loaded, services, restore,
                    signal = { name, data -> emit(name, data) }) { fault ->
                    main.post { if (!closed) { emit("retired", fault.code.name); close() } }
                }
                startup = attaching
                attaching.whenComplete { client, failure -> main.post settle@{
                    startup = null
                    opening = false
                    if (closed || failure != null) {
                        client?.close()
                        result.completeExceptionally(failure ?: ClientFailure(FailureCode.contextReplaced))
                        return@settle
                    }
                    session = client
                    try {
                        client.presentation(::present)
                        client.placement(::place)
                        for (context in loaded.initialContexts) mount(client, context)
                        result.complete(JSONObject(client.ready))
                    } catch (_: Exception) {
                        result.completeExceptionally(ClientFailure(FailureCode.unavailable))
                        close()
                    }
                } }
            } }
        return result
    }

    /** Encode on the client worker. Keep one delivered and one replacement
     * per stream until the toolkit commits the previous delivery. */
    private inner class Stream(val id: String) {
        private var next: String? = null
        private var posted = false
        private var sequence = 0L
        private var awaiting: String? = null

        fun update(snapshot: Snapshot) {
            val data = JSONObject().put("revision", snapshot.revision).put("start", snapshot.start)
                .put("cached", snapshot.cached).put("ageMs", snapshot.ageMs).put("total", snapshot.total).put("complete", snapshot.complete)
                .put("generation", snapshot.scope[0]).put("turn", snapshot.scope[1]).put("ownerEpoch", snapshot.scope[2])
            val ids = JSONArray()
            val values = JSONObject()
            for (row in snapshot.rows) {
                ids.put(row.id)
                values.put(row.id, JSONTokener(row.json).nextValue())
            }
            val raw = JSONObject().put("type", "rows").put("id", id)
                .put("value", data.put("orderedIds", ids).put("upserts", values)).toString()
            if (raw.toByteArray().size > 1024 * 1024) {
                fail(ClientFailure(FailureCode.overload))
                return
            }
            synchronized(this) {
                next = raw
                schedule()
            }
        }

        @Synchronized fun acknowledge(token: String) {
            if (token != awaiting) throw ClientFailure(FailureCode.outOfSync)
            awaiting = null
            schedule()
        }

        private fun schedule() {
            if (posted || awaiting != null || next == null) return
            posted = true
            main.post {
                if (closed || streams[id] !== this) return@post
                val token = (++sequence).toString()
                val raw = synchronized(this) {
                    posted = false
                    awaiting = token
                    next.also { next = null }
                } ?: return@post
                event("""{"sequence":"$token","delivery":$raw}""")
            }
        }

        fun fail(fault: ClientFailure) {
            main.post {
                if (streams[id] !== this) return@post
                streams.remove(id)
                watches.remove(id)?.close()
                emit("error", errorBody(fault), id)
            }
        }
    }

    private fun observe(client: NativeSession, body: JSONObject): CompletableFuture<JSONObject> {
        val id = body.getString("id")
        require(id.length in 1..128)
        if (streams.size >= 64) return failed(FailureCode.overload)
        if (id in streams) return failed(FailureCode.conflict)
        val spec = body.getJSONObject("query")
        val args = spec.getJSONObject("arguments")
        val query = Query(spec.getString("context"), spec.getString("feed"),
            args.keys().asSequence().associateWith { args.get(it) }, spec.getString("ownerScope"),
            strings(spec.getJSONArray("projection")), spec.getString("cache"))
        val bounds = range(body)
        mount(client, query.context)
        val stream = Stream(id)
        streams[id] = stream
        val ready = CompletableFuture<JSONObject>()
        client.observe(query, bounds, stream::update, stream::fail).whenComplete { watch, fault ->
            main.post {
                if (closed || streams[id] !== stream || fault != null) {
                    if (streams[id] === stream) streams.remove(id)
                    watch?.close()
                    ready.completeExceptionally(fault ?: ClientFailure(FailureCode.cancelled))
                } else {
                    watches[id] = watch
                    ready.complete(JSONObject())
                }
            }
        }
        return ready
    }

    private fun strings(input: JSONArray) = (0 until input.length()).map(input::getString)
    private fun range(body: JSONObject) = body.getJSONObject("range").let { Bounds(it.getInt("start"), it.getInt("end")) }
    private fun identity(body: JSONObject) = Submission(body.getString("context"), body.getString("command"),
        body.getString("target"), body.getString("submissionId"), body.getString("attemptId"), body.getString("beforeRevision"))

    private object Json : Codec<Any> {
        override fun encode(value: Any) = if (value is String) JSONObject.quote(value) else value.toString()
        override fun decode(json: String): Any = JSONTokener(json).nextValue()
    }

    private fun receipt(value: Receipt?) = JSONObject().put("receipt", value?.let {
        JSONObject().put("status", it.status).put("submissionId", it.submissionId).put("attemptId", it.attemptId)
    } ?: JSONObject.NULL)

    private fun preview(client: NativeSession, body: JSONObject): CompletableFuture<JSONObject> {
        val grant = client.files.grantForHandle(body.getString("handle")) ?: return failed(FailureCode.permissionDenied)
        val width = body.getInt("width")
        val height = body.getInt("height")
        if (width !in 1..256 || height !in 1..256) return failed(FailureCode.invalidInput)
        return client.files.preview(grant, width, height).thenApplyAsync { bitmap ->
            val bytes = java.io.ByteArrayOutputStream()
            val scale = minOf(1.0, width.toDouble() / bitmap.width, height.toDouble() / bitmap.height)
            val thumb = if (scale == 1.0) bitmap else android.graphics.Bitmap.createScaledBitmap(
                bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
            if (!thumb.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes) || bytes.size() > 384 * 1024)
                throw ClientFailure(FailureCode.overload)
            JSONObject().put("png", android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP))
        }
    }

    private fun dispatch(op: String, body: JSONObject): CompletableFuture<JSONObject> {
        if (op == "open") return open(body)
        val client = session ?: return failed(FailureCode.contextReplaced)
        val id = body.optString("id")
        fun site(): String = body.getString("context").also { mount(client, it) }
        fun watch() = watches[id] ?: throw ClientFailure(FailureCode.contextReplaced)
        return when (op) {
            "observe" -> observe(client, body)
            "unsubscribe" -> {
                streams.remove(id)
                watches.remove(id)?.close()
                CompletableFuture.completedFuture(JSONObject())
            }
            "acknowledge" -> {
                val stream = streams[id] ?: return failed(FailureCode.contextReplaced)
                stream.acknowledge(body.getString("sequence"))
                CompletableFuture.completedFuture(JSONObject())
            }
            "refresh" -> watch().refresh().thenApply { JSONObject().put("revision", it) }
            "setVisibleRange" -> watch().setVisibleRange(range(body)).thenApply { JSONObject() }
            "diagnostic" -> {
                val elapsed = body.opt("elapsedMs")
                val category = body.opt("category")
                if (body.length() != 2 || elapsed !is Int || category !is String) return failed(FailureCode.invalidInput)
                client.diagnostic(category, elapsed).thenApply { JSONObject() }
            }
            "back" -> client.back().thenApply { JSONObject().put("handled", it) }
            "navigate" -> {
                val route = body.getJSONObject("destination")
                client.navigate(Destination(route.getString("name"), route.getJSONObject("parameters").toString()),
                    Mode.valueOf(body.getString("mode").uppercase())).thenApply {
                    JSONObject().put("name", it.name).put("parameters", JSONObject(it.parameters))
                }
            }
            "loadPath" -> {
                val path = body.opt("path") as? String ?: return failed(FailureCode.invalidInput)
                client.loadPath(site(), path).thenApply { JSONObject().put("handled", it) }
            }
            "openPath" -> {
                val path = body.opt("path") as? String ?: return failed(FailureCode.invalidInput)
                client.openPath(site(), path, body.optBoolean("back")).thenApply { JSONObject().put("handled", it) }
            }
            "showWebsite" -> sheet(body).let { sheet ->
                val visible = body.optBoolean("visible", true)
                if (visible && sheet != null) client.showWebsite(site(), sheet) else client.showWebsite(site(), visible)
            }.thenApply { JSONObject().put("handled", it) }
            "openLink" -> client.openLink(site(), body.getString("url"), sheet(body)).thenApply { JSONObject().put("handled", it) }
            "verifyAccount" -> client.verifyAccount(site()).thenApply { JSONObject().put("verified", it) }
            "actionRevision" -> client.actionRevision(site(), body.getString("command"), body.getString("target"))
                .thenApply { JSONObject().put("revision", it) }
            "perform" -> {
                val key = identity(body)
                if (key in actions) return failed(FailureCode.conflict)
                val action = client.perform(key, body.getJSONObject("arguments"), Json)
                actions[key] = action
                action.outcome.whenComplete { _, _ -> main.post { actions.remove(key, action) } }.thenApply(::receipt)
            }
            "cancel" -> actions[identity(body)]?.cancel()?.thenApply { JSONObject().put("cancelled", it) }
                ?: CompletableFuture.completedFuture(JSONObject().put("cancelled", false))
            "lookup" -> client.lookup(identity(body)).thenApply(::receipt)
            "markReviewed" -> client.markReviewed(identity(body)).thenApply(::receipt)
            "storageGet" -> client.get(body.getString("collection"), body.getString("key"), Json).thenApply {
                JSONObject().put("revision", it?.revision ?: JSONObject.NULL).put("value", it?.value)
            }
            "storagePut" -> client.put(body.getString("collection"), body.getString("key"), body.get("value"),
                body.get("expectedRevision").let { if (it == JSONObject.NULL) null else it as String }, Json)
                .thenApply { JSONObject().put("revision", it) }
            "service" -> client.service(body.getString("service"), body.getString("operation"), body.get("arguments"), Json, Json)
                .thenApply { JSONObject().put("value", it) }
            "pickFiles" -> client.files.pick(strings(body.getJSONArray("types")), body.getBoolean("multiple")).thenApply { files ->
                val list = JSONArray()
                files.forEach { file ->
                    list.put(JSONObject().put("handle", file.handle).put("expiresMs", file.expiresMs.toString()))
                }
                JSONObject().put("files", list)
            }
            "preview" -> preview(client, body)
            "releaseFile" -> {
                val file = client.files.grantForHandle(body.getString("handle")) ?: return failed(FailureCode.permissionDenied)
                client.files.release(file).thenApply { JSONObject() }
            }
            else -> failed(FailureCode.unavailable)
        }
    }

    private fun errorBody(cause: Throwable): JSONObject {
        val error = (cause as? java.util.concurrent.CompletionException)?.cause ?: cause
        val code = when (error) {
            is ClientFailure -> error.code
            is FileFailure -> error.code
            else -> FailureCode.invalidInput
        }
        return JSONObject().put("code", code.name).put("recovery", (error as? ClientFailure)?.recovery ?: "none")
            .put("currentRevision", (error as? ClientFailure)?.revision)
    }

    fun request(operation: String, data: String): CompletableFuture<String> {
        check(Looper.myLooper() == main.looper)
        if (closed) return failed(FailureCode.contextReplaced)
        if (pending.size >= 64) return failed(FailureCode.overload)
        val result = CompletableFuture<String>()
        pending.add(result)
        try {
            require(data.length <= Versions.MAX_BYTES && data.toByteArray().size <= Versions.MAX_BYTES)
            val input = JSONObject(data)
            val grant = if (operation == "preview") session?.files?.grantForHandle(input.getString("handle")) else null
            dispatch(operation, input).whenComplete { value, fault -> main.post {
                pending.remove(result)
                if (closed) result.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
                else result.complete(JSONObject().apply {
                    when {
                        fault != null -> put("error", errorBody(fault))
                        grant != null && session?.files?.canDeliver(grant) != true ->
                            put("error", errorBody(ClientFailure(FailureCode.permissionDenied)))
                        else -> put("value", value)
                    }
                }.toString())
            } }
        } catch (error: Exception) {
            pending.remove(result)
            result.complete(JSONObject().put("error", errorBody(error)).toString())
        }
        return result
    }

    override fun onStart(owner: LifecycleOwner) = emit("lifecycle", "active")
    override fun onStop(owner: LifecycleOwner) = emit("lifecycle", "suspended")
    override fun onDestroy(owner: LifecycleOwner) = close()

    override fun close() {
        check(Looper.myLooper() == main.looper)
        if (closed) return
        closed = true
        startup?.cancel(false)
        startup = null
        content.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(layout)
        lifecycle.removeObserver(this)
        shown?.let {
            settle()
            panels[it]?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        pending.toList().forEach { it.completeExceptionally(ClientFailure(FailureCode.contextReplaced)) }
        pending.clear()
        streams.clear()
        watches.values.forEach { it.close() }
        watches.clear()
        actions.clear()
        session?.close()
        session = null
        panels.values.forEach { content.removeView(it) }
        content.removeView(controls)
        panels.clear()
    }
}