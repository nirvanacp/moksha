package computer.nirvana.moksha.runtime

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.Closeable
import java.util.concurrent.Executors

/** Serializes external effects. Only the trusted driver can execute steps or supply evidence.
 * A job retains its slot until the journal records the outcome, even after cancellation. */
internal class ActionLane(private val gate: OwnerGate, private val store: ReceiptStore) : Closeable {
    data class Observation(val source: ReceiptStore.Evidence, val revision: String, val accepted: Boolean)
    data class Result(val status: String?, val fault: String? = null)

    class Job(
        val owner: OwnerGate.Proof,
        val attempt: ReceiptStore.Attempt,
        val toggle: Boolean,
        val deadline: Long,
        val current: () -> Boolean,
        val run: (InputLease, (Observation?) -> Unit) -> Unit,
        val done: (Result) -> Unit
    )

    private val main = Handler(Looper.getMainLooper())
    private val disk = Executors.newSingleThreadExecutor()
    private val queue = mutableListOf<Job>()
    private var running: Job? = null
    private var input: InputLease? = null
    private var settling = false
    private var cancelled = false
    private var closed = false

    private fun live(job: Job) = !closed && !cancelled && gate.accepts(job.owner) &&
        SystemClock.elapsedRealtime() < job.deadline && job.current()

    fun submit(job: Job): Boolean {
        checkMain()
        if (closed || !gate.accepts(job.owner) || job.deadline <= SystemClock.elapsedRealtime()) return false
        fun sameId(other: Job) = other.attempt.submission == job.attempt.submission ||
            other.attempt.attempt == job.attempt.attempt
        if (running?.let(::sameId) == true || queue.any(::sameId)) return false
        val older = if (job.toggle) queue.lastOrNull {
            it.toggle && it.owner === job.owner && it.attempt.command == job.attempt.command &&
                it.attempt.target == job.attempt.target
        } else null
        if (older == null && queue.size >= 32) return false
        if (older != null) queue.remove(older)
        queue.add(job)
        main.postAtTime({ cancel(job.attempt) }, job, SystemClock.uptimeMillis() +
            (job.deadline - SystemClock.elapsedRealtime()).coerceIn(0, 120000))
        if (older != null) retireQueued(older)
        next()
        return true
    }

    val busy get() = running != null || queue.isNotEmpty()

    private var idle: (() -> Unit)? = null

    /**
     * Runs [task] once every submitted action has settled, in place of the one that waited before.
     * Closing the lane counts as settled.
     */
    fun whenIdle(task: (() -> Unit)?) {
        checkMain()
        idle = null
        if (!busy) task?.invoke() else idle = task
    }

    private var reviewing = false

    /** The caller supplies the exact submission the user has reviewed. */
    fun consume(owner: OwnerGate.Proof, attempt: ReceiptStore.Attempt, done: (Result) -> Unit): Boolean {
        checkMain()
        if (closed || reviewing || !gate.accepts(owner)) return false
        reviewing = true
        disk.execute {
            val result = runCatching { store.consume(owner, attempt) }
            main.post {
                reviewing = false
                if (closed) return@post done(Result(null, "contextReplaced"))
                val entry = result.getOrNull()
                done(when {
                    !gate.accepts(owner) -> Result(null, "ownerChanged")
                    entry != null -> Result(entry.status)
                    result.exceptionOrNull()?.message == "conflict" -> Result(null, "conflict")
                    else -> Result(null, "serviceFailure")
                })
            }
        }
        return true
    }

    fun lookup(owner: OwnerGate.Proof, attempt: ReceiptStore.Attempt, done: (Result) -> Unit): Boolean {
        checkMain()
        if (closed || reviewing || !gate.accepts(owner)) return false
        reviewing = true
        disk.execute {
            val result = runCatching { store.lookup(owner, attempt) }
            main.post {
                reviewing = false
                done(when {
                    closed -> Result(null, "contextReplaced")
                    !gate.accepts(owner) -> Result(null, "ownerChanged")
                    result.exceptionOrNull()?.message == "conflict" -> Result(null, "conflict")
                    result.isFailure -> Result(null, "serviceFailure")
                    else -> Result(result.getOrNull()?.status)
                })
            }
        }
        return true
    }

    private fun retireQueued(job: Job) {
        main.removeCallbacksAndMessages(job)
        job.done(Result("cancelled"))
    }

    fun cancel(attempt: ReceiptStore.Attempt): Boolean {
        checkMain()
        val job = running
        if (job?.attempt == attempt) {
            if (settling) return false
            cancelled = true
            if (input != null) settle(job, null)
            return true
        }
        val waiting = queue.firstOrNull { it.attempt == attempt } ?: return false
        queue.remove(waiting)
        retireQueued(waiting)
        return true
    }

    private fun next() {
        if (running != null) return
        if (closed) disk.shutdown()
        val job = queue.removeFirstOrNull() ?: return idle.also { idle = null }?.invoke() ?: Unit
        running = job
        cancelled = false
        if (!live(job)) return finish(job, Result("cancelled"))
        disk.execute {
            val result = runCatching { store.grant(job.owner, job.attempt) }
            main.post {
                val grant = result.getOrNull()
                if (grant == null || !grant.execute) {
                    val fault = when {
                        grant != null -> null
                        !gate.accepts(job.owner) -> "ownerChanged"
                        result.exceptionOrNull()?.message == "conflict" -> "conflict"
                        else -> "serviceFailure"
                    }
                    finish(job, Result(grant?.status, fault))
                } else {
                    val lease = InputLease(grant, job.owner, job.attempt, gate, job.deadline) {
                        running === job && live(job)
                    }
                    input = lease
                    if (!live(job)) settle(job, null)
                    else try {
                        job.run(lease) { evidence -> settle(job, evidence) }
                    } catch (_: Exception) {
                        settle(job, null)
                    }
                }
            }
        }
    }

    private fun settle(job: Job, observation: Observation?) {
        checkMain()
        if (running !== job || settling) return
        val lease = checkNotNull(input)
        settling = true
        lease.retire()
        val evidence = observation?.takeIf { live(job) }
        val possible = lease.inputPossible
        disk.execute {
            val confirmed = evidence?.let {
                runCatching { store.settle(job.owner, job.attempt, it.source, it.revision, it.accepted) }.getOrNull()
            }
            val entry = confirmed ?: runCatching {
                store.interrupted(job.owner, job.attempt, possible)
            }.getOrNull()
            main.post {
                val outcome = entry?.let { Result(it.status) }
                    ?: Result(if (possible) "uncertain" else null, "serviceFailure")
                finish(job, outcome)
            }
        }
    }

    private fun finish(job: Job, result: Result) {
        main.removeCallbacksAndMessages(job)
        input = null
        settling = false
        running = null
        try {
            job.done(if (gate.accepts(job.owner)) result else Result(null, "ownerChanged"))
        } finally { next() }
    }

    override fun close() {
        checkMain()
        if (closed) return
        closed = true
        val waiting = queue.toList()
        queue.clear()
        running?.let { cancel(it.attempt) }
        waiting.forEach(::retireQueued)
        next()
    }

    private fun checkMain() = check(Looper.myLooper() == main.looper)
}
