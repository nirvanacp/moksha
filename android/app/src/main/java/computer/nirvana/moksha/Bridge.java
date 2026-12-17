package computer.nirvana.moksha;

import android.os.Looper;
import android.os.Trace;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Sends shell events to the Rust host and has the router execute the commands it returns, in order. */
final class Bridge {
    private final Router router;

    Bridge(Router router) {
        this.router = router;
    }

    static JSONObject event(String type) {
        try { return new JSONObject().put("type", type); }
        catch (JSONException error) { throw new IllegalStateException(error); }
    }

    void send(JSONObject event) {
        dispatch(event, null);
    }

    void sendDocumentMessage(JSONObject view, String payload) {
        dispatch(view, payload);
    }

    /** With a separate payload the JSON contains just its view. Both paths run the same commands. */
    private void dispatch(JSONObject envelope, String payload) {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("UI thread required");
        JSONArray commands;
        String type = payload == null ? envelope.optString("type") : "documentMessage";
        boolean trace = Perf.trace() && !"tick".equals(type);
        long start = android.os.SystemClock.uptimeMillis();
        Trace.beginSection("moksha.dispatch");
        try {
            commands = new JSONArray(payload == null
                ? NativeBridge.dispatch(envelope.toString())
                : NativeBridge.dispatchDocumentMessage(envelope.toString(), payload));
        } catch (JSONException | RuntimeException | LinkageError error) {
            router.showError(null, "Moksha host failed: " + error);
            return;
        } finally {
            Trace.endSection();
        }
        long dispatched = android.os.SystemClock.uptimeMillis();
        if (trace) {
            Perf.log("event " + type + " " + (payload == null ? envelope.optString("view") : envelope)
                + " host=" + (dispatched - start) + "ms commands=" + commands.length());
        }
        for (int i = 0; i < commands.length(); i++) {
            JSONObject command = commands.optJSONObject(i);
            Trace.beginSection("moksha." + (command == null ? "command" : command.optString("type")));
            try {
                router.execute(command);
            } catch (JSONException | RuntimeException error) {
                router.showError(null, "Moksha could not run " + (command == null ? "a command" : command.optString("type")) + ": " + error.getMessage());
            } finally {
                Trace.endSection();
            }
        }
        long ran = android.os.SystemClock.uptimeMillis();
        if (trace && ran - dispatched > 4) Perf.log("commands " + type + " ran=" + (ran - dispatched) + "ms");
    }
}
