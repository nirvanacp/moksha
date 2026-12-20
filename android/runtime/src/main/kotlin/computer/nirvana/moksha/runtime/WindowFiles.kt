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
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

data class FileGrant internal constructor(val handle: String, val expiresMs: Long)
class FileFailure internal constructor(val code: FailureCode) : RuntimeException(code.name)

/** Temporary picker authority for one window. No persistent grants or provider paths in applet state. */
class WindowFiles internal constructor(
    activity: Activity, private val capabilities: Set<String>, private val lifetimeMs: Long = 300000
) : Closeable {
    private val main = Handler(Looper.getMainLooper())
    private val resolver = activity.applicationContext.contentResolver
    private var registry = (activity as? ActivityResultRegistryOwner)?.activityResultRegistry
    private var picker: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var waiting: CompletableFuture<List<FileGrant>>? = null
    private class Entry(val uri: Uri, val grant: FileGrant)
    private val entries = ConcurrentHashMap<String, Entry>()
    private val loads = mutableMapOf<CompletableFuture<Bitmap>, String>()
    @Volatile private var closed = false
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

    fun pick(types: List<String>, multiple: Boolean): CompletableFuture<List<FileGrant>> {
        val mime = types.toTypedArray()
        return runOnMain { result ->
            if ("files" !in capabilities) throw FileFailure(FailureCode.permissionDenied)
            if (mime.size !in 1..16 || mime.any { !it.matches(Regex("[a-zA-Z0-9.+*-]+/[a-zA-Z0-9.+*-]+")) })
                throw FileFailure(FailureCode.invalidInput)
            if (waiting != null) throw FileFailure(FailureCode.conflict)
            val owner = registry ?: throw FileFailure(FailureCode.unavailable)
            val key = "moksha.picker." + UUID.randomUUID()
            fun answer(items: List<Uri>) {
                if (waiting !== result) return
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
        return Collections.unmodifiableList(items.distinct().map { uri ->
            val id = "file_" + UUID.randomUUID().toString().replace("-", "")
            val grant = FileGrant(id, SystemClock.elapsedRealtime() + lifetimeMs)
            entries[id] = Entry(uri, grant)
            main.postAtTime({ revoke(id) }, grant, SystemClock.uptimeMillis() + lifetimeMs)
            grant
        })
    }

    fun preview(grant: FileGrant, width: Int, height: Int): CompletableFuture<Bitmap> = runOnMain { result ->
        if ("media" !in capabilities || current(grant.handle)?.grant != grant)
            throw FileFailure(FailureCode.permissionDenied)
        val key = MediaQueue.Image(grant.handle, width, height)
        val id = queue.request(key, MediaQueue.Priority.VISIBLE) { bitmap ->
            if (current(grant.handle)?.grant != grant) result.completeExceptionally(FileFailure(FailureCode.permissionDenied))
            else if (bitmap == null) result.completeExceptionally(FileFailure(FailureCode.unavailable))
            else result.complete(bitmap)
        } ?: throw FileFailure(FailureCode.overload)
        loads[result] = grant.handle
        result.whenComplete { _, _ -> main.post { loads.remove(result); queue.release(id) } }
    }

    fun release(grant: FileGrant): CompletableFuture<Boolean> = runOnMain { it.complete(revoke(grant.handle)) }

    private fun revoke(id: String): Boolean {
        val removed = entries.remove(id) ?: return false
        main.removeCallbacksAndMessages(removed.grant)
        loads.filterValues { it == id }.keys.forEach { it.completeExceptionally(FileFailure(FailureCode.permissionDenied)) }
        return true
    }

    internal fun trim() = queue.trim()

    internal fun clear() {
        val pending = waiting
        detachPicker()
        pending?.completeExceptionally(FileFailure(FailureCode.cancelled))
        entries.keys.toList().forEach(::revoke)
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
