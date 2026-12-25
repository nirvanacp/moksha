package computer.nirvana.moksha.runtime

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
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

private const val MAX_PENDING_EVENTS = 16
/** How often a site may move on while one visit settles. */
private const val MAX_CHECKS = 4
private const val DRAIN_RETRY_MS = 2010L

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
    private val page: WebView,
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
    private val publish: suspend (String, String) -> String = bridge::report,
    private val network: (String, JavaScriptReplyProxy) -> Unit = { _, _ -> },
    private val files: (suspend (List<String>) -> Lent?)? = null,
    private val dispatchInput: ((JSONArray) -> Unit)? = null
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
    internal val acceptsInput get() = !closed && hidden()
    internal val activeWatches: Int get() = watches.size
    private val watches = mutableMapOf<String, Watch>()
    private var reply: JavaScriptReplyProxy? = null
    /** A document of this generation has spoken, though its handshake may still be on its way. */
    private var heard = false
    private var closed = false
    private var verified: OwnerGate.Proof? = null
    private var revocation: Closeable? = null
    private var serial = 0L
    private var turn = 0L
    private val injection: androidx.webkit.ScriptHandler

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
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
        check(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
        injection = WebViewCompat.addDocumentStartJavaScript(page, script, setOf(origin))
        try {
            WebViewCompat.addWebMessageListener(page, name, setOf(origin)) { _, msg, source, main, channel ->
                if (!closed && main && source.toString() == origin && msg.type == WebMessageCompat.TYPE_STRING) {
                    heard = true
                    val raw = msg.data ?: return@addWebMessageListener
                    if (raw.startsWith(NetBlock.MESSAGE)) return@addWebMessageListener network(raw, channel)
                    if (raw.length > Versions.MAX_BYTES || raw.toByteArray().size > Versions.MAX_BYTES) {
                        failure("overload")
                    } else {
                        try {
                            enqueue { receive(JSONObject(raw), channel) }
                        } catch (_: org.json.JSONException) {
                            failure("invalidInput")
                        }
                    }
                }
            }
        } catch (error: RuntimeException) {
            injection.remove()
            throw error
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
        val url = page.url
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
                page.url == pending.url && turn == pending.turn && hidden() && owner?.accepts(pending.proof) == true
        })
    }

    private class Execution(
        val id: String,
        val url: String,
        val turn: Long,
        val lease: InputLease,
        val attempt: ReceiptStore.Attempt,
        val reader: String?,
        val complete: (ActionLane.Observation?) -> Unit
    ) {
        var readId: String? = null
        var retries = 0
        fun finish() = complete(null)
        var index = 0
        var completed = -1
        var permitted = false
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
        val url = page.url ?: return false
        val expectedTurn = turn
        val encoded = arguments.toString()
        if (closed || reply == null || !hidden() || owner?.accepts(proof) != true || attempt.command !in commands ||
            encoded.toByteArray().size > Versions.MAX_BYTES / 2) return false
        val id = (++serial).toString()
        val args = JSONObject(encoded).put("receipt", id).put("target", attempt.target)
            .put("submissionId", attempt.submission).put("attemptId", attempt.attempt)
        return lane.submit(ActionLane.Job(proof, attempt, toggle, deadline, {
            !closed && reply != null && turn == expectedTurn && page.url == url &&
                page.isAttachedToWindow && hidden()
        }, { lease, finish ->
            check(active == null)
            active = Execution(id, url, expectedTurn, lease, attempt, evidenceReader, finish)
            fun dispatch(current: OwnerGate.Proof?) {
                if (active?.id != id) return
                if (current !== proof || closed || page.url != url || turn != expectedTurn || !hidden() ||
                    !page.isAttachedToWindow || android.os.SystemClock.elapsedRealtime() >= deadline) {
                    finish(null)
                } else call("invoke", JSONObject().put("command", attempt.command).put("args", args), id)
            }
            if (revalidate && evidenceReader != null) {
                revision(evidenceReader, attempt.target, proof) {
                    if (active?.id == id) {
                        if (it == attempt.beforeRevision) recheck(::dispatch) else finish(null)
                    }
                }
            } else if (revalidate) recheck(::dispatch) else dispatch(proof)
        }, { outcome ->
            if (active?.id == id) {
                active = null
                reply?.postMessage(JSONObject().put("type", "event").put("documentId", document)
                    .put("name", "cancel").put("data", JSONObject().put("callId", id)).toString())
            }
            done(outcome)
        }))
    }

    private class Visit(var id: String, val path: String, val done: (Boolean) -> Unit) { var checks = 0 }
    private var visiting: Visit? = null

    /** Ask the document to move itself. A newer visit answers false for the one before it. */
    fun visit(path: String, back: Boolean, done: (Boolean) -> Unit) {
        if (reply == null || !acceptsInput) return done(false)
        val visit = Visit((++serial).toString(), path, done)
        endVisit(visiting, false)
        visiting = visit
        main.postAtTime({ endVisit(visit, false) }, visit, android.os.SystemClock.uptimeMillis() + 5000)
        call("visit", JSONObject().put("path", path).put("back", back), visit.id)
    }

    private fun endVisit(visit: Visit?, moved: Boolean) {
        if (visit == null || visiting !== visit) return
        visiting = null
        main.removeCallbacksAndMessages(visit)
        visit.done(moved && acceptsInput)
    }

    private fun finishVisit(params: JSONObject): Boolean {
        val visit = visiting ?: return false
        if (params.opt("callId") != visit.id) return false
        val view = params.optJSONObject("value")
        if (!params.optBoolean("ok") || view == null) {
            endVisit(visit, false)
            return true
        }
        val url = view.getString("url")
        val incarnation = generation
        scope.launch {
            // The page answers before the WebView has reported its new address to this process.
            val turned = view.getLong("n")
            withTimeoutOrNull(1000) { while (page.url != url && turn <= turned) delay(16) }
            if (generation != incarnation || visiting !== visit) return@launch endVisit(visit, false)
            if (turn > turned && visit.checks++ < MAX_CHECKS) {
                // The site moved once more. Only the page can tell an address rewritten in place from another screen.
                visit.id = (++serial).toString()
                return@launch call("visit", JSONObject().put("path", visit.path).put("check", true), visit.id)
            }
            endVisit(visit, try { observe(url, turned) } catch (_: ProviderFailure) { false })
        }
        return true
    }

    private fun authorize(params: JSONObject, trusted: Boolean): Boolean {
        val action = active ?: return false
        if (action.readId != null || action.id != params.optString("callId") || action.url != page.url ||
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
            action.lease.step(action.index++) { send(events) }
        } catch (_: Exception) {
            action.finish()
            false
        }
    }

    /** Send picked files to the page of the running action, and only to that page. */
    private suspend fun answerFiles(request: Long, params: JSONObject, channel: JavaScriptReplyProxy) {
        val action = active
        val ids = params.optJSONArray("ids")?.let { list -> (0 until list.length()).map(list::optString) }.orEmpty()
        var lent: Lent? = null
        fun current() = lent?.live?.invoke() != false && !closed && reply === channel && active === action && action != null && action.readId == null &&
            action.id == params.optString("callId") && action.url == page.url && action.turn == turn && hidden()
        if (current()) lent = files?.invoke(ids)
        val picked = lent?.files
        if (closed || reply !== channel) return
        val answer = JSONObject().put("type", "response").put("documentId", document).put("requestId", request)
        if (picked == null || !current() || !postFiles(picked, channel, ::current)) {
            answer.put("error", JSONObject().put("code", "FILE_UNAVAILABLE").put("message", "The picked files are not available"))
        } else {
            answer.put("result", JSONObject().put("count", picked.size))
        }
        channel.postMessage(answer.toString())
    }

    @android.annotation.SuppressLint("RequiresFeature") // The page asks only when its hello offered this.
    private suspend fun postFiles(picked: List<PageFile>, channel: JavaScriptReplyProxy, current: () -> Boolean): Boolean {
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
                        val bytes = ByteArray(length)
                        withContext(Dispatchers.IO) { input.readFully(bytes) }
                        if (!current()) return false
                        channel.postMessage(bytes)
                    }
                    if (!withContext(Dispatchers.IO) { file.intact(opened) } || !current()) return false
                } finally { source?.close() }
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
            val matches = params.optBoolean("ok") && action.url == page.url && action.turn == turn &&
                value?.opt("target") == attempt.target && value.opt("submissionId") == attempt.submission &&
                value.opt("attemptId") == attempt.attempt && revision?.toULongOrNull() != null && accepted != null
            // WebView can acknowledge input before the document processes it.
            // Retry only the independent read, never the browser action.
            if (!matches && params.optBoolean("ok") && revision == attempt.beforeRevision &&
                action.retries < 3 && action.url == page.url && action.turn == turn && hidden()) {
                action.readId = ""
                main.postDelayed({
                    if (active === action && action.url == page.url && action.turn == turn && hidden())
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
        if (action.reader != null && params.optBoolean("ok") && action.lease.inputPossible &&
            action.url == page.url && action.turn == turn && hidden()) {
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
        if (closed || query.privateRows && !acceptsInput) return ready(null)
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
        if (!acceptsInput || account != null) return done(null)
        if (reset) lockAccount()
        val url = page.url
        if (reply == null || url == null) return done(null)
        val incarnation = generation
        val expectedTurn = turn
        scope.launch {
            try {
                if (!observe(url, expectedTurn) || generation != incarnation || turn != expectedTurn ||
                    !acceptsInput || account != null || reply == null || page.url != url) return@launch done(null)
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
        if (!acceptsInput || waiters.size >= 32) return done(null)
        waiters.add(done)
    }

    private fun ProofWaiters.finish(proof: OwnerGate.Proof?) {
        waiters.forEach { done ->
            // Earlier callbacks may have closed or navigated the window.
            val live = proof?.takeIf { acceptsInput && owner?.accepts(it) == true }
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

    fun start() {
        val selection = held ?: return
        // Lifecycle STARTED can precede visibility of the host window.
        main.post {
            if (held !== selection) return@post
            prove(false) { proof ->
                if (held !== selection) return@prove
                held = null
                if (acceptsInput && proof?.owner == selection.expected) selection.files.resume(context)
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

    private suspend fun finishAccount(params: JSONObject): Boolean {
        val pending = account ?: return false
        if (params.optString("callId") != pending.call) return false
        val gate = checkNotNull(owner)
        if (!acceptsInput || page.url != pending.url || pending.challenge.turn != turn ||
            !params.optBoolean("ok") || android.os.SystemClock.elapsedRealtime() >= pending.expires) {
            lockAccount()
            return true
        }
        main.removeCallbacksAndMessages(pending)
        account = null
        val proof = gate.observed(pending.challenge, gate.approvedReader, params.opt("value") as? String)
        if (proof != null && proof !== verified) {
            val result = JSONObject(bridge.report(context,
                JSONObject().put("kind", "owner").put("epoch", proof.epoch)
                    .put("generation", generation).put("turn", turn).toString()))
            if (result.has("transportError") || !gate.accepts(proof) || !acceptsInput || page.url != pending.url) {
                gate.invalidate()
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
        if ("${uri.scheme}://${uri.encodedAuthority}" != origin || page.url != url || next < turn) return false
        val event = JSONObject().put("kind", "observed").put("generation", generation)
            .put("turn", next).put("url", url)
        val incarnation = generation
        if (JSONObject(bridge.report(context, event.toString())).has("transportError") ||
            closed || incarnation != generation || page.url != url || next < turn) return false
        if (turn != next) lockAccount()
        if (turn != next) watches.values.forEach {
            it.pending?.let(main::removeCallbacks)
            it.pending = null
            it.revision = 0
        }
        turn = next
        return true
    }

    /** Invalidate the old channel before trusting a hello from the next document. */
    fun navigating(nextGeneration: Long) {
        // An unanswered hello counts too: reusing its generation would have the next page refused.
        if (closed || !heard) return
        require(nextGeneration > generation)
        endVisit(visiting, false)
        lockAccount()
        launches.toList().forEach { it.close() }
        // The renderer may not know a document whose handshake is unfinished, and refuses its loss.
        if (reply != null) bridge.signal(context, """{"kind":"lost","generation":$generation}""")
        reply = null
        heard = false
        active = null
        turn = 0L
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

    private suspend fun receive(message: JSONObject, channel: JavaScriptReplyProxy) {
        if (message.getString("type") == "hello") {
            if (bridge.remote != null && reply == null) {
                val incarnation = generation
                val fresh = JSONObject(bridge.report(context, """{"kind":"binding"}"""))
                if (closed || generation != incarnation) return
                binding = fresh
                validateOrigin()
                document = fresh.getString("documentId")
            }
            // A single-page site can move with the history API before its hello is read. The same
            // document then reports its old address, so bind it at the current one. observe checks the origin.
            val url = page.url ?: message.getString("url")
            if (reply != null || message.getInt("protocol") != Versions.PROTOCOL || !observe(url, 0)) return
            reply = channel
            binding.getJSONObject("limits").put("trustedInput", dispatchInput != null)
                .put("pageFiles", files != null && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER))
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
            "page.result" -> {
                if (!finishVisit(params) && !finishAccount(params) && !finishCommand(params) && !params.getBoolean("ok")) failure("readerFailed")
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

    private suspend fun emit(params: JSONObject): Boolean {
        val id = params.getString("stream")
        val watch = watches[id] ?: return false
        val view = params.getJSONObject("view")
        if (params.getLong("incarnation") != generation || view.getLong("generation") != generation ||
            !observe(view.getString("url"), view.getLong("n"))) return false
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
        endVisit(visiting, false)
        lockAccount()
        launches.toList().forEach { it.close() }
        if (reply != null) bridge.signal(context, """{"kind":"lost","generation":$generation}""")
        reply = null
        bridge.detach(context, this)
        main.removeCallbacksAndMessages(null)
        watches.clear()
        injection.remove()
        WebViewCompat.removeWebMessageListener(page, name)
    }
}
