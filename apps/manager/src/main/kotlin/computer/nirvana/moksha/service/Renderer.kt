package computer.nirvana.moksha.service

/** The host's renderer calls for Lite applets. `runtime.RendererBridge` belongs to the embedded session. */
internal object Renderer {
    init { System.loadLibrary("moksha_host") }
    @JvmStatic external fun clock(): Long
    @JvmStatic external fun exchange(handle: String, message: String, started: Long): String
    @JvmStatic external fun attached(handle: String): Int
    @JvmStatic external fun observe(handle: String, context: String, message: String): String
}
