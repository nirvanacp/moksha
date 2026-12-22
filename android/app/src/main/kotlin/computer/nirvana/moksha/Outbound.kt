package computer.nirvana.moksha

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStreamReader
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal class Outbound private constructor(
    private val runtime: MokshaRuntime,
    private val command: JSONObject
) : Runnable {
    private val transport = PublicHttps()
    private val request: JSONObject
    private val provider: JSONObject
    private val applet: String
    private val account: String
    private val id: String
    private val token: Long
    private var deadline: ScheduledFuture<*>? = null

    init {
        request = command.getJSONObject("request")
        provider = command.getJSONObject("provider")
        applet = command.getString("appletId")
        token = command.getLong("requestId")
        account = request.getString("account")
        id = request.getString("id")
    }

    @Synchronized
    private fun finish(reason: String?, status: Int) {
        if (!active.remove(token, this)) return
        if (deadline != null) deadline?.cancel(false)
        transport.close()
        send(null, reason, status)
    }

    private fun send(data: String?, reason: String?, status: Int) {
        try {
            val event =
                Bridge.event("outboundResult").put("requestId", token).put("data", data)
                    .put("reason", reason)
            if (status > 0) event.put("status", status)
            runtime.main.post(Runnable { runtime.send(event) })
        } catch (impossible: JSONException) {
            throw IllegalStateException(impossible)
        }
    }

    private class Missing : Exception()

    /** Resolve credentials under the same lock as a replacement. Never send a key to another origin. */
    @Throws(Exception::class)
    private fun authorize(headers: MutableMap<String, String>): URI {
        synchronized(Secrets::class.java) {
            if (!active.containsKey(token)) throw Missing()
            val keys = Secrets(runtime.app, applet, account, id)
            val bound = keys.values.optString("origin")
            val origin = if (provider.has("origin")) provider.getString("origin") else bound
            if (origin.isEmpty()) throw Missing()
            val uri = URI(origin)
            val sites = command.getJSONArray("sites")
            for (i in 0..<sites.length()) {
                val site = URI(sites.getString(i)).getHost().replaceFirst("\\.+$".toRegex(), "")
                if (uri.getHost().equals(site, ignoreCase = true) || uri.getHost()
                        .endsWith("." + site)
                ) throw PublicHttps.Refused()
            }
            val templates = provider.getJSONObject("headers")
            val names = templates.keys()
            while (names.hasNext()) {
                val name = names.next()
                var value = templates.getString(name)
                val start = value.indexOf("{secret:")
                if (start >= 0) {
                    val end = value.indexOf('}', start)
                    val field = "key:" + value.substring(start + 8, end)
                    if (origin != bound || !keys.values.has(field)) throw Missing()
                    value =
                        value.substring(0, start) + keys.values.getString(field) + value.substring(
                            end + 1
                        )
                }
                if (headers.put(name, value) != null) throw PublicHttps.Refused()
            }
            return uri
        }
    }

    override fun run() {
        try {
            val headers: MutableMap<String, String> =
                TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
            if (!request.isNull("contentType")) headers.put(
                "Content-Type",
                request.getString("contentType")
            )
            if (!request.isNull("accept")) headers.put("Accept", request.getString("accept"))
            val uri = authorize(headers)
            val body = if (request.isNull("body")) null else request.getString("body")
                .toByteArray(StandardCharsets.UTF_8)
            if (body != null && body.size > 256 * 1024) throw PublicHttps.TooLarge()
            if (!active.containsKey(token)) return
            val stream = transport.open(
                uri,
                request.getString("method"),
                request.getString("path"),
                headers,
                body,
                4L * 1024 * 1024
            )
            if (stream == null) {
                finish("http", transport.status)
                return
            }
            val reader = InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder())
            val chars = CharArray(16384)
            var n: Int
            while ((reader.read(chars).also { n = it }) >= 0) {
                if (n > 0 && Character.isHighSurrogate(chars[n - 1])) {
                    val low = reader.read()
                    if (low < 0) throw IOException()
                    publish(String(chars, 0, n) + low.toChar())
                } else if (n > 0) publish(String(chars, 0, n))
            }
            finish(null, transport.status)
        } catch (ignored: Missing) {
            finish("not-confirmed", 0)
        } catch (ignored: PublicHttps.Refused) {
            finish("refused-destination", 0)
        } catch (ignored: PublicHttps.TooLarge) {
            finish("too-large", 0)
        } catch (ignored: SocketTimeoutException) {
            finish("timeout", 0)
        } catch (ignored: Exception) {
            finish("network", 0)
        }
    }

    @Synchronized
    private fun publish(data: String?) {
        if (active.get(token) == this) send(data, null, 0)
    }

    companion object {
        private val active: MutableMap<Long?, Outbound> = ConcurrentHashMap<Long?, Outbound>()
        private val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
        private val pool: ExecutorService = Executors.newFixedThreadPool(15)

        @Throws(JSONException::class)
        fun start(runtime: MokshaRuntime, command: JSONObject) {
            val job = Outbound(runtime, command)
            active.put(job.token, job)
            job.deadline =
                timer.schedule(Runnable { job.finish("timeout", 0) }, 10, TimeUnit.MINUTES)
            pool.execute(job)
        }

        fun cancel(token: Long) {
            val job: Outbound? = active.get(token)
            if (job != null) job.finish("cancelled", 0)
        }

        fun invalidate(applet: String, account: String, id: String) {
            for (job in active.values) {
                if (applet == job.applet && account == job.account && id == job.id) job.finish(
                    "cancelled",
                    0
                )
            }
        }
    }
}
