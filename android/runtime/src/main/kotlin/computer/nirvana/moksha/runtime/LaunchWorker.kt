package computer.nirvana.moksha.runtime

import android.content.Context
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

    fun purgePrivate() {
        check(Looper.myLooper() == main.looper)
        jobs.clear()
        submit { it.revoke() }
    }

    override fun close() {
        check(Looper.myLooper() == main.looper)
        if (closed) return
        closed = true
        executor.execute { if (storage.isInitialized()) storage.value.close() }
        executor.shutdown()
    }
}
