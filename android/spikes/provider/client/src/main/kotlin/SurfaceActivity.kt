package computer.nirvana.moksha.probe.client

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView

class SurfaceActivity : Activity() {
    companion object { val results = java.util.concurrent.LinkedBlockingQueue<Int>() }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 23) results.offer(resultCode)
    }

    lateinit var site: WebView

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        site = WebView(this)
        setContentView(site)
        site.settings.javaScriptEnabled = true
        site.loadDataWithBaseURL("https://example.invalid/", """<body style="height:3000px">
            <button id="counter" onclick="this.textContent='done:'+(++window.taps)">Ready</button>
            <script>window.taps=0;window.framesSeen=0;
            requestAnimationFrame(function tick(){framesSeen++;requestAnimationFrame(tick)})
            </script>""", "text/html", "UTF-8", null)
    }
    override fun onDestroy() {
        (site.parent as? android.view.ViewGroup)?.removeView(site)
        site.destroy()
        super.onDestroy()
    }
}
