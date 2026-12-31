package computer.nirvana.moksha.runtime

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebView
import computer.nirvana.moksha.browser.address
import computer.nirvana.moksha.browser.browserPage
import computer.nirvana.moksha.browser.refreshPage
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import computer.nirvana.moksha.NetBlock
import computer.nirvana.moksha.PageBridge
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.contracts.Versions
import java.io.Closeable
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONArray

internal class DocumentReply(
    private val binary: ((ByteArray) -> Unit)? = null,
    private val text: (String) -> Unit
) {
    fun postMessage(message: String) = text(message)
    fun postMessage(bytes: ByteArray) = checkNotNull(binary)(bytes)
}

private const val MAX_PENDING_EVENTS = 16
/** How often a site may move on while one visit settles. */
private const val MAX_CHECKS = 4
private const val DRAIN_RETRY_MS = 2010L
private const val VISIT_MS = 5000L
/** How long after a move the account may take to be proven again. */
private const val SETTLE_MS = 3000L
/** One account read, which can take five seconds, and the short retries before it. */
private const val PROOF_MS = SETTLE_MS + 5000L
private const val GREETINGS = 5
/** How often a command starts over when the site redrew its control before the press, and the pause before each. */
private const val ROUNDS = 8
/** Failures that a site drawing its control again can cause. A refused account or target is not one. */
private val REDRAWN = setOf("NOT_FOUND", "TARGET_NOT_FOUND", "NOT_ACTIONABLE", "DEADLINE", "INVALID_STEPS")
private const val ROUND_MS = 120L
/** The longest address the host accepts. */
private const val ADDRESS_MAX = 8192

/** One delayed read per failed snapshot. Never replay an action or a rejected patch. */
internal class SnapshotRetry(private val handler: android.os.Handler, private val delayMs: Long = DRAIN_RETRY_MS) {
    private var pending: Runnable? = null
    private var attempts = 0
    internal var nextDelay = delayMs
        private set

    fun schedule(read: () -> Unit) {
        // A silent page gets five delayed reads. Explicit refresh starts a new budget.
        if (pending != null || attempts >= 5) return
        attempts++
        val task = Runnable {
            pending = null
            read()
        }
        pending = task
        handler.postDelayed(task, nextDelay)
        nextDelay = minOf(nextDelay * 2, 32000L)
    }

    fun cancel() {
        attempts = 0
        nextDelay = delayMs
        pending?.let(handler::removeCallbacks)
        pending = null
    }
}

/** One main-frame document. Install before loading and retire before replacing the page. */
@SuppressLint("RequiresFeature") // Both features are required before installing either hook.
internal class WebsitePort(
    private val page: android.view.View,
    private val bridge: RendererBridge,
    private val context: String,
    private var generation: Long,
    private val origin: String,
    script: String,
    private val deliver: (JSONObject) -> Unit,
    private val failure: (String) -> Unit,
    private val owner: OwnerGate? = null,
    private val profile: String = "",
    private val commands: Set<String> = emptySet(),
    private val hidden: () -> Boolean = { false },
    private val readable: () -> Boolean = hidden,
    private val publish: suspend (String, String) -> String = bridge::report,
    private val network: (String, DocumentReply) -> Unit = { _, _ -> },
    private val files: (suspend (List<String>) -> Lent?)? = null,
    /** The query keys of the applet's website routes, which Moksha matches. Null without any routes. */
    private val routeKeys: Set<String>? = null,
    private val dispatchInput: ((JSONArray, () -> Boolean) -> Unit)? = null
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val serialEvents = Mutex()
    private var outstanding = 0

    private fun enqueue(task: suspend () -> Unit) {
        if (closed) return
        if (outstanding >= MAX_PENDING_EVENTS) {
            failure("overload")
            return
        }
        val incarnation = generation
        outstanding++
        scope.launch {
            try {
                serialEvents.withLock {
                    if (!closed && incarnation == generation) task()
                }
            } catch (_: CancellationException) {
                // Closing a window cancels its outstanding browser work.
            } catch (error: Exception) {
                if (!closed && incarnation == generation)
                    failure((error as? ProviderFailure)?.code?.name ?: "invalidInput")
            } finally { outstanding-- }
        }
    }

    private fun bindDocument() = JSONObject(bridge.reportBrowser(context, """{"kind":"binding"}"""))
    private var binding = if (bridge.remote == null) bindDocument() else JSONObject()
    private var document = binding.optString("documentId")
    private val name = PageBridge.of(script).name
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    // loadUrl returns before the browser retires the old channel, even for a reload at the same URL.
    private var replacing = false
    private val acceptsInput get() = !closed && !replacing && hidden()
    /** The account can be read while the person uses a page in place. Commands cannot run then. */
    internal val acceptsProof get() = !closed && !replacing && readable()
    internal val activeWatches: Int get() = watches.size
    private val watches = mutableMapOf<String, Watch>()
    private var reply: DocumentReply? = null
    /** A document of this generation has spoken, though its handshake may still be on its way. */
    private var heard = false
    private var closed = false
    private var verified: OwnerGate.Proof? = null
    private var revocation: Closeable? = null
    private var serial = 0L
    private var turn = 0L
    /** Added to the page's own count of views, for the addresses it left before its hello was answered. */
    private var base = 0L
    /** The address of this document and [turn] that Moksha has accepted. */
    private var told: String? = null
    /** Whose account this document has shown. Its page may still hold what it read for them. */
    private var shown: String? = null
    /** The document is about to be replaced and proves nothing more. */
    private var restarting = false
    /** Somebody else signed in to this document. It is replaced as soon as nobody is using it. */
    private var stale = false
    private val salt = java.util.UUID.randomUUID().toString()
    private val uninstall: () -> Unit

    private inner class Watch(val ticket: JSONObject, val spec: JSONObject, val proof: OwnerGate.Proof?) {
        val retry = SnapshotRetry(main)
        var pending: Runnable? = null
        var sequence = 0L
        var revision = 0L
        var complete = false
        var syncing = false
    }

    init {
        require(generation > 0 && origin.startsWith("https://") && '*' !in origin)
        if (bridge.remote == null) validateOrigin()
        fun message(raw: String, channel: DocumentReply) {
            if (closed) return
            heard = true
            if (raw.length > Versions.MAX_BYTES || raw.toByteArray().size > Versions.MAX_BYTES) {
                failure("overload")
            } else if (raw.startsWith(NetBlock.MESSAGE)) {
                network(raw, channel)
            } else {
                enqueue { receive(JSONObject(raw), channel) }
            }
        }
        val engine = page.browserPage as? EnginePage
        if (engine != null) {
            engine.receive = ::message
            uninstall = { engine.receive = null }
        } else {
            require(page is WebView)
            check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
            check(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            val injection = WebViewCompat.addDocumentStartJavaScript(page, script, setOf(origin))
            val channels = java.util.WeakHashMap<androidx.webkit.JavaScriptReplyProxy, java.lang.ref.WeakReference<DocumentReply>>()
            try {
                WebViewCompat.addWebMessageListener(page, name, setOf(origin)) { _, msg, source, main, proxy ->
                    if (!closed && main && source.toString() == origin && msg.type == WebMessageCompat.TYPE_STRING) {
                        val channel = channels[proxy]?.get() ?: DocumentReply(proxy::postMessage, proxy::postMessage)
                            .also { channels[proxy] = java.lang.ref.WeakReference(it) }
                        message(msg.data ?: return@addWebMessageListener, channel)
                    }
                }
            } catch (error: RuntimeException) {
                injection.remove()
                throw error
            }
            uninstall = {
                injection.remove()
                WebViewCompat.removeWebMessageListener(page, name)
            }
        }
        try {
            bridge.bind(context, this)
        } catch (error: RuntimeException) {
            close()
            throw error
        }
    }

    private fun validateOrigin() {
        val origins = binding.getJSONObject("manifest").getJSONArray("origins")
        require((0 until origins.length()).any { origins.getString(it) == origin })
    }

    private val pendingReaders = mutableSetOf<String>()

    fun watch(subscription: JSONObject) {
        check(!closed)
        val ticket = JSONObject().put("subscriptionId", subscription.getString("subscriptionId"))
            .put("lifetime", subscription.getString("lifetime"))
        if (bridge.remote == null) {
            installWatch(ticket, JSONObject(bridge.reportBrowser(context, driver(ticket, "reader"))))
        } else {
            val id = ticket.getString("subscriptionId")
            pendingReaders.add(id)
            scope.launch {
                try {
                    val spec = JSONObject(bridge.report(context, driver(ticket, "reader")))
                    if (!closed && id in pendingReaders) {
                        installWatch(ticket, spec)
                        pendingReaders.remove(id)
                    }
                } catch (_: Exception) {
                    if (!closed && pendingReaders.remove(id)) failure("readerFailed")
                }
            }
        }
    }

    private fun installWatch(ticket: JSONObject, spec: JSONObject) {
        require(spec.has("reader"))
        val arguments = spec.optJSONObject("args")
        if (arguments != null && arguments.has("feedKey")) {
            val key = arguments.remove("feedKey")
            require(key is String && key.isNotEmpty())
            spec.put("key", key)
        }
        val id = ticket.getString("subscriptionId")
        check(id !in watches)
        val epoch = spec.optLong("ownerEpoch", 0)
        spec.remove("ownerEpoch")
        val proof = if (epoch == 0L) null else checkNotNull(verified?.takeIf {
            it.epoch == epoch && owner?.accepts(it) == true
        })
        watches[id] = Watch(ticket, spec, proof)
        if (reply != null) open(id, spec)
    }

    fun refresh(id: String) {
        val watch = watches[id] ?: return
        watch.retry.cancel()
        watch.syncing = false
        watch.revision = 0
        requestSnapshot(id)
    }

    private fun requestSnapshot(id: String) {
        if (id in watches) call("watch.resync", JSONObject().put("id", id))
    }

    fun unwatch(id: String) {
        pendingReaders.remove(id)
        val watch = watches.remove(id) ?: return
        watch.retry.cancel()
        watch.pending?.let(main::removeCallbacks)
        call("watch.close", JSONObject().put("id", id))
    }

    // Coalesce viewport moves and drain on the next loop, outside the renderer callback.
    fun rangeChanged(id: String) {
        // An outstanding delivery owns its retry timer. Its acknowledgement or
        // retry will pick up the latest viewport already stored by the host.
        if (watches[id]?.pending == null) schedule(id)
    }

    fun schedule(id: String, delay: Long = 0) {
        val watch = watches[id] ?: return
        watch.pending?.let(main::removeCallbacks)
        watch.pending = null
        if (watch.revision == 0L && delay == 0L) return
        val task = Runnable {
            watch.pending = null
            if (closed || watches[id] !== watch) return@Runnable
            if (outstanding >= MAX_PENDING_EVENTS) {
                schedule(id, DRAIN_RETRY_MS)
                return@Runnable
            }
            enqueue {
                if (watches[id] !== watch) return@enqueue
                val current = generation
                try {
                    val raw = bridge.report(context, driver(watch.ticket, "drain"))
                    if (current == generation && watches[id] === watch) dispatch(raw)
                } catch (error: ProviderFailure) {
                    if (current == generation && watches[id] === watch && watch.pending == null &&
                        error.code in setOf(FailureCode.overload, FailureCode.deadline, FailureCode.uncertainExecution))
                        schedule(id, DRAIN_RETRY_MS)
                    throw error
                }
            }
        }
        watch.pending = task
        main.postDelayed(task, delay)
    }

    private fun driver(ticket: JSONObject, kind: String, change: JSONObject? = null): String {
        val frame = JSONObject(ticket.toString()).put("kind", kind).put("change", change).toString()
        require(frame.length <= Versions.MAX_BYTES)
        return frame
    }

    private fun dispatch(result: String, rejected: (String) -> Unit = failure): Boolean {
        if (result == "null") return true
        val event = JSONObject(result)
        if (event.has("transportError")) {
            rejected(event.getString("transportError"))
            return false
        }
        val watch = watches[event.getString("stream")] ?: return false
        val proof = watch.proof
        if (proof != null && (owner?.accepts(proof) != true ||
            event.getJSONObject("body").getLong("ownerEpoch") != proof.epoch)) return false
        schedule(event.getString("stream"), DRAIN_RETRY_MS)
        deliver(event)
        return true
    }

    private class Baseline(val id: String, val url: String, val turn: Long,
                           val proof: OwnerGate.Proof, val done: (String?) -> Unit)
    private val baselines = mutableMapOf<String, Baseline>()

    fun revision(reader: String, target: String, proof: OwnerGate.Proof, done: (String?) -> Unit) {
        val url = page.address
        if (closed || url == null || reply == null || !hidden() || baselines.size >= 16 ||
            owner?.accepts(proof) != true) return done(null)
        val pending = Baseline((++serial).toString(), url, turn, proof, done)
        baselines[pending.id] = pending
        main.postAtTime({ endBaseline(pending.id, null) }, pending,
            android.os.SystemClock.uptimeMillis() + 5000)
        val args = JSONObject().put("target", target)
        val spec = JSONObject().put("reader", reader).put("args", args)
        call("read", JSONObject().put("spec", spec), pending.id)
    }

    private fun endBaseline(id: String, params: JSONObject?) {
        val pending = baselines.remove(id) ?: return
        main.removeCallbacksAndMessages(pending)
        val value = params?.optJSONObject("value")?.opt("revision") as? String
        pending.done(value?.takeIf {
            params.optBoolean("ok") && it.toULongOrNull()?.toString() == it && !closed &&
                page.address == pending.url && turn == pending.turn && hidden() && owner?.accepts(pending.proof) == true
        })
    }

    private class Execution(
        var id: String,
        val url: String,
        val turn: Long,
        val lease: InputLease,
        val attempt: ReceiptStore.Attempt,
        val reader: String?,
        /** Checks the account and the revision, then asks the page to run the command as the call [id]. */
        val begin: (Execution) -> Unit,
        val complete: (ActionLane.Observation?) -> Unit
    ) {
        var rounds = 0
        var readId: String? = null
        var retries = 0
        fun finish() = complete(null)
        var index = 0
        var completed = -1
        var permitted = false
        /** Files read for the next step. They reach the page only once that step is allowed. */
        var staged: Pair<List<String>, Lent>? = null
    }
    private var active: Execution? = null

    /** The loader supplies the declared command set and a hidden-view input driver.
     * Page completion alone is insufficient to confirm a durable effect. */
    fun perform(
        lane: ActionLane,
        proof: OwnerGate.Proof,
        attempt: ReceiptStore.Attempt,
        arguments: JSONObject,
        toggle: Boolean,
        deadline: Long,
        evidenceReader: String? = null,
        revalidate: Boolean = false,
        done: (ActionLane.Result) -> Unit
    ): Boolean {
        val url = page.address ?: return false
        val expectedTurn = turn
        val channel = reply ?: return false
        val encoded = arguments.toString()
        if (closed || !hidden() || owner?.accepts(proof) != true || attempt.command !in commands ||
            encoded.toByteArray().size > Versions.MAX_BYTES / 2) return false
        val args = JSONObject(encoded).put("target", attempt.target)
            .put("submissionId", attempt.submission).put("attemptId", attempt.attempt)
        return lane.submit(ActionLane.Job(proof, attempt, toggle, deadline, {
            !closed && reply === channel && turn == expectedTurn && page.address == url &&
                page.isAttachedToWindow && hidden()
        }, { lease, finish ->
            check(active == null)
            fun begin(action: Execution) {
                // An answer that comes after its round ended starts nothing.
                val id = action.id
                fun wanted() = active === action && action.id == id
                fun dispatch(current: OwnerGate.Proof?) {
                    if (!wanted()) return
                    val left = deadline - android.os.SystemClock.elapsedRealtime()
                    if (current !== proof || closed || page.address != url || turn != expectedTurn || !hidden() ||
                        !page.isAttachedToWindow || left <= 0) finish(null)
                    else call("invoke", JSONObject().put("command", attempt.command).put("args", args.put("receipt", id))
                        .put("before", System.currentTimeMillis() + left), id)
                }
                when {
                    !revalidate -> dispatch(proof)
                    evidenceReader == null -> confirmAccount(::dispatch)
                    else -> revision(evidenceReader, attempt.target, proof) {
                        if (wanted()) {
                            if (it == attempt.beforeRevision) confirmAccount(::dispatch) else finish(null)
                        }
                    }
                }
            }
            val action = Execution((++serial).toString(), url, expectedTurn, lease, attempt, evidenceReader, ::begin, finish)
            active = action
            // The page must hear at once that the action ended. Its journal is written only after that.
            lease.onRetire = {
                if (active === action) {
                    active = null
                    cancelCall(action.id)
                }
            }
            begin(action)
        }, done))
    }

    /**
     * Starts a command over that ended before any step took effect: the website redrew its control
     * between the look at it and the press. The page plans it again from what is there then, under
     * the same submission, after the same checks, and only for as long as the action stands. False
     * when it has to end.
     */
    private fun startOver(action: Execution): Boolean {
        fun stands() = active === action && action.lease.live() && action.url == page.address && action.turn == turn && hidden()
        if (action.rounds == ROUNDS || !stands() || !action.lease.giveBack()) return false
        action.rounds++
        action.index = 0
        action.completed = -1
        action.permitted = false
        action.staged = null
        // A late message of the round that ended must not count for the next one.
        action.id = (++serial).toString()
        main.postDelayed({ if (stands()) action.begin(action) else if (active === action) action.finish() }, ROUND_MS)
        return true
    }

    private class Visit(var id: String, val path: String, val generation: Long, val wanted: () -> Boolean,
                        val done: (OwnerGate.Proof?) -> Unit) { var checks = 0 }
    private var visiting: Visit? = null

    /**
     * Ask the document to move itself, then prove the account at the address it reached. The visit
     * lasts until that proof, so a newer one, another page or a further move ends it with null.
     * Calling the result gives up on it, and the page then does not start a move it has not made.
     */
    fun visit(path: String, back: Boolean, wanted: () -> Boolean, done: (OwnerGate.Proof?) -> Unit): () -> Unit {
        if (reply == null || !acceptsInput || !wanted()) {
            done(null)
            return {}
        }
        val visit = Visit((++serial).toString(), path, generation, wanted, done)
        val older = visiting
        visiting = visit
        expire(visit, VISIT_MS)
        older?.let { settle(it, null) }
        // The answer above can bring another move, which is then the newest.
        if (visiting !== visit) return {}
        call("visit", JSONObject().put("path", path).put("back", back)
            .put("before", System.currentTimeMillis() + VISIT_MS), visit.id)
        return { endVisit(visit, null) }
    }

    private fun expire(visit: Visit, delay: Long) {
        main.removeCallbacksAndMessages(visit)
        main.postAtTime({ endVisit(visit, null) }, visit, android.os.SystemClock.uptimeMillis() + delay)
    }

    private fun endVisit(visit: Visit?, proof: OwnerGate.Proof?) {
        if (visit == null || visiting !== visit) return
        visiting = null
        settle(visit, proof)
    }

    private fun settle(visit: Visit, proof: OwnerGate.Proof?) {
        main.removeCallbacksAndMessages(visit)
        // The page may not have started yet, and must not move for a caller who has gone.
        if (proof == null && !closed && visit.generation == generation) cancelCall(visit.id)
        visit.done(proof?.takeIf { acceptsInput })
    }

    private fun finishVisit(params: JSONObject): Boolean {
        val visit = visiting ?: return false
        if (params.opt("callId") != visit.id) return false
        val view = params.optJSONObject("value")
        val url = view?.opt("url") as? String
        if (!params.optBoolean("ok") || url == null) {
            endVisit(visit, null)
            return true
        }
        val next = view.getLong("n") + base
        scope.launch {
            // The page answers before the WebView has reported its new address to this process.
            withTimeoutOrNull(1000) { while (page.address != url && turn <= next) delay(16) }
            if (visiting !== visit) return@launch
            if (visit.generation != generation) return@launch endVisit(visit, null)
            if (turn > next) return@launch checkVisit(visit)
            val moved = try { observe(url, next) } catch (_: ProviderFailure) { return@launch endVisit(visit, null) }
            if (visiting !== visit) return@launch
            // The site can change its address between the page's answer and this check.
            if (!moved) return@launch if (visit.generation == generation) checkVisit(visit) else endVisit(visit, null)
            expire(visit, PROOF_MS)
            proveVisit(visit, url, next, android.os.SystemClock.uptimeMillis() + SETTLE_MS)
        }
        return true
    }

    /**
     * The site moved once more by itself. Only the page can tell an address rewritten in place from
     * another screen, so ask it, and prove the account at the address it then answers with.
     */
    private fun checkVisit(visit: Visit) {
        if (!acceptsInput || !visit.wanted() || visit.checks++ == MAX_CHECKS) return endVisit(visit, null)
        visit.id = (++serial).toString()
        call("visit", JSONObject().put("path", visit.path).put("check", true), visit.id)
    }

    /** A site can take its account control away while it draws the next screen, for longer on a slow phone. */
    private fun proveVisit(visit: Visit, url: String, reached: Long, until: Long) {
        /** Null once this step is over, whether the visit ended or went back to the page. */
        fun there(): Unit? {
            if (visiting !== visit) return null
            if (visit.generation != generation || !acceptsInput || !visit.wanted()) endVisit(visit, null)
            // The WebView can know of a new address before the page has said so.
            else if (turn > reached || page.address != url) checkVisit(visit)
            else return Unit
            return null
        }
        there() ?: return
        confirmAccount { proof ->
            there() ?: return@confirmAccount
            if (proof != null || android.os.SystemClock.uptimeMillis() >= until) endVisit(visit, proof)
            else main.postAtTime({ proveVisit(visit, url, reached, until) }, visit,
                android.os.SystemClock.uptimeMillis() + 150)
        }
    }

    private fun cancelCall(id: String) {
        reply?.postMessage(JSONObject().put("type", "event").put("documentId", document)
            .put("name", "cancel").put("data", JSONObject().put("callId", id)).toString())
    }

    private fun authorize(params: JSONObject, trusted: Boolean): Boolean {
        val action = active ?: return false
        if (action.readId != null || action.id != params.optString("callId") || action.url != page.address ||
            action.turn != turn || !hidden()) return false
        if (!trusted) {
            val step = params.optInt("completedSteps", -1)
            if (step <= action.completed || params.optString("state") !in setOf("dispatched", "navigating")) return false
            return action.lease.step(action.index++) {
                action.completed = step
                action.permitted = true
            }
        }
        val send = dispatchInput ?: return false
        val events = params.optJSONArray("events") ?: return false
        if (!action.permitted || events.length() !in 1..32) return false
        action.permitted = false
        return try {
            val call = action.id
            action.lease.step(action.index++) {
                // A view can survive a new document, even at the same URL.
                send(events) { active === action && action.id == call && action.lease.live() }
            }
        } catch (_: Exception) {
            action.finish()
            false
        }
    }

    /**
     * Picked files for the running action. The page first asks to have them described, which reads
     * them here and tells it their names and types. Their bytes go out only after the page reported
     * the step and the action was allowed it, because the website could see them from then on.
     */
    private suspend fun answerFiles(request: Long, params: JSONObject, channel: DocumentReply) {
        val action = active
        val ids = params.optJSONArray("ids")?.let { list -> (0 until list.length()).map(list::optString) }.orEmpty()
        var lent: Lent? = null
        fun current() = lent?.live?.invoke() != false && action?.lease?.live() == true && !closed && reply === channel && active === action && action.readId == null &&
            action.id == params.optString("callId") && action.url == page.address && action.turn == turn && hidden()
        var result: JSONObject? = null
        if (action != null && current()) {
            if (params.optBoolean("describe")) {
                action.staged = null
                val picked = files?.invoke(ids)
                if (picked != null && current()) {
                    action.staged = ids to picked
                    result = JSONObject().put("files", JSONArray(picked.files.map {
                        JSONObject().put("name", it.name).put("type", it.mime).put("size", it.size)
                    }))
                }
            } else {
                val picked = action.staged?.takeIf { it.first == ids }?.second
                action.staged = null
                val permitted = action.permitted
                action.permitted = false
                lent = picked
                // The step opens the way, and every part asks again whether the action and the grants still stand.
                if (picked != null && permitted && current() && action.lease.step(action.index++) {} &&
                    postFiles(picked.files, channel, ::current)) result = JSONObject().put("count", picked.files.size)
            }
        }
        if (closed || reply !== channel) return
        val answer = JSONObject().put("type", "response").put("documentId", document).put("requestId", request)
        if (result != null) answer.put("result", result)
        else answer.put("error", JSONObject().put("code", "FILE_UNAVAILABLE").put("message", "The picked files are not available"))
        channel.postMessage(answer.toString())
    }

    @android.annotation.SuppressLint("RequiresFeature") // The page asks only when its hello offered this.
    private suspend fun postFiles(picked: List<PageFile>, channel: DocumentReply, current: () -> Boolean): Boolean {
        val token = ++serial
        // The page knows these messages by how they start, so the type is written first.
        fun text(type: String, body: JSONObject = JSONObject()) = """{"type":"$type",""" + body.put("token", token).toString().drop(1)
        var sent = false
        try {
            picked.forEachIndexed { index, file ->
                if (!current()) return false
                channel.postMessage(text("moksha.file", JSONObject().put("index", index).put("name", file.name)
                    .put("mime", file.mime).put("size", file.size).put("parts", file.parts)))
                var source: java.io.InputStream? = null
                try {
                    // Kept from inside, so that a cancelled wait still leaves the stream to close.
                    val opened = withContext(Dispatchers.IO) { file.open().also { source = it } }
                    if (!current()) return false
                    val input = java.io.DataInputStream(opened)
                    repeat(file.parts) { part ->
                        val length = minOf(PageFile.PART.toLong(), file.size - part.toLong() * PageFile.PART).toInt()
                        val bytes = withContext(Dispatchers.IO) { ByteArray(length).also(input::readFully) }
                        if (!current()) return false
                        channel.postMessage(bytes)
                    }
                    if (!withContext(Dispatchers.IO) { file.intact(opened) } || !current()) return false
                } finally { source?.let { withContext(NonCancellable + Dispatchers.IO) { it.close() } } }
            }
            if (!current()) return false
            channel.postMessage(text("moksha.filesEnd"))
            sent = true
            return true
        } catch (_: java.io.IOException) {
            return false
        } finally {
            // The page would otherwise keep the parts it already has.
            if (!sent && !closed && reply === channel) channel.postMessage(text("moksha.filesCancel"))
        }
    }

    private fun finishCommand(params: JSONObject): Boolean {
        val callId = params.opt("callId") as? String ?: return false
        if (callId.isEmpty()) return false
        if (callId in baselines) {
            endBaseline(callId, params)
            return true
        }
        val action = active ?: return false
        val attempt = action.attempt
        if (callId == action.readId) {
            val value = params.optJSONObject("value")
            val revision = value?.opt("revision") as? String
            val accepted = value?.opt("accepted") as? Boolean
            val matches = params.optBoolean("ok") && action.url == page.address && action.turn == turn &&
                value?.opt("target") == attempt.target && value.opt("submissionId") == attempt.submission &&
                value.opt("attemptId") == attempt.attempt && revision?.toULongOrNull() != null && accepted != null
            // WebView can acknowledge input before the document processes it.
            // Retry only the independent read, never the browser action.
            if (!matches && params.optBoolean("ok") && revision == attempt.beforeRevision &&
                action.retries < 3 && action.url == page.address && action.turn == turn && hidden()) {
                action.readId = ""
                main.postDelayed({
                    if (active === action && action.url == page.address && action.turn == turn && hidden())
                        readEvidence(action)
                }, 50L shl action.retries++)
                return true
            }
            active = null
            if (matches) action.complete(ActionLane.Observation(ReceiptStore.Evidence.INDEPENDENT_READ,
                checkNotNull(revision), checkNotNull(accepted)))
            else action.finish()
            return true
        }
        if (action.id != callId || action.readId != null) return false
        val value = params.optJSONObject("value")
        val failed = params.optBoolean("ok") && value?.opt("outcome") == "failed"
        val redrawn = (if (params.optBoolean("ok")) value else params.optJSONObject("error"))?.opt("code") in REDRAWN
        // Before any grant the command itself found no target, which starting over seldom changes. Once
        // it had found one, a round that cannot plan its steps means that the control is still away.
        val away = failed && action.lease.inputPossible ||
            action.rounds > 0 && !action.lease.inputPossible && (failed || !params.optBoolean("ok"))
        if (away && redrawn && startOver(action)) return true
        if (failed) action.lease.giveBack()
        if (action.reader != null && params.optBoolean("ok") && action.lease.inputPossible &&
            action.url == page.address && action.turn == turn && hidden()) {
            readEvidence(action)
        } else {
            active = null
            action.finish()
        }
        return true
    }

    private fun readEvidence(action: Execution) {
        val attempt = action.attempt
        val readId = (++serial).toString()
        action.readId = readId
        val args = JSONObject().put("target", attempt.target).put("submissionId", attempt.submission)
            .put("attemptId", attempt.attempt)
        val spec = JSONObject().put("reader", action.reader).put("args", args)
        call("read", JSONObject().put("spec", spec), readId)
    }

    private class PendingProof(
        val call: String,
        val url: String,
        val challenge: OwnerGate.Challenge,
        val expires: Long,
        done: (OwnerGate.Proof?) -> Unit
    ) : ProofWaiters() {
        val nextRead = ProofWaiters()
        init { waiters.add(done) }
    }

    private var account: PendingProof? = null
    private var confirmations = 0

    private val launches = mutableSetOf<LaunchWorker.Binding>()

    /** Revalidate at the lifecycle boundary before attempting a private restore.
     * Only the APK's approved reader is invoked. Neither RPC nor a feed can provide proof. */
    fun launch(
        worker: LaunchWorker, query: LaunchQuery, clear: () -> Unit,
        draw: (JSONObject) -> Unit, ready: (LaunchWorker.Binding?) -> Unit,
    ) {
        if (closed || query.privateRows && !acceptsProof) return ready(null)
        fun attach(proof: OwnerGate.Proof?) {
            if (closed || query.privateRows && proof == null) return ready(null)
            val binding = worker.bind(query, proof, clear, draw) { launches.remove(it) }
            if (binding != null) launches.add(binding)
            ready(binding)
        }
        if (query.privateRows) verifyAccount(::attach) else attach(null)
    }

    fun verifyAccount(done: (OwnerGate.Proof?) -> Unit) = verify(true, done)

    // A read already in flight can describe the page before this request.
    // Batch late callers behind a second challenge, bounded across both groups.
    fun confirmAccount(done: (OwnerGate.Proof?) -> Unit) {
        if (confirmations >= 32) return done(null)
        confirmations++
        val complete: (OwnerGate.Proof?) -> Unit = { proof ->
            confirmations--
            done(proof)
        }
        val pending = account
        if (pending == null) recheck(complete)
        else pending.nextRead.join(complete)
    }

    private fun completeProof(pending: PendingProof, proof: OwnerGate.Proof?) {
        pending.finish(proof)
        val next = pending.nextRead
        if (next.waiters.isEmpty()) return
        if (proof == null || owner?.accepts(proof) != true) next.finish(null)
        else {
            // A callback may already have begun a new read after these callers queued.
            val started = account
            if (started != null) started.join { fresh -> next.finish(fresh) }
            else recheck { fresh -> next.finish(fresh) }
        }
    }

    private fun recheck(done: (OwnerGate.Proof?) -> Unit) = verify(false, done)

    private fun verify(reset: Boolean, done: (OwnerGate.Proof?) -> Unit) {
        val selection = held ?: return prove(reset, done)
        // Stop already retired the old epoch. Join the one fresh lifecycle read
        // whether this call was posted before or after the runtime's onStart.
        selection.join(done)
    }

    private fun prove(reset: Boolean, done: (OwnerGate.Proof?) -> Unit) {
        val gate = owner ?: return done(null)
        if (stale) replaceDocument()
        if (!acceptsProof || account != null || restarting || stale) return done(null)
        if (reset) lockAccount()
        val url = page.address
        if (reply == null || url == null) return done(null)
        val incarnation = generation
        val expectedTurn = turn
        scope.launch {
            try {
                if (!observe(url, expectedTurn) || generation != incarnation || turn != expectedTurn ||
                    !acceptsProof || account != null || reply == null || page.address != url) return@launch done(null)
                beginProof(gate, url, done)
            } catch (_: Exception) { done(null) }
        }
    }

    private fun beginProof(gate: OwnerGate, url: String, done: (OwnerGate.Proof?) -> Unit) {
        gate.document(profile, context, url, generation, turn)
        val challenge = gate.begin() ?: return done(null)
        val callId = (++serial).toString()
        val pending = PendingProof(callId, url, challenge, android.os.SystemClock.elapsedRealtime() + 5000, done)
        account = pending
        main.postAtTime({ if (account === pending) lockAccount() }, pending, android.os.SystemClock.uptimeMillis() + 5000)
        val spec = JSONObject().put("reader", gate.approvedReader)
        call("read", JSONObject().put("spec", spec), callId)
    }

    private open class ProofWaiters {
        val waiters = mutableListOf<(OwnerGate.Proof?) -> Unit>()
    }

    private class HeldFiles(val files: WindowFiles, val expected: String) : ProofWaiters()

    private fun ProofWaiters.join(done: (OwnerGate.Proof?) -> Unit) {
        if (!acceptsProof || waiters.size >= 32) return done(null)
        waiters.add(done)
    }

    private fun ProofWaiters.finish(proof: OwnerGate.Proof?) {
        waiters.forEach { done ->
            // Earlier callbacks may have closed or navigated the window.
            val live = proof?.takeIf { acceptsProof && owner?.accepts(it) == true }
            try { done(live) } catch (_: RuntimeException) { failure("ownerChanged") }
        }
        waiters.clear()
    }

    private var held: HeldFiles? = null

    fun stop(files: WindowFiles) {
        val previous = held
        val proof = verified
        held = when {
            previous != null -> HeldFiles(previous.files, previous.expected)
            proof != null && files.hold(context) -> HeldFiles(files, proof.owner)
            else -> null
        }
        invalidateAccount(retainFiles = held != null)
        previous?.finish(null)
    }

    /** The website was covered or the window is back, so a document that waited for that can go. */
    fun settled() {
        main.post { if (!closed && stale) replaceDocument() }
    }

    fun start() {
        settled()
        val selection = held ?: return
        // Lifecycle STARTED can precede visibility of the host window.
        main.post {
            if (held !== selection) return@post
            prove(false) { proof ->
                if (held !== selection) return@prove
                held = null
                if (acceptsProof && proof?.owner == selection.expected) selection.files.resume(context)
                else selection.files.clear(context)
                selection.finish(proof)
            }
        }
    }

    fun lockAccount() {
        val selection = held
        held = null
        selection?.files?.clear(context)
        invalidateAccount(retainFiles = false)
        selection?.finish(null)
    }

    private fun invalidateAccount(retainFiles: Boolean) {
        val pending = account
        account = null
        owner?.invalidate(retainFiles)
        baselines.keys.toList().forEach { endBaseline(it, null) }
        active?.finish()
        if (pending != null) {
            main.removeCallbacksAndMessages(pending)
            completeProof(pending, null)
        }
    }

    private val controls = mutableMapOf<String, (String?) -> Unit>()

    /** Local playback calls. They skip the renderer, prove nothing and never reach the action log. */
    fun control(name: String, arguments: JSONObject, done: (String?) -> Unit) {
        if (closed || reply == null || controls.size >= 32) return done(null)
        val id = (++serial).toString()
        controls[id] = done
        main.postDelayed({ controls.remove(id)?.invoke(null) }, 5000)
        call("control", JSONObject().put("name", name).put("args", arguments), id)
    }

    private fun finishControl(params: JSONObject): Boolean {
        val done = controls.remove(params.optString("callId")) ?: return false
        done(if (params.optBoolean("ok")) JSONObject().put("value", params.opt("value")).toString() else null)
        return true
    }

    private fun dropControls() {
        val waiting = controls.values.toList()
        controls.clear()
        waiting.forEach { it(null) }
    }

    /**
     * Another account in the same document. Its feeds, their loads and the module's own memory can
     * still hold the previous one's rows, and only a new document is sure to have none. While the
     * person has the website open, perhaps to sign in, the document stays until they are back.
     */
    private fun replaceDocument() {
        stale = true
        lockAccount()
        if (restarting || !acceptsProof) return
        restarting = true
        page.refreshPage()
    }

    private suspend fun finishAccount(params: JSONObject): Boolean {
        val pending = account ?: return false
        if (params.optString("callId") != pending.call) return false
        val gate = checkNotNull(owner)
        if (!acceptsProof || page.address != pending.url || pending.challenge.turn != turn ||
            !params.optBoolean("ok") || android.os.SystemClock.elapsedRealtime() >= pending.expires) {
            lockAccount()
            return true
        }
        val person = (params.opt("value") as? String)?.takeIf { it.isNotBlank() }
        if (person != null && shown != null && person != shown) {
            replaceDocument()
            return true
        }
        main.removeCallbacksAndMessages(pending)
        account = null
        val proof = gate.observed(pending.challenge, gate.approvedReader, person)
        if (proof != null) shown = person
        if (proof != null && proof !== verified) {
            val result = try {
                JSONObject(bridge.report(context, JSONObject().put("kind", "owner").put("epoch", proof.epoch)
                    .put("generation", generation).put("turn", turn).toString()))
            } catch (error: Exception) {
                // Moksha never learned of this proof. Whoever waits for it still needs an answer.
                if (gate.accepts(proof)) gate.invalidate()
                completeProof(pending, null)
                throw error
            }
            if (result.has("transportError") || !gate.accepts(proof) || !acceptsProof || page.address != pending.url) {
                if (gate.accepts(proof)) gate.invalidate()
                completeProof(pending, null)
                return true
            }
            verified = proof
            revocation = gate.onRevoked {
                verified = null
                revocation?.close()
                revocation = null
                bridge.signal(context, """{"kind":"owner","epoch":0}""")
                // Retire every ticket before notifying potentially reentrant UI callbacks.
                val retired = watches.filterValues { it.proof === proof }.keys.mapNotNull { id ->
                    unwatch(id)
                    bridge.revoke(id)
                }
                retired.forEach { event ->
                    try { deliver(event) } catch (_: RuntimeException) { failure("ownerChanged") }
                }
            }
        }
        completeProof(pending, proof)
        return true
    }

    private fun open(id: String, spec: JSONObject) {
        call("watch.open", JSONObject().put("id", id).put("incarnation", generation).put("spec", spec))
    }

    private fun call(op: String, args: JSONObject, callId: String = (++serial).toString()) {
        val channel = reply ?: return
        val data = JSONObject().put("callId", callId).put("op", op)
            .put("args", args).put("deadlineMs", 15000)
        channel.postMessage(JSONObject().put("type", "event").put("name", "call")
            .put("documentId", document).put("data", data).toString())
    }

    private suspend fun observe(url: String, next: Long): Boolean {
        val uri = Uri.parse(url)
        if ("${uri.scheme}://${uri.encodedAuthority}" != origin || page.address != url || next < turn) return false
        // Every batch of rows names its address, and most name the one already told.
        if (url == told && next == turn) return true
        val event = JSONObject().put("kind", "observed").put("generation", generation)
            .put("turn", next).put("url", if (bridge.remote == null) url else opaque(url))
        val incarnation = generation
        if (JSONObject(bridge.report(context, event.toString())).has("transportError") ||
            closed || incarnation != generation || page.address != url || next < turn) return false
        if (turn != next) lockAccount()
        if (turn != next) watches.values.forEach {
            it.pending?.let(main::removeCallbacks)
            it.pending = null
            it.revision = 0
        }
        turn = next
        told = url
        return true
    }

    /**
     * The address as Moksha's own process learns it. It needs the origin, and to tell one address
     * from another, but not which post or search the person has open. Declared website routes match
     * on the path and on which query keys are there, so an applet that has them shares that much, and
     * never a query's values.
     */
    private fun opaque(url: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest((salt + url).toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (routeKeys == null) return "$origin/$digest"
        val uri = Uri.parse(url)
        val path = origin + (uri.encodedPath?.ifEmpty { "/" } ?: "/")
        // The path tells these apart by itself, and may already be as long as the host accepts.
        if (uri.encodedQuery == null && uri.encodedFragment == null) return path
        // Names are read as the host reads them, where a plus sign is a space.
        val keys = uri.encodedQuery.orEmpty().split('&')
            .map { Uri.decode(it.substringBefore('=').replace('+', ' ')) }
            .distinct().filter { it in routeKeys }.map { Uri.encode(it) + "=" }
        return (path + "?" + (keys + digest).joinToString("&")).take(ADDRESS_MAX)
    }

    /** Stop the outgoing document proving ownership again while waiting for the browser to start. */
    fun requested() {
        replacing = true
        lockAccount()
        endVisit(visiting, null)
    }

    /** Invalidate the old channel before trusting a hello from the next document. */
    fun navigating(nextGeneration: Long) {
        // An unanswered hello counts too: reusing its generation would have the next page refused.
        if (closed) return
        if (!heard) {
            replacing = false
            return
        }
        require(nextGeneration > generation)
        endVisit(visiting, null)
        lockAccount()
        launches.toList().forEach { it.close() }
        // The renderer may not know a document whose handshake is unfinished, and refuses its loss.
        if (reply != null) bridge.signal(context, """{"kind":"lost","generation":$generation}""")
        reply = null
        replacing = false
        dropControls()
        heard = false
        active = null
        turn = 0L
        base = 0L
        told = null
        shown = null
        restarting = false
        stale = false
        generation = nextGeneration
        binding = if (bridge.remote == null) bindDocument() else JSONObject()
        document = binding.optString("documentId")
        for (watch in watches.values) {
            watch.pending?.let(main::removeCallbacks)
            watch.pending = null
            watch.retry.cancel()
            watch.sequence = 0
            watch.revision = 0
            watch.complete = false
            watch.syncing = false
        }
    }

    private suspend fun receive(message: JSONObject, channel: DocumentReply) {
        if (message.getString("type") == "hello") {
            if (bridge.remote != null && reply == null) {
                val incarnation = generation
                val fresh = JSONObject(bridge.report(context, """{"kind":"binding"}"""))
                if (closed || generation != incarnation) return
                binding = fresh
                validateOrigin()
                document = fresh.getString("documentId")
            }
            if (reply != null || message.getInt("protocol") != Versions.PROTOCOL) return
            val bound = greet(message) ?: return
            reply = channel
            // The page counts its moves from the address it was bound at.
            binding.put("url", bound)
            binding.getJSONObject("limits").put("trustedInput", dispatchInput != null)
                .put("accountReader", owner?.approvedReader)
                .put("pageFiles", page is WebView && files != null && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER))
            channel.postMessage(binding.put("generation", generation).toString())
            watches.forEach { (id, watch) -> open(id, watch.spec) }
            return
        }
        if (channel !== reply || message.optString("documentId") != document ||
            message.optString("type") != "request") return
        val params = message.getJSONObject("params")
        val method = message.getString("method")
        if (method == "page.files") {
            // Reading takes a while, and the page must still be able to stop the action meanwhile.
            scope.launch { answerFiles(message.getLong("requestId"), params, channel) }
            return
        }
        val applied = when (method) {
            "page.progress" -> authorize(params, false)
            "page.input" -> authorize(params, true)
            "page.emit" -> emit(params)
            "page.account" -> {
                // Signed out: what was proven ends, and the page goes on with what needs no account.
                if (params.optString("state") == "lost") lockAccount() else replaceDocument()
                true
            }
            "page.result" -> {
                if (!finishControl(params) && !finishVisit(params) && !finishAccount(params) && !finishCommand(params) && !params.getBoolean("ok")) failure("readerFailed")
                true
            }
            else -> false
        }
        if (closed || reply !== channel) return
        val response = JSONObject().put("type", "response").put("documentId", document)
            .put("requestId", message.getLong("requestId"))
        if (!applied && method != "page.emit") {
            response.put("error", JSONObject().put("code", "RETIRED").put("message", "Request refused"))
        } else {
            response.put("result", JSONObject().put("applied", applied))
        }
        channel.postMessage(response.toString())
    }

    /**
     * A single-page site can move with the history API before its hello is read, or while Moksha is
     * being told. The same document then reports its old address, so bind it at the current one. The
     * hello comes only once, and an address already told keeps its turn, so each retry takes the next.
     * Answers the address it bound.
     */
    private suspend fun greet(message: JSONObject): String? {
        val incarnation = generation
        fun current() = !closed && generation == incarnation && reply == null
        repeat(GREETINGS) {
            val url = page.address ?: message.getString("url")
            // The page went to another site, and the next document speaks for itself.
            if (Uri.parse(url).let { "${it.scheme}://${it.encodedAuthority}" } != origin) return null
            if (observe(url, base)) return url.takeIf { current() }
            if (!current()) return null
            base++
        }
        failure("unavailable")
        return null
    }

    private suspend fun emit(params: JSONObject): Boolean {
        val id = params.getString("stream")
        val watch = watches[id] ?: return false
        val view = params.getJSONObject("view")
        if (params.getLong("incarnation") != generation || view.getLong("generation") != generation ||
            !observe(view.getString("url"), view.getLong("n") + base)) return false
        if (watch.proof != null && owner?.accepts(watch.proof) != true) return false
        val seq = params.getLong("seq")
        if (seq <= watch.sequence) return false
        val kind = params.getString("kind")
        val data = params.getJSONObject("data")
        val incarnation = generation
        fun current() = !closed && generation == incarnation && watches[id] === watch &&
            (watch.proof == null || owner?.accepts(watch.proof) == true)

        fun retrySnapshot() {
            watch.retry.schedule {
                if (current() && watch.syncing) {
                    // Arm before dispatch. A successful or terminal reply cancels the timer.
                    retrySnapshot()
                    requestSnapshot(id)
                }
            }
        }

        if (kind != "snapshot" && (seq != watch.sequence + 1 || watch.syncing ||
            (kind == "patch" && watch.revision == 0L))) {
            if (!watch.syncing) {
                watch.syncing = true
                retrySnapshot()
                requestSnapshot(id)
            }
            return false
        }
        watch.sequence = seq
        if (data.optString("status") == "error") {
            watch.revision = 0
            val first = !watch.syncing
            watch.syncing = true
            retrySnapshot()
            if (first) requestSnapshot(id)
            failure("readerFailed")
            return false
        }
        if (kind == "status") return true
        val change = JSONObject().put("generation", generation).put("turn", turn).put("revision", seq)
            .put("order", data.optJSONArray("order"))
        when (kind) {
            "snapshot" -> {
                if (data.has("value") && !data.has("records")) {
                    // A value feed has one stable row, including when its published value is null.
                    change.put("order", JSONArray().put("value"))
                    change.put("upserts", JSONObject().put("value", JSONObject().put("value", data.get("value"))))
                    data.put("complete", true)
                } else change.put("upserts", data.getJSONObject("records"))
                watch.complete = false
            }
            "patch" -> change.put("baseRevision", watch.revision)
                .put("upserts", data.optJSONObject("upsert")).put("removals", data.optJSONArray("remove"))
            else -> return false
        }
        watch.complete = data.optBoolean("complete", watch.complete)
        change.put("complete", watch.complete)
        watch.revision = seq
        fun rejected(code: String) {
            val first = !watch.syncing
            watch.revision = 0L
            watch.syncing = true
            when {
                first && code == "outOfSync" -> {
                    retrySnapshot()
                    requestSnapshot(id)
                }
                first && code in setOf("contextReplaced", "conflict", "invalidInput") -> requestSnapshot(id)
                code in setOf("overload", "outOfSync", "deadline", "uncertainExecution") ->
                    retrySnapshot()
                else -> watch.retry.cancel()
            }
            failure(code)
        }

        val raw = try {
            publish(context, driver(watch.ticket, "publish", change))
        } catch (error: ProviderFailure) {
            // Answer page.emit so the page does not also wait for its RPC timeout.
            if (current()) rejected(error.code.name)
            return false
        }
        if (!current()) return false
        val applied = dispatch(raw, ::rejected)
        if (applied) {
            watch.retry.cancel()
            watch.syncing = false
        }
        return applied
    }

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        pendingReaders.clear()
        endVisit(visiting, null)
        lockAccount()
        launches.toList().forEach { it.close() }
        if (reply != null) bridge.signal(context, """{"kind":"lost","generation":$generation}""")
        reply = null
        dropControls()
        bridge.detach(context, this)
        main.removeCallbacksAndMessages(null)
        watches.clear()
        uninstall()
    }
}
