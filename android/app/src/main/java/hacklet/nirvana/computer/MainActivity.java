package hacklet.nirvana.computer;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The manager window: the Moksha list, the add, review and update flows, and settings. It also
 * takes bundles and links other apps share with Moksha. Applets run in their own windows.
 */
public final class MainActivity extends WindowActivity {
    private static final long BUNDLE_MAX_BYTES = 64L * 1024 * 1024;
    private static final long RELEASE_MAX_BYTES = 1024 * 1024;
    private static final int PICK_APPLET_FILE = 46000, PICK_APPLET_FOLDER = 46001;
    /** The applet a shortcut or drawer entry asked for while offline; the manager opens it as Home does. */
    static final String EXTRA_OFFLINE = "offlineApplet";
    /**
     * A Moksha page to show for an applet, from its window: {@link #SETTINGS_INFO},
     * {@link #SETTINGS_REPORT}, {@link #SETTINGS_UPDATES} or {@link #SETTINGS_VERSION}.
     */
    static final String EXTRA_SETTINGS = "settingsPage", EXTRA_SETTINGS_APPLET = "settingsApplet";
    static final String SETTINGS_INFO = "info", SETTINGS_REPORT = "report", SETTINGS_UPDATES = "updates", SETTINGS_VERSION = "version";

    @Override String window() { return null; }

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!createWindow()) return;
        send(Bridge.event("managerAttached"));
        // GeckoView starts after the manager's first frame, so the start never delays the list.
        // A view's post waits for the window's first traversal, which draws its first frame.
        getWindow().getDecorView().post(() -> runtime.main.post(() -> {
            if (!isDestroyed()) Shell.warmEngine(this, null, "start");
        }));
        // A recreated window, or one reopened from Recents, carries the intent it already handled.
        boolean handled = savedInstanceState != null || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
        if (!handled) runtime.main.post(() -> openedFile(getIntent()));
    }

    @Override public void pickAppletFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(intent, PICK_APPLET_FILE); }
        catch (android.content.ActivityNotFoundException error) { shell.showError("No app can pick files on this phone."); }
    }

    @Override public void pickAppletFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        try { startActivityForResult(intent, PICK_APPLET_FOLDER); }
        catch (android.content.ActivityNotFoundException error) { shell.showError("No app can pick folders on this phone."); }
    }

    /** A bundle another app opened or shared with Moksha. The intent is consumed so it runs once. */
    private void openedFile(Intent intent) {
        if (intent == null || runtime == null || !runtime.attached()) return;
        String offline = intent.getStringExtra(EXTRA_OFFLINE);
        if (offline != null) {
            setIntent(new Intent(this, MainActivity.class));
            // Any app can start this window, so the extra only ever shows the notice, never opens the applet.
            if (!Shell.opensNow(this, offline)) shell.openApplet(offline);
            return;
        }
        String page = intent.getStringExtra(EXTRA_SETTINGS), pageApplet = intent.getStringExtra(EXTRA_SETTINGS_APPLET);
        if (page != null && pageApplet != null) {
            setIntent(new Intent(this, MainActivity.class));
            // Any app can start this window, so the extras only ever navigate within Settings.
            shell.openSettingsLink(page, pageApplet);
            return;
        }
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) uris.add(intent.getData());
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri stream = Build.VERSION.SDK_INT >= 33 ? intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class) : streamExtra(intent);
            if (stream != null) uris.add(stream);
            else if (intent.hasExtra(Intent.EXTRA_TEXT)) {
                setIntent(new Intent(this, MainActivity.class));
                // A direct-share target names the applet; the host still checks that it declares the site.
                sharedText(intent.getCharSequenceExtra(Intent.EXTRA_TEXT),
                    Shortcuts.appletId(intent.getStringExtra(androidx.core.content.pm.ShortcutManagerCompat.EXTRA_SHORTCUT_ID)));
                return;
            }
        }
        if (uris.isEmpty()) return;
        setIntent(new Intent(this, MainActivity.class));
        reviewFiles(uris);
    }

    /** Text shared with Moksha: its first website link opens in the applet that uses that site. */
    private void sharedText(CharSequence text, String appletId) {
        java.util.regex.Matcher link = java.util.regex.Pattern.compile("https?://\\S+", java.util.regex.Pattern.CASE_INSENSITIVE)
            .matcher(text == null ? "" : text);
        if (link.find()) shell.openUrl(trimLink(link.group()), appletId, true);
        else shell.showInfo("Moksha", "This doesn't contain a website link");
    }

    /**
     * A link quoted in a sentence ends at its closing punctuation, which is not part of the URL. A
     * closing bracket stays when the link opens one to match it, as in `.../Moksha_(app)`.
     */
    static String trimLink(String link) {
        int end = link.length();
        while (end > 0) {
            char last = link.charAt(end - 1);
            int bracket = ")]}".indexOf(last);
            if (bracket >= 0) {
                String head = link.substring(0, end - 1);
                if (count(head, "([{".charAt(bracket)) > count(head, last)) break;
            } else if (".,;:!?>'\"".indexOf(last) < 0) {
                break;
            }
            end--;
        }
        return link.substring(0, end);
    }

    private static int count(String text, char c) {
        int n = 0;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == c) n++;
        return n;
    }

    @SuppressWarnings("deprecation")
    private static Uri streamExtra(Intent intent) { return intent.getParcelableExtra(Intent.EXTRA_STREAM); }

    /**
     * Copies the picked bundle into the fetch folder, reads a picked release record, and asks the
     * host to review them. The copy runs on the fetch thread.
     */
    private void reviewFiles(List<Uri> uris) {
        ContentResolver resolver = getContentResolver();
        if (uris.size() == 1 && "content".equals(uris.get(0).getScheme()) && isZip(resolver, uris.get(0))) {
            reviewArchive(uris.get(0), false);
            return;
        }
        runtime.router.flowStarted(shell);
        File directory = runtime.fetcher.directory();
        runtime.fetcher.background(() -> {
            File bundle = null;
            String release = null, error = null;
            try {
                for (Uri uri : uris) {
                    if (!"content".equals(uri.getScheme())) throw new java.io.IOException("Moksha opens only files shared by another app");
                    String name = displayName(resolver, uri);
                    if (name != null && name.endsWith(".release.json")) {
                        if (release != null) throw new java.io.IOException("Pick one release record");
                        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                        try (java.io.InputStream input = resolver.openInputStream(uri)) {
                            if (input == null) throw new java.io.IOException("Cannot open " + name);
                            Fetcher.copy(input, bytes, RELEASE_MAX_BYTES);
                        }
                        release = new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                        continue;
                    }
                    if (bundle != null) throw new java.io.IOException("Pick one applet bundle at a time");
                    if (!directory.isDirectory() && !directory.mkdirs()) throw new java.io.IOException("Cannot create " + directory);
                    bundle = new File(directory, "file-" + java.util.UUID.randomUUID() + ".bundle.json");
                    File part = new File(directory, bundle.getName() + ".part");
                    try (java.io.InputStream input = resolver.openInputStream(uri); java.io.OutputStream output = new java.io.FileOutputStream(part)) {
                        if (input == null) throw new java.io.IOException("Cannot open " + (name == null ? "the file" : name));
                        Fetcher.copy(input, output, BUNDLE_MAX_BYTES);
                    } catch (java.io.IOException failed) {
                        if (!part.delete()) part.deleteOnExit();
                        throw failed;
                    }
                    if (!part.renameTo(bundle)) throw new java.io.IOException("Cannot save the file");
                }
                if (bundle == null) throw new java.io.IOException("Pick the applet's .bundle.json file");
            } catch (java.io.IOException | SecurityException failed) {
                error = failed.getMessage();
                if (bundle != null && !bundle.delete()) bundle.deleteOnExit();
                bundle = null;
            }
            String path = bundle == null ? null : bundle.getAbsolutePath(), record = release, message = error;
            runtime.fetcher.post(() -> {
                if (path == null) refuse("Moksha could not read the file: " + message);
                else sendReview(path, record);
            });
        });
    }

    /** Ends the flow with a message; the window may have closed meanwhile, so it then goes to the one in front. */
    private void refuse(String text) {
        runtime.router.flowRefused();
        if (isDestroyed()) runtime.router.showError(null, text);
        else shell.showError(text);
    }

    private void sendReview(String path, String release) {
        try { send(Bridge.event("reviewFile").put("path", path).put("release", release == null ? JSONObject.NULL : release)); }
        catch (JSONException failed) { throw new IllegalStateException(failed); }
    }

    private static boolean isZip(ContentResolver resolver, Uri uri) {
        String name = displayName(resolver, uri);
        if (name != null && name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) return true;
        String type;
        try { type = resolver.getType(uri); } catch (RuntimeException error) { type = null; }
        return "application/zip".equals(type) || "application/x-zip-compressed".equals(type);
    }

    /**
     * A zip or a picked folder: finds the built applets in it ({@link AppletArchive}), asks which
     * one when there are several, and asks the host to review it like a picked bundle.
     */
    private void reviewArchive(Uri uri, boolean folder) {
        runtime.router.flowStarted(shell);
        ContentResolver resolver = getContentResolver();
        File scratchParent = getCacheDir();
        runtime.fetcher.background(() -> {
            AppletArchive.Scan scan = null;
            String error = null;
            try {
                if (folder) {
                    scan = AppletArchive.folder(resolver, uri, scratchParent, BUNDLE_MAX_BYTES);
                } else {
                    try (java.io.InputStream input = resolver.openInputStream(uri)) {
                        if (input == null) throw new java.io.IOException("Cannot open the zip");
                        scan = AppletArchive.zip(input, scratchParent);
                    }
                }
                if (scan.applets.isEmpty()) {
                    error = scan.source ? AppletArchive.SOURCE_ONLY : "No applet found in this " + (folder ? "folder" : "zip") + ".";
                    scan.delete();
                }
            } catch (AppletArchive.Problem problem) {
                error = problem.getMessage();
            } catch (java.io.IOException | SecurityException failed) {
                error = "Moksha could not read the " + (folder ? "folder" : "zip") + ": " + failed.getMessage();
            }
            AppletArchive.Scan found = error == null ? scan : null;
            String message = error;
            runtime.fetcher.post(() -> {
                if (found == null) { refuse(message); return; }
                if (found.applets.size() == 1) { submit(found, found.applets.get(0)); return; }
                List<String> labels = new ArrayList<>();
                for (AppletArchive.Found applet : found.applets) labels.add(applet.label());
                shell.chooseApplet(labels, index -> submit(found, found.applets.get(index)), () -> {
                    runtime.fetcher.background(found::delete);
                    runtime.router.flowRefused();
                });
            });
        });
    }

    /** Moves the chosen build into the fetch folder and reads its release record, then asks for the review. */
    private void submit(AppletArchive.Scan scan, AppletArchive.Found applet) {
        File directory = runtime.fetcher.directory();
        runtime.fetcher.background(() -> {
            String path = null, release = null, error = null;
            try {
                if (!directory.isDirectory() && !directory.mkdirs()) throw new java.io.IOException("Cannot create " + directory);
                File bundle = new File(directory, "file-" + java.util.UUID.randomUUID() + ".bundle.json");
                File part = new File(directory, bundle.getName() + ".part");
                try (java.io.InputStream input = new java.io.FileInputStream(applet.bundle);
                        java.io.OutputStream output = new java.io.FileOutputStream(part)) {
                    Fetcher.copy(input, output, BUNDLE_MAX_BYTES);
                } catch (java.io.IOException failed) {
                    if (!part.delete()) part.deleteOnExit();
                    throw failed;
                }
                if (!part.renameTo(bundle)) throw new java.io.IOException("Cannot save the file");
                if (applet.release != null) {
                    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                    try (java.io.InputStream input = new java.io.FileInputStream(applet.release)) { Fetcher.copy(input, bytes, RELEASE_MAX_BYTES); }
                    release = new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                }
                path = bundle.getAbsolutePath();
            } catch (java.io.IOException failed) {
                error = failed.getMessage();
            } finally {
                scan.delete();
            }
            String saved = path, record = release, message = error;
            runtime.fetcher.post(() -> {
                if (saved == null) refuse("Moksha could not read the file: " + message);
                else sendReview(saved, record);
            });
        });
    }

    private static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch (RuntimeException ignored) { /* Treated as a bundle. */ }
        return uri.getLastPathSegment();
    }

    @SuppressWarnings("deprecation")
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == PICK_APPLET_FOLDER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null && shell != null) reviewArchive(data.getData(), true);
            return;
        }
        if (requestCode != PICK_APPLET_FILE) { super.onActivityResult(requestCode, resultCode, data); return; }
        if (resultCode != RESULT_OK || data == null || shell == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) for (int i = 0; i < Math.min(clip.getItemCount(), 2); i++) uris.add(clip.getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (clip != null && clip.getItemCount() > 2) { shell.showError("Pick an applet bundle, and its release record if you have one, or one zip."); return; }
        if (!uris.isEmpty()) reviewFiles(uris);
    }

    /** `dev install` starts this activity again; one already in front gets only this call. */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (runtime != null) runtime.main.post(() -> openedFile(getIntent()));
    }
}
