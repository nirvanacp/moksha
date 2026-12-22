package computer.nirvana.moksha.probe.embedded

import androidx.activity.ComponentActivity
import computer.nirvana.moksha.browser.BrowserLayer
import android.graphics.Color
import android.os.Bundle
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.*
import java.util.concurrent.CompletableFuture

class ProbeActivity : ComponentActivity() {
    var starting: (() -> Unit)? = null
    var resuming: (() -> Unit)? = null

    override fun onStart() {
        super.onStart()
        starting?.invoke()
    }

    override fun onResume() {
        super.onResume()
        resuming?.invoke()
    }

    var onPick: ((Int) -> Unit)? = null

    @Deprecated("Test hook for the platform picker")
    override fun startActivityForResult(intent: android.content.Intent, requestCode: Int, options: Bundle?) {
        val callback = onPick
        if (intent.action == android.content.Intent.ACTION_OPEN_DOCUMENT && callback != null) callback(requestCode)
        else super.startActivityForResult(intent, requestCode, options)
    }

    val pickerReady = CompletableFuture<Unit>()
    val result = CompletableFuture<Boolean>()
    internal lateinit var layer: BrowserLayer
        private set
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            text = "Waiting for the page"
            setBackgroundColor(Color.WHITE)
            setTextColor(Color.BLACK)
        }
        val container = FrameLayout(this)
        setContentView(container)
        layer = BrowserLayer.attach(this, container, status, Color.WHITE, configure = { page ->
            page.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
            }
        }, retire = { retirements++ })
        val browser = layer.page
        val journeys = intent.getBooleanExtra("journeys", false)
        browser.webChromeClient = object : WebChromeClient() {
            private var chooserCancelled = false

            override fun onShowFileChooser(
                webView: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                chooserCancelled = true
                callback.onReceiveValue(null)
                return true
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (isDestroyed || result.isDone) return
                if (title?.startsWith("Failed") == true) {
                    val error = AssertionError(title)
                    pickerReady.completeExceptionally(error)
                    result.completeExceptionally(error)
                    return
                }
                when (title) {
                    "Choose" -> {
                        layer.reveal(true)
                        view.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) { pickerReady.complete(Unit) }
                        })
                    }
                    "Passed" -> result.complete(journeys && chooserCancelled)
                    "Ready" -> view.evaluateJavascript("scrollTo(0,document.body.scrollHeight)", null)
                    "Loaded" -> view.evaluateJavascript("button.click()", null)
                    "Changed" -> view.evaluateJavascript(
                        "frames >= 2 && scrollY > 0 && list.childElementCount === 40 && writes === 1 && button.textContent === 'Saved'"
                    ) { value ->
                        if (!isDestroyed) {
                            status.text = if (value == "true") "40 rows, saved once" else "Probe failed"
                            result.complete(value == "true" && status.isShown && view.isAttachedToWindow)
                        }
                    }
                }
            }
        }
        val html = assets.open(if (journeys) "journeys.html" else "probe.html").bufferedReader().use { it.readText() }
        // WebView reports the history URL to the driver. A null value gives
        // this local fixture about:blank even though the DOM has an HTTPS base.
        val origin = "https://example.invalid/"
        browser.loadDataWithBaseURL(origin, html, "text/html", "utf-8", origin)
    }

    var retirements = 0
        private set
}
