package computer.nirvana.moksha.probe.service

import android.app.Service
import android.content.Intent
import android.os.*
import android.webkit.WebView
import computer.nirvana.moksha.runtime.RendererBridge

/** Disposable signature-protected experiment. All native calls stay on one thread. */
class CoreProbe : Service() {
    private val worker = HandlerThread("renderer-probe")
    private val windows = mutableMapOf<Int, String>()
    private lateinit var inbox: Messenger
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        worker.start()
        inbox = Messenger(Handler(worker.looper) { message ->
            val uid = message.sendingUid
            val destination = message.replyTo ?: return@Handler true
            val request = message.data.getString("frame").orEmpty()
            val number = message.arg1
            fun reply(value: String) {
                val response = Message.obtain().apply {
                    arg1 = number
                    data = Bundle().apply { putString("frame", value) }
                }
                try { destination.send(response) } catch (_: RemoteException) { }
            }
            val key = windows[uid]
            val started = RendererBridge.clock()
            when {
                request.toByteArray().size > 65536 -> reply("too-large")
                message.what == 1 && key == null -> {
                    val handle = RendererBridge.exchange("", request, started)
                    if (handle.matches(Regex("[0-9a-f]{32}"))) {
                        windows[uid] = handle
                        reply("ready")
                    } else reply("invalid")
                }
                message.what == 2 && key != null && request.isNotBlank() ->
                    reply(RendererBridge.exchange(key, request, started))
                message.what == 3 && key != null ->
                    reply(RendererBridge.observe(key, "main", request))
                message.what == 4 && key != null -> {
                    RendererBridge.exchange(key, "", started)
                    windows.remove(uid)
                    reply("closed")
                }
                message.what == 5 && key != null -> main.post { offscreen(::reply) }
                message.what == 6 && key != null -> android.os.Process.killProcess(android.os.Process.myPid())
                message.what == 7 && key != null -> reply(Debug.getPss().toString())
                else -> reply("denied")
            }
            true
        })
    }

    override fun onBind(intent: Intent) = inbox.binder
    override fun onDestroy() {
        Handler(worker.looper).post {
            windows.values.forEach { RendererBridge.exchange(it, "", RendererBridge.clock()) }
            windows.clear()
        }
        worker.quitSafely()
        super.onDestroy()
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun offscreen(reply: (String) -> Unit) {
        val view = WebView(this)
        view.settings.javaScriptEnabled = true
        view.layout(0, 0, 600, 900)
        view.loadDataWithBaseURL("https://example.invalid/", PAGE, "text/html", "UTF-8", null)
        main.postDelayed({
            view.evaluateJavascript("[window.framesSeen,window.scrollY,document.visibilityState,document.hasFocus(),window.innerWidth]") {
                val result = org.json.JSONObject().put("page", org.json.JSONArray(it))
                    .put("attached", view.isAttachedToWindow).put("focus", view.hasWindowFocus())
                    .put("windowToken", view.windowToken != null)
                reply(result.toString())
                view.destroy()
            }
        }, 2000)
    }

    private companion object {
        const val PAGE = """<body style="height:3000px"><script>
            window.framesSeen=0; window.scrollTo(0,500);
            requestAnimationFrame(function tick(){framesSeen++;requestAnimationFrame(tick)})
        </script>"""
    }
}
