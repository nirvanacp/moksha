package computer.nirvana.moksha.runtime

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Disk executor only. No selectors, action arguments, text or files enter the journal. */
internal class ReceiptStore(context: Context, private val applet: String, private val gate: OwnerGate) {
    companion object {
        init { ClientLibrary.load() }
        @JvmStatic private external fun record(path: String, command: String): String
        private fun id(vararg values: String): String {
            val bytes = JSONArray(values.toList()).toString().toByteArray()
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes),
                Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }
    }

    private val file = File(context.noBackupFilesDir, "renderer-receipts.db")
    private val lease = UUID.randomUUID().toString()

    data class Attempt(
        val submission: String,
        val attempt: String,
        val command: String,
        val target: String,
        val beforeRevision: String,
    )

    enum class Evidence(val wire: String) {
        SITE_OUTCOME("siteOutcome"),
        INDEPENDENT_READ("independentRead"),
    }

    class Entry internal constructor(
        val status: String,
        val execute: Boolean,
        internal val identity: Attempt,
        internal val proof: OwnerGate.Proof,
    ) {
        private val unused = java.util.concurrent.atomic.AtomicBoolean(execute)
        internal fun claim() = unused.compareAndSet(true, false)
    }

    private fun apply(
        owner: OwnerGate.Proof,
        attempt: Attempt,
        transition: JSONObject,
        requireCurrent: Boolean = true,
    ): Entry? {
        check(Looper.myLooper() != Looper.getMainLooper())
        if (requireCurrent && !gate.accepts(owner)) return null
        val identity = JSONObject()
            .put("app", id(applet))
            .put("owner", id(gate.profile, owner.owner))
            .put("resource", id(attempt.command, attempt.target))
            .put("submission", id(attempt.submission))
            .put("attempt", id(attempt.attempt))
            .put("lease", lease)
            .put("beforeRevision", attempt.beforeRevision)
        val command = JSONObject().put("identity", identity).put("transition", transition)
        val result = JSONObject(record(file.path, command.toString()))
        if (result.has("transportError")) throw IllegalStateException(result.getString("transportError"))
        val receipt = result.optJSONObject("receipt") ?: return null
        val execute = result.getBoolean("execute")
        if (requireCurrent && !gate.accepts(owner)) {
            if (execute) apply(owner, attempt, operation("cancelBeforeInput"), false)
            return null
        }
        return Entry(receipt.getString("status"), execute, attempt, owner)
    }

    private fun operation(kind: String) = JSONObject().put("kind", kind)

    fun grant(owner: OwnerGate.Proof, attempt: Attempt) = apply(owner, attempt, operation("grant"))
    fun lookup(owner: OwnerGate.Proof, attempt: Attempt) = apply(owner, attempt, operation("lookup"))
    fun consume(owner: OwnerGate.Proof, attempt: Attempt) = apply(owner, attempt, operation("consume"))
    fun interrupted(owner: OwnerGate.Proof, attempt: Attempt, inputPossible: Boolean) =
        apply(owner, attempt, operation(if (inputPossible) "interrupted" else "cancelBeforeInput"), false)

    fun settle(owner: OwnerGate.Proof, attempt: Attempt, source: Evidence, revision: String, accepted: Boolean) =
        apply(owner, attempt, operation("evidence").put("source", source.wire)
            .put("accepted", accepted).put("revision", revision))
}

/** A lease for one ordered plan. The UI driver checks the actual document and
 * target before each step. Mark possible input before calling into Android. */
internal class InputLease(
    grant: ReceiptStore.Entry,
    private val owner: OwnerGate.Proof,
    attempt: ReceiptStore.Attempt,
    private val gate: OwnerGate,
    private val deadline: Long,
    private val active: () -> Boolean,
) {
    private var next = 0
    private var retired = false
    val inputPossible get() = next > 0
    /** Runs as soon as the action ends, before its outcome reaches the disk. */
    var onRetire: (() -> Unit)? = null

    init { check(grant.proof === owner && grant.identity == attempt && grant.status == "dispatched" && grant.claim()) }

    fun step(index: Int, input: () -> Unit): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (retired || index != next) return false
        if (!live()) {
            retired = true
            return false
        }
        next++
        try {
            input()
        } catch (error: Throwable) {
            retired = true
            throw error
        }
        return true
    }

    /** Whether the action still stands. Work that goes on after its step asks this and uses up nothing. */
    fun live() = !retired && gate.accepts(owner) && SystemClock.elapsedRealtime() < deadline && active()

    fun retire() {
        retired = true
        onRetire.also { onRetire = null }?.invoke()
    }

    /**
     * The page was allowed the first step and answered that it did not take it, so the plan can start
     * over. False once a later step was allowed too, because that one may have done something.
     */
    fun giveBack(): Boolean {
        if (next > 1) return false
        next = 0
        return true
    }
}
