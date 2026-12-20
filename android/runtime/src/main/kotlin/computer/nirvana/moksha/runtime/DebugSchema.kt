package computer.nirvana.moksha.runtime

import org.json.JSONObject
import java.util.UUID

/** Only these events and bounded measurements can enter diagnostics. */
enum class DebugStage {
    START, STOP, INTERRUPTED, TIMEOUT, CRASH, DROPPED, BACKGROUND, FOREGROUND,
    OPEN, CLOSE, LOAD, READY, NAVIGATE, BACK, REVEAL, COVER, RENDER, FRAME, INPUT,
    REQUEST, REPLY, SUBSCRIBE, BATCH, RESYNC, RETRY, CACHE, SERVICE, QUEUE,
    PICKER, GRANTED, DENIED, VERIFIED, REVOKED, PENDING, CONFIRMED, CANCELLED,
    UNCERTAIN, FAILED, ERROR
}

enum class DebugLayer { SYSTEM, SHELL, HOST, PAGE, UI, CLIENT, TRANSPORT, RUNTIME, RENDERER, SERVICE }
enum class DebugEngine { WEBVIEW, GECKO, NATIVE }

/** No text field, exception, wall clock, applet or caller-supplied identifier is serialized. */
internal object DebugSchema {
    private val fields = setOf("run", "seq", "ms", "layer", "stage", "op", "parent", "duration",
        "count", "bytes", "depth", "context", "code", "engine", "api", "build", "route", "exit")
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    private val layers = DebugLayer.entries.map { it.name }.toSet()
    private val stages = DebugStage.entries.map { it.name }.toSet()
    private val engines = DebugEngine.entries.map { it.name }.toSet()
    private val codes = computer.nirvana.moksha.contracts.FailureCode.entries.map { it.name }.toSet()
    fun id() = UUID.randomUUID().toString()
    fun validId(id: String) = uuid.matches(id)

    // Rebuild the object at each boundary. Never export an unchecked input line.
    fun checked(raw: JSONObject, run: String): JSONObject {
        require(validId(run) && raw.opt("run") == run && raw.has("seq") && raw.has("ms"))
        require(raw.opt("layer") in layers && raw.opt("stage") in stages)
        val result = JSONObject()
        for (key in raw.keys()) {
            require(key in fields)
            val value = raw.get(key)
            when (key) {
                "run", "layer", "stage" -> Unit
                "engine" -> require(value in engines)
                "code" -> require(value in codes)
                else -> {
                    require(value is Int || value is Long)
                    val max = when (key) {
                        "ms", "duration" -> 1800000L
                        "context", "route" -> 65535L
                        "api" -> 100L
                        "exit" -> 3L
                        else -> Int.MAX_VALUE.toLong()
                    }
                    require((value as Number).toLong() in 0..max)
                }
            }
            result.put(key, value)
        }
        return result
    }
}
