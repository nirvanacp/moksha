package computer.nirvana.moksha.runtime

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One renderer and owner epoch. The source resolves opaque, revision-specific resource IDs
 * using its own browser permissions. It must honor cancellation and the encoded byte limit. */
internal class MediaQueue(
    private val current: () -> Boolean,
    private val timeoutMs: Long = 10_000,
    private val source: (String, Int, AtomicBoolean) -> ByteArray?
) : Closeable {
    enum class Priority { VISIBLE, NEARBY, BACKGROUND }
    data class Image(val resource: String, val width: Int, val height: Int)
    private class Load(val key: Image) {
        val cancelled = AtomicBoolean()
        val clients = mutableMapOf<String, Priority>()
        val priority get() = clients.values.minOrNull() ?: Priority.BACKGROUND
        var running = false
    }

    private class Lease(val key: Image, val expires: Long, var callback: ((Bitmap?) -> Unit)?)

    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(2)
    // Only a visible request may use the reserve when all general readers
    // ignore cancellation. Bound both pools and reject excess work immediately.
    private fun readers(limit: Int) = ThreadPoolExecutor(0, limit, 15, TimeUnit.SECONDS, SynchronousQueue())
    private val sources = readers(4)
    private val visibleReserve = readers(1)
    private val cache = object : LruCache<Image, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: Image, value: Bitmap) = value.allocationByteCount
    }
    private val jobs = linkedMapOf<Image, Load>()
    private val leases = mutableMapOf<String, Lease>()
    private var closed = false
    private var running = 0
    private var cursor = 0
    // A saturated visible lane still leaves regular slots for nearby and background work.
    private val slots = intArrayOf(0, 0, 1, 0, 0, 1, 2)

    fun request(key: Image, priority: Priority, ready: (Bitmap?) -> Unit): String? {
        checkMain()
        if (closed || !current() || key.width !in 1..2048 || key.height !in 1..2048 ||
            key.width * key.height > 1_048_576 || key.resource.length !in 1..256) return null
        // Reserve the last eight client slots for on-screen work even when
        // many views point at the same offscreen resource.
        if (leases.size >= 64 || priority != Priority.VISIBLE && leases.size >= 56) return null
        val hit = cache.get(key)
        if (hit == null && key !in jobs && jobs.size >= 24) {
            val victim = jobs.values.filter { !it.running && it.priority > priority }
                .maxByOrNull { it.priority } ?: return null
            abandon(victim)
        }
        val id = "file_" + UUID.randomUUID().toString().replace("-", "")
        val lease = Lease(key, SystemClock.elapsedRealtime() + 30_000, ready)
        leases[id] = lease
        main.postAtTime({ expire(id) }, lease, SystemClock.uptimeMillis() + 30_000)
        if (hit != null) {
            main.post { complete(id, hit) }
        } else {
            jobs.getOrPut(key) { Load(key) }.clients[id] = priority
            pump()
        }
        return id
    }

    private fun complete(id: String, bitmap: Bitmap?) {
        val lease = leases[id] ?: return
        if (closed || !current() || SystemClock.elapsedRealtime() >= lease.expires) {
            expire(id)
            return
        }
        val callback = lease.callback
        lease.callback = null
        if (bitmap == null) release(id)
        callback?.invoke(bitmap)
    }

    private fun expire(id: String) {
        val callback = leases[id]?.callback
        release(id)
        if (!closed && current()) callback?.invoke(null)
    }

    fun release(id: String) {
        checkMain()
        val lease = leases.remove(id) ?: return
        main.removeCallbacksAndMessages(lease)
        val job = jobs[lease.key] ?: return
        job.clients.remove(id)
        if (job.clients.isEmpty()) {
            jobs.remove(job.key)
            job.cancelled.set(true)
        }
    }

    private fun abandon(job: Load) {
        jobs.remove(job.key)
        job.cancelled.set(true)
        job.clients.keys.forEach { id -> main.post { expire(id) } }
    }

    private fun pump() {
        while (!closed && running < 2 && current()) {
            val waiting = jobs.values.filterNot { it.running }
            if (waiting.isEmpty()) return
            val lane = slots[cursor]
            cursor = (cursor + 1) % slots.size
            val job = waiting.firstOrNull { it.priority.ordinal == lane } ?: waiting.minBy { it.priority }
            job.running = true
            running++
            val visible = job.priority == Priority.VISIBLE
            workers.execute {
                val bitmap = try { decode(job, visible) } catch (_: Exception) { null }
                main.post {
                    running--
                    if (jobs[job.key] === job) {
                        jobs.remove(job.key)
                        if (current() && bitmap != null) cache.put(job.key, bitmap)
                        job.clients.keys.toList().forEach { complete(it, bitmap) }
                    }
                    pump()
                }
            }
        }
    }

    private fun decode(job: Load, visible: Boolean): Bitmap? {
        val limit = 4 * 1024 * 1024
        if (job.cancelled.get()) return null
        val task = java.util.concurrent.Callable { source(job.key.resource, limit, job.cancelled) }
        val read = try {
            sources.submit(task)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            if (!visible || job.cancelled.get()) return null
            visibleReserve.submit(task)
        }
        val data = try {
            read.get(timeoutMs, TimeUnit.MILLISECONDS) ?: return null
        } finally {
            if (!read.isDone) {
                job.cancelled.set(true)
                read.cancel(true)
            }
        }
        if (job.cancelled.get() || data.size !in 1..limit) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        val w = options.outWidth
        val h = options.outHeight
        if (w !in 1..32768 || h !in 1..32768) return null
        var sample = 1
        while (w / sample > job.key.width * 2 || h / sample > job.key.height * 2 ||
            (w / sample).toLong() * (h / sample) > 1_048_576) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
        if (job.cancelled.get()) return null
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }

    fun discard(key: Image) {
        checkMain()
        cache.remove(key)
    }

    fun trim() {
        checkMain()
        cache.evictAll()
        jobs.values.filter { it.priority != Priority.VISIBLE }.forEach(::abandon)
    }

    override fun close() {
        checkMain()
        if (closed) return
        closed = true
        jobs.values.forEach { it.cancelled.set(true) }
        jobs.clear()
        leases.clear()
        main.removeCallbacksAndMessages(null)
        cache.evictAll()
        workers.shutdownNow()
        sources.shutdownNow()
        visibleReserve.shutdownNow()
    }

    private fun checkMain() = check(Looper.myLooper() == main.looper)
}
