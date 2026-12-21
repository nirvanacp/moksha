package computer.nirvana.moksha.runtime

/** Match the JNI symbols without packaging any browser or client implementation. */
object RendererBridge {
    init { System.loadLibrary("moksha_host") }
    @JvmStatic external fun clock(): Long
    @JvmStatic external fun exchange(handle: String, message: String, started: Long): String
    @JvmStatic external fun attached(handle: String): Int
    @JvmStatic external fun observe(handle: String, context: String, message: String): String
}
