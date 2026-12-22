package computer.nirvana.moksha.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One serialized disk lane per embedded applet. No database or Keystore work runs on the UI thread. */
internal class LaunchWorker(context: Context, applet: String, private val gate: OwnerGate) : Closeable {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val jobs = ArrayBlockingQueue<Runnable>(17)
    private val executor = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, jobs, java.util.concurrent.ThreadFactory {
        Thread(it, "moksha-launch")
    })
    private val storage = lazy { LaunchCache(app, applet, gate) }
    private var closed = false
    private val power = checkNotNull(app.getSystemService(PowerManager::class.java))
    private val lifecycle = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!closed) recheckClock()
        }
    }

    init {
        // Uptime timers stop during deep sleep. Lock private views on screen
        // transitions and wall clock changes, even when the process survives.
        app.registerReceiver(lifecycle, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_TIME_CHANGED)
        })
    }

    fun recheckClock() {
        check(Looper.myLooper() == main.looper)
        if (closed) return
        gate.invalidate()
        bindings.toList().forEach { it.recheck() }
        submit { it.prune() }
    }

    private fun submit(job: (LaunchCache) -> Unit): Boolean {
        check(Looper.myLooper() == main.looper)
        if (closed || jobs.remainingCapacity() <= 1) return false
        return try {
            executor.execute {
                // Failure to use the optional cache must not stop the live page or leak its data.
                try { job(storage.value) } catch (_: Exception) { }
            }
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    /** One slot per active query. Live data or disposal supersedes any pending read. */
    inner class Slot(private val query: LaunchQuery) : Closeable {
        private var epoch = 0L
        private var live = false
        private var disposed = false

        fun restore(proof: OwnerGate.Proof?, draw: (JSONObject) -> Unit): Boolean {
            if (disposed || live || (query.privateRows && !gate.accepts(proof))) return false
            val ticket = ++epoch
            return submit { cache ->
                val data = cache.read(query, proof) ?: return@submit
                main.post {
                    val wall = System.currentTimeMillis()
                    if (!closed && !disposed && !live && ticket == epoch &&
                        wall >= data.getLong("saved") && wall < data.getLong("expires") &&
                        (!query.privateRows || gate.accepts(proof))) draw(data)
                }
            }
        }

        fun cancelRestore() { live = true; epoch++ }

        // The caller hands off an immutable snapshot. The live screen never waits for disk.
        fun publish(proof: OwnerGate.Proof?, revision: String, rows: JSONArray, anchor: String?): Boolean {
            if (disposed || (query.privateRows && !gate.accepts(proof))) return false
            live = true
            epoch++
            return submit { it.save(query, proof, revision, rows, anchor) }
        }

        override fun close() {
            disposed = true
            epoch++
        }
    }

    private val bindings = mutableSetOf<Binding>()

    /** One visible projection per binding. A new proof always needs a new binding. */
    inner class Binding internal constructor(
        query: LaunchQuery,
        private val proof: OwnerGate.Proof?,
        private val clear: () -> Unit,
        private val released: (Binding) -> Unit,
    ) : Closeable {
        private val slot = Slot(query)
        private var saved = 0L
        private var expires = 0L

        internal fun recheck(now: Long = System.currentTimeMillis()) {
            if (!visible || live || disposed) return
            main.removeCallbacks(expire)
            if (now < saved || now >= expires) expire.run()
            else main.postDelayed(expire, expires - now)
        }

        private val expire = Runnable {
            if (!live && !disposed) {
                submit { it.prune() }
                visible = false
                clear()
            }
        }
        private var live = false
        private var disposed = false
        private var visible = false
        private val listener = if (query.privateRows) gate.onRevoked { close() } else null

        internal fun start(draw: (JSONObject) -> Unit) {
            bindings.add(this)
            slot.restore(proof) { data ->
                val remaining = data.getLong("expires") - System.currentTimeMillis()
                if (remaining > 0) {
                    saved = data.getLong("saved")
                    expires = data.getLong("expires")
                    visible = true
                    main.postDelayed(expire, remaining)
                    draw(data)
                }
            }
        }

        /** Check the epoch again when a queued first window reaches the UI. */
        fun applyFeed(body: JSONObject, anchor: String?): Boolean {
            if (body.getLong("ownerEpoch") != (proof?.epoch ?: 0L) || body.getString("kind") != "snapshot" ||
                body.optInt("start", -1) != 0 || body.optInt("offset", -1) != 0 || body.getBoolean("truncated")) return false
            val ids = body.getJSONArray("orderedIds")
            val upserts = body.getJSONObject("upserts")
            val rows = JSONArray()
            for (index in 0 until ids.length()) rows.put(upserts.getJSONObject(ids.getString(index)))
            return publish(body.getString("revision"), rows, anchor)
        }

        fun supersede() {
            check(Looper.myLooper() == main.looper)
            if (disposed || closed) return
            live = true
            visible = true
            main.removeCallbacks(expire)
            slot.cancelRestore()
        }

        /** Call just before committing a complete live projection. Disk refusal is nonfatal. */
        fun publish(revision: String, rows: JSONArray, anchor: String?): Boolean {
            check(Looper.myLooper() == main.looper)
            if (disposed || closed || proof != null && !gate.accepts(proof)) return false
            live = true
            visible = true
            main.removeCallbacks(expire)
            slot.publish(proof, revision, rows, anchor)
            return true
        }

        override fun close() {
            check(Looper.myLooper() == main.looper)
            if (disposed) return
            disposed = true
            slot.close()
            bindings.remove(this)
            listener?.close()
            released(this)
            main.removeCallbacks(expire)
            if (visible) clear()
        }
    }

    fun bind(
        query: LaunchQuery, proof: OwnerGate.Proof?, clear: () -> Unit,
        draw: (JSONObject) -> Unit, released: (Binding) -> Unit = {},
    ): Binding? {
        check(Looper.myLooper() == main.looper)
        if (query.privateRows && !power.isInteractive) return null
        if (closed || bindings.size >= 16 || query.privateRows != (proof != null) ||
            proof != null && !gate.accepts(proof)) return null
        return Binding(query, proof, clear, released).also { it.start(draw) }
    }

    fun purgePrivate() {
        check(Looper.myLooper() == main.looper)
        if (closed) return
        gate.invalidate()
        jobs.clear()
        submit { it.revoke() }
    }

    override fun close() {
        check(Looper.myLooper() == main.looper)
        if (closed) return
        closed = true
        app.unregisterReceiver(lifecycle)
        bindings.toList().forEach { it.close() }
        executor.execute { if (storage.isInitialized()) storage.value.close() }
        executor.shutdown()
    }
}
