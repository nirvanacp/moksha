package computer.nirvana.moksha.client

/** Each consumer sees only its current account's work. Call on the session dispatcher. */
class WorkLedger {
    enum class Kind { READ, WRITE }
    enum class Phase { REGISTERED, RECORDED, DISPATCHED, RECONCILING, RELEASED }
    enum class Gate { CLEAR, WRITE, VIEW, BROWSER, STAY }
    private val entries = mutableMapOf<String, Ticket>()
    private var epoch = 0L
    private var paused = false

    val size get() = entries.size
    val oldest get() = entries.values.minOfOrNull { it.since }
    operator fun contains(id: String) = id in entries
    /** Invalidate prior admissions without reopening a concurrent account switch. */
    fun invalidate() { epoch++ }
    fun retire() { paused = true; invalidate() }
    fun resume() { paused = false }
    fun admission(): (() -> Boolean) {
        val stamp = epoch
        val allowed = !paused
        return { allowed && !paused && stamp == epoch }
    }
    fun gate(pressing: Boolean, stop: Boolean): Gate = when {
        stop -> Gate.STAY
        entries.values.any { it.kind == Kind.WRITE } -> Gate.WRITE
        entries.values.any { it.phase == Phase.DISPATCHED } -> Gate.VIEW
        pressing -> Gate.BROWSER
        else -> Gate.CLEAR
    }

    inner class Ticket internal constructor(val kind: Kind, val since: Long) {
        private val current = admission()
        var phase = Phase.REGISTERED
            private set

        fun advance(next: Phase): Boolean {
            val allowed = when (next) {
                Phase.REGISTERED -> false
                Phase.RECORDED -> phase == Phase.REGISTERED
                Phase.DISPATCHED -> phase == Phase.RECORDED && current()
                Phase.RECONCILING -> phase == Phase.RECORDED || phase == Phase.DISPATCHED
                Phase.RELEASED -> phase != Phase.RELEASED
            }
            if (allowed) phase = next
            return allowed
        }
    }

    fun register(id: String, kind: Kind, since: Long): Ticket {
        check(!paused && id !in entries)
        return Ticket(kind, since).also { entries[id] = it }
    }

    fun release(id: String) {
        entries.remove(id)?.advance(Phase.RELEASED)
    }
}
