package computer.nirvana.moksha

import computer.nirvana.moksha.runtime.DebugRuns
import computer.nirvana.moksha.runtime.DebugLayer
import computer.nirvana.moksha.runtime.DebugStage
import org.json.JSONObject
import android.os.Handler
import android.os.Looper
import android.os.Trace
import java.lang.ref.WeakReference
import java.util.concurrent.Semaphore

/** JNI entry points and bounded delivery from the process-wide Rust workers. */
object NativeBridge {
    interface StorageResults {
        fun receive(result: String)
        fun receiveEvent(eventJson: String)
    }

    init {
        Trace.beginSection("moksha.nativeLoad")
        try {
            System.loadLibrary("moksha_host")
        } finally {
            Trace.endSection()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val completions = Semaphore(64)
    private var receiver = WeakReference<StorageResults>(null)

    /** Class initialization loads the library without starting workers. */
    @JvmStatic fun load() = Unit

    @JvmStatic fun attach(value: StorageResults) {
        check(Looper.myLooper() == main.looper)
        receiver = WeakReference(value)
    }

    @JvmStatic fun detach(value: StorageResults) {
        check(Looper.myLooper() == main.looper)
        if (receiver.get() === value) receiver.clear()
    }

    // Resolve the receiver on the UI thread. Worker callbacks retain only their payload.
    private fun deliver(callback: (StorageResults) -> Unit) {
        try {
            completions.acquire()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return
        }
        var posted = false
        try {
            posted = main.post {
                try {
                    receiver.get()?.let(callback)
                } finally {
                    completions.release()
                }
            }
        } finally {
            if (!posted) completions.release()
        }
    }

    // Called directly from Rust, possibly on main. Never wait for a dispatch slot.
    @JvmStatic fun onDiagnostic(payload: String) {
        if (payload.length > 1024) return
        try {
            val data = JSONObject(payload)
            val run = DebugRuns.current(data.getString("owner")) ?: return
            val stage = DebugStage.valueOf(data.getString("stage"))
            val layer = DebugLayer.valueOf(data.getString("layer"))
            fun measure(key: String): Int? {
                if (!data.has(key)) return null
                return (data.get(key) as Int).also { require(it >= 0) }
            }
            run.event(layer, stage, op = measure("op") ?: 0, parent = measure("parent") ?: 0,
                context = measure("context"), route = measure("route"),
                code = if (data.has("code")) computer.nirvana.moksha.contracts.FailureCode.valueOf(data.getString("code")) else null,
                duration = measure("duration")?.toLong(), count = measure("count"), bytes = measure("bytes"))
        } catch (_: Exception) { /* Diagnostics must never interrupt host dispatch. */ }
    }

    @JvmStatic fun onStorageResult(result: String) = deliver { it.receive(result) }
    @JvmStatic fun onServeletResult(eventJson: String) = deliver { it.receiveEvent(eventJson) }
    @JvmStatic external fun dispatch(eventJson: String): String
    @JvmStatic external fun configureStorage(directory: String): String
}
