package computer.nirvana.moksha.runtime

import android.content.Context
import computer.nirvana.moksha.contracts.Versions
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Installation-local handler. Called serially off the main thread. Return a JSON value. */
fun interface LocalService {
    fun call(operation: String, arguments: Any): Any
}

/** Only the registry can dispatch a call here. Keep the Activity out of queued work. */
internal class AppDocuments(
    context: Context, configuration: String, services: Map<String, LocalService>
) : Closeable {
    companion object {
        @JvmStatic private external fun record(path: String, applet: String, command: String): String
    }

    private val application = context.applicationContext
    private val applet: String
    private val handlers = services.toMap()
    private val closed = AtomicBoolean()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Moksha-local") }

    init {
        val config = JSONObject(configuration)
        applet = config.getString("appletId")
        val names = config.getJSONArray("services")
        require(handlers.size == names.length() && handlers.keys == (0 until names.length()).map(names::getString).toSet())
    }

    private fun fault(code: String) = JSONObject().put("code", code).put("recovery", "none")

    private fun service(body: JSONObject): JSONObject {
        val handler = handlers[body.getString("service")] ?: return fault("permissionDenied")
        val result = handler.call(body.getString("operation"), body.get("arguments"))
        return JSONObject().put("value", requireNotNull(JSONObject.wrap(result)))
    }

    fun dispatch(frame: String, started: Long, result: CompletableFuture<String>) {
        worker.execute {
            if (closed.get() || result.isDone) return@execute
            val request = JSONObject(frame)
            val timeout = request.getLong("timeoutMs")
            request.remove("timeoutMs")
            val body = try {
                when {
                    RendererBridge.startRequest() - started >= timeout -> fault("deadline")
                    request.getString("operation") == "service" -> service(request.getJSONObject("body"))
                    else -> {
                        val path = File(application.noBackupFilesDir, "moksha-documents.db").absolutePath
                        val response = JSONObject(record(path, applet, frame))
                        if (response.has("transportError")) fault("serviceFailure") else response
                    }
                }
            } catch (_: Exception) {
                fault("serviceFailure")
            }
            if (closed.get() || result.isDone) return@execute
            val raw = request.put("kind", if (body.has("code")) "error" else "reply")
                .put("body", body).toString()
            result.complete(if (raw.toByteArray().size <= Versions.MAX_BYTES) raw else
                request.put("kind", "error").put("body", fault("overload")).toString())
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) worker.shutdownNow()
    }
}
