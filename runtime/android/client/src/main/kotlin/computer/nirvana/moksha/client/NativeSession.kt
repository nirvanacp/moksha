package computer.nirvana.moksha.client

import android.app.Activity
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
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Shared Android binding. Codecs belong to the applet and need no knowledge of renderer frames. */
fun interface Decoder<T> { fun decode(json: String): T }
interface Codec<T> : Decoder<T> { fun encode(value: T): String }
data class Document<T>(val revision: String, val value: T)
data class Destination @JvmOverloads constructor(val name: String, val parameters: String = "{}")
enum class Mode { PUSH, REPLACE, OPEN, SELECT }

sealed interface SessionSignal {
    data class Route(val destination: Destination) : SessionSignal
    data class Website(val context: String, val visible: Boolean) : SessionSignal
    data class Account(val context: String, val epoch: String, val verified: Boolean) : SessionSignal
    data class ActionChanged(val receipt: Receipt) : SessionSignal
    data class Status(val code: FailureCode) : SessionSignal
}

class NativeSession private constructor(
    private val observers: java.util.concurrent.CopyOnWriteArrayList<(SessionSignal) -> Unit>,
    private val window: RuntimeWindow,
    private val feeds: FeedClient, val initial: Destination, internal val ready: String
) : Closeable {
    companion object {
        private val main = Handler(Looper.getMainLooper())

        private fun destination(value: JSONObject) =
            Destination(value.getString("name"), value.getJSONObject("parameters").toString())

        fun open(activity: Activity, slot: String, assets: AppletAssets, services: Map<String, LocalService>,
                 restore: Set<String>, signal: ((String, JSONObject) -> Unit)? = null,
                 terminal: (ClientFailure) -> Unit): CompletableFuture<NativeSession> =
            open(activity, slot, assets, services, restore, profile = null, signal, terminal)

        fun open(activity: Activity, slot: String, assets: AppletAssets, services: Map<String, LocalService>,
                 restore: Set<String>, profile: String?, signal: ((String, JSONObject) -> Unit)? = null,
                 terminal: (ClientFailure) -> Unit): CompletableFuture<NativeSession> {
            check(Looper.myLooper() == main.looper)
            val ready = CompletableFuture<NativeSession>()
            val pending = try {
                assets.attach(activity, slot, restore, services, profile)
            } catch (error: Exception) {
                ready.completeExceptionally(openFailure(error))
                return ready
            }
            val timeout = object : Runnable {
                override fun run() {
                    if (ready.isDone) return
                    if (activity.isDestroyed || activity.isFinishing) {
                        ready.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
                        return
                    }
                    if (pending is InteractiveOpening) {
                        val remaining = pending.lastResumeUptime + 15000 - android.os.SystemClock.uptimeMillis()
                        if (pending.waitingForUser || remaining > 0) {
                            main.postDelayed(this, if (pending.waitingForUser) 15000 else remaining)
                            return
                        }
                    }
                    ready.completeExceptionally(ClientFailure(FailureCode.deadline))
                }
            }
            val lifecycle = (activity as? LifecycleOwner)?.lifecycle
            val observer = object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    ready.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
                }
            }
            lifecycle?.addObserver(observer)
            main.postDelayed(timeout, 15000)
            ready.whenComplete { _, error ->
                main.removeCallbacks(timeout)
                main.post { lifecycle?.removeObserver(observer) }
                if (error != null) pending.cancel(false)
            }
            pending.whenComplete { window, error ->
                if (error != null) ready.completeExceptionally(openFailure(error))
                else {
                    val start = Runnable {
                        if (ready.isDone || activity.isDestroyed || activity.isFinishing || window.closed) {
                            window.transport.close()
                            ready.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
                        } else connect(assets, window, signal, terminal, ready)
                    }
                    if (Looper.myLooper() == main.looper) start.run() else main.post(start)
                }
            }
            return ready
        }

        private fun openFailure(error: Throwable): ClientFailure {
            val failure = if (error is java.util.concurrent.CompletionException) error.cause else error
            return ClientFailure((failure as? ProviderFailure)?.code ?: FailureCode.invalidInput)
        }

        private fun connect(assets: AppletAssets, window: RuntimeWindow, signal: ((String, JSONObject) -> Unit)?,
                            terminal: (ClientFailure) -> Unit, ready: CompletableFuture<NativeSession>) {
            var attaching: Transport? = window.transport
            try {
                val observers = java.util.concurrent.CopyOnWriteArrayList<(SessionSignal) -> Unit>()
                window.presentation = { context, visible ->
                    val event = SessionSignal.Website(context, visible)
                    for (observer in observers) {
                        try { observer(event) } catch (_: RuntimeException) { observers.remove(observer) }
                    }
                }
                window.signal = signal ?: { name, data ->
                    if (observers.isNotEmpty()) {
                        val event = when (name) {
                            "route" -> SessionSignal.Route(destination(data))
                            "account" -> SessionSignal.Account(data.getString("context"),
                                data.getString("ownerEpoch"), data.getBoolean("verified"))
                            "action" -> SessionSignal.ActionChanged(Receipt(data.getString("submissionId"),
                                data.getString("attemptId"), data.getString("status")))
                            "status" -> SessionSignal.Status(FailureCode.valueOf(data.getString("code")))
                            else -> null
                        }
                        if (event != null) for (observer in observers) {
                            try { observer(event) } catch (_: RuntimeException) { observers.remove(observer) }
                        }
                    }
                }
                val feeds = FeedClient(window.transport) { fault ->
                    observers.clear()
                    terminal(fault)
                }
                ready.whenComplete { _, error -> if (error != null) feeds.close() }
                attaching = null
                val open = JSONObject().put("contracts", JSONArray().put(Versions.SDK_CONTRACT))
                    .put("appletId", assets.applet).put("lifetime", UUID.randomUUID().toString())
                    .put("features", JSONArray(assets.capabilities))
                feeds.frames.request(Operation.open, open.toString()).whenComplete { body, fault ->
                    if (fault != null) ready.completeExceptionally(fault)
                    else try {
                        val route = destination(JSONObject(body).getJSONObject("route"))
                        ready.complete(NativeSession(observers, window, feeds, route, body))
                    } catch (_: Exception) {
                        ready.completeExceptionally(ClientFailure(FailureCode.outOfSync))
                    }
                }
            } catch (error: Exception) {
                attaching?.close()
                ready.completeExceptionally(openFailure(error))
            }
        }
    }

    /** Called on the main thread. Close the registration when its screen leaves. */
    fun onSignal(observer: (SessionSignal) -> Unit): Closeable {
        check(!closed)
        observers.add(observer)
        if (closed) observers.remove(observer)
        return Closeable { observers.remove(observer) }
    }
    internal fun presentation(observer: (String, Boolean) -> Unit) { window.presentation = observer }
    internal fun placement(observer: (String, Float, Placement) -> Unit) { window.placement = observer }
    internal fun cover(context: String) = window.cover(context) {}
    internal fun controls(context: String) = window.controls(context)

    val files get() = window.files
    val closed get() = feeds.frames.isClosed

    /** Mount on the Activity thread after opening. Only the site URL from the packaged manifest can start. */
    fun mount(context: String, container: FrameLayout, foreground: View, color: Int, error: (String) -> Unit) =
        mount(context, container, foreground, color, SiteOptions(), error)

    fun mount(context: String, container: FrameLayout, foreground: View, color: Int, options: SiteOptions,
              error: (String) -> Unit) {
        check(Looper.myLooper() == main.looper)
        if (closed) throw ClientFailure(FailureCode.contextReplaced)
        window.mount(context, container, foreground, color, options) { if (!closed) error(it) }
    }

    fun mountPreview(context: String, host: FrameLayout, failure: (String) -> Unit) {
        check(Looper.myLooper() == main.looper)
        if (closed) throw ClientFailure(FailureCode.contextReplaced)
        val provider = window as? PreviewWindow ?: throw ClientFailure(FailureCode.incompatible)
        provider.mountPreview(context, host) { if (!closed) failure(it) }
    }

    /** Retires a lazy context's page. False while it is in front or an action runs in it. */
    fun unmount(context: String): CompletableFuture<Boolean> = onWindow { it.complete(window.unmount(context)) }

    fun loadPath(context: String, path: String): CompletableFuture<Boolean> =
        onWindow { it.complete(window.loadPath(context, path)) }

    /**
     * Moves a single-page site to [path] without loading a new document, and answers true once the
     * account is proven there. With [back] the site returns to its previous address, which must be
     * [path]. Running actions finish first. A newer call can end this one.
     * False includes missing account proof even if the site moved. A context without an account
     * reader always answers false. Only fall back to [loadPath] for a still-current request and
     * verify the account again before showing private rows.
     */
    fun openPath(context: String, path: String, back: Boolean): CompletableFuture<Boolean> =
        onSurface { window.openPath(context, path, back, { !it.isDone }, it::complete) }

    /**
     * Shows the site once its current document has painted, so a caller can follow loadPath with this
     * and never flash the page before it. Wait for loadPath to finish first. False means that the
     * page could not load in time, that the applet opened another one since or that the person went
     * back first. Hiding the site answers once the applet covers it again, so an
     * account check can follow at once.
     */
    fun showWebsite(context: String, visible: Boolean): CompletableFuture<Boolean> =
        if (visible) reveal(context, null) else onSurface { result ->
            window.cover(context) {
                if (window.closed) result.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
                else result.complete(true)
            }
            null
        }

    /** Names what the person was reading in the applet's header while the page is in front. */
    fun showWebsite(context: String, sheet: WebsiteSheet): CompletableFuture<Boolean> = reveal(context, sheet)

    private fun reveal(context: String, sheet: WebsiteSheet?): CompletableFuture<Boolean> {
        // Another load can already be queued ahead of this. Its page is not the one meant here.
        val asked = window.asked(context)
        return onSurface {
            if (window.asked(context) == asked) window.show(context, sheet, { !it.isDone }, it::complete)
            else {
                it.complete(false)
                null
            }
        }
    }

    /**
     * Opens any http or https address over the applet in a browser that shares nothing with the
     * applet's site. The person stays in the applet and closes the page to return.
     */
    @JvmOverloads fun openLink(context: String, url: String, sheet: WebsiteSheet? = null): CompletableFuture<Boolean> =
        onSurface { window.openLink(context, url, sheet, { !it.isDone }, it::complete) }

    fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel): CompletableFuture<Boolean> =
        openLink(context, url, sheet, panel, 0)

    fun openLink(context: String, url: String, sheet: WebsiteSheet?, panel: LinkPanel?, readerSize: Int): CompletableFuture<Boolean> =
        onSurface { result ->
            val host = window as? LinkPanelWindow
            if (host == null) window.openLink(context, url, sheet, { !result.isDone }, result::complete)
            else host.openLink(context, url, sheet, panel, readerSize, { !result.isDone }, result::complete)
        }

    /** A cancelled request must not move the site or bring a page to the front later. */
    private fun onSurface(start: (CompletableFuture<Boolean>) -> (() -> Unit)?): CompletableFuture<Boolean> {
        val result = CompletableFuture<Boolean>()
        main.post {
            if (result.isDone) return@post
            if (closed || window.closed) result.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
            else try {
                start(result)?.let { abandon ->
                    result.whenComplete { _, _ -> if (result.isCancelled) {
                        if (Looper.myLooper() == main.looper) abandon() else main.post { abandon() }
                    } }
                }
            } catch (_: IllegalStateException) {
                result.completeExceptionally(ClientFailure(FailureCode.unavailable))
            }
        }
        return result
    }

    fun observe(query: Query, range: Bounds, apply: (Snapshot) -> Unit, error: (ClientFailure) -> Unit) =
        feeds.observe(query, range, apply, error)

    /** The callback owns the parsed values. No later delivery reuses them. */
    fun observeValues(query: Query, range: Bounds, apply: (ValueSnapshot) -> Unit, error: (ClientFailure) -> Unit) =
        feeds.observeValues(query, range, apply, error)

    private fun <T> call(op: Operation, body: JSONObject, timeoutMs: Int = 15000, decode: (JSONObject) -> T): CompletableFuture<T> {
        val pending = feeds.frames.request(op, body.toString(), timeoutMs)
        val answer = CompletableFuture<T>()
        answer.whenComplete { _, _ -> if (answer.isCancelled) pending.cancel(false) }
        pending.whenComplete { raw, error ->
            if (error != null) answer.completeExceptionally(error)
            else if (!answer.isDone) try {
                answer.complete(decode(JSONObject(raw)))
            } catch (_: Exception) {
                answer.completeExceptionally(ClientFailure(FailureCode.invalidInput))
            }
        }
        return answer
    }

    fun navigate(target: Destination, mode: Mode): CompletableFuture<Destination> = try {
        val destination = JSONObject().put("name", target.name).put("parameters", JSONObject(target.parameters))
        call(Operation.navigate, JSONObject().put("mode", mode.name.lowercase()).put("destination", destination),
            decode = ::destination)
    } catch (_: Exception) { failed(FailureCode.invalidInput) }

    fun diagnostic(category: String, elapsedMs: Int): CompletableFuture<Unit> {
        val run = window.diagnostic()
        return call(Operation.diagnostic, JSONObject().put("category", category).put("elapsedMs", elapsedMs)) {
            run?.invoke(DebugStage.valueOf(category.uppercase()), elapsedMs.toLong())
        }
    }

    fun back() = call(Operation.back, JSONObject()) { it.getBoolean("handled") }

    private fun address(collection: String, key: String) = JSONObject().put("collection", collection).put("key", key)

    private fun json(value: Any) = if (value is String) JSONObject.quote(value) else value.toString()
    private fun parse(raw: String): Any {
        require(raw.length <= Versions.MAX_BYTES)
        val tokens = JSONTokener(raw)
        val value = tokens.nextValue()
        require(tokens.nextClean().code == 0)
        return value
    }

    fun <T> get(collection: String, key: String, decode: Decoder<T>): CompletableFuture<Document<T>?> =
        call(Operation.storageGet, address(collection, key)) {
            if (it.isNull("revision")) null
            else Document(it.getString("revision"), decode.decode(json(it.get("value"))))
        }

    fun <T> put(collection: String, key: String, value: T, expected: String?, codec: Codec<T>): CompletableFuture<String> =
        try {
            val input = address(collection, key).put("value", parse(codec.encode(value)))
                .put("expectedRevision", expected ?: JSONObject.NULL)
            call(Operation.storagePut, input) { it.getString("revision") }
        } catch (_: Exception) { failed(FailureCode.invalidInput) }

    fun <A, R> service(name: String, operation: String, arguments: A, codec: Codec<A>,
                       decode: Decoder<R>, timeoutMs: Int = 15000): CompletableFuture<R> = try {
        val input = JSONObject().put("service", name).put("operation", operation)
            .put("arguments", parse(codec.encode(arguments)))
        call(Operation.service, input, timeoutMs) { decode.decode(json(it.get("value"))) }
    } catch (_: Exception) { failed(FailureCode.invalidInput) }

    private fun <T> onWindow(start: (CompletableFuture<T>) -> Unit): CompletableFuture<T> {
        val result = CompletableFuture<T>()
        main.post {
            if (result.isDone) return@post
            if (closed || window.closed) result.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
            else try { start(result) }
            catch (_: Exception) { result.completeExceptionally(ClientFailure(FailureCode.invalidInput)) }
        }
        return result
    }

    /** Requests local browser audio muting or restoration. False means unconfirmed. */
    fun setAudioMuted(context: String, muted: Boolean): CompletableFuture<Boolean> =
        onWindow { it.complete(window.setAudioMuted(context, muted)) }

    /** Draws a mounted page in the applet's own layout, or covers it again. */
    fun place(context: String, place: PagePlace): CompletableFuture<Boolean> =
        onWindow { it.complete(window.place(context, place)) }

    fun <A, R> control(context: String, name: String, arguments: A, codec: Codec<A>, decode: Decoder<R>): CompletableFuture<R> =
        onWindow { result ->
            window.control(context, name, codec.encode(arguments)) { raw ->
                if (raw == null) result.completeExceptionally(ClientFailure(FailureCode.unavailable))
                else try { result.complete(decode.decode(json(JSONObject(raw).get("value")))) }
                catch (_: Exception) { result.completeExceptionally(ClientFailure(FailureCode.invalidInput)) }
            }
        }

    fun accountScope(context: String): CompletableFuture<String?> =
        onWindow { window.accountScope(context, it::complete) }

    fun flushProfile(): CompletableFuture<Boolean> = onWindow { window.flushProfile(it::complete) }

    fun verifyAccount(context: String): CompletableFuture<Boolean> =
        onWindow { window.verifyAccount(context, it::complete) }

    fun actionRevision(context: String, command: String, target: String): CompletableFuture<String> =
        onWindow { result ->
            window.revision(context, command, target) { revision ->
                if (revision != null) result.complete(revision)
                else result.completeExceptionally(ClientFailure(FailureCode.unavailable))
            }
        }

    fun <T> perform(identity: Submission, arguments: T, codec: Codec<T>): Action {
        val encoded = try { codec.encode(arguments) } catch (_: Exception) {
            return Action(identity, failed(FailureCode.invalidInput)) { CompletableFuture.completedFuture(false) }
        }
        return perform(identity, encoded)
    }

    private fun perform(identity: Submission, arguments: String): Action {
        val outcome = action(identity, arguments, false)
        return Action(identity, outcome) { onWindow { it.complete(window.cancel(identity)) } }
    }

    fun lookup(identity: Submission) = action(identity, null, false)
    fun markReviewed(identity: Submission) = action(identity, null, true)

    private fun action(identity: Submission, arguments: String?, consume: Boolean): CompletableFuture<Receipt?> =
        onWindow { result ->
            window.action(identity, arguments, consume) { status, fault ->
                when {
                    closed -> result.completeExceptionally(ClientFailure(FailureCode.contextReplaced))
                    fault != null -> result.completeExceptionally(ClientFailure(FailureCode.valueOf(fault)))
                    status != null -> result.complete(Receipt(identity.submissionId, identity.attemptId, status))
                    else -> result.complete(null)
                }
            }
        }

    override fun close() {
        observers.clear()
        feeds.close()
    }
}

/** Cancelling the waiter alone does not roll back input. Request cancellation and inspect the receipt. */
class Action internal constructor(
    val identity: Submission,
    val outcome: CompletableFuture<Receipt?>,
    private val stop: () -> CompletableFuture<Boolean>
) {
    fun cancel(): CompletableFuture<Boolean> = stop()
}
