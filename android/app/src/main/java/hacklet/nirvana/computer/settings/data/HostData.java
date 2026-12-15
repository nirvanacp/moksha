package hacklet.nirvana.computer.settings.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import hacklet.nirvana.computer.git.Accounts;
import hacklet.nirvana.computer.git.GitProvider;
import hacklet.nirvana.computer.settings.data.Models.Account;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.AppletRuntime;
import hacklet.nirvana.computer.settings.data.Models.Category;
import hacklet.nirvana.computer.settings.data.Models.CheckState;
import hacklet.nirvana.computer.settings.data.Models.DiagnosticCheck;
import hacklet.nirvana.computer.settings.data.Models.Draft;
import hacklet.nirvana.computer.settings.data.Models.FactoryItem;
import hacklet.nirvana.computer.settings.data.Models.Issue;
import hacklet.nirvana.computer.settings.data.Models.Level;
import hacklet.nirvana.computer.settings.data.Models.LiveProblem;
import hacklet.nirvana.computer.settings.data.Models.LogLine;
import hacklet.nirvana.computer.settings.data.Models.LogState;
import hacklet.nirvana.computer.settings.data.Models.Pull;
import hacklet.nirvana.computer.settings.data.Models.Release;
import hacklet.nirvana.computer.settings.data.Models.Repo;
import hacklet.nirvana.computer.settings.data.Models.RuntimeInfo;
import hacklet.nirvana.computer.settings.data.Models.Servelet;
import hacklet.nirvana.computer.settings.data.Models.ServeletMember;
import hacklet.nirvana.computer.settings.data.Models.Site;
import hacklet.nirvana.computer.settings.data.Models.StorageBreakdown;
import hacklet.nirvana.computer.settings.data.Models.Update;
import hacklet.nirvana.computer.ui.Ui;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * {@link Data} from what Moksha has: the host's launcher entries ({@code Ui.applets}), the
 * shell's actions ({@link Ui.Actions}), the detailed-log files and Settings' own preferences.
 * Everything Moksha doesn't report yet comes from {@link DemoData} and is marked preview.
 *
 * <p>Applets are parsed once per {@link #invalidate()}, which {@code SettingsApp.refresh()} calls
 * when the host sends new entries.
 */
public final class HostData implements Data {
    /** The detailed log is on for this long after the user turns it on (mirrors {@code DebugLog.ON_MS}). */
    private static final long LOG_ON_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int LOG_FILES = 4;

    private final Context context;
    private final Ui ui;
    private final Ui.Actions actions;
    private final Previews previews;
    private final GitLive git = GitLive.get();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "hacklet-settings-io");
        thread.setDaemon(true);
        return thread;
    });

    private List<Applet> applets;
    private String hostProblem;
    private final Set<String> hiddenDemoDrafts = new HashSet<>();
    /** Applets whose erase the user started here and the host hasn't answered yet. */
    private final Set<String> erasing = new HashSet<>();

    public HostData(Context context, Ui ui, Previews previews) {
        this.context = context.getApplicationContext();
        this.ui = ui;
        this.actions = ui.actions;
        this.previews = previews;
    }

    /** Forgets the parsed applets, so the next read parses the host's newest entries. */
    public void invalidate() { applets = null; }

    @Override public Previews previews() { return previews; }

    // -----------------------------------------------------------------------------------------
    // Applets

    @Override public List<Applet> applets() {
        if (applets == null) {
            List<Applet> parsed = new ArrayList<>();
            Set<String> present = new HashSet<>();
            for (JSONObject entry : ui.entries()) {
                Applet applet = parse(entry);
                applet.erasing = erasing.contains(applet.id);
                present.add(applet.id);
                parsed.add(applet);
            }
            // A removed applet's erase is over once its entry is gone.
            erasing.retainAll(present);
            applets = parsed;
        }
        return new ArrayList<>(applets);
    }

    @Override public Applet applet(String id) {
        if (id == null) return null;
        for (Applet applet : applets()) if (id.equals(applet.id)) return applet;
        return null;
    }

    @Override public List<Applet> updates() {
        List<Applet> result = new ArrayList<>();
        for (Applet applet : applets()) if (applet.hasUpdate()) result.add(applet);
        return result;
    }

    @Override public long updatesCheckedAt() { return ui.updatesCheckedAt; }

    @Override public boolean healthy() {
        if (hostProblem != null) return false;
        for (Applet applet : applets()) if (applet.incompatible) return false;
        return true;
    }

    @Override public void hostProblem(String message) { hostProblem = message == null ? "" : message; }

    @Override public void markErasing(String appletId) {
        if (appletId == null) return;
        erasing.add(appletId);
        applets = null;
    }

    @Override public void erasingDone() {
        if (erasing.isEmpty()) return;
        erasing.clear();
        applets = null;
    }

    @Override public AppletRuntime runtime(String appletId) {
        Applet applet = applet(appletId);
        AppletRuntime runtime = DemoData.runtime(appletId, applet == null ? null : applet.name);
        // The engine is wired.
        runtime.engine = "gecko".equals(actions.engine(appletId)) ? "GeckoView" : "WebView";
        return runtime;
    }

    @Override public List<String> liveApplets() { return new ArrayList<>(); }

    static Applet parse(JSONObject entry) {
        Applet applet = new Applet();
        applet.entry = entry;
        applet.id = Ui.str(entry, "appletId");
        applet.name = Ui.str(entry, "name");
        if (applet.name == null) applet.name = applet.id;
        applet.accent = Ui.str(entry, "accent");
        applet.icon = Ui.str(entry, "icon");
        applet.version = Ui.str(entry, "version");
        applet.source = Ui.str(entry, "source");
        applet.sourceKind = Ui.str(entry, "sourceKind");
        applet.repository = Ui.str(entry, "repository");
        if (applet.repository == null && applet.fromRepository()) applet.repository = Ui.repositoryOf(applet.source);
        applet.privateRepo = entry.optBoolean("private");
        applet.updateProblem = Ui.str(entry, "updateProblem");
        applet.path = Ui.str(entry, "path");
        applet.publisher = Ui.str(entry, "publisher");
        applet.bundleSha256 = Ui.str(entry, "bundleSha256");
        applet.origins = Ui.strings(entry.optJSONArray("origins"));
        applet.services = Ui.strings(entry.optJSONArray("services"));
        applet.localServices = Ui.strings(entry.optJSONArray("localServices"));
        applet.storage = entry.optBoolean("storage");
        applet.installedAt = entry.optLong("installedAt");
        applet.incompatible = "incompatible".equals(entry.optString("status"));
        applet.notificationsDeclared = entry.optJSONObject("notifications") != null;
        JSONArray mismatches = entry.optJSONArray("mismatches");
        for (int i = 0; mismatches != null && i < mismatches.length(); i++) {
            JSONObject mismatch = mismatches.optJSONObject(i);
            if (mismatch != null) {
                applet.mismatches.add(mismatch.optString("field") + ": " + mismatch.optString("applet") + " → " + mismatch.optString("host"));
            }
        }
        JSONObject update = entry.optJSONObject("update");
        if (update != null) {
            Update parsed = new Update();
            parsed.version = Ui.str(update, "version");
            parsed.incompatible = Ui.str(update, "incompatible");
            parsed.prerelease = update.optBoolean("prerelease");
            parsed.withdrawn = update.optBoolean("withdrawn");
            parsed.gainsStorage = update.optBoolean("gainsStorage");
            parsed.newOrigins = Ui.strings(update.optJSONArray("newOrigins"));
            parsed.newServices = Ui.strings(update.optJSONArray("newServices"));
            applet.update = parsed;
        }
        String branch = Ui.str(entry, "branch");
        applet.channel = branch != null ? "Branch " + branch : Copy.channel(applet.sourceKind);
        applet.channelPreview = false;
        DemoData.fillExtras(applet);
        return applet;
    }

    // -----------------------------------------------------------------------------------------
    // Storage

    @Override public void storageTotal(LongConsumer result) { actions.storageSize(result); }

    @Override public StorageBreakdown storage() { return DemoData.storage(applets()); }

    @Override public StorageBreakdown storage(String appletId) {
        Applet applet = applet(appletId);
        return DemoData.storage(appletId, applet == null ? Models.UNKNOWN : applet.sizeBytes);
    }

    // -----------------------------------------------------------------------------------------
    // Servelets

    @Override public List<Servelet> servelets() {
        Map<String, Servelet> byId = new LinkedHashMap<>();
        for (Applet applet : applets()) {
            for (String id : applet.localServices) {
                Servelet servelet = byId.get(id);
                if (servelet == null) {
                    servelet = new Servelet();
                    servelet.id = id;
                    byId.put(id, servelet);
                }
                ServeletMember member = new ServeletMember();
                member.appletId = applet.id; member.name = applet.name; member.accent = applet.accent; member.icon = applet.icon;
                servelet.members.add(member);
            }
        }
        List<Servelet> result = new ArrayList<>();
        for (Servelet servelet : byId.values()) {
            DemoData.fillServelet(servelet);
            result.add(servelet);
        }
        return result;
    }

    @Override public Servelet servelet(String id) {
        for (Servelet servelet : servelets()) if (servelet.id.equals(id)) return servelet;
        return null;
    }

    // -----------------------------------------------------------------------------------------
    // Logs

    @Override public LogState logState(String appletId) {
        LogState state = new LogState();
        state.on = actions.debugLog(appletId);
        state.exists = actions.debugLogExists(appletId);
        if (state.on) {
            Object since = context.getSharedPreferences("hacklet-shell", Context.MODE_PRIVATE).getAll().get("debugLog:" + appletId);
            long left = since instanceof Long ? LOG_ON_MS - (System.currentTimeMillis() - (Long) since) : LOG_ON_MS;
            state.daysLeft = (int) Math.max(1, (left + 86_399_999L) / 86_400_000L);
        }
        File[] files = logFolder(appletId).listFiles();
        for (File file : files == null ? new File[0] : files) state.bytes += file.length();
        return state;
    }

    @Override public File logFolder(String appletId) { return new File(new File(context.getFilesDir(), "logs"), appletId); }

    @Override public void logs(String appletId, int limit, Consumer<List<LogLine>> result) {
        List<String> ids = new ArrayList<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (Applet applet : applets()) names.put(applet.id, applet.name);
        if (appletId != null) ids.add(appletId);
        else ids.addAll(names.keySet());
        io.execute(() -> {
            List<LogLine> lines = new ArrayList<>();
            for (String id : ids) {
                for (int i = 0; i < LOG_FILES; i++) read(new File(logFolder(id), "log-" + i + ".jsonl"), id, names.get(id), lines);
            }
            lines.sort((a, b) -> Long.compare(b.time, a.time));
            List<LogLine> kept = new ArrayList<>(lines.subList(0, Math.min(limit, lines.size())));
            main.post(() -> result.accept(kept));
        });
    }

    private static void read(File file, String appletId, String appletName, List<LogLine> into) {
        if (!file.isFile()) return;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String text;
            while ((text = reader.readLine()) != null) {
                if (text.isEmpty()) continue;
                try {
                    into.add(line(new JSONObject(text), text, appletId, appletName));
                } catch (JSONException ignored) { /* A torn last line. */ }
            }
        } catch (java.io.IOException ignored) { /* The log rotated while reading. */ }
    }

    /** One detailed-log line, with its level, category and type pill from the plan's mapping. */
    public static LogLine line(JSONObject json, String text, String appletId, String appletName) {
        LogLine line = new LogLine();
        line.json = text;
        line.time = json.optLong("t");
        line.src = json.optString("src");
        line.event = json.optString("ev");
        line.appletId = appletId;
        line.appletName = appletName;
        JSONObject detail = json.optJSONObject("d");
        line.code = detail == null ? null : Ui.str(detail, "code");
        line.documentId = detail == null ? null : firstOf(detail, "document", "documentId", "doc");
        line.requestId = detail == null ? null : firstOf(detail, "request", "requestId", "id");
        String message = detail == null ? null : firstOf(detail, "message", "msg", "text", "url");
        line.message = message != null ? message : detail == null || detail.length() == 0 ? line.event : line.event + " " + detail;

        String src = line.src, event = line.event.toLowerCase(Locale.US);
        if (src.equals("client")) line.category = Category.APPLET_UI;
        else if (src.startsWith("page:")) line.category = Category.PAGE;
        else if (src.equals("shell")) line.category = Category.ANDROID;
        else if (src.startsWith("service.")) line.category = event.contains("fetch") || event.contains("http") ? Category.NETWORK : Category.SERVELET;
        else if (event.contains("install") || event.contains("update")) line.category = Category.INSTALL;
        else line.category = Category.RUNTIME;

        if (event.endsWith("error") || event.endsWith("failed") || line.code != null) line.level = Level.ERROR;
        else if (event.contains("deadline") || event.contains("dropped")) line.level = Level.WARNING;
        else line.level = Level.INFO;

        if (event.contains("console")) line.type = "CONSOLE";
        else if (event.contains("snapshot")) line.type = "SNAPSHOT";
        else if (event.contains("nav") || event.contains("route")) line.type = "NAV";
        else if (event.contains("input") || event.contains("click") || event.contains("type")) line.type = "INPUT";
        else if (src.startsWith("service.")) line.type = "SERVELET";
        else line.type = "HOST";
        return line;
    }

    private static String firstOf(JSONObject object, String... keys) {
        for (String key : keys) {
            String value = Ui.str(object, key);
            if (value != null) return value;
        }
        return null;
    }

    @Override public List<LogLine> recentProblems() { return DemoData.recentProblems(); }

    // -----------------------------------------------------------------------------------------
    // Diagnostics

    @Override public void diagnostics(Consumer<List<DiagnosticCheck>> result) {
        RuntimeInfo info = runtimeInfo();
        List<Applet> installed = applets();
        long checkedAt = updatesCheckedAt();
        io.execute(() -> {
            List<DiagnosticCheck> checks = new ArrayList<>();
            boolean webViewOk = info.webViewVersion != null && hacklet.nirvana.computer.WebFeatures.supported();
            checks.add(new DiagnosticCheck("webview", "Android System WebView",
                info.webViewVersion == null ? "Not found on this phone" : webViewOk ? info.webViewPackage : "Too old to run applets · update it from Google Play",
                info.webViewVersion == null ? "—" : major(info.webViewVersion), webViewOk ? CheckState.OK : CheckState.FAILED, false));
            checks.add(new DiagnosticCheck("gecko", "GeckoView", "Built into Moksha", major(info.geckoVersion),
                info.geckoVersion == null ? CheckState.FAILED : CheckState.OK, false));
            int compatible = 0;
            for (Applet applet : installed) if (!applet.incompatible) compatible++;
            checks.add(new DiagnosticCheck("bundles", "Applet bundles", compatible == installed.size() ? "Every applet can run on this version of Moksha" : "Some applets need an update",
                compatible + " / " + installed.size(), compatible == installed.size() ? CheckState.OK : CheckState.WARNING, false));
            for (Applet applet : installed) {
                if (!applet.incompatible) continue;
                String why = applet.mismatches.isEmpty() ? "Can't run on this version of Moksha" : String.join(" ", applet.mismatches);
                checks.add(new DiagnosticCheck("applet:" + applet.id, applet.name, why, "Needs update", CheckState.WARNING, false));
            }
            StatFs stat = new StatFs(context.getFilesDir().getPath());
            long free = stat.getAvailableBytes();
            checks.add(new DiagnosticCheck("storage", "Storage", Copy.megabytes(free) + " free",
                free < 500L * 1024 * 1024 ? "Low" : "OK", free < 500L * 1024 * 1024 ? CheckState.WARNING : CheckState.OK, false));
            long[] date = new long[1];
            checks.add(network(date));
            checks.add(clock(date[0]));
            checks.add(new DiagnosticCheck("updates", "Update check", checkedAt <= 0 ? "Not checked since Moksha started" : "Last checked " + Copy.ago(checkedAt),
                checkedAt <= 0 ? "—" : "OK", checkedAt <= 0 ? CheckState.INFO : CheckState.OK, false));
            checks.add(rateLimit());
            checks.addAll(DemoData.diagnostics());
            main.post(() -> result.accept(checks));
        });
    }

    /** A HEAD to api.github.com within 5 s; {@code date[0]} gets its Date header, 0 without one. */
    private static DiagnosticCheck network(long[] date) {
        long start = System.currentTimeMillis();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("https://api.github.com/").openConnection();
            connection.setRequestMethod("HEAD");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            int code = connection.getResponseCode();
            date[0] = connection.getHeaderFieldDate("Date", 0);
            long ms = System.currentTimeMillis() - start;
            return new DiagnosticCheck("network", "Network reachability", "api.github.com · " + ms + " ms",
                code < 500 ? "OK" : "HTTP " + code, code < 500 ? CheckState.OK : CheckState.WARNING, false);
        } catch (Exception e) {
            return new DiagnosticCheck("network", "Network reachability", "Can't reach api.github.com", "Offline", CheckState.FAILED, false);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** The phone's clock against GitHub's Date header; more than 5 minutes apart breaks sign-in and checks. */
    private static DiagnosticCheck clock(long serverTime) {
        if (serverTime <= 0) return new DiagnosticCheck("clock", "Clock", "Needs the network check to pass", "—", CheckState.INFO, false);
        long skew = Math.abs(System.currentTimeMillis() - serverTime);
        long minutes = skew / 60_000;
        boolean off = skew > 5 * 60_000;
        return new DiagnosticCheck("clock", "Clock", off ? "This phone's clock is " + minutes + " min off" : "Matches GitHub's clock",
            off ? minutes + " min" : "OK", off ? CheckState.WARNING : CheckState.OK, false);
    }

    /** The last GitHub rate limit Moksha saw on a fetch. */
    private static DiagnosticCheck rateLimit() {
        Integer remaining = hacklet.nirvana.computer.Fetcher.lastRateRemaining;
        Long reset = hacklet.nirvana.computer.Fetcher.lastRateReset;
        if (remaining == null) return new DiagnosticCheck("rate", "GitHub rate limit", "No GitHub request since Moksha started", "—", CheckState.INFO, false);
        String resets = reset == null ? "" : " · resets " + android.text.format.DateFormat.format("HH:mm", reset * 1000);
        return new DiagnosticCheck("rate", "GitHub rate limit", remaining + " requests left" + resets,
            String.valueOf(remaining), remaining == 0 ? CheckState.WARNING : CheckState.OK, false);
    }

    private static String major(String version) {
        if (version == null) return "—";
        int dot = version.indexOf('.');
        return dot < 0 ? version : version.substring(0, dot);
    }

    @Override public RuntimeInfo runtimeInfo() {
        RuntimeInfo info = new RuntimeInfo();
        info.packageName = context.getPackageName();
        try {
            info.versionName = context.getPackageManager().getPackageInfo(info.packageName, 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { /* Our own package. */ }
        try {
            PackageInfo webView = androidx.webkit.WebViewCompat.getCurrentWebViewPackage(context);
            if (webView != null) { info.webViewPackage = webView.packageName; info.webViewVersion = webView.versionName; }
        } catch (RuntimeException ignored) { /* No WebView provider. */ }
        info.geckoVersion = org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION;
        info.debuggable = previews.debuggable();
        info.developerBuild = info.packageName.endsWith(".dev");
        info.buildType = info.developerBuild ? "developer" : info.debuggable ? "debug" : "release";
        DemoData.fillRuntimeInfo(info);
        return info;
    }

    // -----------------------------------------------------------------------------------------
    // Sites

    @Override public List<Site> sites() {
        Map<String, Site> byHost = new LinkedHashMap<>();
        for (Applet applet : applets()) {
            for (String origin : applet.origins) {
                String host = Ui.host(origin);
                Site site = byHost.get(host);
                if (site == null) {
                    site = new Site();
                    site.origin = origin;
                    site.host = host;
                    try {
                        String grants = actions.sitesFor(applet.id).grants().describe(origin);
                        if (grants != null) site.grants.add(grants);
                        site.signedIn = actions.sitesFor(applet.id).readsCookies() ? actions.sitesFor(applet.id).hasCookies(origin) : null;
                    } catch (RuntimeException ignored) { /* No engine yet: unknown. */ }
                    byHost.put(host, site);
                }
                site.appletIds.add(applet.id);
                site.appletNames.add(applet.name);
            }
        }
        return new ArrayList<>(byHost.values());
    }

    // -----------------------------------------------------------------------------------------
    // Factory
    //
    // Without a real account Factory shows the repositories Moksha knows (installed and added) and,
    // when signed in to the preview account, sample data. With one (live) it reads from GitHub or
    // GitLab through GitLive and shows no sample data. Live reads never block: a value that isn't
    // read yet is null or empty, and the screen rebuilds when it arrives.

    @Override public boolean live() { return !Accounts.accounts().isEmpty(); }

    @Override public boolean liveLoading() { return live() && git.loading(); }

    @Override public LiveProblem liveProblem() { return live() ? git.problem() : null; }

    @Override public void liveRetry() { git.retry(); }

    @Override public List<Repo> repos() {
        Map<String, Repo> byName = new LinkedHashMap<>();
        for (Applet applet : applets()) {
            if (applet.repository == null) continue;
            Repo repo = byName.get(applet.repository.toLowerCase(Locale.US));
            if (repo == null) {
                repo = new Repo();
                repo.fullName = applet.repository;
                if (applet.fromGitlab()) {
                    repo.provider = GitProvider.GITLAB.label;
                    repo.webUrl = GitProvider.GITLAB.webBase + "/" + applet.repository;
                }
                byName.put(repo.fullName.toLowerCase(Locale.US), repo);
            }
            repo.installedApplets.add(applet.id);
        }
        for (String name : addedRepos()) {
            Repo repo = byName.get(name.toLowerCase(Locale.US));
            if (repo == null) {
                repo = new Repo();
                repo.fullName = name;
                byName.put(name.toLowerCase(Locale.US), repo);
            }
            repo.added = true;
        }
        if (live()) {
            for (GitProvider provider : GitProvider.values()) {
                List<Repo> own = liveRepos(provider);
                if (own == null) continue;
                for (Repo repo : own) {
                    String key = repo.fullName.toLowerCase(Locale.US);
                    byName.put(key, liveCopy(repo, byName.get(key)));
                }
            }
            // Installed and added repositories that aren't the user's own: read them from their provider one by one.
            for (Map.Entry<String, Repo> entry : byName.entrySet()) {
                Repo repo = entry.getValue();
                if (repo.live) continue;
                GitProvider provider = GitProvider.GITLAB.label.equals(repo.provider) ? GitProvider.GITLAB : GitProvider.GITHUB;
                Repo read = Accounts.has(provider)
                    ? git.get(provider, "repo:" + entry.getKey(), GitLive.TTL_MS, account -> GitApi.repo(account, repo.fullName))
                    : null;
                if (read != null) entry.setValue(liveCopy(read, repo));
                else DemoData.fillRepo(repo);
            }
            return new ArrayList<>(byName.values());
        }
        for (Repo repo : byName.values()) DemoData.fillRepo(repo);
        if (previews.previewSignedIn()) {
            for (Repo sample : DemoData.repos()) byName.putIfAbsent(sample.fullName.toLowerCase(Locale.US), sample);
        }
        return new ArrayList<>(byName.values());
    }

    @Override public Repo repo(String fullName) {
        if (fullName == null) return null;
        for (Repo repo : repos()) if (repo.fullName.equalsIgnoreCase(fullName)) return repo;
        return null;
    }

    @Override public List<Repo> ownRepos() {
        List<Repo> result = new ArrayList<>();
        boolean waiting = false;
        for (GitProvider provider : GitProvider.values()) {
            if (!Accounts.has(provider)) continue;
            List<Repo> own = liveRepos(provider);
            if (own == null) waiting = true;
            else result.addAll(own);
        }
        return waiting && result.isEmpty() ? null : result;
    }

    /** The account's own repositories, or null when the provider has no usable account or they aren't read yet. */
    private List<Repo> liveRepos(GitProvider provider) {
        return Accounts.has(provider) ? git.get(provider, "repos", GitLive.TTL_MS, GitApi::repos) : null;
    }

    /**
     * The provider a live repository is read from: the one whose account lists it, else GitLab for
     * an applet installed from GitLab, else GitHub when signed in there. Null when none.
     */
    private GitProvider providerOf(String fullName) {
        if (fullName == null) return null;
        for (GitProvider provider : GitProvider.values()) {
            List<Repo> own = liveRepos(provider);
            if (own == null) continue;
            for (Repo repo : own) if (repo.fullName.equalsIgnoreCase(fullName)) return provider;
        }
        for (Applet applet : applets()) {
            if (applet.fromGitlab() && fullName.equalsIgnoreCase(applet.repository)) {
                return Accounts.has(GitProvider.GITLAB) ? GitProvider.GITLAB : null;
            }
        }
        return Accounts.has(GitProvider.GITHUB) ? GitProvider.GITHUB : null;
    }

    /** A copy of a cached live repository with the local flags (installed applets, added) of {@code local}. */
    private static Repo liveCopy(Repo read, Repo local) {
        Repo copy = new Repo();
        copy.fullName = read.fullName; copy.provider = read.provider; copy.webUrl = read.webUrl; copy.live = true;
        copy.extrasPreview = false; copy.kind = read.kind; copy.summary = read.summary; copy.defaultBranch = read.defaultBranch;
        copy.releaseBranch = read.releaseBranch; copy.visibility = read.visibility; copy.openPulls = read.openPulls;
        copy.openIssues = read.openIssues; copy.stars = read.stars; copy.servelets = read.servelets;
        copy.appletNames = new ArrayList<>(read.appletNames);
        if (local != null) {
            copy.installedApplets = new ArrayList<>(local.installedApplets);
            copy.added = local.added;
            if (!copy.installedApplets.isEmpty()) copy.kind = "Applet";
        }
        return copy;
    }

    private List<String> addedRepos() {
        List<String> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(previews.prefs().getString(Previews.KEY_REPOS, "[]"));
            for (int i = 0; i < array.length(); i++) result.add(array.optString(i));
        } catch (JSONException ignored) { /* Starts over empty. */ }
        return result;
    }

    @Override public void addRepo(String fullName) {
        List<String> repos = addedRepos();
        for (String repo : repos) if (repo.equalsIgnoreCase(fullName)) return;
        repos.add(fullName);
        previews.prefs().edit().putString(Previews.KEY_REPOS, new JSONArray(repos).toString()).apply();
    }

    @Override public void removeRepo(String fullName) {
        List<String> repos = addedRepos();
        repos.removeIf(repo -> repo.equalsIgnoreCase(fullName));
        previews.prefs().edit().putString(Previews.KEY_REPOS, new JSONArray(repos).toString()).apply();
    }

    /** The overviews of every usable account that are read already. */
    private List<GitApi.Overview> overviews() {
        List<GitApi.Overview> result = new ArrayList<>();
        for (GitProvider provider : GitProvider.values()) {
            if (!Accounts.has(provider)) continue;
            GitApi.Overview overview = git.get(provider, "overview", GitLive.TTL_MS, GitApi::overview);
            if (overview != null) result.add(overview);
        }
        return result;
    }

    @Override public List<Pull> pulls(String repo) {
        List<Pull> result = new ArrayList<>();
        if (live()) {
            if (repo == null) {
                Set<String> seen = new HashSet<>();
                for (GitApi.Overview overview : overviews()) {
                    for (List<Pull> list : Arrays.asList(overview.review, overview.mine)) {
                        for (Pull pull : list) if (seen.add(pull.repo.toLowerCase(Locale.US) + "#" + pull.number)) result.add(pull);
                    }
                }
                result.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt));
                return result;
            }
            GitProvider provider = providerOf(repo);
            List<Pull> read = provider == null ? null
                : git.get(provider, "pulls:" + repo.toLowerCase(Locale.US), GitLive.TTL_MS, account -> GitApi.pulls(account, repo));
            if (read != null) result.addAll(read);
            return result;
        }
        for (Pull pull : DemoData.pulls()) if (repo == null || pull.repo.equalsIgnoreCase(repo)) result.add(pull);
        return result;
    }

    @Override public Pull pull(String repo, int number) {
        if (live()) {
            GitProvider provider = providerOf(repo);
            return provider == null ? null
                : git.get(provider, "pull:" + repo.toLowerCase(Locale.US) + "#" + number, GitLive.TTL_MS, account -> GitApi.pull(account, repo, number));
        }
        for (Pull pull : pulls(repo)) if (pull.number == number) return pull;
        return null;
    }

    @Override public List<Issue> issues(String repo) {
        List<Issue> result = new ArrayList<>();
        if (live()) {
            if (repo == null) {
                for (GitApi.Overview overview : overviews()) result.addAll(overview.issues);
                result.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt));
                return result;
            }
            GitProvider provider = providerOf(repo);
            List<Issue> read = provider == null ? null
                : git.get(provider, "issues:" + repo.toLowerCase(Locale.US), GitLive.TTL_MS, account -> GitApi.issues(account, repo));
            if (read != null) result.addAll(read);
            return result;
        }
        for (Issue issue : DemoData.issues()) if (repo == null || issue.repo.equalsIgnoreCase(repo)) result.add(issue);
        return result;
    }

    @Override public Issue issue(String repo, int number) {
        if (live()) {
            GitProvider provider = providerOf(repo);
            return provider == null ? null
                : git.get(provider, "issue:" + repo.toLowerCase(Locale.US) + "#" + number, GitLive.TTL_MS, account -> GitApi.issue(account, repo, number));
        }
        for (Issue issue : issues(repo)) if (issue.number == number) return issue;
        return null;
    }

    @Override public List<Release> releases(String repo) {
        Repo found = repo(repo);
        if (found == null) return new ArrayList<>();
        if (!found.live) return new ArrayList<>(found.releases);
        GitProvider provider = GitProvider.of(found.provider);
        List<Release> read = git.get(provider, "releases:" + repo.toLowerCase(Locale.US), GitLive.TTL_MS,
            account -> GitApi.releases(account, found.fullName));
        return read == null ? new ArrayList<>() : new ArrayList<>(read);
    }

    @Override public List<FactoryItem> needsYou() {
        if (!live()) return DemoData.needsYou();
        List<FactoryItem> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (GitApi.Overview overview : overviews()) {
            for (Pull pull : overview.review) {
                if (!seen.add("review " + pull.repo + "#" + pull.number)) continue;
                items.add(item("review", "Review " + shortName(pull.repo) + " #" + pull.number,
                    pull.title + (pull.author == null ? "" : " · from " + pull.author), pull.repo, pull.number, pull.updatedAt));
            }
            for (Pull pull : overview.mine) {
                if (pull.checks != Models.CheckStatus.FAILING || !seen.add("failing " + pull.repo + "#" + pull.number)) continue;
                items.add(item("failing", "Checks failing on " + shortName(pull.repo) + " #" + pull.number, pull.title,
                    pull.repo, pull.number, pull.updatedAt));
            }
        }
        items.sort((a, b) -> Long.compare(b.at, a.at));
        return items;
    }

    @Override public List<FactoryItem> activity() {
        if (!live()) return DemoData.activity();
        List<FactoryItem> items = new ArrayList<>();
        for (GitApi.Overview overview : overviews()) {
            for (Pull pull : overview.mine) {
                String kind = pull.checks == Models.CheckStatus.FAILING ? "failing"
                    : pull.checks == Models.CheckStatus.PASSING ? "passed" : "pull";
                String checks = "failing".equals(kind) ? " · checks failing" : "passed".equals(kind) ? " · checks passed" : "";
                items.add(item(kind, pull.title, place(pull.repo, pull.number, pull.updatedAt) + checks, pull.repo, pull.number, pull.updatedAt));
            }
            for (Pull pull : overview.merged) {
                items.add(item("merged", "Merged: " + pull.title, place(pull.repo, pull.number, pull.updatedAt), pull.repo, pull.number, pull.updatedAt));
            }
            for (Issue issue : overview.issues) {
                items.add(item("issue", issue.title, place(issue.repo, issue.number, issue.updatedAt), issue.repo, issue.number, issue.updatedAt));
            }
        }
        items.sort((a, b) -> Long.compare(b.at, a.at));
        return items.size() > 8 ? new ArrayList<>(items.subList(0, 8)) : items;
    }

    private static FactoryItem item(String kind, String title, String detail, String repo, int number, long at) {
        FactoryItem item = new FactoryItem(kind, title, detail, repo, number);
        item.at = at;
        return item;
    }

    /** "hacker-news #42 · 2 h ago". */
    private static String place(String repo, int number, long at) {
        String ago = Copy.ago(at);
        return shortName(repo) + " #" + number + (ago == null ? "" : " · " + ago);
    }

    private static String shortName(String repo) {
        if (repo == null) return "";
        int slash = repo.lastIndexOf('/');
        return slash < 0 ? repo : repo.substring(slash + 1);
    }

    @Override public int factoryBadge() {
        if (live()) return needsYou().size();
        return previews.previewSignedIn() ? DemoData.needsYou().size() : 0;
    }

    // -----------------------------------------------------------------------------------------
    // You and Assistant

    @Override public List<Account> accounts() {
        if (!live()) return previews.previewSignedIn() ? DemoData.accounts() : new ArrayList<>();
        List<Account> result = new ArrayList<>();
        for (hacklet.nirvana.computer.git.Account saved : Accounts.accounts()) {
            Account account = new Account();
            account.preview = false;
            account.provider = saved.provider.label;
            account.login = saved.login;
            account.handle = saved.handle();
            account.name = saved.name == null || saved.name.trim().isEmpty() ? saved.login : saved.name.trim();
            account.initials = initials(account.name);
            account.host = android.net.Uri.parse(saved.provider.webBase).getHost();
            account.scopes = saved.scopes.isEmpty() ? null : android.text.TextUtils.join(", ", saved.scopes);
            account.avatarUrl = saved.avatarUrl;
            account.needsToken = saved.needsSignIn();
            account.primary = result.isEmpty();
            result.add(account);
        }
        return result;
    }

    private static String initials(String name) {
        StringBuilder result = new StringBuilder();
        for (String word : name.split("[\\s._-]+")) {
            if (word.isEmpty()) continue;
            result.appendCodePoint(Character.toUpperCase(word.codePointAt(0)));
            if (result.length() >= 2) break;
        }
        return result.length() == 0 ? "?" : result.toString();
    }

    @Override public boolean signedIn() { return live() || previews.previewSignedIn(); }

    @Override public String deviceCode() { return DemoData.DEVICE_CODE; }

    @Override public List<Draft> drafts() {
        List<Draft> result = storedDrafts();
        if (previews.on()) {
            for (Draft draft : DemoData.drafts()) if (!hiddenDemoDrafts.contains(draft.id)) result.add(draft);
        }
        result.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return result;
    }

    @Override public Draft draft(String id) {
        for (Draft draft : drafts()) if (draft.id.equals(id)) return draft;
        return null;
    }

    @Override public void saveDraft(Draft draft) {
        if (draft.preview) {
            // Editing a sample draft keeps a real copy and hides the sample.
            hiddenDemoDrafts.add(draft.id);
            draft.preview = false;
            draft.id = null;
        }
        if (draft.id == null) draft.id = Long.toString(System.currentTimeMillis(), 36);
        draft.updatedAt = System.currentTimeMillis();
        List<Draft> stored = storedDrafts();
        stored.removeIf(existing -> existing.id.equals(draft.id));
        stored.add(draft);
        writeDrafts(stored);
    }

    @Override public void deleteDraft(String id) {
        hiddenDemoDrafts.add(id);
        List<Draft> stored = storedDrafts();
        stored.removeIf(existing -> existing.id.equals(id));
        writeDrafts(stored);
    }

    private List<Draft> storedDrafts() {
        List<Draft> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(previews.prefs().getString(Previews.KEY_DRAFTS, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json != null && json.optString("id", null) != null) result.add(Draft.fromJson(json));
            }
        } catch (JSONException ignored) { /* Starts over empty. */ }
        return result;
    }

    private void writeDrafts(List<Draft> drafts) {
        JSONArray array = new JSONArray();
        for (Draft draft : drafts) array.put(draft.toJson());
        SharedPreferences.Editor editor = previews.prefs().edit();
        editor.putString(Previews.KEY_DRAFTS, array.toString()).apply();
    }
}
