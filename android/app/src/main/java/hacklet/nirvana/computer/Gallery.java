package hacklet.nirvana.computer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.json.JSONException;
import org.json.JSONObject;

/** One foreground gallery save. Only a published row produces a saved event. */
final class Gallery implements Runnable {
    private static final Map<Long,Gallery> active = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ExecutorService pool = Executors.newFixedThreadPool(3);
    private final PublicHttps connection = new PublicHttps();
    private final ContentResolver resolver;
    private final long token;
    private final JSONObject action;
    private final Consumer<JSONObject> send;
    private volatile boolean cancelled;

    private Gallery(ContentResolver resolver, long token, JSONObject action, Consumer<JSONObject> send) {
        this.resolver = resolver;
        this.token = token;
        this.action = action;
        this.send = send;
    }

    static void start(ContentResolver resolver, long token, JSONObject action, Consumer<JSONObject> send) {
        Gallery job = new Gallery(resolver, token, action, send);
        active.put(token, job);
        pool.execute(job);
    }

    static void cancel(long token) {
        Gallery job = active.get(token);
        if (job != null) synchronized (job) {
            if (active.get(token) != job) return;
            job.cancelled = true;
            job.connection.close();
        }
    }

    private void event(Long received, String reason) {
        try {
            JSONObject event = Bridge.event("mediaResult").put("saveId", token).put("received", received).put("reason", reason);
            if (received != null && connection.length >= 0) event.put("total", connection.length);
            send.accept(event);
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    private String extension(boolean video, BufferedInputStream stream) throws IOException {
        stream.mark(16);
        byte[] bytes = new byte[12];
        int used = 0;
        while (used < bytes.length) {
            int n = stream.read(bytes, used, bytes.length - used);
            if (n < 0) return null;
            used += n;
        }
        stream.reset();
        String signature = new String(bytes, StandardCharsets.ISO_8859_1);
        if (video) return connection.type.equals("video/mp4") && signature.startsWith("ftyp", 4) ? "mp4" : null;
        switch (connection.type) {
            case "image/jpeg": return signature.startsWith("\u00ff\u00d8\u00ff") ? "jpg" : null;
            case "image/png": return signature.startsWith("\u0089PNG\r\n\u001a\n") ? "png" : null;
            case "image/gif": return signature.startsWith("GIF87a") || signature.startsWith("GIF89a") ? "gif" : null;
            case "image/webp": return signature.startsWith("RIFF") && signature.startsWith("WEBP", 8) ? "webp" : null;
            default: return null;
        }
    }

    @Override public void run() {
        Uri row = null;
        String reason = "network";
        try {
            if (cancelled) return;
            URI source = new URI(action.getString("url"));
            boolean video = "video".equals(action.getString("mediaKind"));
            String path = source.getRawPath();
            if (source.getRawQuery() != null) path += "?" + source.getRawQuery();
            InputStream response = connection.open(source, "GET", path, java.util.Collections.emptyMap(), null,
                (video ? 512L : 32L) * 1024 * 1024);
            if (response == null || connection.status != 200) { reason = "http"; return; }
            BufferedInputStream input = new BufferedInputStream(response);
            String ext = extension(video, input);
            if (ext == null) { reason = "type"; return; }
            String base = action.getString("name").replaceFirst("\\.[^.]*$", "").replaceAll("[^a-zA-Z0-9_-]+", "_");
            if (base.isEmpty()) base = "media";
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, base.substring(0, Math.min(base.length(), 90)) + "." + ext);
            values.put(MediaStore.MediaColumns.MIME_TYPE, connection.type);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            if (cancelled) return;
            reason = "storage";
            row = resolver.insert(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (row == null) return;
            try (OutputStream out = resolver.openOutputStream(row)) {
                if (out == null) return;
                byte[] buffer = new byte[65536];
                long count = 0, last = 0;
                while (!cancelled) {
                    reason = "network";
                    int n = input.read(buffer);
                    reason = "storage";
                    if (n < 0) break;
                    out.write(buffer, 0, n);
                    count += n;
                    if (count - last >= 262144) { event(count, null); last = count; }
                }
                if (cancelled) return;
                event(count, null);
            }
            synchronized (this) {
                if (cancelled) return;
                values.clear();
                values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (resolver.update(row, values, null, null) != 1) return;
                row = null;
                active.remove(token);
                reason = null;
            }
        } catch (PublicHttps.TooLarge ignored) { reason = "too-large"; }
        catch (java.net.SocketTimeoutException ignored) { reason = "timeout"; }
        catch (Exception ignored) { /* Keep only the operation's fixed reason. */ }
        finally {
            connection.close();
            if (row != null) {
                try { resolver.delete(row, null, null); } catch (RuntimeException ignored) { reason = "storage"; }
            }
            active.remove(token);
            event(null, cancelled ? "cancelled" : reason);
        }
    }
}
