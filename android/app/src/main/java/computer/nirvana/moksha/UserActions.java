package computer.nirvana.moksha;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.WebResourceResponse;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * What the applet UI may start only from the user's tap: picking files, saving, sharing, opening
 * another app, turning on notifications and granting a hidden page one feature. Each action needs a fresh tap on the applet UI and
 * uses it up. Picked files stay `content:` URIs in the shell, under random ids; the applet holds
 * only the ids, and nothing is copied into applet storage.
 */
final class UserActions {
    /** How long a picked file stays usable, in ms. */
    private static final long FILE_LIFETIME_MS = 30 * 60 * 1000;
    /** The largest picked file, in bytes; larger files are left out of a pick. */
    private static final long FILE_BYTES_MAX = 64L * 1024 * 1024;
    /** Reads picked files off the UI thread. */
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Bytes per base64 chunk when the WebView cannot post an ArrayBuffer. */
    private static final int CHUNK_BYTES = 128 * 1024;

    /** One picked file. */
    static final class PickedFile {
        final Uri uri;
        final String name, mime;
        final long size, expiresAt;

        PickedFile(Uri uri, String name, String mime, long size) {
            this.uri = uri;
            this.name = name;
            this.mime = mime;
            this.size = size;
            this.expiresAt = SystemClock.uptimeMillis() + FILE_LIFETIME_MS;
        }
    }

    private final Activity activity;
    private final GeneratedFiles generated;
    private final Shell shell;
    private final Shell.Owner owner;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Read from WebView's request threads for previews, so it is concurrent. */
    private final Map<String, PickedFile> files = new ConcurrentHashMap<>();
    private long lastTapAt;
    private boolean tapUsed = true;

    UserActions(Activity activity, Shell shell, Shell.Owner owner) {
        this.activity = activity;
        generated = new GeneratedFiles((WindowActivity) activity, this::answer);
        this.shell = shell;
        this.owner = owner;
    }

    // -----------------------------------------------------------------------------------------
    // The tap gate

    /** The user lifted a finger on the applet UI. */
    void tapped() {
        lastTapAt = SystemClock.uptimeMillis();
        tapUsed = false;
    }

    /** Capture the foreground tap before a renderer probe can outlast the tap window. */
    long currentTap() {
        return tapUsed || SystemClock.uptimeMillis() - lastTapAt > SitePolicy.USER_ACTION_MS ? 0 : lastTapAt;
    }

    /** A delayed action can use only its original tap, once. Trusted website input never counts. */
    boolean consumeTap(long tap) {
        if (tap == 0 || tapUsed || tap != lastTapAt) return false;
        tapUsed = true;
        return true;
    }

    // -----------------------------------------------------------------------------------------
    // Actions

    /** Carries out `action` for the applet and answers `userActionDone` after the command batch. */
    void run(String appletId, long token, JSONObject view, JSONObject action) {
        String kind = action.optString("kind");
        if (kind.equals("share") && view != null) {
            // The website's own Share button: the user sees that website and just lifted a finger
            // on it. The page's own claim of user activation is not trusted; one touch shares once.
            Views.Page page = shell.page(view);
            if (page == null || !page.isRevealed()) { answer(done(token, "USER_ACTION_REQUIRED", "The website shares only while it is shown", null)); return; }
            if (!SitePolicy.touchedRecently(page)) { answer(done(token, "USER_ACTION_REQUIRED", "The website shares only after a tap on it", null)); return; }
            page.touchedAt = 0;
            share(token, text(action, "title"), text(action, "text"), text(action, "url"));
            return;
        }
        if (!consumeTap(currentTap())) { answer(done(token, "USER_ACTION_REQUIRED", "The action needs a fresh tap on the applet", null)); return; }
        if (DebugLog.any) DebugLog.log(appletId, "user.action", "kind", kind, "context", view == null ? null : view.optString("role"));
        switch (kind) {
            case "setSecret": if (prompt != null && prompt.isShowing()) prompt.cancel(); prompt = Secrets.prompt(activity, appletId, action, token, this::answer); break;
            case "deliverFile": generated.deliver(action, token); break;
            case "saveMedia":
                if (Build.VERSION.SDK_INT < 29) {
                    JSONObject unavailable = object("ok", false);
                    try { unavailable.put("reason", "unavailable"); } catch (JSONException ignored) { }
                    answer(done(token, null, null, unavailable));
                } else {
                    answer(done(token, null, null, object("saveId", token)));
                    Gallery.start(activity.getContentResolver(), token, action, this::answer);
                }
                break;
            case "pickFiles": pick(token, strings(action.optJSONArray("accept")), action.optBoolean("multiple")); break;
            case "save": save(token, view, action.optString("url"), action.isNull("filename") ? null : action.optString("filename", null)); break;
            case "share": share(token, text(action, "title"), text(action, "text"), text(action, "url")); break;
            case "browserOpen":
                boolean opened = browser(action.optString("url"));
                JSONObject result = opened ? object("opened", true) : object("ok", false);
                if (!opened) try { result.put("reason", "unavailable"); } catch (JSONException ignored) { }
                answer(done(token, null, null, result));
                break;
            case "openExternal": openExternal(token, action.optString("url")); break;
            case "grant": answer(shell.grant(token, view, action.optString("grant"))); break;
            case "enableNotifications":
                shell.setNotificationsOn(appletId, true, on -> answer(done(token, null, null, object("enabled", on))));
                break;
            default: answer(done(token, "INVALID_ARGUMENT", "Unknown action " + kind, null)); break;
        }
    }

    private void pick(long token, String[] accept, boolean multiple) {
        owner.chooseAppletFiles(accept, multiple, uris -> IO.execute(() -> {
            JSONArray picked = new JSONArray();
            if (uris != null) {
                for (Uri uri : uris) {
                    PickedFile file = describe(uri);
                    if (file == null) continue;
                    String id = newId();
                    files.put(id, file);
                    try { picked.put(new JSONObject().put("id", id).put("name", file.name).put("type", file.mime).put("size", file.size)); }
                    catch (JSONException ignored) { /* Unreachable for these values. */ }
                }
            }
            answer(done(token, null, null, object("files", picked)));
        }), shell::hasForeground);
    }

    /** The file's name, type and size, or null when it cannot be read or is too large. */
    private PickedFile describe(Uri uri) {
        ContentResolver resolver = activity.getContentResolver();
        String name = null;
        long size = -1;
        try (Cursor cursor = resolver.query(uri, new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE }, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                if (!cursor.isNull(0)) name = cursor.getString(0);
                if (!cursor.isNull(1)) size = cursor.getLong(1);
            }
            if (size < 0) {
                try (android.content.res.AssetFileDescriptor descriptor = resolver.openAssetFileDescriptor(uri, "r")) {
                    if (descriptor != null) size = descriptor.getLength();
                }
            }
        } catch (IOException | RuntimeException error) {
            return null;
        }
        if (size < 0 || size > FILE_BYTES_MAX) return null;
        String mime = resolver.getType(uri);
        return new PickedFile(uri, name == null || name.isEmpty() ? "file" : name, mime == null ? "application/octet-stream" : mime, size);
    }

    /** An `https` URL downloads with the context's cookies; a `data:` URL is written here. */
    private void save(long token, JSONObject view, String url, String filename) {
        if (url.regionMatches(true, 0, "data:", 0, 5)) {
            IO.execute(() -> saveData(token, url, filename));
            return;
        }
        Views.Page page = view == null ? null : shell.page(view);
        if (page == null) { answer(done(token, "NOT_FOUND", "The website is gone", null)); return; }
        String name = filename != null ? filename : URLUtil.guessFileName(url, null, null);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(name));
        if (!shell.startDownload(page, url, page.tab.userAgent(), mime, name)) {
            answer(done(token, "NOT_FOUND", "The download couldn't start", null));
            return;
        }
        answer(done(token, null, null, object("started", true)));
    }

    private void saveData(long token, String url, String filename) {
        Data data;
        try {
            data = decode(url);
        } catch (IllegalArgumentException error) {
            answer(done(token, "INVALID_ARGUMENT", error.getMessage(), null));
            return;
        }
        String name = filename != null ? filename : data.name();
        try {
            Downloads.write(activity, name, data.mime, new ByteArrayInputStream(data.bytes), data.bytes.length);
        } catch (IOException | RuntimeException error) {
            answer(done(token, "STORAGE_FAILURE", "The file couldn't be saved: " + error.getMessage(), null));
            return;
        }
        main.post(() -> Toast.makeText(activity, "Saved " + name + " to Downloads", Toast.LENGTH_SHORT).show());
        answer(done(token, null, null, object("started", true)));
    }

    /** A decoded `data:` URL. */
    static final class Data {
        final String mime;
        final byte[] bytes;

        Data(String mime, byte[] bytes) {
            this.mime = mime;
            this.bytes = bytes;
        }

        /** `download`, with the extension of the type when Android knows one. */
        String name() { return Downloads.defaultName(mime); }
    }

    /** Throws IllegalArgumentException with the reason when the URL has no data or bad base64. */
    static Data decode(String url) {
        int comma = url.indexOf(',');
        if (comma < 0) throw new IllegalArgumentException("The data: URL has no data");
        String meta = url.substring(5, comma);
        boolean base64 = meta.toLowerCase(Locale.ROOT).endsWith(";base64");
        String mime = meta.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (mime.isEmpty()) mime = "text/plain";
        try {
            String data = url.substring(comma + 1);
            return new Data(mime, base64 ? Base64.decode(data, Base64.DEFAULT) : Uri.decode(data).getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("The data: URL is not valid base64");
        }
    }

    private void share(long token, String title, String text, String url) {
        String body = text == null ? url : url == null ? text : text + "\n" + url;
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body == null ? title : body);
        if (title != null) send.putExtra(Intent.EXTRA_TITLE, title).putExtra(Intent.EXTRA_SUBJECT, title);
        // Moksha takes shared text itself; it is no target for its own applets' shares.
        Intent chooser = Intent.createChooser(send, null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new android.content.ComponentName[] { new android.content.ComponentName(activity, MainActivity.class) });
        if (!shell.handOff(chooser)) { answer(done(token, "NOT_FOUND", "No app can share this", null)); return; }
        answer(done(token, null, null, object("shown", true)));
    }

    /** Restrict the handoff to generic browsers, even for a verified app link. */
    private boolean browser(String url) {
        try {
            android.content.pm.PackageManager pm = activity.getPackageManager();
            Uri uri = Uri.parse(url);
            Intent neutral = new Intent(Intent.ACTION_VIEW, Uri.parse(uri.getScheme() + "://example.invalid/"))
                .addCategory(Intent.CATEGORY_BROWSABLE);
            int flags = android.content.pm.PackageManager.MATCH_DEFAULT_ONLY;
            android.content.pm.ResolveInfo preferred = pm.resolveActivity(neutral, flags);
            List<String> browsers = new ArrayList<>();
            for (android.content.pm.ResolveInfo candidate : pm.queryIntentActivities(neutral, flags | android.content.pm.PackageManager.GET_RESOLVED_FILTER)) {
                if (candidate.activityInfo == null || candidate.filter == null
                        || candidate.filter.countDataAuthorities() != 0 || candidate.filter.countDataPaths() != 0) continue;
                String pkg = candidate.activityInfo.packageName;
                if (browsers.contains(pkg)) continue;
                if (preferred != null && preferred.activityInfo != null && pkg.equals(preferred.activityInfo.packageName))
                    browsers.add(0, pkg);
                else browsers.add(pkg);
            }
            Intent view = new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE);
            for (String pkg : browsers) {
                Intent service = new Intent("android.support.customtabs.action.CustomTabsService").setPackage(pkg);
                if (pm.resolveService(service, 0) == null) continue;
                android.os.Bundle extras = new android.os.Bundle();
                extras.putBinder("android.support.customtabs.extra.SESSION", null);
                extras.putInt("android.support.customtabs.extra.TOOLBAR_COLOR", shell.browserToolbarColor());
                if (shell.handOff(new Intent(view).setPackage(pkg).putExtras(extras))) return true;
            }
            for (String pkg : browsers) {
                if (shell.handOff(new Intent(view).setPackage(pkg))) return true;
            }
        } catch (RuntimeException ignored) { return false; }
        return false;
    }

    private void openExternal(long token, String url) {
        Intent intent;
        if ("https".equalsIgnoreCase(Uri.parse(url).getScheme())) {
            intent = Build.VERSION.SDK_INT >= 30
                ? new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
                : null;
        } else {
            intent = Handoff.intent(url);
        }
        if (intent == null || !shell.handOff(intent)) { answer(done(token, "NOT_FOUND", "No app can open " + url, null)); return; }
        answer(done(token, null, null, object("opened", true)));
    }

    // -----------------------------------------------------------------------------------------
    // Picked files

    /** A picked file that is still usable, or null. Safe on any thread. */
    PickedFile file(String id) {
        PickedFile file = files.get(id);
        if (file == null) return null;
        if (SystemClock.uptimeMillis() < file.expiresAt) return file;
        files.remove(id);
        return null;
    }

    void release(JSONArray ids) {
        for (int i = 0; i < ids.length(); i++) files.remove(ids.optString(i));
    }

    /** The applet UI is gone: its picked files go with it. */
    private android.app.AlertDialog prompt;

    void clear() {
        generated.clear();
        files.clear();
        if (prompt != null && prompt.isShowing()) prompt.cancel();
        prompt = null;
    }

    /** Streams a picked file to the applet UI for `<img>` or `<video>`; unknown ids answer 404. Runs on WebView's request thread. */
    WebResourceResponse preview(String id) {
        PickedFile file = file(id);
        InputStream in = null;
        if (file != null) {
            try { in = activity.getContentResolver().openInputStream(file.uri); }
            catch (IOException | RuntimeException error) { in = null; }
        }
        if (in == null) return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        return new WebResourceResponse(file.mime, null, 200, "OK", Collections.singletonMap("Cache-Control", "no-store"), in);
    }

    // -----------------------------------------------------------------------------------------
    // Sending files to a page

    /** Thrown when a transfer stops; `code` is the error code `filesSent` reports. */
    private static final class Stopped extends Exception {
        final String code;

        Stopped(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /**
     * Posts picked files to the page agent through the page's bridge channel, then answers `filesSent`.
     * The bytes never pass the host. Each file is a header, then one ArrayBuffer message, or base64
     * chunks where the engine cannot post one, and the transfer ends with `hacklet.filesEnd`.
     * Files are read on `IO`, one piece at a time; only posting runs on the UI thread.
     */
    void send(Views.Page page, long token, JSONArray refs) {
        Object reply = page == null ? null : page.tab.channel();
        if (reply == null) { answer(sent(token, "CONTEXT_REPLACED", "The page is gone")); return; }
        List<PickedFile> picked = new ArrayList<>();
        for (int i = 0; i < refs.length(); i++) {
            PickedFile file = file(refs.optJSONObject(i) == null ? "" : refs.optJSONObject(i).optString("id"));
            if (file == null) { answer(sent(token, "FILE_UNAVAILABLE", "A picked file expired or was released")); return; }
            picked.add(file);
        }
        boolean buffers = page.tab.postsBytes();
        IO.execute(() -> {
            try {
                for (int index = 0; index < picked.size(); index++) sendFile(page, reply, token, index, picked.get(index), buffers);
                post(page, reply, message("hacklet.filesEnd", token));
                answer(sent(token, null, null));
            } catch (Stopped stopped) {
                answer(sent(token, stopped.code, stopped.getMessage()));
            }
        });
    }

    private void sendFile(Views.Page page, Object reply, long token, int index, PickedFile file, boolean buffers) throws Stopped {
        try (InputStream in = activity.getContentResolver().openInputStream(file.uri)) {
            if (in == null) throw new Stopped("FILE_UNAVAILABLE", file.name + " can no longer be read");
            JSONObject header = message("hacklet.file", token).put("index", index).put("name", file.name).put("mime", file.mime).put("size", file.size);
            if (buffers) {
                byte[] bytes = read(in, file.size);
                post(page, reply, header.toString());
                post(page, reply, bytes);
                return;
            }
            int chunks = (int) ((file.size + CHUNK_BYTES - 1) / CHUNK_BYTES);
            post(page, reply, header.put("chunks", chunks).toString());
            long left = file.size;
            for (int seq = 0; seq < chunks; seq++) {
                byte[] piece = read(in, Math.min(CHUNK_BYTES, left));
                left -= piece.length;
                String data = Base64.encodeToString(piece, Base64.NO_WRAP);
                post(page, reply, message("hacklet.fileChunk", token).put("index", index).put("seq", seq).put("data", data).toString());
            }
            if (in.read() != -1) throw new Stopped("FILE_UNAVAILABLE", file.name + " changed after it was picked");
        } catch (IOException | SecurityException | JSONException error) {
            throw new Stopped("FILE_UNAVAILABLE", file.name + " can no longer be read");
        }
    }

    /** Exactly `length` bytes, or FILE_UNAVAILABLE when the file is shorter than when it was picked. */
    private static byte[] read(InputStream in, long length) throws IOException, Stopped {
        byte[] bytes = new byte[(int) length];
        int done = 0;
        while (done < bytes.length) {
            int count = in.read(bytes, done, bytes.length - done);
            if (count < 0) throw new Stopped("FILE_UNAVAILABLE", "A picked file changed after it was picked");
            done += count;
        }
        return bytes;
    }

    /** Posts on the UI thread and waits, so pieces go out in order and one at a time. */
    private void post(Views.Page page, Object reply, Object payload) throws Stopped {
        boolean[] posted = { false };
        CountDownLatch latch = new CountDownLatch(1);
        main.post(() -> {
            // A new document has a new channel: the files were meant for the old one.
            if (page.tab.channel() == reply) {
                if (payload instanceof byte[]) page.tab.postBytes((byte[]) payload);
                else page.tab.post((String) payload);
                posted[0] = true;
            }
            latch.countDown();
        });
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new Stopped("DEADLINE", "The page did not take the files in time");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new Stopped("DEADLINE", "The transfer was interrupted");
        }
        if (!posted[0]) throw new Stopped("CONTEXT_REPLACED", "The page changed while the files were sent");
    }

    /** A transfer message; `type` comes first so the page tells it from the host's messages without parsing. */
    private static JSONObject message(String type, long token) throws Stopped {
        try { return new JSONObject().put("type", type).put("token", token); }
        catch (JSONException error) { throw new Stopped("FILE_UNAVAILABLE", "The transfer could not start"); }
    }

    private void post(Views.Page page, Object reply, JSONObject message) throws Stopped {
        post(page, reply, message.toString());
    }

    /** A `filesSent` event: ok when `code` is null. */
    static JSONObject sent(long token, String code, String message) {
        try {
            JSONObject event = Bridge.event("filesSent").put("token", token).put("ok", code == null);
            if (code != null) event.put("code", code).put("message", message);
            return event;
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Answers

    /** A `userActionDone` event: `result` when `code` is null, otherwise the error. */
    static JSONObject done(long token, String code, String message, JSONObject result) {
        try {
            JSONObject event = Bridge.event("userActionDone").put("token", token).put("ok", code == null);
            if (code != null) event.put("code", code).put("message", message);
            else event.put("result", result == null ? new JSONObject() : result);
            return event;
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    /** Sent after the command batch under way, since the host is still handling the event that sent it. */
    private void answer(JSONObject event) { main.post(() -> owner.send(event)); }

    static JSONObject object(String key, Object value) {
        try { return new JSONObject().put(key, value); }
        catch (JSONException error) { throw new IllegalStateException(error); }
    }

    private static String newId() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        StringBuilder id = new StringBuilder(32);
        for (byte b : bytes) id.append(String.format(Locale.ROOT, "%02x", b));
        return id.toString();
    }

    private static String[] strings(JSONArray values) {
        if (values == null) return new String[0];
        String[] result = new String[values.length()];
        for (int i = 0; i < result.length; i++) result[i] = values.optString(i);
        return result;
    }

    private static String text(JSONObject object, String key) {
        return object.isNull(key) ? null : object.optString(key, null);
    }
}
