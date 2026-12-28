package computer.nirvana.moksha.runtime

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import computer.nirvana.moksha.contracts.FailureCode
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Single process owner for hosted and embedded runs. Only the worker touches files. */
object DebugRuns {
    const val LIMIT_MS = 30 * 60 * 1000L
    internal const val KEEP_MS = 24 * 60 * 60 * 1000L
    internal const val SEGMENT = 2 * 1024 * 1024L
    internal const val MAX_DISK = 32 * 1024 * 1024L
    private val active = ConcurrentHashMap<String, Run>()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "moksha-diagnostics") }
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val known = ConcurrentHashMap.newKeySet<String>()
    private val initialized = ConcurrentHashMap.newKeySet<String>()
    private val streams = mutableMapOf<String, Journal>()
    private fun root(context: Context) = File(context.noBackupFilesDir, "diagnostics")
    private fun key(owner: String) = MessageDigest.getInstance("SHA-256")
        .digest(owner.toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    private fun folder(context: Context, owner: String) = File(root(context), key(owner))
    internal fun shares(context: Context) = File(context.cacheDir, "diagnostic-shares")
    private fun segments(dir: File) = (3 downTo 0).map { File(dir, "events-$it.jsonl") }.filter { it.isFile }

    /** Used only by the native settings screen. Never expose over the applet bridge. */
    fun monitorDirectory(context: Context, owner: String): File {
        val base = folder(context, owner)
        return current(owner)?.let { File(base, it.id) } ?: base
    }

    /** Called on a settings worker. Validate a bounded tail even when rotation races the read. */
    fun recent(context: Context, owner: String, limit: Int): List<JSONObject> {
        val dir = folder(context, owner).listFiles().orEmpty()
            .filter { it.isDirectory && DebugSchema.validId(it.name) && segments(it).any { file -> file.length() > 0 } }
            .maxByOrNull { it.lastModified() } ?: return emptyList()
        val file = File(dir, "events-0.jsonl")
        if (dir.name != current(owner)?.id && System.currentTimeMillis() - dir.lastModified() !in 0 until KEEP_MS)
            return emptyList()
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { input ->
                val size = input.length().coerceAtMost(256L * 1024).toInt()
                input.seek(input.length() - size)
                val bytes = ByteArray(size)
                input.readFully(bytes)
                String(bytes, Charsets.UTF_8).trimEnd().lines().takeLast(limit.coerceIn(0, 500))
                    .mapNotNull { runCatching { DebugSchema.checked(JSONObject(it), dir.name) }.getOrNull() }
            }
        }.getOrDefault(emptyList())
    }

    fun current(owner: String): Run? {
        val run = active[owner] ?: return null
        if (run.elapsed < LIMIT_MS) return run
        run.stop(DebugStage.TIMEOUT)
        return null
    }
    fun exists(owner: String) = active.containsKey(owner) || known.contains(key(owner))

    /** Initialize at application startup. A process restart never resumes recording. */
    fun initialize(context: Context) {
        val app = context.applicationContext
        if (initialized.add(app.packageName)) worker.execute {
            runCatching {
                prune(app)
                for (parent in root(app).listFiles().orEmpty()) {
                    for (dir in parent.listFiles().orEmpty()) runCatching { recover(dir, app) }
                }
                prune(app)
            }
        }
    }

    /** Only the last incomplete write may be removed. Keep the original retention deadline. */
    internal fun recover(dir: File, app: Context, lost: Int? = null) {
        if (!dir.isDirectory || dir.name in streams || !DebugSchema.validId(dir.name)) return
        val recorded = dir.lastModified()
        val latest = File(dir, "events-0.jsonl")
        val file = segments(dir).lastOrNull { it.length() > 0 } ?: run {
            dir.deleteRecursively()
            return
        }
        if (file.length() > SEGMENT) return
        val last = java.io.RandomAccessFile(file, "rw").use { input ->
            val length = input.length()
            val bytes = ByteArray(minOf(length, 2048L).toInt())
            input.seek(length - bytes.size)
            input.readFully(bytes)
            val end = bytes.indexOfLast { it == 10.toByte() } + 1
            if (end == 0) {
                if (length <= 1024 && segments(dir).size == 1) dir.deleteRecursively()
                return
            }
            val value = String(bytes, 0, end, Charsets.UTF_8).trimEnd().substringAfterLast('\n')
            val event = DebugSchema.checked(JSONObject(value), dir.name)
            if (end != bytes.size) input.setLength(length - bytes.size + end)
            event
        }
        if (last.getString("layer") == "SYSTEM" && last.getString("stage") in terminal) return
        val reason = if (Build.VERSION.SDK_INT >= 30) runCatching {
            val manager = app.getSystemService(android.app.ActivityManager::class.java)
            manager.getHistoricalProcessExitReasons(null, 0, 32).filter {
                it.timestamp in recorded..(recorded + LIMIT_MS) && it.processName == app.packageName
            }.minByOrNull { it.timestamp }?.reason
        }.getOrNull() else null
        val crash = when (reason) {
            android.app.ApplicationExitInfo.REASON_CRASH -> 1
            android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> 2
            android.app.ApplicationExitInfo.REASON_ANR -> 3
            else -> 0
        }
        val marker = JSONObject().put("run", dir.name).put("seq", last.getInt("seq") + 1)
            .put("ms", last.getLong("ms")).put("layer", "SYSTEM")
            .put("stage", if (crash == 0) "INTERRUPTED" else "CRASH")
        if (crash != 0) marker.put("exit", crash)
        Journal(dir, latest.length()).use { journal ->
            if (lost != null) {
                journal.append(JSONObject().put("run", dir.name).put("seq", last.getInt("seq") + 1)
                    .put("ms", last.getLong("ms")).put("layer", "SYSTEM").put("stage", "DROPPED").put("count", lost))
                marker.remove("exit")
                marker.put("seq", last.getInt("seq") + 2).put("stage", "FAILED")
            }
            journal.append(marker)
        }
        dir.setLastModified(recorded)
    }

    fun start(context: Context, owner: String, engine: DebugEngine, build: Int = 0,
              stopped: () -> Unit = {}): Run = synchronized(lock) {
        require(owner.isNotBlank())
        val app = context.applicationContext
        initialize(app)
        current(owner)?.let { return it }
        val run = Run(owner, app, stopped)
        val first = run.line(DebugLayer.SYSTEM, DebugStage.START).put("engine", engine.name)
            .put("api", Build.VERSION.SDK_INT).put("build", build.coerceAtLeast(0))
        active[owner] = run
        worker.execute {
            try {
                prune(app, 4 * SEGMENT)
                val dir = File(folder(app, owner), run.id)
                if (!dir.mkdirs()) throw IOException()
                val journal = Journal(dir)
                streams[run.id] = journal
                journal.append(first)
                known.add(dir.parentFile!!.name)
                run.started.complete(true)
            } catch (_: Exception) {
                streams.remove(run.id)?.let { journal ->
                    runCatching { journal.close() }
                    runCatching { journal.dir.deleteRecursively() }
                }
                run.started.complete(false)
                run.stop(DebugStage.FAILED)
                failureNotice(app)
            }
        }
        DebugControls.changed(owner)
        main.postDelayed(run.timeout, LIMIT_MS)
        run
    }

    private fun failureNotice(app: Context) {
        main.post {
            android.widget.Toast.makeText(app, "Recording stopped. Free storage or stop another debug run.",
                android.widget.Toast.LENGTH_LONG).show()
        }
    }

    class Run internal constructor(internal val owner: String, private val app: Context,
                                   private val stopped: () -> Unit) : Closeable {
        internal val started = CompletableFuture<Boolean>()
        val id = DebugSchema.id()
        private val start = SystemClock.elapsedRealtime()
        val elapsed get() = (SystemClock.elapsedRealtime() - start).coerceIn(0, LIMIT_MS)
        private val serial = AtomicInteger()
        private val operations = AtomicInteger()
        private val queued = AtomicInteger()
        private val dropped = AtomicInteger()
        internal val timeout = Runnable { stop(DebugStage.TIMEOUT) }

        internal fun line(layer: DebugLayer, stage: DebugStage) = JSONObject().put("run", id)
            .put("ms", elapsed).put("layer", layer.name).put("stage", stage.name)
            .put("seq", serial.incrementAndGet())

        // Rust assigns odd numbers to hosted page calls.
        fun operation(): Int = operations.addAndGet(2)
        fun event(layer: DebugLayer, stage: DebugStage, op: Int = 0, parent: Int = 0,
                  duration: Long? = null, count: Int? = null, bytes: Int? = null, depth: Int? = null,
                  context: Int? = null, route: Int? = null, code: FailureCode? = null,
                  engine: DebugEngine? = null) {
            if (elapsed >= LIMIT_MS) return stop(DebugStage.TIMEOUT)
            synchronized(lock) {
                if (active[owner] !== this) return
                if (queued.get() >= 1024) {
                    dropped.incrementAndGet()
                    return
                }
                if (op < 0 || parent < 0 || (duration ?: 0L) !in 0..LIMIT_MS ||
                    (count ?: 0) < 0 || (bytes ?: 0) < 0 || (depth ?: 0) < 0 ||
                    (context ?: 0) !in 0..65535 || (route ?: 0) !in 0..65535) return
                val offset = elapsed
                queued.incrementAndGet()
                worker.execute {
                    try {
                        val journal = streams[id] ?: return@execute
                        val value = line(layer, stage).put("ms", offset).put("duration", duration)
                            .put("count", count).put("bytes", bytes).put("depth", depth)
                            .put("context", context).put("route", route).put("code", code?.name)
                            .put("engine", engine?.name)
                        if (op > 0) value.put("op", op)
                        if (parent > 0) value.put("parent", parent)
                        journal.append(value)
                    } catch (_: Exception) {
                        val journal = streams.remove(id)
                        stop(DebugStage.FAILED)
                        if (journal != null) {
                            runCatching { journal.close() }
                            // Best effort only. A completely full volume may also reject the marker.
                            runCatching { recover(journal.dir, app, dropped.get() + queued.get()) }
                        }
                        failureNotice(app)
                    } finally { queued.decrementAndGet() }
                }
            }
        }

        override fun close() = stop(DebugStage.STOP)
        internal fun stop(reason: DebugStage) {
            synchronized(lock) {
                if (!active.remove(owner, this)) return
                main.removeCallbacks(timeout)
                worker.execute {
                    runCatching {
                        streams.remove(id)?.use { journal ->
                            val loss = dropped.get()
                            if (loss > 0) journal.append(line(DebugLayer.SYSTEM, DebugStage.DROPPED).put("count", loss))
                            journal.append(line(DebugLayer.SYSTEM, reason))
                            journal.dir.setLastModified(System.currentTimeMillis())
                        }
                        prune(app)
                    }
                }
                DebugControls.changed(owner)
                main.post(stopped)
            }
        }
    }

    internal class Journal(val dir: File, private var size: Long = 0L) : Closeable {
        private var out: java.io.OutputStream? = null
        fun append(event: JSONObject) {
            val data = (DebugSchema.checked(event, dir.name).toString() + "\n").toByteArray()
            require(data.size <= 1024)
            if (size + data.size > SEGMENT) {
                close()
                for (i in 3 downTo 1) {
                    val from = File(dir, "events-${i - 1}.jsonl")
                    val to = File(dir, "events-$i.jsonl")
                    if (from.exists() && !from.renameTo(to)) throw IOException()
                }
                size = 0L
            }
            // Each write is one complete line. No UI-thread flushes or timer required.
            val stream = out ?: java.io.FileOutputStream(File(dir, "events-0.jsonl"), size > 0).also { out = it }
            stream.write(data)
            size += data.size
        }
        override fun close() {
            val old = out
            out = null
            old?.close()
        }
    }

    private var expiry: Runnable? = null

    // Reserve the maximum size for active journals. Evict completed runs oldest first.
    private fun prune(app: Context, reserve: Long = 0, protect: File? = null) {
        val now = System.currentTimeMillis()
        val owners = root(app).listFiles().orEmpty().filter { it.isDirectory }
        val completed = owners.flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.isDirectory && it.name !in streams && DebugSchema.validId(it.name) }
            .sortedBy { it.lastModified() }
        val copies = shares(app).listFiles().orEmpty()
        for (copy in copies) if (now - copy.lastModified() !in 0 until SHARE_MS) revoke(app, copy)
        var used = streams.size * 4 * SEGMENT + reserve + completed.sumOf { segments(it).sumOf(File::length) } +
            copies.sumOf(File::length)
        for (dir in completed) {
            val expired = now - dir.lastModified() !in 0 until KEEP_MS
            if (expired || (dir != protect && used > MAX_DISK)) {
                val bytes = segments(dir).sumOf(File::length)
                if (dir.deleteRecursively()) used -= bytes
                copies.filter { it.name.startsWith(dir.name + "-") }.forEach {
                    val size = it.length()
                    revoke(app, it)
                    if (!it.exists()) used -= size
                }
            }
        }
        for (owner in owners) {
            if (owner.listFiles().isNullOrEmpty()) {
                known.remove(owner.name)
                owner.delete()
            } else known.add(owner.name)
        }
        expiry?.let { main.removeCallbacks(it) }
        val next = listOfNotNull(
            completed.filter { it.exists() }.minOfOrNull { it.lastModified() + KEEP_MS },
            copies.filter { it.exists() }.minOfOrNull { it.lastModified() + SHARE_MS }
        ).minOrNull()
        expiry = next?.let { deadline ->
            Runnable { worker.execute { runCatching { prune(app) } } }.also {
                main.postDelayed(it, (deadline - now).coerceAtLeast(1000L))
            }
        }
        if (used > MAX_DISK) throw IOException()
    }

    internal const val SHARE_MS = 10 * 60 * 1000L
    private fun revoke(app: Context, copy: File) {
        if (!copy.isFile) return
        runCatching { app.revokeUriPermission(uri(app, copy), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        copy.delete()
    }

    private fun uri(app: Context, file: File) = androidx.core.content.FileProvider.getUriForFile(
        app, app.packageName + ".moksha.diagnostics", file)

    internal fun <T> submit(block: () -> T): CompletableFuture<T> = CompletableFuture.supplyAsync(block, worker)
    fun delete(context: Context, owner: String): CompletableFuture<Unit> = synchronized(lock) {
        val app = context.applicationContext
        current(owner)?.close()
        submit {
            val directory = folder(app, owner)
            val ids = directory.list().orEmpty().toSet()
            for (copy in shares(app).listFiles().orEmpty()) {
                if (ids.any { copy.name.startsWith("$it-") }) revoke(app, copy)
            }
            if (directory.exists() && !directory.deleteRecursively()) throw IOException()
            known.remove(directory.name)
            Unit
        }
    }

    internal class Report(val id: String, val lines: Int, val dropped: Int,
                          val timeline: List<String>, val files: List<String>,
                          val interrupted: Boolean, val fingerprint: String)

    private fun read(dir: File, output: ZipOutputStream? = null): Report {
        val timeline = java.util.ArrayDeque<String>()
        val digest = MessageDigest.getInstance("SHA-256")
        var lines = 0
        var dropped = 0
        var last = ""
        val files = segments(dir)
        for (file in files) {
            require(file.length() <= SEGMENT)
            output?.putNextEntry(ZipEntry(file.name).apply { time = 0 })
            file.useLines { entries ->
                for (line in entries) {
                    require(line.length in 1..1024)
                    val event = DebugSchema.checked(JSONObject(line), dir.name)
                    val data = (event.toString() + "\n").toByteArray()
                    output?.write(data)
                    digest.update(data)
                    lines++
                    last = event.getString("stage")
                    if (last == "DROPPED") dropped += event.getInt("count")
                    if (event.has("code") || last in problems) {
                        if (timeline.size >= 32) timeline.removeFirst()
                        timeline.add("${event.getLong("ms")} ms  ${event.getString("layer")}  $last ${event.optString("code")}")
                    }
                }
            }
            output?.closeEntry()
        }
        require(lines > 0)
        val interrupted = last == "INTERRUPTED" || last == "CRASH" || last !in terminal
        return Report(dir.name, lines, dropped, timeline.toList(), files.map { it.name }, interrupted,
            digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') })
    }

    private val terminal = setOf("STOP", "INTERRUPTED", "CRASH", "TIMEOUT", "FAILED")
    private val problems = setOf("DENIED", "ERROR", "UNCERTAIN", "FAILED", "CRASH", "DROPPED", "TIMEOUT")

    internal fun preview(context: Context, owner: String): CompletableFuture<Report> {
        val app = context.applicationContext
        return submit {
            prune(app)
            val dir = folder(app, owner).listFiles().orEmpty().filter {
                it.isDirectory && DebugSchema.validId(it.name) && it.name !in streams && segments(it).any { file -> file.length() > 0 }
            }.maxByOrNull { it.lastModified() } ?: throw IOException()
            read(dir)
        }
    }

    internal fun archive(context: Context, owner: String, report: Report): CompletableFuture<android.net.Uri> {
        val app = context.applicationContext
        return submit {
            require(DebugSchema.validId(report.id))
            val dir = File(folder(app, owner), report.id)
            val budget = segments(dir).sumOf(File::length) + 65536L
            prune(app, budget, dir)
            require(dir.isDirectory && dir.name !in streams)
            val file = File(shares(app), report.id + "-" + DebugSchema.id() + ".zip")
            try {
                file.parentFile!!.mkdirs()
                val actual = ZipOutputStream(file.outputStream().buffered()).use { read(dir, it) }
                require(actual.fingerprint == report.fingerprint && file.length() <= budget)
                main.postDelayed({ worker.execute { revoke(app, file) } }, SHARE_MS)
                uri(app, file)
            } catch (error: Exception) {
                file.delete()
                throw error
            }
        }
    }
}
