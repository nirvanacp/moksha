package computer.nirvana.moksha;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import computer.nirvana.moksha.ui.Ui;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Executes host commands on the window they belong to. Commands with a view, and session
 * commands, go to that applet's window; launcher, flow and review commands go to the manager;
 * messages go to the window they name, else the window the user last had in front. The router
 * decides nothing about which applet runs: it only finds the window.
 */
final class Router {
    private static final String TAG = "MokshaRouter";
    static final String OPEN_APPLET = "computer.nirvana.moksha.OPEN_APPLET";
    static final String APPLET_SCHEME = "hacklet-applet";

    private final MokshaRuntime runtime;
    private Shell manager;
    private final Map<String, Shell> applets = new HashMap<>();
    /** Applets whose next exported debug log goes to Downloads. */
    private final java.util.Set<String> saveToDownloads = new java.util.HashSet<>();
    /** The window that resumed last, while it exists. */
    private Shell recent;
    /** The window whose Add, update or version page started the repository flow under way. */
    private Shell flowWindow;
    /** True once the flow under way showed a page; until then a message means the host refused it. */
    private boolean flowShown;
    /** The host's latest launcher entries, which a new window starts with. */
    private JSONArray entries = new JSONArray();
    private long updatesCheckedAt;

    Router(MokshaRuntime runtime) {
        this.runtime = runtime;
    }

    // -----------------------------------------------------------------------------------------
    // Windows

    void attach(Shell shell) {
        if (shell.window() == null) manager = shell;
        else applets.put(shell.window(), shell);
        shell.updateApplets(entries, updatesCheckedAt);
    }

    void detach(Shell shell) {
        if (manager == shell) manager = null;
        if (shell.window() != null && applets.get(shell.window()) == shell) applets.remove(shell.window());
        if (recent == shell) recent = null;
        if (flowWindow == shell) flowWindow = null;
    }

    void resumed(Shell shell) { recent = shell; }

    /** The window in front asks about an engine feature its applet is waiting on. */
    void askWaitingFeature() { if (recent != null) recent.askWaitingFeature(); }

    /**
     * The user started or continued an add, update review, version change or file import in this
     * window. The host runs one flow at a time and refuses another while one runs, so the window
     * that started the running flow keeps it until the host ends it.
     */
    void flowStarted(Shell shell) {
        if (flowWindow != null) return;
        flowWindow = shell;
        flowShown = false;
    }

    /**
     * A Moksha message (one with no applet) arrived for the flow `flowStarted` named. Before the flow shows any page, a message is
     * the host refusing it (nothing installed from GitHub, a file outside Moksha's folder) or the
     * shell failing to hand it over, so no flow runs and the next one picks its own window.
     */
    void flowRefused() { if (!flowShown) flowWindow = null; }

    /** The flow's next page goes to its window. */
    private Shell flowPage() {
        flowShown = true;
        return flowWindow();
    }

    /**
     * The add, review and install pages are Moksha pages: when the flow's window is an
     * applet's, the manager window takes the flow over and comes to the front.
     */
    private Shell settingsPage() {
        Shell shell = flowPage();
        if (shell == null || shell.window() == null || manager == null) return shell;
        flowWindow = manager;
        start(new Intent(runtime.app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return manager;
    }

    /** The flow's pages go back to the window that started it, else to the window in front. */
    private Shell flowWindow() { return flowWindow != null ? flowWindow : messageWindow(null); }

    /** The applet's window, if it exists, applies its "Hide in recent apps" choice now. */
    void privacyChanged(String appletId) {
        Shell shell = applets.get(appletId);
        if (shell != null) Shell.applyPrivacy(shell.activity(), appletId);
    }

    /** The canonical intent of an applet's window: one document task per applet. */
    static Intent appletIntent(Context context, String appletId) {
        return new Intent(context, AppletActivity.class).setAction(OPEN_APPLET)
            .setData(new Uri.Builder().scheme(APPLET_SCHEME).opaquePart(appletId).build())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
    }

    /** The applet id an applet window's intent names, or null. */
    static String appletId(Intent intent) {
        Uri data = intent == null ? null : intent.getData();
        if (data == null || !APPLET_SCHEME.equals(data.getScheme())) return null;
        String id = data.getSchemeSpecificPart();
        return id == null || id.isEmpty() ? null : id;
    }

    // -----------------------------------------------------------------------------------------
    // Commands

    void execute(JSONObject command) throws JSONException {
        String type = command.getString("type");
        switch (type) {
            case "updateApplets": updateApplets(command.getJSONArray("applets"), command.optLong("updatesCheckedAt"), false); break;
            case "showLauncher": updateApplets(command.getJSONArray("applets"), command.optLong("updatesCheckedAt"), true); break;
            case "showApplet": {
                Shell shell = applet(command.getString("appletId"), type);
                String id = command.getString("appletId"), name = command.getString("name");
                String accent = Ui.str(command, "accent"), icon = Ui.str(command, "icon");
                if (shell != null) shell.showApplet(id, name, accent, icon);
                runtime.shortcuts.opened(id, name, accent, icon);
                DebugLog.opened(id);
                break;
            }
            case "preconnect": {
                String id = command.getString("appletId");
                Shell shell = applet(id, type);
                if (shell != null) shell.preconnect(id, command.getString("origin"));
                break;
            }
            case "createView": {
                Shell shell = view(command, type);
                if (shell != null) shell.createView(command.getJSONObject("view"), command.getString("url"), command.getJSONArray("origins"),
                    command.isNull("startScript") ? null : command.getString("startScript"));
                break;
            }
            case "discardView": { Shell shell = view(command, type); if (shell != null) shell.discardView(command.getJSONObject("view")); break; }
            case "restoreView": {
                Shell shell = view(command, type);
                if (shell != null) shell.restoreView(command.getJSONObject("view"), command.getString("url"), command.getJSONArray("origins"),
                    command.isNull("startScript") ? null : command.getString("startScript"));
                break;
            }
            case "destroyView": { Shell shell = view(command, type); if (shell != null) shell.destroyView(command.getJSONObject("view")); break; }
            case "loadUrl": { Shell shell = view(command, type); if (shell != null) shell.loadUrl(command.getJSONObject("view"), command.getString("url"), command.optString("mode", "push"), command.optBoolean("sameDocument", false), command.optString("linkHint", null)); break; }
            case "revealContext": { Shell shell = view(command, type); if (shell != null) shell.revealContext(command.getJSONObject("view"), command.getString("title")); break; }
            case "historyGo": { Shell shell = view(command, type); if (shell != null) shell.historyGo(command.getJSONObject("view"), command.getInt("delta")); break; }
            case "probeRenderer": {
                Shell shell = view(command, type);
                if (shell != null) shell.probeRenderer(command.getJSONObject("view"), command.getLong("token"));
                break;
            }
            case "terminateRenderer": {
                Shell shell = view(command, type);
                if (shell != null) shell.terminateRenderer(command.getJSONObject("view"));
                break;
            }
            case "showRendererReload": {
                Shell shell = view(command, type);
                if (shell != null) shell.showRendererReload(command.getJSONObject("view"), command.getBoolean("recoverable"));
                break;
            }
            case "reload": { Shell shell = view(command, type); if (shell != null) shell.reload(command.getJSONObject("view")); break; }
            case "postMessage": { Shell shell = view(command, type); if (shell != null) shell.postMessage(command.getJSONObject("view"), command.getString("payload")); break; }
            case "input": { Shell shell = view(command, type); if (shell != null) shell.input(command.getJSONObject("view"), command.getLong("token"), command.getJSONArray("events")); break; }
            case "sendOutbound": Outbound.start(runtime, command); break;
            case "cancelOutbound": Outbound.cancel(command.getLong("requestId")); break;
            case "cancelMedia": Gallery.cancel(command.getLong("saveId")); break;
            case "hapticsTick": {
                Shell shell = applet(command.getString("appletId"), type);
                if (shell != null) shell.hapticsTick(command.getString("kind"));
                break;
            }
            case "setBars": {
                Shell shell = applet(command.getString("appletId"), type);
                if (shell != null) shell.setBars(command.getString("status"), command.getString("navigation"), command.getBoolean("darkIcons"));
                break;
            }
            case "secretInfo":
                UserActions.IO.execute(() -> {
                    JSONObject result = Secrets.info(runtime.app, command);
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> runtime.send(result));
                });
                break;
            case "userAction": {
                Shell shell = applet(command.getString("appletId"), type);
                if (shell != null) shell.userAction(command.getLong("token"), command.optJSONObject("view"), command.getJSONObject("action"));
                else later(UserActions.done(command.getLong("token"), "NOT_FOUND", "The applet's window is closed", null));
                break;
            }
            case "sendFiles": {
                Shell shell = view(command, type);
                if (shell != null) shell.sendFiles(command.getJSONObject("view"), command.getLong("token"), command.getJSONArray("files"));
                else later(UserActions.sent(command.getLong("token"), "CONTEXT_REPLACED", "The applet's window is closed"));
                break;
            }
            case "releaseFiles": { Shell shell = applets.get(command.getString("appletId")); if (shell != null) shell.releaseFiles(command.getJSONArray("ids")); break; }
            case "showWindow": { Shell shell = view(command, type); if (shell != null) shell.showWindow(command.getJSONObject("view"), command.getString("url")); break; }
            case "revealForeground": { Shell shell = named(command, type); if (shell != null) shell.revealForeground(); break; }
            case "setActivity": { Shell shell = view(command, type); if (shell != null) shell.setActivity(command.getJSONObject("view"), command.getString("level")); break; }
            case "setLight": { Shell shell = view(command, type); if (shell != null) shell.setLight(command.getJSONObject("view"), command.getBoolean("on")); break; }
            case "coverContext": { Shell shell = named(command, type); if (shell != null) shell.coverContext(); break; }
            case "moveTaskToBack": { Shell shell = named(command, type); if (shell != null) shell.activity().moveTaskToBack(true); break; }
            case "showError": if (appletIdOf(command) == null) flowRefused(); showError(appletIdOf(command), command.getString("message")); break;
            case "showInfo": { if (appletIdOf(command) == null) flowRefused(); Shell shell = messageWindow(appletIdOf(command)); if (shell != null) shell.showInfo(command.getString("title"), command.getString("message")); break; }
            case "showStatus": {
                Shell shell = messageWindow(appletIdOf(command));
                if (shell != null) shell.showStatus(command.getString("kind"), command.optJSONObject("applet"), command.getString("details"));
                break;
            }
            case "chooseApplet": {
                // The window the user is looking at asked: the manager's list or share, or an applet's link.
                Shell shell = messageWindow(null);
                if (shell != null) shell.chooseApplet(command.getString("url"), command.getJSONArray("applets"), command.optBoolean("external"));
                break;
            }
            // A flow's messages belong to the window the user started it from: a notice's update
            // check in an applet window, or Moksha in the manager.
            case "showProgress": {
                String message = command.isNull("message") ? null : command.optString("message", null);
                Shell shell = message == null ? flowWindow() : flowPage();
                if (shell != null) shell.showProgress(message);
                // Every flow that shows pages ends with an empty progress.
                if (message == null) {
                    flowWindow = null;
                    flowShown = false;
                }
                break;
            }
            case "showRepositoryApplets": { Shell shell = settingsPage(); if (shell != null) shell.showRepositoryApplets(command); break; }
            case "showImportReview": { Shell shell = settingsPage(); if (shell != null) shell.showImportReview(command); break; }
            case "showInstalled": { Shell shell = settingsPage(); if (shell != null) shell.showInstalled(command); break; }
            case "serviceRequest": runtime.services.request(command); break;
            case "gitBranch": runtime.fetcher.gitBranch(command); break;
            case "fetch": runtime.fetcher.fetch(command); break;
            case "wake": runtime.wake(command.getLong("delayMs")); break;
            case "forgetApplet": {
                String id = command.getString("appletId");
                UserActions.IO.execute(() -> Secrets.erase(runtime.app, id));
                runtime.services.forget(id);
                runtime.shortcuts.forget(id);
                runtime.notifications.forget(id);
                for (Shell shell : windows()) shell.forgetProfile(id);
                Shell.forgetApplet(runtime.app, id);
                break;
            }
            case "logExported": {
                String appletId = command.getString("appletId"), path = command.isNull("path") ? null : command.getString("path");
                if (saveToDownloads.remove(appletId)) saveLog(appletId, path);
                else shareLog(appletId, path);
                break;
            }
            case "logDeleted":
                DebugLog.deleted(command.getString("appletId"));
                for (Shell shell : windows()) shell.refreshPages();
                break;
            case "startAppletWindow": start(appletIntent(runtime.app, command.getString("appletId"))); break;
            case "trimCaches": trimCaches(); break;
            case "openManager": start(new Intent(runtime.app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); break;
            case "postNotification":
                runtime.notifications.post(command.getString("appletId"), command.getString("id"), command.getString("title"),
                    appletText(command, "body"), appletText(command, "url"));
                break;
            case "closeAppletWindow": closeAppletWindow(command.getString("appletId")); break;
            default: throw new IllegalArgumentException("Unknown command " + type);
        }
    }

    /**
     * Drops what the shell can rebuild: the decoded icons, the GeckoView primer and WebView's
     * in-memory resource cache, which every WebView of the app shares, so one live page clears
     * it. GeckoView answers Android's memory callbacks itself.
     */
    private void trimCaches() {
        AppletIcons.trimMemory();
        GeckoEngine.closePrimer();
        for (Shell shell : windows()) if (shell.trimWebCache()) return;
    }

    /** The manager shows its list; applet windows keep the entries for their menu and info pages. */
    private void updateApplets(JSONArray applets, long checkedAt, boolean showLauncher) {
        entries = applets;
        updatesCheckedAt = checkedAt;
        runtime.shortcuts.update(applets);
        runtime.notifications.sync(applets);
        runtime.drawer.sync(applets);
        for (Shell shell : applets().values()) shell.updateApplets(applets, checkedAt);
        if (manager == null) return;
        if (showLauncher) manager.showLauncher(applets, checkedAt);
        else manager.updateApplets(applets, checkedAt);
    }

    void showError(String appletId, String message) {
        Shell shell = messageWindow(appletId);
        if (shell != null) shell.showError(message);
        else Log.w(TAG, "No window for: " + message);
    }

    /** The named applet's window, else the manager for Moksha's own messages, else the window last in front. */
    private Shell messageWindow(String appletId) {
        if (appletId != null && applets.containsKey(appletId)) return applets.get(appletId);
        if (appletId == null && manager != null && (recent == null || recent == manager)) return manager;
        if (recent != null) return recent;
        if (manager != null) return manager;
        List<Shell> all = windows();
        return all.isEmpty() ? null : all.get(0);
    }

    private Shell view(JSONObject command, String type) throws JSONException {
        return applet(command.getJSONObject("view").getString("appletId"), type);
    }

    private Shell named(JSONObject command, String type) {
        String id = appletIdOf(command);
        return id == null ? manager(type) : applet(id, type);
    }

    private Shell applet(String appletId, String type) {
        Shell shell = applets.get(appletId);
        if (shell == null) Log.w(TAG, "Dropped " + type + ": no window for " + appletId);
        return shell;
    }

    private Shell manager(String type) {
        if (manager == null) Log.w(TAG, "Dropped " + type + ": no manager window");
        return manager;
    }

    private static String appletIdOf(JSONObject command) {
        return command.isNull("appletId") ? null : command.optString("appletId", null);
    }

    private static String appletText(JSONObject command, String key) {
        return command.isNull(key) ? null : command.optString(key, null);
    }

    /** Sends `event` to the host after the command batch under way. */
    private void later(JSONObject event) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> runtime.send(event));
    }

    private Map<String, Shell> applets() { return new HashMap<>(applets); }

    private List<Shell> windows() {
        List<Shell> all = new ArrayList<>(applets.values());
        if (manager != null) all.add(manager);
        return all;
    }

    /** Starts a window from the one in front, for its transition, or from the application. */
    /** The next `logExported` answer for the applet saves to Downloads instead of sharing. */
    void saveNextExport(String appletId) { saveToDownloads.add(appletId); }

    /**
     * Copies the applet's exported debug log into the phone's Downloads folder, off the main
     * thread: through MediaStore on Android 10 and later, and the public folder before.
     */
    private void saveLog(String appletId, String path) {
        if (path == null) {
            android.widget.Toast.makeText(runtime.app, "There is no debug log to save", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        java.io.File source = new java.io.File(path);
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            String saved;
            try { saved = toDownloads(runtime.app, source); }
            catch (java.io.IOException | RuntimeException error) { Log.w(TAG, "Could not save the debug log of " + appletId, error); saved = null; }
            String message = saved == null ? "Couldn't save the debug log" : "Saved to Downloads as " + saved;
            main.post(() -> android.widget.Toast.makeText(runtime.app, message, android.widget.Toast.LENGTH_LONG).show());
        }, "moksha-save-log").start();
    }

    /** Copies the file into Downloads under its own name and returns the name it got there. */
    private static String toDownloads(Context context, java.io.File source) throws java.io.IOException {
        String name = source.getName();
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.content.ContentResolver resolver = context.getContentResolver();
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name);
            values.put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/x-ndjson");
            values.put(android.provider.MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new java.io.IOException("MediaStore refused the file");
            try (java.io.InputStream input = new java.io.FileInputStream(source); java.io.OutputStream output = resolver.openOutputStream(uri)) {
                if (output == null) throw new java.io.IOException("MediaStore gave no stream");
                Fetcher.copy(input, output, Long.MAX_VALUE);
            } catch (java.io.IOException error) {
                resolver.delete(uri, null, null);
                throw error;
            }
            values.clear();
            values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0);
            resolver.update(uri, values, null, null);
            return name;
        }
        java.io.File folder = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new java.io.IOException("No Downloads folder");
        java.io.File target = new java.io.File(folder, name);
        try (java.io.InputStream input = new java.io.FileInputStream(source); java.io.OutputStream output = new java.io.FileOutputStream(target)) {
            Fetcher.copy(input, output, Long.MAX_VALUE);
        }
        android.media.MediaScannerConnection.scanFile(context, new String[] { target.getPath() }, new String[] { "application/x-ndjson" }, null);
        return name;
    }

    /** Offers the applet's exported debug log to the share sheet, readable only by the app the user picks. */
    private void shareLog(String appletId, String path) {
        if (path == null) {
            android.widget.Toast.makeText(runtime.app, "There is no debug log to share", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = androidx.core.content.FileProvider.getUriForFile(runtime.app, runtime.app.getPackageName() + ".logs", new java.io.File(path));
        Intent send = new Intent(Intent.ACTION_SEND).setType("application/x-ndjson").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Moksha debug log: " + appletId)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(android.content.ClipData.newRawUri(null, uri));
        start(Intent.createChooser(send, "Share debug log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void start(Intent intent) {
        Activity from = recent == null ? null : recent.activity();
        try {
            if (from != null && !from.isFinishing()) from.startActivity(intent);
            else runtime.app.startActivity(intent);
        } catch (RuntimeException error) {
            Log.w(TAG, "Could not start " + intent, error);
        }
    }

    /** Removes the applet's task, and with it its Recents card, whether or not its window exists. */
    private void closeAppletWindow(String appletId) {
        ActivityManager activities = runtime.app.getSystemService(ActivityManager.class);
        if (activities == null) return;
        for (ActivityManager.AppTask task : activities.getAppTasks()) {
            try {
                Intent base = task.getTaskInfo().baseIntent;
                if (appletId.equals(appletId(base))) task.finishAndRemoveTask();
            } catch (IllegalArgumentException gone) {
                // The task ended while the list was read.
            }
        }
    }
}
