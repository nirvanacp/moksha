package computer.nirvana.moksha.runtime

import android.os.SystemClock
import computer.nirvana.moksha.contracts.Versions
import org.json.JSONObject
import java.io.Closeable

/** Preserve this identity when recovering an interrupted operation. Arguments are never journalled. */
data class Submission(
    val context: String, val command: String, val target: String, val submissionId: String,
    val attemptId: String, val beforeRevision: String
) {
    internal fun attempt() = ReceiptStore.Attempt(submissionId, attemptId, command, target, beforeRevision)
    init {
        require(listOf(context, command, target, submissionId, attemptId).all { it.isNotBlank() && it.length <= 256 })
        require(beforeRevision.toULongOrNull()?.toString() == beforeRevision)
    }
}

internal class SiteActions(
    private val context: String,
    private val commands: Map<String, JSONObject>,
    private val gate: OwnerGate,
    private val lane: ActionLane,
    private val port: WebsitePort
) : Closeable {
    private var owner: OwnerGate.Proof? = null
    private var closed = false

    fun verify(done: (Boolean) -> Unit) {
        if (closed || !port.acceptsInput) return done(false)
        port.confirmAccount {
            if (!closed && port.acceptsInput) owner = it
            done(!closed && port.acceptsInput && it != null)
        }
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

    fun cancel(identity: Submission) = lane.cancel(identity.attempt())

    override fun close() {
        closed = true
        owner = null
        lane.close()
    }
}
