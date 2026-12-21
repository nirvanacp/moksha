package computer.nirvana.moksha.runtime

import android.content.Context
import computer.nirvana.moksha.contracts.Versions
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Installation-local handler. Calls can overlap within and across windows. Return a JSON value.
 * Keep handlers thread-safe and interruption-aware. A deadline cannot roll back side effects. */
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

    // Rust keeps one interpreter per thread. Pin services to stable serial workers.
    // Bound the number of resident interpreters even for a large service catalog.
    private val packaged = handlers.filterValues { it is PackagedServelet }.keys.sorted()
    private val workers = List(minOf(packaged.size, 4)) { index ->
        java.util.concurrent.ThreadPoolExecutor(0, 1, 30L,
            java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.ArrayBlockingQueue(16),
            java.util.concurrent.ThreadFactory { Thread(it, "Moksha-Wasm-$index") })
    }
    private val wasm = packaged.mapIndexed { index, name -> name to workers[index % workers.size] }.toMap()

    // Keep a stalled extension isolated from storage. Bound even cancelled work.
    private val servicesWorker = java.util.concurrent.ThreadPoolExecutor(2, 2, 0L,
        java.util.concurrent.TimeUnit.MILLISECONDS, java.util.concurrent.ArrayBlockingQueue(16),
        java.util.concurrent.ThreadFactory { Thread(it, "Moksha-service") })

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
        val input = JSONObject(frame)
        val local = input.getString("operation") == "service"
        val executor = when {
            !local -> worker
            else -> wasm[input.getJSONObject("body").getString("service")] ?: servicesWorker
        }
        try {
            val task = executor.submit { deliver(frame, started, result, local) }
            result.whenComplete { _, _ ->
                if (result.isCancelled) task.cancel(true)
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            val reply = JSONObject(frame).put("kind", "error").put("body", fault("overload"))
            reply.remove("timeoutMs")
            result.complete(reply.toString())
        }
    }

    private fun deliver(frame: String, started: Long, result: CompletableFuture<String>, local: Boolean) {
        if (closed.get() || result.isDone) return
        val request = JSONObject(frame)
        val timeout = request.getLong("timeoutMs")
        request.remove("timeoutMs")
        val body = try {
            when {
                RendererBridge.startRequest() - started >= timeout -> fault("deadline")
                local -> service(request.getJSONObject("body"))
                else -> {
                    val path = File(application.noBackupFilesDir, "moksha-documents.db").absolutePath
                    val response = JSONObject(record(path, applet, frame))
                    if (response.has("transportError")) fault("serviceFailure") else response
                }
            }
        } catch (failure: Throwable) {
            if (failure is VirtualMachineError || failure is ThreadDeath || failure is LinkageError) {
                result.completeExceptionally(failure)
                throw failure
            }
            fault(if (local) "unavailable" else "serviceFailure")
        }
        if (closed.get() || result.isDone) return
        val raw = request.put("kind", if (body.has("code")) "error" else "reply")
            .put("body", body).toString()
        result.complete(if (raw.toByteArray().size <= Versions.MAX_BYTES) raw else
            request.put("kind", "error").put("body", fault("overload")).toString())
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            workers.forEach { it.shutdownNow() }
            servicesWorker.shutdownNow()
            worker.shutdownNow()
        }
    }
}
