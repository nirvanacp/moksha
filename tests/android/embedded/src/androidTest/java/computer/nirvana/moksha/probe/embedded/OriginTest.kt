package computer.nirvana.moksha.probe.embedded

import android.os.SystemClock
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertTrue
import org.junit.Test

// Android-test only. The server accepts no caller-supplied file names or response bodies.
private class Origin : Closeable {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${server.localPort}"
    val requested = CountDownLatch(1)
    val release = CountDownLatch(1)
    private val workers = Executors.newFixedThreadPool(4)
    private val listener = thread(isDaemon = true) {
        while (!server.isClosed) {
            val peer = try { server.accept() } catch (error: SocketException) {
                if (server.isClosed) break else throw error
            }
            workers.execute {
                try {
                    peer.use {
                        it.soTimeout = 3000
                        val input = it.getInputStream().bufferedReader()
                        val path = input.readLine()?.split(" ")?.getOrNull(1)
                        var second = false
                        while (true) {
                            val header = input.readLine() ?: break
                            if (header.isEmpty()) break
                            if (header.startsWith("Cookie:", true) && header.contains("fixture=second")) second = true
                        }
                        val owner = if (second) "second" else "first"
                        var status = "200 OK"
                        var extra = ""
                        val body = when (path) {
                            "/start" -> {
                                status = "302 Found"
                                extra = "Location: /feed\r\nSet-Cookie: fixture=first; Path=/\r\n"
                                ""
                            }
                            "/feed" -> "<body><form><input name=draft></form><output>$owner</output></body>"
                            "/slow" -> {
                                requested.countDown()
                                if (!release.await(15, TimeUnit.SECONDS)) status = "504 Timeout"
                                owner
                            }
                            "/reject" -> { status = "409 Conflict"; "rejected" }
                            else -> { status = "404 Not Found"; "" }
                        }
                        val response = "HTTP/1.1 $status\r\n${extra}Content-Type: text/html\r\n" +
                            "Cache-Control: no-store\r\nConnection: close\r\nContent-Length: ${body.length}\r\n\r\n$body"
                        it.getOutputStream().write(response.toByteArray())
                    }
                } catch (_: java.net.SocketTimeoutException) {
                    // A speculative browser connection can stay idle.
                } catch (_: SocketException) {
                    // Navigation can close a socket before the response is written.
                }
            }
        }
    }
    override fun close() {
        release.countDown()
        server.close()
        listener.join(2000)
        workers.shutdown()
        workers.awaitTermination(5, TimeUnit.SECONDS)
    }
}

class OriginTest {
    @Test fun controlledResponses() {
        Origin().use { first -> Origin().use { other ->
            ActivityScenario.launch(ProbeActivity::class.java).use { activity ->
                lateinit var ready: CompletableFuture<Boolean>
                activity.onActivity { ready = it.result }
                assertTrue(ready.get(30, TimeUnit.SECONDS))
                lateinit var page: WebView
                activity.onActivity {
                    page = it.layer.page
                    page.webViewClient = android.webkit.WebViewClient()
                    page.settings.domStorageEnabled = true
                    page.settings.blockNetworkLoads = false
                    page.loadUrl(first.url + "/start")
                }
                fun checkPage(expression: String) {
                    val end = SystemClock.elapsedRealtime() + 10000
                    do {
                        val reply = CompletableFuture<String>()
                        activity.onActivity { page.evaluateJavascript(expression) { value -> reply.complete(value) } }
                        if (reply.get(3, TimeUnit.SECONDS) == "true") return
                        SystemClock.sleep(50)
                    } while (SystemClock.elapsedRealtime() < end)
                    error("Page check timed out: $expression")
                }
                checkPage("location.pathname === '/feed' && document.querySelector('output')?.value === 'first'")
                checkPage("""
                    (() => {
                      document.querySelector('input').value = 'draft';
                      localStorage.setItem('marker', 'first');
                      fetch('/slow').then(r => r.text()).then(value => window.late = value);
                      fetch('/reject', {method:'POST'}).then(r => window.resultCode = r.status);
                      return true;
                    })()
                """)
                assertTrue(first.requested.await(5, TimeUnit.SECONDS))
                checkPage("window.resultCode === 409 && document.querySelector('input').value === 'draft'")
                checkPage("!window.late && (document.cookie='fixture=second; Path=/') && document.cookie.includes('fixture=second')")
                first.release.countDown()
                checkPage("window.late === 'first' && document.cookie.includes('fixture=second')")
                activity.onActivity { page.loadUrl(first.url + "/feed") }
                checkPage("document.querySelector('output')?.value === 'second'")
                activity.onActivity { page.loadUrl(other.url + "/feed") }
                checkPage("location.origin === '${other.url}' && document.readyState === 'complete' && localStorage.getItem('marker') === null")
            }
        } }
    }
}
