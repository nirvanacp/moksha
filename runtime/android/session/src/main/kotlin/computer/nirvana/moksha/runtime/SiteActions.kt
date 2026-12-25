package computer.nirvana.moksha.runtime

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import computer.nirvana.moksha.contracts.Versions
import org.json.JSONObject
import java.io.Closeable

private fun Submission.attempt() = ReceiptStore.Attempt(submissionId, attemptId, command, target, beforeRevision)

internal class SiteActions(
    private val context: String,
    private val commands: Map<String, JSONObject>,
    private val gate: OwnerGate,
    private val lane: ActionLane,
    private val port: WebsitePort
) : Closeable {
    private var owner: OwnerGate.Proof? = null
    private var closed = false
    private val main = Handler(Looper.getMainLooper())

    fun verify(done: (Boolean) -> Unit) {
        if (closed || !port.acceptsInput) return done(false)
        port.confirmAccount {
            if (!closed && port.acceptsInput) owner = it
            done(!closed && port.acceptsInput && it != null)
        }
    }

    /**
     * Move the hidden site to [path] inside its document, then prove the account there. An action
     * still running keeps its page, because moving away would leave its outcome unknown.
     */
    fun open(path: String, back: Boolean, done: (Boolean) -> Unit) = lane.whenIdle {
        if (closed) done(false)
        else port.visit(path, back) { moved -> if (moved) settle(SystemClock.elapsedRealtime() + SETTLE_MS, done) else done(false) }
    }

    /** A site can take its account control away while it draws the next screen, for longer on a slow phone. */
    private fun settle(until: Long, done: (Boolean) -> Unit): Unit = verify { proven ->
        if (proven || closed || SystemClock.elapsedRealtime() >= until) done(proven)
        else main.postDelayed({ settle(until, done) }, 150)
    }

    fun revision(command: String, target: String, done: (String?) -> Unit) {
        val reader = commands[command]?.opt("evidenceReader") as? String
        val proof = owner
        if (closed || reader == null || proof == null || target.isBlank() || target.length > 256)
            return done(null)
        port.revision(reader, target, proof, done)
    }

    fun submit(identity: Submission, arguments: String, done: (ActionLane.Result) -> Unit) {
        val declaration = commands[identity.command]
        if (closed || context != identity.context || declaration == null)
            return done(ActionLane.Result(null, "permissionDenied"))
        val proof = owner
        if (proof == null || !gate.accepts(proof)) return done(ActionLane.Result(null, "ownerChanged"))
        if (arguments.length > Versions.MAX_BYTES / 2) return done(ActionLane.Result(null, "invalidInput"))
        val args = try { JSONObject(arguments) } catch (_: Exception) {
            return done(ActionLane.Result(null, "invalidInput"))
        }
        val deadline = SystemClock.elapsedRealtime() + 15000
        val accepted = port.perform(lane, proof, identity.attempt(), args,
            declaration.getString("actionClass") == "toggle", deadline,
            declaration.opt("evidenceReader") as? String, revalidate = true, done = done)
        if (!accepted) done(ActionLane.Result(null, "unavailable"))
    }

    fun inspect(identity: Submission, consume: Boolean, done: (ActionLane.Result) -> Unit) {
        val proof = owner
        if (closed || identity.context != context || proof == null || !gate.accepts(proof))
            return done(ActionLane.Result(null, "ownerChanged"))
        val started = if (consume) lane.consume(proof, identity.attempt(), done)
            else lane.lookup(proof, identity.attempt(), done)
        if (!started) done(ActionLane.Result(null, "overload"))
    }

    val busy get() = lane.busy

    fun cancel(identity: Submission) = lane.cancel(identity.attempt())

    override fun close() {
        closed = true
        owner = null
        lane.close()
    }

    private companion object {
        /** How long after a move the account may take to be proven again. */
        const val SETTLE_MS = 3000L
    }
}
