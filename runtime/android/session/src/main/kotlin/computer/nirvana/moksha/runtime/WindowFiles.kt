package computer.nirvana.moksha.runtime

import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import computer.nirvana.moksha.contracts.FailureCode
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Temporary picker authority for one window. No persistent grants or provider paths in applet state. */
class WindowFiles internal constructor(
    activity: Activity, private val capabilities: Set<String>, private val lifetimeMs: Long = 300000
) : Closeable, RuntimeFiles {
    internal val enabled get() = "files" in capabilities
    private val packageName = activity.packageName
    private val storage = listOf(activity.cacheDir, activity.filesDir).map { it.canonicalFile }
    private val main = Handler(Looper.getMainLooper())
    private val resolver = activity.applicationContext.contentResolver
    private var registry = (activity as? ActivityResultRegistryOwner)?.activityResultRegistry
    private var picker: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var waiting: CompletableFuture<List<FileGrant>>? = null
    // A system picker can stop the activity. Hold its reply and any completed
    // previews until every previously verified site has proved the same owner.
    private val holds = mutableSetOf<String>()
    private val deferred = mutableMapOf<CompletableFuture<*>, () -> Unit>()

    internal fun hold(context: String): Boolean {
        if (waiting == null && entries.isEmpty()) return false
        holds.add(context)
        return true
    }

    internal fun resume(context: String) {
        if (holds.remove(context)) settle()
    }

    private fun settle() {
        if (holds.isNotEmpty()) return
        val replies = deferred.values.toList()
        deferred.clear()
        replies.forEach { it() }
    }

    /** [context] is set for a file the app lent to one context itself. */
    private class Entry(val uri: Uri, val grant: FileGrant, val file: OwnFile? = null, val context: String? = null)
    private val entries = ConcurrentHashMap<String, Entry>()
    private val loads = mutableMapOf<CompletableFuture<Bitmap>, String>()
    @Volatile private var closed = false
    /** Counts the accounts that ended, for work that began under one of them. */
    @Volatile private var clearings = 0
    private val clearedIn = ConcurrentHashMap<String, Int>()
    private fun cleared(context: String) = clearings + (clearedIn[context] ?: 0)
    private val queue = MediaQueue({ !closed }) { handle, limit, cancel ->
        val entry = current(handle) ?: return@MediaQueue null
        resolver.openInputStream(entry.uri)?.use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!cancel.get() && current(handle) === entry) {
                val count = input.read(buffer)
                if (count < 0) return@use bytes.toByteArray()
                if (count == 0 || bytes.size() + count > limit) break
                bytes.write(buffer, 0, count)
            }
            null
        }
    }

    /** Resolve only a live grant issued by this window. Preview still rechecks delivery. */
    override fun grantForHandle(handle: String): FileGrant? = current(handle)?.grant

    /**
     * Read live grants for a page this window's owner proved. Null when one is gone, unreadable or
     * the files are too large together. A grant can end while its file is read or sent, so ask
     * [Lent.live] before each part goes out.
     */
    internal suspend fun forPage(context: String, handles: List<String>): Lent? {
        check(Looper.myLooper() == main.looper)
        if (holds.isNotEmpty() || handles.size !in 1..20) return null
        val picked = handles.map { handle ->
            current(handle)?.takeIf { it.context == null || it.context == context } ?: return null
        }
        val reader = PageFiles(resolver)
        val files = try {
            withContext(Dispatchers.IO) {
                var left = PageFiles.MAX_BYTES
                var offered = 0L
                picked.mapIndexed { index, entry ->
                    ensureActive()
                    if (entry.file == null) reader.read(entry.uri, index, left).also { left -= it.size.toInt() }
                    else reader.own(entry.file, index).also {
                        offered += it.size
                        if (offered > PageFiles.MAX_OFFERED) throw IOException("Too large")
                    }
                }
            }
        } catch (_: IOException) { return null }
        return Lent(files) { holds.isEmpty() && handles.indices.all { current(handles[it]) === picked[it] } }.takeIf { it.live() }
    }

    private fun current(handle: String) =
        entries[handle]?.takeIf { !closed && SystemClock.elapsedRealtime() < it.grant.expiresMs }

    private fun <T> runOnMain(work: (CompletableFuture<T>) -> Unit): CompletableFuture<T> {
        val result = CompletableFuture<T>()
        main.post {
            if (result.isDone) return@post
            if (closed) result.completeExceptionally(FileFailure(FailureCode.contextReplaced))
            else try { work(result) }
            catch (fault: FileFailure) { result.completeExceptionally(fault) }
            catch (_: Exception) { result.completeExceptionally(FileFailure(FailureCode.unavailable)) }
        }
        return result
    }

    override fun pick(types: List<String>, multiple: Boolean): CompletableFuture<List<FileGrant>> {
        val run = DebugRuns.current(packageName)
        val op = run?.operation() ?: 0
        run?.event(DebugLayer.RUNTIME, DebugStage.PICKER, op)
        val mime = types.toTypedArray()
        return runOnMain { result ->
            if (run != null) result.whenComplete { grants, fault ->
                val stage = when {
                    fault is FileFailure && fault.code == FailureCode.permissionDenied -> DebugStage.DENIED
                    result.isCancelled || (fault == null && grants.isNullOrEmpty()) -> DebugStage.CANCELLED
                    fault != null -> DebugStage.ERROR
                    else -> DebugStage.GRANTED
                }
                run.event(DebugLayer.RUNTIME, stage, op, count = grants?.size, code = (fault as? FileFailure)?.code)
            }
            if ("files" !in capabilities) throw FileFailure(FailureCode.permissionDenied)
            if (mime.size !in 1..16 || mime.any { !it.matches(Regex("[a-zA-Z0-9.+*-]+/[a-zA-Z0-9.+*-]+")) })
                throw FileFailure(FailureCode.invalidInput)
            if (holds.isNotEmpty() || waiting != null) throw FileFailure(FailureCode.conflict)
            val owner = registry ?: throw FileFailure(FailureCode.unavailable)
            val key = "moksha.picker." + UUID.randomUUID()
            fun answer(items: List<Uri>) {
                if (waiting !== result) return
                if (holds.isNotEmpty()) {
                    deferred[result] = { answer(items) }
                    return
                }
                detachPicker()
                if (closed || result.isDone) return
                try {
                    val grants = grant(items)
                    if (!result.complete(grants)) grants.forEach { revoke(it.handle) }
                } catch (fault: FileFailure) { result.completeExceptionally(fault) }
            }
            waiting = result
            try {
                picker = if (multiple) owner.register(key, ActivityResultContracts.OpenMultipleDocuments(), ::answer)
                    else owner.register(key, ActivityResultContracts.OpenDocument()) { answer(listOfNotNull(it)) }
                picker!!.launch(mime)
                result.whenComplete { _, _ -> main.post { if (waiting === result) detachPicker() } }
            } catch (failure: Exception) {
                detachPicker()
                throw failure
            }
        }
    }

    private fun detachPicker() {
        waiting?.let { deferred.remove(it) }
        waiting = null
        picker?.unregister()
        picker = null
    }

    internal fun grant(items: List<Uri>): List<FileGrant> {
        check(Looper.myLooper() == main.looper)
        if (closed || "files" !in capabilities) throw FileFailure(FailureCode.permissionDenied)
        if (items.size > 16 || entries.size + items.size > 32) throw FileFailure(FailureCode.overload)
        if (items.any { it.scheme != "content" || it.authority.isNullOrEmpty() || it.userInfo != null })
            throw FileFailure(FailureCode.permissionDenied)
        return Collections.unmodifiableList(items.distinct().map { uri -> admit { Entry(uri, it) } })
    }

    private fun admit(entry: (FileGrant) -> Entry): FileGrant {
        val id = "file_" + UUID.randomUUID().toString().replace("-", "")
        val grant = FileGrant(id, SystemClock.elapsedRealtime() + lifetimeMs)
        entries[id] = entry(grant)
        main.postAtTime({ revoke(id) }, grant, SystemClock.uptimeMillis() + lifetimeMs)
        return grant
    }

    override fun offer(context: String, files: List<File>): CompletableFuture<List<FileGrant>> =
        // Counted by the caller, as the account can end before this thread gets to the work.
        offer(context, files, cleared(context))

    private fun offer(context: String, files: List<File>, since: Int) = runOnMain<List<FileGrant>> { result ->
        fun admissible() {
            // The account these were made for can have ended meanwhile.
            if (cleared(context) != since) throw FileFailure(FailureCode.cancelled)
            if ("files" !in capabilities) throw FileFailure(FailureCode.permissionDenied)
            if (files.size > 20 || entries.size + files.size > 40) throw FileFailure(FailureCode.overload)
        }
        admissible()
        runOnDisk(result, {
            // Following links first keeps a name inside the storage from leading out of it.
            val own = files.map { it.canonicalFile }
            if (own.any { file -> !file.isFile || storage.none(file::startsWith) }) throw FileFailure(FailureCode.permissionDenied)
            own.map { it to (OwnFile.of(it) ?: throw FileFailure(FailureCode.unavailable)) }
        }) { marked ->
            admissible()
            val grants = marked.map { (file, mark) -> admit { Entry(Uri.fromFile(file), it, mark, context) } }
            if (!result.complete(Collections.unmodifiableList(grants))) grants.forEach { revoke(it.handle) }
        }
    }

    /** Read on another thread, then go on with [next] on this one while [result] is still wanted. */
    private fun <R, T> runOnDisk(result: CompletableFuture<T>, read: () -> R, next: (R) -> Unit) {
        Dispatchers.IO.asExecutor().execute {
            val value = runCatching(read)
            main.post {
                if (result.isDone) return@post
                if (closed) result.completeExceptionally(FileFailure(FailureCode.contextReplaced))
                else try { next(value.getOrThrow()) }
                catch (fault: FileFailure) { result.completeExceptionally(fault) }
                catch (_: Exception) { result.completeExceptionally(FileFailure(FailureCode.unavailable)) }
            }
        }
    }

    /** Check again on the UI thread before delivering an asynchronously encoded preview. */
    override fun canDeliver(grant: FileGrant): Boolean {
        check(Looper.myLooper() == main.looper)
        return holds.isEmpty() && "media" in capabilities && current(grant.handle)?.grant == grant
    }

    override fun preview(grant: FileGrant, width: Int, height: Int): CompletableFuture<Bitmap> = runOnMain { result ->
        if (!canDeliver(grant))
            throw FileFailure(FailureCode.permissionDenied)
        val key = MediaQueue.Image(grant.handle, width, height)
        var lease: String? = null
        fun loadPreview() {
            if (result.isDone) return
            if (current(grant.handle)?.grant != grant) {
                result.completeExceptionally(FileFailure(FailureCode.permissionDenied))
                return
            }
            if (holds.isNotEmpty()) {
                deferred[result] = ::loadPreview
                return
            }
            lease = queue.request(key, MediaQueue.Priority.VISIBLE) { bitmap ->
                if (result.isDone) return@request
                if (holds.isNotEmpty()) {
                    // Drop the decoded pixels on stop. Only keep enough to
                    // request them again after all accounts have returned.
                    lease?.let(queue::release)
                    lease = null
                    queue.discard(key)
                    deferred[result] = ::loadPreview
                } else if (current(grant.handle)?.grant != grant) {
                    result.completeExceptionally(FileFailure(FailureCode.permissionDenied))
                } else if (bitmap == null) result.completeExceptionally(FileFailure(FailureCode.unavailable))
                else result.complete(bitmap)
            }
            if (lease == null) result.completeExceptionally(FileFailure(FailureCode.overload))
        }
        loads[result] = grant.handle
        result.whenComplete { _, _ ->
            main.post { deferred.remove(result); loads.remove(result); lease?.let(queue::release) }
        }
        loadPreview()
    }

    override fun release(grant: FileGrant): CompletableFuture<Boolean> = runOnMain { it.complete(revoke(grant.handle)) }

    private fun revoke(id: String): Boolean {
        val removed = entries.remove(id) ?: return false
        main.removeCallbacksAndMessages(removed.grant)
        loads.filterValues { it == id }.keys.forEach { it.completeExceptionally(FileFailure(FailureCode.permissionDenied)) }
        return true
    }

    internal fun trim() = queue.trim()

    /**
     * The account of [context] ended, or of every context without one. Picked files belong to no
     * context, so they go with any of them. What was lent to another context stays with that one's
     * account, and waits on while others are still to prove theirs.
     */
    internal fun clear(context: String? = null) {
        if (context == null) {
            clearings++
            holds.clear()
        } else {
            clearedIn[context] = (clearedIn[context] ?: 0) + 1
            holds.remove(context)
        }
        val pending = waiting
        detachPicker()
        pending?.completeExceptionally(FileFailure(FailureCode.cancelled))
        entries.filterValues { context == null || it.context == null || it.context == context }.keys.forEach(::revoke)
        settle()
        queue.trim()
    }

    override fun close() {
        check(Looper.myLooper() == main.looper)
        if (closed) return
        closed = true
        registry = null
        clear()
        queue.close()
    }
}
