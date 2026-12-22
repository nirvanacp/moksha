package computer.nirvana.moksha

import android.os.Looper
import android.os.SystemClock
import android.os.Trace
import org.json.JSONArray
import org.json.JSONObject

/** Dispatch each event on the window thread. The host's command order is significant. */
internal class Bridge(private val router: Router) {
    companion object {
        @JvmStatic fun event(type: String): JSONObject = JSONObject().put("type", type)
    }

    fun send(event: JSONObject) {
        check(Looper.myLooper() == Looper.getMainLooper()) { "UI thread required" }
        val type = event.optString("type")
        val trace = Perf.trace() && type != "tick"
        val start = SystemClock.uptimeMillis()
        Trace.beginSection("moksha.dispatch")
        val commands = try {
            val span = if (trace && type == "attach") Perf.span("attach") else null
            span.use { JSONArray(NativeBridge.dispatch(event.toString())) }
        } catch (failure: LinkageError) {
            router.showError(null, "Moksha host failed: $failure")
            return
        } catch (failure: Exception) {
            router.showError(null, "Moksha host failed: $failure")
            return
        } finally {
            Trace.endSection()
        }
        val dispatched = SystemClock.uptimeMillis()
        if (trace) Perf.log("event $type ${event.optString("view")} host=${dispatched - start}ms commands=${commands.length()}")
        for (index in 0 until commands.length()) {
            val command = commands.optJSONObject(index)
            val name = command?.optString("type") ?: "command"
            Trace.beginSection("moksha.$name")
            try {
                router.execute(command)
            } catch (failure: Exception) {
                router.showError(null, "Moksha could not run $name: ${failure.message}")
            } finally {
                Trace.endSection()
            }
        }
        val elapsed = SystemClock.uptimeMillis() - dispatched
        if (trace && elapsed > 4) Perf.log("commands $type ran=${elapsed}ms")
    }
}
