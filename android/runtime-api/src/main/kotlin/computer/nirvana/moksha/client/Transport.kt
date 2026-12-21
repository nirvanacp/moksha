package computer.nirvana.moksha.client

import java.io.Closeable
import java.util.concurrent.CompletableFuture

/** Complete replies without waiting on the client executor. Events are immutable wire snapshots. */
interface Transport : Closeable {
    fun connect(events: (String) -> Unit, retired: () -> Unit)
    fun start(): Long
    fun exchange(frame: String, started: Long): CompletableFuture<String>
}
