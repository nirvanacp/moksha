package computer.nirvana.moksha.runtime

import android.os.Looper
import computer.nirvana.moksha.contracts.Versions
import java.io.Closeable

/** One transport per embedded renderer. Only the trusted APK loader supplies configuration. */
class RendererBridge private constructor(private var handle: String) : Closeable {
    companion object {
        init { System.loadLibrary("moksha_host") }

        @JvmStatic private external fun exchange(handle: String, message: String): String

        @JvmStatic private external fun observe(handle: String, context: String, message: String): String

        private fun checkThread() {
            check(Looper.myLooper() == Looper.getMainLooper()) { "Renderer must use its host thread" }
        }

        @JvmStatic fun attach(configuration: String): RendererBridge {
            checkThread()
            require(configuration.length in 1..Versions.MAX_BYTES)
            val id = exchange("", configuration)
            require(id.matches(Regex("[0-9a-f]{32}"))) { "Embedded renderer registration failed" }
            return RendererBridge(id)
        }
    }

    fun request(frame: String): String {
        checkThread()
        check(handle.isNotEmpty()) { "Renderer retired" }
        require(frame.length in 1..Versions.MAX_BYTES)
        return exchange(handle, frame)
    }

    internal fun reportBrowser(context: String, message: String): String {
        checkThread()
        check(handle.isNotEmpty())
        require(message.length in 1..Versions.MAX_BYTES)
        return observe(handle, context, message)
    }

    override fun close() {
        checkThread()
        if (handle.isEmpty()) return
        exchange(handle, "")
        handle = ""
    }
}
