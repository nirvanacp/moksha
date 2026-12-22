package computer.nirvana.moksha.runtime

/** Installation-local handler. Calls can overlap within and across windows. Return a JSON value.
 * Keep handlers thread-safe and interruption-aware. A deadline cannot roll back side effects. */
fun interface LocalService {
    fun call(operation: String, arguments: Any): Any
}

/** Preserve this identity when recovering an interrupted operation. Arguments are never journalled. */
data class Submission(
    val context: String, val command: String, val target: String, val submissionId: String,
    val attemptId: String, val beforeRevision: String
) {
    init {
        require(listOf(context, command, target, submissionId, attemptId).all { it.isNotBlank() && it.length <= 256 })
        require(beforeRevision.toULongOrNull()?.toString() == beforeRevision)
    }
}

/** The handle must still resolve in the issuing window. The value grants no access on its own. */
data class FileGrant(val handle: String, val expiresMs: Long)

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
