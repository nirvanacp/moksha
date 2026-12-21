package computer.nirvana.moksha.runtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable

/** The authenticated APK declares the display projection. A client cannot expand it. */
internal class LaunchFeeds(context: Context, applet: String, private val schema: String,
                           private val specs: Map<String, JSONObject>, private val gate: OwnerGate) : Closeable {
    private val worker = LaunchWorker(context, applet, gate)

    fun request(privateRows: Boolean): LaunchRequest? {
        val proof = if (privateRows) gate.proof() ?: return null else null
        return LaunchRequest(this, proof)
    }

    fun bind(input: String, proof: OwnerGate.Proof?, clear: () -> Unit, draw: (JSONObject) -> Unit): LaunchFeed? {
        val query = JSONObject(input).getJSONObject("query")
        val spec = specs[query.getString("feed")] ?: return null
        val policy = spec.optString("cache")
        if (policy !in setOf("public", "private") || query.getString("cache") != policy) return null
        val privateRows = policy == "private"
        if (privateRows != (proof != null)) return null
        val fields = spec.optJSONArray("launchFields") ?: return null
        val projection = query.getJSONArray("projection")
        val allowed = (0 until projection.length()).map(projection::getString).toSet()
        val names = (0 until fields.length()).map(fields::getString)
            .filter { allowed.isEmpty() || it in allowed }.toSet()
        if (names.isEmpty()) return null
        // LaunchCache hashes the full request, including range, arguments and projection.
        val key = LaunchQuery(input, schema, privateRows, names + LaunchFeed.ID)
        val binding = worker.bind(key, proof, clear, draw) ?: return null
        return LaunchFeed(binding, gate, proof, spec.optString("launchWhen"))
    }

    override fun close() = worker.close()
}

/** Capture the precise proof before observe. Replacements cannot authorize an older request. */
class LaunchRequest internal constructor(private val site: LaunchFeeds, private val proof: OwnerGate.Proof?) {
    val owner: Long get() = proof?.epoch ?: 0
    fun bind(input: String, clear: () -> Unit, draw: (JSONObject) -> Unit) = site.bind(input, proof, clear, draw)
}

class LaunchFeed internal constructor(private val binding: LaunchWorker.Binding,
                                      private val gate: OwnerGate, private val proof: OwnerGate.Proof?,
                                      private val condition: String) : Closeable {
    companion object { const val ID = "__mokshaRowId" }
    fun valid() = proof == null || gate.accepts(proof)
    fun publish(epoch: Long, revision: String, rows: JSONArray?) {
        if (epoch != (proof?.epoch ?: 0L)) return
        if (rows == null || condition.isNotEmpty() && (rows.length() == 0 ||
            (0 until rows.length()).any { rows.getJSONObject(it).opt(condition) != true })) {
            binding.supersede()
        } else binding.publish(revision, rows, null)
    }
    override fun close() = binding.close()
}
