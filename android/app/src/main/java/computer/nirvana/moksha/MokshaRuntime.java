package computer.nirvana.moksha;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * What every Moksha window shares for the life of the process: the host and its storage
 * results, the service client, the fetcher, shortcuts, notifications and drawer entries, the periodic tick and the import scan. Windows report
 * their lifecycle here; the router executes the host's commands on them.
 */
final class MokshaRuntime implements NativeBridge.StorageResults {
    private static final long TICK_MS = 1000;
    private static final long BUNDLE_MAX_BYTES = 64L * 1024 * 1024;
    private static final long COOKIE_MAX_BYTES = 4L * 1024 * 1024;

    final Application app;
    final Handler main = new Handler(Looper.getMainLooper());
    final Files files;
    final ServiceClient services;
    final Fetcher fetcher;
    final Router router;
    final Shortcuts shortcuts;
    final Notifications notifications;
    final DrawerEntries drawer;
    private final Bridge bridge;
    private final Runnable tick = this::tick;
    private final Runnable scan = this::scanImports;
    private final boolean debuggable;
    private boolean started, attached;
    /** A setup problem not yet shown in a window. */
    private String setupError;
    private int resumedWindows;

    MokshaRuntime(Application app) {
        this.app = app;
        debuggable = (app.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        files = new Files(app);
        services = new ServiceClient(app, files, this::send);
        fetcher = new Fetcher(app, this::send);
        shortcuts = new Shortcuts(app);
        notifications = new Notifications(app);
        drawer = new DrawerEntries(app);
        router = new Router(this);
        bridge = new Bridge(router);
    }

    /**
     * Loads the host, stages the bundled applets and attaches, once per process. Every window
     * calls it from `onCreate`. Returns a setup problem for the calling window to show, or null.
     * When the host could not load, every window shows it.
     */
    String ensureStarted() {
        if (started) {
            String error = attached ? setupError : "Native setup failed: " + setupError;
            setupError = attached ? null : setupError;
            return error;
        }
        started = true;
        // DevTools for debug builds on any device; release builds stay closed.
        android.webkit.WebView.setWebContentsDebuggingEnabled(debuggable);
        try {
            NativeBridge.attach(this);
            try (Perf.Span ignored = Perf.span("configureStorage")) {
                String storage = NativeBridge.configureStorage(app.getFilesDir().getAbsolutePath());
                if (!"ok".equals(storage)) setupError = "Storage setup failed: " + storage;
            }
        } catch (RuntimeException | LinkageError error) {
            setupError = String.valueOf(error);
            return "Native setup failed: " + setupError;
        }
        try {
            try (Perf.Span ignored = Perf.span("stageBundledApplets")) {
                files.stageBundledApplets();
            }
        } catch (java.io.IOException error) {
            setupError = "Bundled applets could not be prepared: " + error.getMessage();
        }
        // No flow survives a restart, so nothing in the fetch folder is still needed.
        File[] stale = fetcher.directory().listFiles();
        for (File file : stale == null ? new File[0] : stale) if (!file.delete()) file.deleteOnExit();
        attached = true;
        try {
            send(Bridge.event("attach").put("filesDir", app.getFilesDir().getAbsolutePath()).put("cacheDir", app.getCacheDir().getAbsolutePath())
                .put("debuggable", debuggable).put("activityOff", Perf.activityOff()).put("lightOff", Perf.lightOff()).put("storeOff", Perf.storeOff())
                .put("websiteFirst", Perf.websiteFirst()).put("lightRegistry", Perf.lightRegistry())
                .put("device", device()));
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
        DebugLog.start(this);
        String error = setupError;
        setupError = null;
        return error;
    }

    boolean attached() { return attached; }

    /** The app, WebView and phone, for the first line of a debug log. A value that cannot be read is left out. */
    private JSONObject device() throws JSONException {
        JSONObject device = new JSONObject().put("model", android.os.Build.MODEL).put("androidRelease", android.os.Build.VERSION.RELEASE)
            .put("sdk", android.os.Build.VERSION.SDK_INT);
        try {
            android.content.pm.PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            device.put("appVersion", info.versionName).put("appCode", androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info));
            android.content.pm.PackageInfo webView = androidx.webkit.WebViewCompat.getCurrentWebViewPackage(app);
            if (webView != null) device.put("webviewPackage", webView.packageName).put("webviewVersion", webView.versionName);
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException ignored) { /* The header leaves them empty. */ }
        return device;
    }

    void send(JSONObject event) {
        if (attached) bridge.send(event);
    }

    /** Storage worker results, already on the UI thread. */
    @Override public void receive(String result) {
        try { send(Bridge.event("storageCompleted").put("payload", result)); }
        catch (JSONException error) { throw new IllegalStateException(error); }
    }

    /** Servelet worker results: a service event the host finishes like a remote reply. */
    @Override public void receiveEvent(String eventJson) {
        try { send(new JSONObject(eventJson)); }
        catch (JSONException error) { throw new IllegalStateException(error); }
    }

    // -----------------------------------------------------------------------------------------
    // Window lifecycle

    /** `appletId` is null for the manager window. */
    void windowResumed(Shell shell) {
        shell.frontChanged(true);
        if (!attached) return;
        resumedWindows++;
        router.resumed(shell);
        try (Perf.Span ignored = Perf.span("resumed")) {
            send(windowEvent("resumed", shell.window()));
        }
        main.post(scan);
        tick();
    }

    void windowSuspended(Shell shell) {
        shell.frontChanged(false);
        if (!attached) return;
        resumedWindows = Math.max(0, resumedWindows - 1);
        send(windowEvent("suspended", shell.window()));
        if (resumedWindows == 0) main.removeCallbacks(tick);
    }

    static JSONObject windowEvent(String type, String appletId) {
        try { return Bridge.event(type).put("appletId", appletId == null ? JSONObject.NULL : appletId); }
        catch (JSONException error) { throw new IllegalStateException(error); }
    }

    /** The host's clock while any window is in front, including the manager, so it can retire a long-suspended applet. */
    private void tick() {
        main.removeCallbacks(tick);
        if (resumedWindows == 0) return;
        send(Bridge.event("tick"));
        main.postDelayed(tick, TICK_MS);
    }

    void trimMemory(int level) {
        try { send(Bridge.event("trimMemory").put("level", level)); }
        catch (JSONException error) { throw new IllegalStateException(error); }
    }

    void wake(long delayMs) {
        main.postDelayed(() -> send(Bridge.event("tick")), Math.max(0, delayMs));
    }

    // -----------------------------------------------------------------------------------------
    // Imports

    /** Scans for imports, then lets the host run its automatic update check, which it throttles. */
    void launcherShown() {
        main.post(scan);
        main.post(() -> {
            try { send(Bridge.event("checkUpdates").put("appletId", JSONObject.NULL).put("manual", false)
                .put("credentials", Fetcher.credentials())); }
            catch (JSONException error) { throw new IllegalStateException(error); }
        });
    }

    /** Hands bundles to the host and credential records to the service client. Runs after the current dispatch. */
    private void scanImports() {
        if (!attached) return;
        for (File file : files.serviceImports()) services.importCredential(file);
        for (File file : files.cookieImports()) importCookies(file);
        for (File file : files.bundledImports()) importBundle(file, "bundled");
        for (File file : files.bundleImports()) importBundle(file, "bundle");
    }

    /** Development cookies from a laptop browser, which only a debug build takes. The file is always deleted. */
    private void importCookies(File file) {
        JSONObject receipt;
        try {
            if (!debuggable) {
                receipt = new JSONObject().put("ok", false).put("error", "Cookie imports need a debug build");
            } else {
                JSONObject payload = new JSONObject(files.read(file, COOKIE_MAX_BYTES));
                String appletId = payload.optString("appletId", null);
                SiteData site = Shell.sitesFor(app, appletId);
                if (site instanceof GeckoSites) {
                    Shell.featureNeeded(app, appletId, EngineFeatures.Feature.SIGN_IN_IMPORT);
                    router.askWaitingFeature();
                }
                int count = site.importCookies(payload);
                receipt = new JSONObject().put("ok", true).put("count", count);
            }
        } catch (java.io.IOException | JSONException | RuntimeException error) {
            receipt = null;
            try { receipt = new JSONObject().put("ok", false).put("error", String.valueOf(error.getMessage())); }
            catch (JSONException ignored) { /* The CLI times out instead. */ }
        }
        if (receipt != null) files.receipt(file, receipt);
        if (file.exists() && !file.delete()) file.deleteOnExit();
    }

    /** Bundles being read in the background, so a scan on the next resume does not offer one twice. */
    private final java.util.Set<String> importing = new java.util.HashSet<>();

    /**
     * `bundled` is an APK applet with its optional release record; `bundle` is a development import.
     * A bundle can be large, so it is read off the main thread, and deleted before the host hears of
     * it, so one that runs the app out of memory is not read again on every start. The host only
     * uses the path to place the receipt.
     */
    private void importBundle(File file, String kind) {
        if (!importing.add(file.getAbsolutePath())) return;
        File record = Files.releaseRecord(file);
        fetcher.background(() -> {
            String payload = null, release = null, problem = null;
            try {
                payload = files.read(file, BUNDLE_MAX_BYTES);
                if (kind.equals("bundled") && record.isFile()) release = files.read(record, 1024 * 1024);
            } catch (java.io.IOException | OutOfMemoryError error) {
                payload = null;
                problem = String.valueOf(error.getMessage());
            }
            if (file.exists() && !file.delete()) file.deleteOnExit();
            if (kind.equals("bundled") && record.exists() && !record.delete()) record.deleteOnExit();
            String read = payload, releaseRead = release, error = problem;
            fetcher.post(() -> {
                importing.remove(file.getAbsolutePath());
                try {
                    if (read != null) {
                        JSONObject event = Bridge.event("importFound").put("kind", kind).put("path", file.getAbsolutePath()).put("payload", read);
                        if (releaseRead != null) event.put("release", releaseRead);
                        send(event);
                    } else if (kind.equals("bundle")) {
                        files.receipt(file, new JSONObject().put("ok", false).put("error", error));
                    } else {
                        router.showError(null, "A bundled applet could not be read: " + error);
                    }
                } catch (JSONException ignored) { /* Unreachable for string values; the CLI times out instead. */ }
            });
        });
    }

    /** The bytes under the files folder, which holds every applet's bundles and data. */
    void storageSize(java.util.function.LongConsumer result) {
        fetcher.background(() -> {
            long bytes = Files.size(app.getFilesDir());
            fetcher.post(() -> result.accept(bytes));
        });
    }
}
