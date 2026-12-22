package computer.nirvana.moksha.runtime

import android.net.Uri
import java.util.concurrent.atomic.AtomicLong

/** Runtime-only binding. The browser driver supplies document identity independently
 * of the page payload and produces a single-use challenge for a fresh read. */
internal class OwnerGate(
    val profile: String,
    private val context: String,
    private val origin: String,
    internal val approvedReader: String,
    private val clearReplicas: () -> Unit,
) {
    class Challenge internal constructor(internal val generation: Long, internal val turn: Long)
    class Proof internal constructor(internal val owner: String, val epoch: Long)
    var changed: ((Long, Boolean) -> Unit)? = null
    private var challenge: Challenge? = null
    private var generation = 0L
    private var turn = 0L
    private var eligible = false
    private val counter = AtomicLong()
    @Volatile private var current: Proof? = null

    init {
        val parsed = Uri.parse(origin)
        require(parsed.scheme == "https" && parsed.host != null && parsed.userInfo == null &&
            origin == "https://" + parsed.encodedAuthority && approvedReader.isNotBlank() && profile.isNotBlank())
    }

    // The driver invokes these on its serialized lifecycle thread. No disk access.
    fun document(profile: String, context: String, url: String, generation: Long, turn: Long) {
        if (profile != this.profile || context != this.context || generation <= 0 || turn < 0) return
        if (generation < this.generation || generation == this.generation && turn < this.turn) return
        val parsed = Uri.parse(url)
        val trusted = parsed.scheme == "https" && parsed.userInfo == null &&
            "https://" + parsed.encodedAuthority == origin
        if (generation != this.generation || turn != this.turn || !trusted) invalidate()
        this.generation = generation
        this.turn = turn
        eligible = trusted
    }

    fun begin(): Challenge? {
        if (!eligible) return null
        return Challenge(generation, turn).also { challenge = it }
    }

    fun observed(ticket: Challenge, reader: String, owner: String?): Proof? {
        if (!eligible || ticket !== challenge || ticket.generation != generation || ticket.turn != turn) return null
        challenge = null
        if (reader != approvedReader || owner.isNullOrBlank() || owner.length > 256) {
            invalidate()
            return null
        }
        current?.let { if (it.owner == owner) return it }
        revoke()
        return Proof(owner, counter.get()).also {
            current = it
            changed?.invoke(it.epoch, true)
        }
    }

    fun proof() = current

    fun accepts(proof: Proof?): Boolean = proof != null && current === proof

    fun invalidate(retainFiles: Boolean = false) {
        eligible = false
        challenge = null
        revoke(retainFiles)
    }

    private val replicas = mutableSetOf<() -> Unit>()

    fun onRevoked(clear: () -> Unit): java.io.Closeable {
        replicas.add(clear)
        return java.io.Closeable { replicas.remove(clear) }
    }

    private fun revoke(retainFiles: Boolean = false) {
        counter.incrementAndGet()
        val visible = current != null
        current = null
        if (visible) {
            replicas.toList().forEach { it() }
            if (!retainFiles) clearReplicas()
            changed?.invoke(counter.get(), false)
        }
    }
}
