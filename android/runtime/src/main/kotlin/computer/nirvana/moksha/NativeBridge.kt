package computer.nirvana.moksha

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

    @JvmStatic fun onStorageResult(result: String) = deliver { it.receive(result) }
    @JvmStatic fun onServeletResult(eventJson: String) = deliver { it.receiveEvent(eventJson) }
    @JvmStatic external fun dispatch(eventJson: String): String
    @JvmStatic external fun configureStorage(directory: String): String
}
