package computer.nirvana.moksha

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import computer.nirvana.moksha.ui.Connections
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.function.Consumer
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/**
 * Applet-scoped HTTPS connections. Credentials stay in this Keystore-sealed store; the host only
 * names the applet and service. No website cookies, redirects, or applet-selected credentials.
 */
internal class ServiceClient(
    private val context: Context,
    private val files: Files,
    private val events: Consumer<JSONObject>
) : Connections.Store {
    /** A finished request: an HTTP status and JSON body, or an error code the host understands. */
    private class Outcome(
        val status: Int,
        val body: Any?,
        val code: String?,
        val message: String?
    ) {
        companion object {
            fun failed(code: String?, message: String?): Outcome {
                return Outcome(0, null, code, message)
            }
        }
    }

    private val settings: SharedPreferences
    private val main = Handler(Looper.getMainLooper())
    private val worker =
        ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, ArrayBlockingQueue<Runnable?>(32))
    private var closed = false

    /** The last failed request's label per "applet/service", for this session. */
    private val failures: MutableMap<String?, String?> = HashMap<String?, String?>()

    init {
        settings = context.getSharedPreferences("hacklet-services", Context.MODE_PRIVATE)
    }

    private fun debuggable(): Boolean {
        return (context.getApplicationInfo().flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    /** Executes a host `serviceRequest` and answers with `serviceResponse` or `serviceFailed`. */
    fun request(command: JSONObject) {
        val requestId = command.optLong("requestId")
        // Capture one configuration for this request; later edits affect future requests.
        val id: String = setting(command.optString("appletId"), command.optString("serviceId"))
        val origin = settings.getString(id + "/url", "")
        val sealed = settings.getString(id + "/token", "")
        val certificate = settings.getString(id + "/certificate", "")
        val body = if (command.isNull("body")) null else command.opt("body")
        val path = command.optString("path")
        val method = command.optString("method")
        try {
            worker.execute(Runnable {
                val outcome: Outcome = execute(
                    debuggable(),
                    origin!!,
                    sealed!!,
                    certificate!!,
                    path,
                    method,
                    body
                )
                main.post(Runnable { deliver(requestId, id, outcome) })
            })
        } catch (error: RejectedExecutionException) {
            deliver(
                requestId,
                id,
                Outcome.failed(
                    "QUOTA_EXCEEDED",
                    "Service queue is full. Reread before retrying."
                )
            )
        }
    }

    private fun deliver(requestId: Long, id: String?, outcome: Outcome) {
        if (closed) return
        val failure: String? = if (outcome.code == null) null else failureLabel(outcome.code)
        if (failure != null) failures.put(id, failure)
        else if (outcome.code == null) failures.remove(id)
        try {
            val event = if (outcome.code == null)
                Bridge.event("serviceResponse").put("requestId", requestId)
                    .put("status", outcome.status)
                    .put("body", if (outcome.body == null) JSONObject.NULL else outcome.body)
            else
                Bridge.event("serviceFailed").put("requestId", requestId)
                    .put("code", outcome.code).put("message", outcome.message)
            events.accept(event)
        } catch (ignored: JSONException) { /* The host's deadline answers the request. */
        }
    }

    /**
     * Applies a debug-build `service-<appletId>-<serviceId>.json` import, then checks the service's
     * health path and writes `{ok, health}` to the receipt. Neither tokens nor certificates enter APK assets.
    </serviceId></appletId> */
    fun importCredential(file: File) {
        try {
            require(debuggable()) { "Service imports need a debug build" }
            val envelope = JSONObject(files.read(file, 32768))
            val applet = envelope.getString("appletId")
            val service = envelope.getString("serviceId")
            require(
                !(envelope.getInt("version") != 1 || !files.declaredServices(applet)
                    .contains(service))
            ) { "The applet does not declare service " + service }
            val origin = endpoint(envelope.getString("origin")).resolve("/").toString()
            val token = envelope.getString("token")
            val certificate = envelope.optString("certificate", "")
            require(!(token.length < 32 || token.length > 4096 || !token.matches("[\\x21-\\x7e]+".toRegex()))) { "Invalid credential" }
            if (!certificate.isEmpty()) tls(certificate) // Parse before replacing the configuration.

            val healthPath = envelope.getString("healthPath")
            require(healthPath.matches("/[A-Za-z0-9/_-]+".toRegex())) { "Invalid service health path" }
            val id: String = setting(applet, service)
            val sealed: String = encrypt(token)
            check(
                settings.edit().putString(id + "/url", origin).putString(id + "/token", sealed)
                    .putString(id + "/certificate", certificate).commit()
            ) { "Could not save the connection" }
            worker.execute(Runnable {
                val health: Outcome =
                    execute(debuggable(), origin, sealed, certificate, healthPath, "GET", null)
                val body = if (health.body is JSONObject) health.body else null
                val ready =
                    health.code == null && health.status == 200 && body != null && body.optBoolean("ready")
                receipt(file, true, if (ready) "ready" else "unavailable", null)
            })
        } catch (error: Exception) {
            receipt(file, false, null, error.message.toString())
        } finally {
            if (!file.delete()) file.deleteOnExit()
        }
    }

    private fun receipt(source: File, ok: Boolean, health: String?, error: String?) {
        try {
            val receipt = JSONObject().put("ok", ok)
            if (health != null) receipt.put("health", health)
            if (error != null) receipt.put("error", error)
            files.receipt(source, receipt)
        } catch (ignored: JSONException) { /* The CLI times out instead. */
        }
    }

    override fun status(appletId: String?, serviceId: String?): Connections.Status {
        val id: String = setting(appletId, serviceId)
        val origin = settings.getString(id + "/url", "")
        val connected = !origin!!.isEmpty() && !settings.getString(id + "/token", "")!!.isEmpty()
        return Connections.Status(connected, origin, if (connected) failures.get(id) else null)
    }

    override fun save(appletId: String?, serviceId: String?, address: String?, token: String?): String? {
        if (token == null) return "Enter a token for the new address."
        val id: String = setting(appletId, serviceId)
        try {
            val origin = endpoint(address).resolve("/").toString()
            val sameOrigin = origin == settings.getString(id + "/url", "")
            if (token.isEmpty() && !sameOrigin) return "Enter a token for the new address."
            if (!token.isEmpty() && (token.length > 4096 || !token.matches("[\\x21-\\x7e]+".toRegex()))) return "A token has only printable ASCII characters."
            val sealed =
                if (token.isEmpty()) settings.getString(id + "/token", "") else encrypt(token)
            if (!settings.edit().putString(id + "/url", origin).putString(id + "/token", sealed)
                    .remove(id + "/certificate").commit()
            ) {
                return "Moksha couldn't save the connection."
            }
            failures.remove(id)
            return null
        } catch (error: Exception) {
            return error.message.toString()
        }
    }

    override fun disconnect(appletId: String?, serviceId: String?) {
        val id: String = setting(appletId, serviceId)
        settings.edit().remove(id + "/url").remove(id + "/token").remove(id + "/certificate")
            .apply()
        failures.remove(id)
    }

    /** Deletes every stored connection of a removed or erased applet. */
    fun forget(applet: String?) {
        val editor = settings.edit()
        for (key in settings.getAll().keys) if (key.startsWith(applet + "/")) editor.remove(key)
        editor.apply()
        failures.keys.removeIf { key: String? -> key!!.startsWith(applet + "/") }
    }

    fun close() {
        closed = true
        worker.shutdownNow()
    }

    companion object {
        private const val BODY_MAX_BYTES = 262144

        private fun setting(applet: String?, service: String?): String {
            return applet + "/" + service
        }

        /** The connection page's words for a failed request. */
        private fun failureLabel(code: String): String? {
            when (code) {
                "AUTHENTICATION_FAILED" -> return "Token rejected. Ask the developer for a new token."
                "DEADLINE" -> return "Timed out. The server didn't answer in time."
                "CERTIFICATE_FAILED" -> return "Certificate not accepted."
                "SERVICE_FAILURE" -> return "Unusable answer. The server replied with something Moksha can't use."
                "SERVICE_UNREACHABLE" -> return "Unreachable. Check the address and that the server is running."
                else -> return null
            }
        }

        /**
         * A blocking GET for background work, such as notification polling, with the same
         * credential, certificate and limits as `request`. Returns the JSON body of a 200 answer,
         * else null. Throws when the service could not be reached, which is worth retrying.
        */
        @Throws(IOException::class)
        @JvmStatic fun getSync(context: Context, applet: String?, service: String?, path: String?): Any? {
            val settings = context.getSharedPreferences("hacklet-services", Context.MODE_PRIVATE)
            val id: String = setting(applet, service)
            val debuggable =
                (context.getApplicationInfo().flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            val outcome: Outcome = execute(
                debuggable,
                settings.getString(id + "/url", "")!!,
                settings.getString(id + "/token", "")!!,
                settings.getString(id + "/certificate", "")!!,
                path,
                "GET",
                null
            )
            if ("SERVICE_UNREACHABLE" == outcome.code || "DEADLINE" == outcome.code) throw IOException(
                outcome.message
            )
            if (outcome.code != null || outcome.status != 200) {
                Log.w(
                    "MokshaServices",
                    id + " answered " + (if (outcome.code != null) outcome.code else "HTTP " + outcome.status)
                )
                return null
            }
            return outcome.body
        }

        /** Runs on a background thread. */
        private fun execute(
            debuggable: Boolean,
            origin: String,
            sealed: String,
            certificate: String,
            path: String?,
            method: String?,
            body: Any?
        ): Outcome {
            if (origin.isEmpty() || sealed.isEmpty()) {
                return Outcome.failed(
                    "CONFIGURATION_REQUIRED",
                    "This service is not connected. Set it up in Service connections from the Moksha menu."
                )
            }
            var connection: HttpURLConnection? = null
            try {
                val base: URI = endpoint(origin)
                val destination = base.resolve(path)
                require(!((base.getScheme() != destination.getScheme()) || (base.getRawAuthority() != destination.getRawAuthority()) || destination.getUserInfo() != null)) { "Service path changes origin" }
                connection = destination.toURL().openConnection() as HttpURLConnection?
                connection!!.setInstanceFollowRedirects(false)
                if (!certificate.isEmpty() && debuggable) (connection as HttpsURLConnection).setSSLSocketFactory(
                    tls(certificate)
                )
                connection.setConnectTimeout(3000)
                connection.setReadTimeout(3000)
                connection.setRequestMethod(method)
                connection.setRequestProperty("Authorization", "Bearer " + decrypt(sealed))
                connection.setRequestProperty("Accept", "application/json")
                if (body != null) {
                    val json = if (body is String) JSONObject.quote(body) else body.toString()
                    val bytes = json.toByteArray(StandardCharsets.UTF_8)
                    require(bytes.size <= BODY_MAX_BYTES) { "Service body exceeds 256 KiB" }
                    connection.setDoOutput(true)
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.getOutputStream().use { output -> output.write(bytes) }
                }
                val status = connection.getResponseCode()
                if (status == 401 || status == 403) return Outcome.failed(
                    "AUTHENTICATION_FAILED",
                    "The service rejected its credential."
                )
                require(!(status >= 300 && status < 400)) { "Service redirects are disabled" }
                val stream =
                    if (status >= 400) connection.getErrorStream() else connection.getInputStream()
                if (stream == null) throw JSONException("Service returned no JSON body")
                val bytes = ByteArrayOutputStream()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                stream.use { input ->
                    val buffer = ByteArray(8192)
                    var count: Int
                    while ((input.read(buffer).also { count = it }) != -1) {
                        bytes.write(buffer, 0, count)
                        require(!(bytes.size() > BODY_MAX_BYTES || System.nanoTime() > deadline)) { "Service response exceeds limits" }
                    }
                }
                return Outcome(status, JSONTokener(bytes.toString("UTF-8")).nextValue(), null, null)
            } catch (error: SocketTimeoutException) {
                return Outcome.failed(
                    "DEADLINE",
                    "The service did not answer in time. A write may have completed; reread before retrying."
                )
            } catch (error: SSLException) {
                return Outcome.failed(
                    "CERTIFICATE_FAILED",
                    "The service certificate was not accepted."
                )
            } catch (error: JSONException) {
                return Outcome.failed(
                    "SERVICE_FAILURE",
                    "The service answered with something Moksha cannot use."
                )
            } catch (error: IllegalArgumentException) {
                return Outcome.failed(
                    "SERVICE_FAILURE",
                    "The service answered with something Moksha cannot use."
                )
            } catch (error: Exception) {
                return Outcome.failed(
                    "SERVICE_UNREACHABLE",
                    "The service could not be reached. A write may have completed; reread before retrying."
                )
            } finally {
                if (connection != null) connection.disconnect()
            }
        }

        @Throws(Exception::class)
        private fun endpoint(text: String?): URI {
            val uri = URI(text)
            require(
                !(("https" != uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null || !(uri.getPath()
                    .isEmpty() || "/" == uri.getPath()))
            ) { "Enter an HTTPS origin without a path, query, or credentials." }
            return uri
        }

        @Throws(Exception::class)
        private fun tls(certificate: String): SSLSocketFactory? {
            val factory = CertificateFactory.getInstance("X.509")
            val cert = factory.generateCertificate(
                ByteArrayInputStream(
                    certificate.toByteArray(StandardCharsets.US_ASCII)
                )
            )
            val trust = KeyStore.getInstance(KeyStore.getDefaultType())
            trust.load(null)
            trust.setCertificateEntry("service", cert)
            val managers =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            managers.init(trust)
            val context = SSLContext.getInstance("TLS")
            context.init(null, managers.getTrustManagers(), null)
            return context.getSocketFactory()
        }

        @Throws(Exception::class)
        private fun key(): SecretKey? {
            val store = KeyStore.getInstance("AndroidKeyStore")
            store.load(null)
            if (store.containsAlias("hacklet-service-key")) return store.getKey(
                "hacklet-service-key",
                null
            ) as SecretKey?
            val generator =
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    "hacklet-service-key",
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
            )
            return generator.generateKey()
        }

        @Throws(Exception::class)
        private fun encrypt(value: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            return Base64.encodeToString(
                cipher.getIV(),
                Base64.NO_WRAP
            ) + ":" + Base64.encodeToString(
                cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8)),
                Base64.NO_WRAP
            )
        }

        @Throws(Exception::class)
        private fun decrypt(value: String): String {
            val parts: Array<String?> =
                value.split(":".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP))
            )
            return String(
                cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)),
                StandardCharsets.UTF_8
            )
        }
    }
}
