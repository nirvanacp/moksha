package hacklet.nirvana.computer;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

final class Outbound implements Runnable {
    private static final Map<Long,Outbound> active = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private static final java.util.concurrent.ExecutorService pool = Executors.newFixedThreadPool(15);
    private final PublicHttps transport = new PublicHttps();
    private final HackletRuntime runtime;
    private final JSONObject command, request, provider;
    private final String applet, account, id;
    private final long token;
    private ScheduledFuture<?> deadline;

    private Outbound(HackletRuntime runtime, JSONObject command) throws org.json.JSONException {
        this.runtime = runtime;
        this.command = command;
        request = command.getJSONObject("request");
        provider = command.getJSONObject("provider");
        applet = command.getString("appletId");
        token = command.getLong("requestId");
        account = request.getString("account");
        id = request.getString("id");
    }

    static void start(HackletRuntime runtime, JSONObject command) throws org.json.JSONException {
        Outbound job = new Outbound(runtime, command);
        active.put(job.token, job);
        job.deadline = timer.schedule(() -> job.finish("timeout", 0), 120, TimeUnit.SECONDS);
        pool.execute(job);
    }

    static void cancel(long token) {
        Outbound job = active.get(token);
        if (job != null) job.finish("cancelled", 0);
    }

    static void invalidate(String applet, String account, String id) {
        for (Outbound job : active.values()) {
            if (applet.equals(job.applet) && account.equals(job.account) && id.equals(job.id)) job.finish("cancelled", 0);
        }
    }

    private synchronized void finish(String reason, int status) {
        if (!active.remove(token, this)) return;
        if (deadline != null) deadline.cancel(false);
        transport.close();
        send(null, reason, status);
    }

    private void send(String data, String reason, int status) {
        try {
            JSONObject event = Bridge.event("outboundResult").put("requestId", token).put("data", data).put("reason", reason);
            if (status > 0) event.put("status", status);
            runtime.main.post(() -> runtime.send(event));
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    private static final class Missing extends Exception {}

    /** Resolve credentials under the same lock as a replacement. Never send a key to another origin. */
    private URI authorize(Map<String,String> headers) throws Exception {
        synchronized (Secrets.class) {
            if (!active.containsKey(token)) throw new Missing();
            Secrets keys = new Secrets(runtime.app, applet, account, id);
            String bound = keys.values.optString("origin");
            String origin = provider.has("origin") ? provider.getString("origin") : bound;
            if (origin.isEmpty()) throw new Missing();
            URI uri = new URI(origin);
            JSONArray sites = command.getJSONArray("sites");
            for (int i = 0; i < sites.length(); i++) {
                String site = new URI(sites.getString(i)).getHost().replaceFirst("\\.+$", "");
                if (uri.getHost().equalsIgnoreCase(site) || uri.getHost().endsWith("." + site)) throw new PublicHttps.Refused();
            }
            JSONObject templates = provider.getJSONObject("headers");
            for (Iterator<String> names = templates.keys(); names.hasNext();) {
                String name = names.next(), value = templates.getString(name);
                int start = value.indexOf("{secret:");
                if (start >= 0) {
                    int end = value.indexOf('}', start);
                    String field = "key:" + value.substring(start + 8, end);
                    if (!origin.equals(bound) || !keys.values.has(field)) throw new Missing();
                    value = value.substring(0, start) + keys.values.getString(field) + value.substring(end + 1);
                }
                if (headers.put(name, value) != null) throw new PublicHttps.Refused();
            }
            return uri;
        }
    }

    @Override public void run() {
        try {
            Map<String,String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            if (!request.isNull("contentType")) headers.put("Content-Type", request.getString("contentType"));
            if (!request.isNull("accept")) headers.put("Accept", request.getString("accept"));
            URI uri = authorize(headers);
            byte[] body = request.isNull("body") ? null : request.getString("body").getBytes(StandardCharsets.UTF_8);
            if (body != null && body.length > 256 * 1024) throw new PublicHttps.TooLarge();
            if (!active.containsKey(token)) return;
            InputStream stream = transport.open(uri, request.getString("method"), request.getString("path"), headers, body, 4L * 1024 * 1024);
            if (stream == null) { finish("http", transport.status); return; }
            InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder());
            char[] chars = new char[16384];
            int n;
            while ((n = reader.read(chars)) >= 0) {
                if (n > 0 && Character.isHighSurrogate(chars[n - 1])) {
                    int low = reader.read();
                    if (low < 0) throw new java.io.IOException();
                    publish(new String(chars, 0, n) + (char) low);
                } else if (n > 0) publish(new String(chars, 0, n));
            }
            finish(null, transport.status);
        } catch (Missing ignored) { finish("not-confirmed", 0); }
        catch (PublicHttps.Refused ignored) { finish("refused-destination", 0); }
        catch (PublicHttps.TooLarge ignored) { finish("too-large", 0); }
        catch (java.net.SocketTimeoutException ignored) { finish("timeout", 0); }
        catch (Exception ignored) { finish("network", 0); }
    }

    private synchronized void publish(String data) {
        if (active.get(token) == this) send(data, null, 0);
    }
}
