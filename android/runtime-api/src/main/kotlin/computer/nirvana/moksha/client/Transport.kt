package computer.nirvana.moksha.client

import computer.nirvana.moksha.contracts.Operation
import computer.nirvana.moksha.runtime.LaunchRequest
import java.io.Closeable
import java.util.concurrent.CompletableFuture

/** Complete replies without waiting on the client executor. Events are immutable wire snapshots. */
interface Transport : Closeable {
    fun connect(events: (String) -> Unit, retired: () -> Unit)
    fun start(): Long
    fun launchRequest(context: String, privateRows: Boolean): LaunchRequest? = null
    fun batch(cached: Boolean, count: Int) {}
    fun trace(operation: Operation, depth: Int, result: CompletableFuture<String>): Exchange? = null
    fun exchange(frame: String, started: Long): CompletableFuture<String>
}

/** A request-scoped sender captures the diagnostic run that saw the request. */
fun interface Exchange {
    fun send(frame: String, started: Long): CompletableFuture<String>
}
