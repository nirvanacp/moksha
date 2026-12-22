package computer.nirvana.moksha.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable

/** Capture proof before observing. A new account cannot authorize an old request. */
interface LaunchRequest {
    val owner: Long
    fun bind(input: String, clear: () -> Unit, draw: (JSONObject) -> Unit): LaunchFeed?
}

interface LaunchFeed : Closeable {
    companion object { const val ID = "__mokshaRowId" }
    fun valid(): Boolean
    fun publish(epoch: Long, revision: String, rows: JSONArray?)
}
