package computer.nirvana.moksha.runtime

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

    fun verify(done: (Boolean) -> Unit) = confirm { done(it != null) }

    /** Never the account itself. The profile is part of the digest, so names cannot be compared across profiles. */
    fun scope(done: (String?) -> Unit) = confirm { proof ->
        done(proof?.let {
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(org.json.JSONArray(listOf("scope", gate.profile, it.owner)).toString().toByteArray())
                .joinToString("") { byte -> "%02x".format(byte) }
        })
    }

    private fun confirm(done: (OwnerGate.Proof?) -> Unit) {
        if (closed || !port.acceptsProof) return done(null)
        port.confirmAccount {
            val live = it?.takeIf { !closed && port.acceptsProof }
            if (!closed && port.acceptsProof) owner = live
            done(live)
        }
    }

    /**
     * Move the hidden site to [path] inside its document, then prove the account there. An action
     * still running keeps its page, because moving away would leave its outcome unknown. Only the
     * newest move waits for it, and it never starts once [wanted] is false. Calling the result gives
     * up on the move.
     */
    fun open(path: String, back: Boolean, wanted: () -> Boolean, done: (Boolean) -> Unit): () -> Unit {
        val move = Move(done)
        val earlier = waiting
        waiting = move
        earlier?.done?.invoke(false)
        // The answer above can bring another move, which is then the newest.
        if (waiting === move) lane.whenIdle {
            if (waiting !== move) return@whenIdle
            waiting = null
            if (closed) done(false)
            else move.leave = port.visit(path, back, wanted) { proof ->
                if (proof != null && !closed) owner = proof
                done(proof != null && !closed)
            }
        }
        return { if (waiting === move) endWaiting() else move.leave() }
    }

    private class Move(val done: (Boolean) -> Unit) {
        var leave: () -> Unit = {}
    }
    private var waiting: Move? = null

    /** A move still waiting was meant for the document that is going away. */
    fun endWaiting() {
        val move = waiting ?: return
        waiting = null
        lane.whenIdle(null)
        move.done(false)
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
        endWaiting()
        lane.close()
    }
}
