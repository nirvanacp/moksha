package hacklet.nirvana.computer.settings.data;

import hacklet.nirvana.computer.settings.data.Models.Account;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.AppletRuntime;
import hacklet.nirvana.computer.settings.data.Models.Branch;
import hacklet.nirvana.computer.settings.data.Models.Bucket;
import hacklet.nirvana.computer.settings.data.Models.Category;
import hacklet.nirvana.computer.settings.data.Models.CheckRun;
import hacklet.nirvana.computer.settings.data.Models.CheckState;
import hacklet.nirvana.computer.settings.data.Models.CheckStatus;
import hacklet.nirvana.computer.settings.data.Models.Comment;
import hacklet.nirvana.computer.settings.data.Models.ContextSlot;
import hacklet.nirvana.computer.settings.data.Models.DiagnosticCheck;
import hacklet.nirvana.computer.settings.data.Models.Draft;
import hacklet.nirvana.computer.settings.data.Models.FactoryItem;
import hacklet.nirvana.computer.settings.data.Models.FailedInput;
import hacklet.nirvana.computer.settings.data.Models.Issue;
import hacklet.nirvana.computer.settings.data.Models.Level;
import hacklet.nirvana.computer.settings.data.Models.Library;
import hacklet.nirvana.computer.settings.data.Models.LogLine;
import hacklet.nirvana.computer.settings.data.Models.Pull;
import hacklet.nirvana.computer.settings.data.Models.Release;
import hacklet.nirvana.computer.settings.data.Models.Repo;
import hacklet.nirvana.computer.settings.data.Models.RuntimeInfo;
import hacklet.nirvana.computer.settings.data.Models.Servelet;
import hacklet.nirvana.computer.settings.data.Models.ServeletMember;
import hacklet.nirvana.computer.settings.data.Models.StorageBreakdown;
import hacklet.nirvana.computer.settings.data.Models.Update;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * The sample content of the mockups, for every value Moksha doesn't report yet. Every value it
 * returns is marked preview. Each call returns fresh objects, so callers may change them.
 *
 * <p>Installed applets get their preview extras from the sample applet with the same id (or the
 * same name); an applet with no sample twin gets neutral extras ({@link #fillExtras}).
 */
public final class DemoData {
    private DemoData() {}

    static final long KB = 1024, MB = 1024 * 1024;

    static long mb(double megabytes) { return Math.round(megabytes * MB); }

    // -----------------------------------------------------------------------------------------
    // Account

    public static final String NAME = "Sam Okafor", HANDLE = "samokafor", DEVICE_CODE = "WDJB-MJHT";

    public static List<Account> accounts() {
        Account github = new Account();
        github.provider = "GitHub"; github.handle = "@samokafor"; github.name = NAME; github.initials = "SO";
        github.host = "github.com"; github.scopes = "repo, read:org"; github.primary = true;
        Account gitlab = new Account();
        gitlab.provider = "GitLab"; gitlab.handle = "@sokafor"; gitlab.name = NAME; gitlab.initials = "SO";
        gitlab.host = "gitlab.com"; gitlab.scopes = "api";
        return new ArrayList<>(Arrays.asList(github, gitlab));
    }

    // -----------------------------------------------------------------------------------------
    // Applets

    /** The six sample applets, whole-preview, as the Applets mockups show them. */
    public static List<Applet> applets() {
        List<Applet> list = new ArrayList<>();
        Applet hn = applet("hn-bookmarks", "Hacker News", "#FF6600", "0.4.0", "nirvana-applets/hacker-news", "github",
            "Read Hacker News, vote and keep saved stories in folders.", 12.6, "news.ycombinator.com", "hn.algolia.com");
        hn.lastUsed = "4 min ago"; hn.verified = true; hn.openIssues = 3; hn.openPulls = 2;
        hn.localServices.add("bookmarks"); hn.storage = true; hn.update = update("hn-bookmarks");
        list.add(hn);
        Applet x = applet("x-bookmarks", "X", "#111111", "0.3.2", "nirvana-applets/xlet", "github",
            "Your X bookmarks and timeline, without the noise.", 48.2, "x.com");
        x.lastUsed = "1 h ago"; x.verified = true; x.openIssues = 2; x.openPulls = 1;
        x.localServices.add("bookmarks"); x.storage = true; x.update = update("x-bookmarks");
        list.add(x);
        Applet instagram = applet("instagram", "Instagram", "#E1306C", "0.2.0", "nirvana-applets/instagram", "github",
            "Saved posts and stories from the people you follow.", 71.5, "instagram.com");
        instagram.lastUsed = "Yesterday"; instagram.update = update("instagram");
        list.add(instagram);
        Applet spotify = applet("spotify", "Spotify", "#1DB954", "dev", "samokafor/spotify-applet", "dev",
            "What's playing, your queue and saved albums.", 33.0, "open.spotify.com");
        spotify.channel = "Branch feature/now-playing @ 3f9c2e1"; spotify.channelPreview = true; spotify.lastUsed = "2 days ago";
        list.add(spotify);
        Applet discord = applet("discord", "Discord", "#5865F2", "0.1.1", "nirvana-applets/discord", "github",
            "Mentions and direct messages across your servers.", 14.9, "discord.com");
        discord.needsSignIn = true; discord.lastUsed = "5 days ago";
        list.add(discord);
        Applet reddit = applet("reddit-notes", "Reddit Notes", "#FF4500", "0.1.0-beta.2", "samokafor/my-applets", "github",
            "Attach private notes to Reddit threads and comments.", 3.8, "reddit.com");
        reddit.channel = "Pre-release"; reddit.channelPreview = true; reddit.path = "applets/reddit-notes";
        reddit.localServices.add("notes"); reddit.storage = true; reddit.lastUsed = "3 days ago"; reddit.openIssues = 1; reddit.openPulls = 1;
        list.add(reddit);
        return list;
    }

    private static Applet applet(String id, String name, String accent, String version, String repository, String kind,
                                 String description, double megabytes, String... hosts) {
        Applet applet = new Applet();
        applet.preview = true;
        applet.id = id; applet.name = name; applet.accent = accent; applet.version = version;
        applet.repository = repository; applet.sourceKind = kind; applet.source = repository; applet.publisher = repository.split("/")[0];
        applet.description = description; applet.sizeBytes = mb(megabytes);
        for (String host : hosts) applet.origins.add("https://" + host);
        applet.channel = Copy.channel(kind);
        applet.installedAt = System.currentTimeMillis() - 12L * 24 * 60 * 60 * 1000;
        applet.bundleSha256 = "9c1e2b7d04aa61f3e5b8c0d29f7e13a64b5d8c2e0f9a1b3c7d6e5f4a3b2c1d4a7f";
        return applet;
    }

    /** The sample twin of an installed applet, by id, then by name; null when none. */
    public static Applet twin(Applet applet) {
        for (Applet sample : applets()) if (sample.id.equals(applet.id)) return sample;
        for (Applet sample : applets()) if (sample.name.equalsIgnoreCase(applet.name)) return sample;
        return null;
    }

    /** Fills an installed applet's preview extras (description, size, last used, issues and so on). */
    public static void fillExtras(Applet applet) {
        Applet sample = twin(applet);
        applet.extrasPreview = true;
        if (sample != null) {
            applet.description = sample.description;
            applet.sizeBytes = sample.sizeBytes;
            applet.lastUsed = sample.lastUsed;
            applet.needsSignIn = sample.needsSignIn;
            applet.verified = sample.verified;
            applet.openIssues = sample.openIssues;
            applet.openPulls = sample.openPulls;
        } else {
            applet.description = "An applet for " + (applet.origins.isEmpty() ? "your websites" : Copy.host(applet.origins.get(0))) + ".";
            applet.sizeBytes = mb(8.4);
            applet.lastUsed = "Today";
        }
        if (applet.update != null && applet.update.notes == null) {
            Update notes = sample == null ? null : update(sample.id);
            applet.update.notes = notes != null && notes.notes != null ? notes.notes : "- Fixes and small improvements";
            if (notes != null) applet.update.impact = notes.impact;
        }
    }

    /** The sample update of a sample applet, or null. */
    public static Update update(String appletId) {
        Update update = new Update();
        switch (appletId) {
            case "hn-bookmarks":
                update.version = "0.5.0";
                update.notes = "- Saved folders sync with the bookmarks servelet\n"
                    + "- Three themes: Paper, Dusk and High contrast\n"
                    + "- Faster taps on long comment threads";
                update.impact = "Moves bookmarks to schema step 6. X shares this database and keeps working.";
                return update;
            case "x-bookmarks":
                update.version = "0.3.3";
                update.notes = "- Keeps bookmarks working with schema step 6.";
                return update;
            case "instagram":
                update.version = "0.2.1";
                update.withdrawn = true;
                update.notes = "- Withdrawn by the publisher: stories failed to load on some phones.";
                return update;
            default:
                return null;
        }
    }

    /** Add applet's Featured rows: {name, description, repository, accent}. */
    public static List<String[]> featured() {
        List<String[]> rows = new ArrayList<>();
        for (Applet applet : applets()) rows.add(new String[] {applet.name, applet.description, applet.repository, applet.accent});
        return rows;
    }

    // -----------------------------------------------------------------------------------------
    // Runtime

    /** What an applet is doing now. Hacker News is the full sample; others are idle. */
    public static AppletRuntime runtime(String appletId, String name) {
        AppletRuntime runtime = new AppletRuntime();
        runtime.engine = "x-bookmarks".equals(appletId) ? "GeckoView" : "WebView";
        if (!"hn-bookmarks".equals(appletId)) {
            runtime.running = false;
            runtime.state = "Not running";
            runtime.detail = "Starts when you open " + (name == null ? "the applet" : name);
            return runtime;
        }
        runtime.running = true;
        runtime.state = "Running";
        runtime.detail = "Opened 4 min ago";
        runtime.memoryBytes = mb(61);
        ContextSlot primary = new ContextSlot();
        primary.name = "primary"; primary.url = "news.ycombinator.com/item?id=4213…"; primary.document = "Document #37 ready"; primary.ready = true;
        runtime.contexts.add(primary);
        runtime.contextsDeclared = 1;
        runtime.watches = 3;
        runtime.lastSnapshot = "1.2 s ago";
        runtime.inputsToday = 41;
        FailedInput failed = new FailedInput();
        failed.input = "click on upvote"; failed.target = "item 42130871"; failed.time = "09:12"; failed.code = "NOT_FOUND";
        runtime.failedInputs.add(failed);
        runtime.pendingRequests = 2;
        runtime.largestDocument = 9 * KB;
        return runtime;
    }

    // -----------------------------------------------------------------------------------------
    // Storage

    /** The phone-wide breakdown: per applet, shared parts and by kind. */
    public static StorageBreakdown storage(List<Applet> applets) {
        StorageBreakdown storage = new StorageBreakdown();
        long total = 0;
        for (Applet applet : applets) {
            Bucket bucket = new Bucket(applet.name, applet.version, applet.sizeBytes < 0 ? mb(8.4) : applet.sizeBytes);
            bucket.appletId = applet.id;
            storage.buckets.add(bucket);
            total += bucket.bytes;
        }
        storage.buckets.sort((a, b) -> Long.compare(b.bytes, a.bytes));
        storage.shared.add(new Bucket("Servelet databases", "bookmarks, notes", mb(2.8)));
        storage.shared.add(new Bucket("Moksha runtime", "Engines and shared code", mb(22)));
        total += mb(2.8) + mb(22);
        storage.kinds.add(new Bucket("Website data", "Cookies and site storage", mb(121)));
        storage.kinds.add(new Bucket("Saved feeds cache", "Rebuilt when you open an applet", mb(38)));
        storage.kinds.add(new Bucket("App files", "Applet code and images", mb(20.9)));
        storage.kinds.add(new Bucket("Stored documents", "Your saved items and settings", mb(4.1)));
        storage.totalBytes = applets.isEmpty() ? mb(184) : total;
        storage.cacheBytes = mb(52);
        storage.caption = "21 GB free on this phone";
        return storage;
    }

    /** One applet's breakdown. Hacker News is the full sample; others are scaled from their size. */
    public static StorageBreakdown storage(String appletId, long sizeBytes) {
        StorageBreakdown storage = new StorageBreakdown();
        if ("hn-bookmarks".equals(appletId) || sizeBytes < 0) {
            storage.buckets.add(new Bucket("Saved feeds cache", "Rebuilt when you open the applet", mb(6.7)));
            storage.buckets.add(new Bucket("App files", "Code, icons and fonts", mb(3.1)));
            storage.buckets.add(new Bucket("Website data", "Cookies and site storage", mb(2.4)));
            storage.buckets.add(new Bucket("Stored documents", "Your saved items and settings", mb(0.4)));
            storage.documents.add(new String[] {"saved", "214 records"});
            storage.documents.add(new String[] {"scroll", "12 records"});
            storage.documents.add(new String[] {"prefs", "3 records"});
            storage.servelet = new Bucket("Servelet share", "bookmarks · namespace hn", mb(1.2));
            storage.totalBytes = mb(12.6);
            storage.cacheBytes = mb(6.7);
            return storage;
        }
        storage.buckets.add(new Bucket("Website data", "Cookies and site storage", sizeBytes * 55 / 100));
        storage.buckets.add(new Bucket("Saved feeds cache", "Rebuilt when you open the applet", sizeBytes * 25 / 100));
        storage.buckets.add(new Bucket("App files", "Code, icons and fonts", sizeBytes * 17 / 100));
        storage.buckets.add(new Bucket("Stored documents", "Your saved items and settings", sizeBytes * 3 / 100));
        storage.documents.add(new String[] {"prefs", "3 records"});
        storage.totalBytes = sizeBytes;
        storage.cacheBytes = sizeBytes * 25 / 100;
        return storage;
    }

    // -----------------------------------------------------------------------------------------
    // Servelets

    /** Fills a wired servelet's preview fields. {@code bookmarks} and {@code notes} are the full samples. */
    public static void fillServelet(Servelet servelet) {
        servelet.extrasPreview = true;
        if ("bookmarks".equals(servelet.id)) {
            servelet.name = "Bookmarks";
            servelet.stack = "Go · SQLite · WebAssembly";
            servelet.running = true; servelet.state = "Running"; servelet.startedAgo = "Started 3 min ago";
            servelet.health = "OK · 12 ms";
            servelet.schema = 6; servelet.sizeBytes = mb(2.4);
            servelet.buildSha = "9c1e…4a7f"; servelet.sourceRepo = "nirvana-applets/bookmark-servelet"; servelet.sourceCommit = "7d2a91c";
            servelet.requestsToday = 1284; servelet.errorsToday = 2; servelet.p95Ms = 38;
            servelet.memoryBytes = mb(21);
        } else if ("notes".equals(servelet.id)) {
            servelet.name = "Notes";
            servelet.stack = "Go · SQLite · WebAssembly";
            servelet.running = false; servelet.state = "Stopped"; servelet.startedAgo = "Starts when an applet needs it";
            servelet.health = "Not running";
            servelet.schema = 2; servelet.sizeBytes = 380 * KB;
            servelet.buildSha = "41b0…e93c"; servelet.sourceRepo = "samokafor/my-applets"; servelet.sourceCommit = "a81f4d0";
        } else {
            if (servelet.name == null) servelet.name = capitalize(servelet.id);
            servelet.stack = "Go · SQLite · WebAssembly";
            servelet.running = false; servelet.state = "Stopped"; servelet.startedAgo = "Starts when an applet needs it";
            servelet.health = "Not running";
            servelet.schema = 1; servelet.sizeBytes = 120 * KB;
        }
        for (ServeletMember member : servelet.members) {
            if ("hn-bookmarks".equals(member.appletId)) { member.namespace = "hn"; member.items = 214; member.sizeBytes = mb(1.2); }
            else if ("x-bookmarks".equals(member.appletId)) { member.namespace = "x:samokafor"; member.items = 96; member.sizeBytes = mb(1.1); }
            else { member.namespace = member.appletId; member.items = 12; member.sizeBytes = 64 * KB; }
            servelet.libraries.add(new Library(member.namespace, member.appletId, member.name));
        }
    }

    /** The sample servelets, built from the sample applets. */
    public static List<Servelet> servelets() {
        List<Servelet> list = new ArrayList<>();
        for (String id : new String[] {"bookmarks", "notes"}) {
            Servelet servelet = new Servelet();
            servelet.id = id;
            servelet.preview = true;
            for (Applet applet : applets()) {
                if (!applet.localServices.contains(id)) continue;
                ServeletMember member = new ServeletMember();
                member.appletId = applet.id; member.name = applet.name; member.accent = applet.accent;
                servelet.members.add(member);
            }
            fillServelet(servelet);
            list.add(servelet);
        }
        return list;
    }

    // -----------------------------------------------------------------------------------------
    // Logs and diagnostics

    /** Sample detailed-log lines of Hacker News, newest first. */
    public static List<LogLine> logs(String appletId, String appletName) {
        List<LogLine> lines = new ArrayList<>();
        long base = today(14, 2, 11);
        lines.add(line(base, appletId, appletName, "client", "INPUT", Level.ERROR, Category.APPLET_UI, "vote → NOT_FOUND #up_42135", "NOT_FOUND"));
        lines.add(line(base - 800, appletId, appletName, "page:primary", "SNAPSHOT", Level.INFO, Category.PAGE, "item ready · 38 records · 22 KB", null));
        lines.add(line(base - 1900, appletId, appletName, "client", "NAV", Level.INFO, Category.APPLET_UI, "route item ← /item?id=42135", null));
        lines.add(line(base - 2600, appletId, appletName, "service.bookmarks", "SERVELET", Level.INFO, Category.SERVELET, "GET /v1/namespaces/hn/items 200 · 14 ms", null));
        lines.add(line(base - 4100, appletId, appletName, "host", "HOST", Level.INFO, Category.RUNTIME, "document primary/36 retired", null));
        lines.add(line(base - 254000, appletId, appletName, "service.bookmarks", "SERVELET", Level.ERROR, Category.SERVELET, "PUT /v1/namespaces/hn/folders/7 → SERVICE_FAILURE", "SERVICE_FAILURE"));
        lines.add(line(base - 260000, appletId, appletName, "page:primary", "CONSOLE", Level.WARNING, Category.PAGE, "warn · Unrecognized feature: 'interest-cohort'", null));
        lines.add(line(base - 300000, appletId, appletName, "page:primary", "SNAPSHOT", Level.INFO, Category.PAGE, "front ready · 30 records · 18 KB", null));
        lines.add(line(base - 302000, appletId, appletName, "service.bookmarks", "SERVELET", Level.INFO, Category.SERVELET, "bookmarks started · migrate step 6 · 41 ms", null));
        for (LogLine line : lines) {
            line.preview = true;
            line.documentId = appletId + "/context:primary/37";
        }
        return lines;
    }

    /** Recent problems across applets (the always-on ring). */
    public static List<LogLine> recentProblems() {
        List<LogLine> lines = new ArrayList<>();
        LogLine upvote = line(today(14, 2, 0), "hn-bookmarks", "Hacker News", "client", "INPUT", Level.ERROR, Category.APPLET_UI,
            "vote → NOT_FOUND #up_42135", "NOT_FOUND");
        upvote.title = "Upvote failed";
        lines.add(upvote);
        LogLine sync = line(today(13, 57, 0), "hn-bookmarks", "bookmarks", "service.bookmarks", "SERVELET", Level.ERROR, Category.SERVELET,
            "PUT /v1/namespaces/hn/folders/7 → SERVICE_FAILURE", "SERVICE_FAILURE");
        sync.title = "Folder sync failed";
        lines.add(sync);
        LogLine signedOut = line(today(9, 14, 0), "discord", "Discord", "shell", "HOST", Level.WARNING, Category.ANDROID,
            "discord.com cookies expired", null);
        signedOut.title = "Signed out of discord.com";
        lines.add(signedOut);
        for (LogLine line : lines) line.preview = true;
        return lines;
    }

    private static LogLine line(long time, String appletId, String appletName, String src, String type, Level level, Category category,
                                String message, String code) {
        LogLine line = new LogLine();
        line.time = time; line.appletId = appletId; line.appletName = appletName; line.src = src; line.type = type;
        line.event = type.toLowerCase(Locale.US); line.level = level; line.category = category; line.message = message; line.code = code;
        line.json = "{\"t\":" + time + ",\"src\":\"" + src + "\",\"ev\":\"" + line.event + "\",\"d\":{\"msg\":\"" + message.replace("\"", "\\\"") + "\""
            + (code == null ? "" : ",\"code\":\"" + code + "\"") + "}}";
        return line;
    }

    private static long today(int hour, int minute, int second) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, hour); calendar.set(Calendar.MINUTE, minute); calendar.set(Calendar.SECOND, second);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    /** The Diagnostics checks Moksha can't run yet. */
    public static List<DiagnosticCheck> diagnostics() {
        List<DiagnosticCheck> checks = new ArrayList<>();
        checks.add(new DiagnosticCheck("servelets", "Servelet health", "bookmarks answered in 12 ms · notes stopped", "OK", CheckState.OK, true));
        checks.add(new DiagnosticCheck("pending", "Pending requests", "Nothing waiting", "0", CheckState.OK, true));
        checks.add(new DiagnosticCheck("crash", "Last crash", "No crashes recorded", "None", CheckState.OK, true));
        return checks;
    }

    /** Fills the preview fields of the runtime info. */
    public static void fillRuntimeInfo(RuntimeInfo info) {
        info.extrasPreview = true;
        info.manifestSchema = "6";
        info.bundleFormat = "2";
        info.documentProtocol = "1";
        info.sdkVersion = "0.0.0";
        info.serveletAbi = "1";
        info.limits.add(new String[] {"Contexts per applet", "No limit, 3 advised"});
        info.limits.add(new String[] {"Document size", "32 KB"});
        info.limits.add(new String[] {"Servelet request", "256 KiB / 5 s"});
        info.limits.add(new String[] {"Servelet memory", "256 MiB"});
        info.serveletInstances = 1;
        info.queuedRequests = 0;
    }

    // -----------------------------------------------------------------------------------------
    // Factory

    public static List<Repo> repos() {
        List<Repo> list = new ArrayList<>();
        Repo hn = repo("nirvana-applets/hacker-news", "Applet", "Hacker News reader with saved folders", 2, 3, 38);
        hn.defaultBranch = "develop"; hn.releaseBranch = "main"; hn.visibility = "Public";
        hn.appletNames.add("Hacker News");
        hn.branches.add(new Branch("develop", "7d2a91c · 2 h ago", true, true));
        hn.branches.add(new Branch("feature/folders", "c41e0b2 · 2 h ago", false, true));
        hn.branches.add(new Branch("main", "b19f3aa · 9 days ago", false, true));
        Release next = new Release("v0.5.0", "Ready to publish · verified", true);
        hn.releases.add(next);
        hn.releases.add(new Release("v0.4.0", "Published 9 days ago · verified", true));
        CheckRun check = new CheckRun("hacklet-check", "develop · 7d2a91c", CheckStatus.PASSING);
        check.duration = "1m 48s";
        hn.checks.add(check);
        hn.checks.add(new CheckRun("hacklet-release", "v0.4.0 · ok", CheckStatus.PASSING));
        hn.serveletRefs.add(new String[] {"bookmarks", "From nirvana-applets/bookmark-servelet @ 7d2a91c"});
        list.add(hn);

        Repo xlet = repo("nirvana-applets/xlet", "Applet", "X bookmarks and timeline", 1, 2, 21);
        xlet.appletNames.add("X");
        xlet.branches.add(new Branch("develop", "e02c7f1 · 1 day ago", true, true));
        xlet.releases.add(new Release("v0.3.3", "Ready to publish · verified", true));
        list.add(xlet);

        Repo mine = repo("samokafor/my-applets", "Multi-applet", "notes and reddit-notes", 1, 1, 2);
        mine.visibility = "Private";
        mine.appletNames.addAll(Arrays.asList("notes", "reddit-notes"));
        mine.servelets = 1;
        mine.branches.add(new Branch("develop", "a81f4d0 · 3 days ago", true, true));
        Release beta = new Release("v0.1.0-beta.2", "Pre-release · verified", true);
        beta.prerelease = true;
        mine.releases.add(beta);
        list.add(mine);

        Repo servelet = repo("nirvana-applets/bookmark-servelet", "Servelet", "Shared bookmarks database", 0, 1, 12);
        servelet.servelets = 1;
        servelet.branches.add(new Branch("develop", "7d2a91c · 2 h ago", true, true));
        list.add(servelet);
        return list;
    }

    private static Repo repo(String fullName, String kind, String summary, int pulls, int issues, int stars) {
        Repo repo = new Repo();
        repo.preview = true;
        repo.fullName = fullName; repo.kind = kind; repo.summary = summary;
        repo.openPulls = pulls; repo.openIssues = issues; repo.stars = stars;
        repo.defaultBranch = "develop"; repo.releaseBranch = "main"; repo.visibility = "Public";
        return repo;
    }

    /** Fills a wired repository's preview fields from its sample twin, or neutral values. */
    public static void fillRepo(Repo repo) {
        repo.extrasPreview = true;
        for (Repo sample : repos()) {
            if (!sample.fullName.equalsIgnoreCase(repo.fullName)) continue;
            repo.kind = sample.kind; repo.summary = sample.summary; repo.defaultBranch = sample.defaultBranch;
            repo.releaseBranch = sample.releaseBranch; repo.visibility = sample.visibility;
            repo.openPulls = sample.openPulls; repo.openIssues = sample.openIssues; repo.stars = sample.stars; repo.servelets = sample.servelets;
            repo.appletNames = sample.appletNames; repo.branches = sample.branches; repo.releases = sample.releases;
            repo.checks = sample.checks; repo.serveletRefs = sample.serveletRefs;
            return;
        }
        repo.kind = "Applet"; repo.defaultBranch = "develop"; repo.releaseBranch = "main"; repo.visibility = "Public";
        repo.branches.add(new Branch("develop", "Latest commit", true, true));
    }

    public static List<Pull> pulls() {
        List<Pull> list = new ArrayList<>();
        Pull folders = pull("nirvana-applets/hacker-news", 42, "Saved: folders sync with servelet", "feature/folders", "develop", CheckStatus.PASSING);
        folders.ago = "2 h ago"; folders.comments = 1; folders.meta = "feature/folders → develop · 2 h ago · 1 comment";
        folders.files = 12; folders.additions = 418; folders.deletions = 96; folders.fromReport = false;
        folders.body = "Saved folders now live in the **bookmarks** servelet, so they sync with X.\n\n- Adds schema step 6 with a `folders` table\n- Moves existing folders on first open";
        CheckRun check = new CheckRun("hacklet-check", "Bundle, manifest and size", CheckStatus.PASSING);
        check.duration = "1m 52s";
        folders.checkRuns.add(check);
        folders.checkRuns.add(new CheckRun("publish --verify", "Reproducible build matches", CheckStatus.PASSING));
        folders.checkRuns.add(new CheckRun("servelet check", "24/24 tests", CheckStatus.PASSING));
        folders.changes.add(new String[] {"applet.json", "No new origins"});
        folders.changes.add(new String[] {"Servelet schema", "Step 6 added · folders table"});
        folders.changes.add(new String[] {"Files", "12 changed · +418 −96"});
        folders.commentList.add(new Comment("claude-agent", true, "2 h ago",
            "Opened from your request in Assistant. The migration keeps existing saved stories in an \"Unsorted\" folder."));
        folders.commentList.add(new Comment("samokafor", false, "1 h ago", "Looks right. I'll try the build on my phone."));
        list.add(folders);

        Pull ask = pull("nirvana-applets/hacker-news", 43, "Feed: fix comment count on Ask HN", "fix/ask-hn-comments", "develop", CheckStatus.FAILING);
        ask.ago = "5 h ago"; ask.meta = "fix/ask-hn-comments → develop · 5 h ago"; ask.files = 2; ask.additions = 14; ask.deletions = 3;
        ask.fromReport = true; ask.hasBuild = false;
        ask.body = "Fixes #57's sibling: Ask HN items count comments from the wrong element.";
        CheckRun failing = new CheckRun("hacklet-check", "Snapshot test failed: ask-item", CheckStatus.FAILING);
        failing.duration = "1m 31s";
        ask.checkRuns.add(failing);
        ask.changes.add(new String[] {"applet.json", "No changes"});
        ask.changes.add(new String[] {"Files", "2 changed · +14 −3"});
        list.add(ask);

        Pull release = pull("nirvana-applets/hacker-news", 44, "Release hacker-news v0.5.0", "develop", "main", CheckStatus.PASSING);
        release.release = true; release.ago = "1 h ago"; release.meta = "develop → main · release · 1 h ago";
        release.files = 31; release.additions = 1204; release.deletions = 377;
        release.body = "- Saved folders sync with the bookmarks servelet\n- Three themes: Paper, Dusk and High contrast\n- Faster taps on long comment threads";
        release.checkRuns.add(new CheckRun("hacklet-release", "Signed bundle ready", CheckStatus.PASSING));
        release.changes.add(new String[] {"applet.json", "Version 0.4.0 → 0.5.0"});
        list.add(release);

        Pull export = pull("samokafor/my-applets", 7, "notes: export a notebook to Markdown", "feature/export", "develop", CheckStatus.RUNNING);
        export.ago = "20 min ago"; export.meta = "feature/export → develop · 20 min ago"; export.files = 4; export.additions = 92; export.deletions = 8;
        export.checkRuns.add(new CheckRun("hacklet-check", "Running", CheckStatus.RUNNING));
        list.add(export);

        Pull media = pull("nirvana-applets/xlet", 18, "Media paging", "feature/media-paging", "develop", CheckStatus.PASSING);
        media.author = "dvasquez"; media.ago = "1 day ago"; media.meta = "dvasquez wants your review · 1 day ago"; media.files = 6; media.additions = 210; media.deletions = 44;
        list.add(media);
        return list;
    }

    private static Pull pull(String repo, int number, String title, String branch, String base, CheckStatus checks) {
        Pull pull = new Pull();
        pull.repo = repo; pull.number = number; pull.title = title; pull.branch = branch; pull.base = base; pull.checks = checks;
        pull.author = "samokafor";
        return pull;
    }

    public static List<Issue> issues() {
        List<Issue> list = new ArrayList<>();
        Issue upvote = issue("nirvana-applets/hacker-news", 57, "Upvote fails with NOT_FOUND on item pages", "bug", "needs-repro");
        upvote.fromAssistant = true; upvote.ago = "40 min ago"; upvote.meta = "Opened from Assistant · 40 min ago"; upvote.linkedPull = 43;
        upvote.body = "**Summary**\nTapping upvote on an item page does nothing and the log shows NOT_FOUND.\n\n"
            + "**Steps**\n1. Open any story\n2. Tap the upvote arrow\n\n"
            + "**Expected**\nThe story is upvoted.\n\n**Actual**\nNothing happens. Hacker News · NOT_FOUND at 14:02.";
        upvote.environment.add(new String[] {"Applet", "hn-bookmarks 0.4.0"});
        upvote.environment.add(new String[] {"Moksha", "0.4.0"});
        upvote.environment.add(new String[] {"WebView", "156"});
        upvote.environment.add(new String[] {"Device", "Pixel 8"});
        upvote.environment.add(new String[] {"Android", "15"});
        upvote.attachments.add(new String[] {"logs-hn-1402.zip", "340 KB"});
        upvote.attachments.add(new String[] {"screenshot.png", "212 KB"});
        upvote.comments = 1;
        upvote.commentList.add(new Comment("claude-agent", true, "30 min ago", "The vote link's id changed on item pages. #43 points the selector at the new one."));
        list.add(upvote);

        Issue dark = issue("nirvana-applets/hacker-news", 55, "Add dark mode to Saved", "enhancement");
        dark.ago = "3 days ago"; dark.meta = "Opened 3 days ago"; dark.body = "Saved ignores the Dusk theme.";
        list.add(dark);

        Issue scroll = issue("nirvana-applets/hacker-news", 51, "Search results lose scroll position", "bug", "needs-repro");
        scroll.ago = "1 week ago"; scroll.meta = "Opened 1 week ago"; scroll.body = "Going back from a story scrolls search results to the top.";
        list.add(scroll);

        Issue poster = issue("nirvana-applets/xlet", 31, "Bookmarked videos show a blank poster", "bug");
        poster.ago = "2 days ago"; poster.meta = "Opened 2 days ago"; poster.body = "Video bookmarks have no poster image.";
        list.add(poster);

        Issue comment = issue("samokafor/my-applets", 12, "reddit-notes: attach a note to a comment", "enhancement");
        comment.ago = "4 days ago"; comment.meta = "Opened 4 days ago"; comment.body = "Notes attach only to threads today.";
        list.add(comment);

        Issue servelet = issue("nirvana-applets/bookmark-servelet", 9, "Compact the database after large deletes", "enhancement");
        servelet.ago = "2 weeks ago"; servelet.meta = "Opened 2 weeks ago";
        list.add(servelet);
        return list;
    }

    private static Issue issue(String repo, int number, String title, String... labels) {
        Issue issue = new Issue();
        issue.repo = repo; issue.number = number; issue.title = title; issue.author = "samokafor";
        issue.labels.addAll(Arrays.asList(labels));
        return issue;
    }

    public static List<FactoryItem> needsYou() {
        List<FactoryItem> items = new ArrayList<>();
        items.add(new FactoryItem("failing", "Checks failing on #43", "Feed: fix comment count on Ask HN", "nirvana-applets/hacker-news", 43));
        items.add(new FactoryItem("review", "Review xlet #18", "Media paging · from dvasquez", "nirvana-applets/xlet", 18));
        items.add(new FactoryItem("release", "Release v0.5.0 is ready", "hacker-news · checks passed", "nirvana-applets/hacker-news", 44));
        return items;
    }

    public static List<FactoryItem> activity() {
        List<FactoryItem> items = new ArrayList<>();
        items.add(new FactoryItem("passed", "hacklet-check passed on develop", "hacker-news · 7d2a91c · 2 h ago", "nirvana-applets/hacker-news", 0));
        items.add(new FactoryItem("merged", "Merged #41 \"Saved: swipe to remove\"", "hacker-news · 5 h ago", "nirvana-applets/hacker-news", 41));
        items.add(new FactoryItem("issue", "New issue #57 from Assistant", "Upvote fails with NOT_FOUND on item pages", "nirvana-applets/hacker-news", 57));
        return items;
    }

    /** Factory home stats: {number, label}. */
    public static String[][] factoryStats() {
        return new String[][] {{"4", "Pull requests"}, {"9", "Issues"}, {"2", "Failing"}, {"1", "Release"}};
    }

    // -----------------------------------------------------------------------------------------
    // Assistant

    public static List<Draft> drafts() {
        List<Draft> list = new ArrayList<>();
        Draft upvote = new Draft();
        upvote.id = "demo-upvote"; upvote.kind = "bug"; upvote.title = "Upvote fails on item pages";
        upvote.repo = "nirvana-applets/hacker-news"; upvote.appletId = "hn-bookmarks";
        upvote.happened = "Tapping upvote on a story does nothing."; upvote.steps = "Open a story, tap the arrow."; upvote.expected = "The story is upvoted.";
        upvote.updatedAt = System.currentTimeMillis() - 40L * 60 * 1000; upvote.preview = true;
        list.add(upvote);
        Draft weekly = new Draft();
        weekly.id = "demo-weekly"; weekly.kind = "feature"; weekly.title = "Saved stories grouped by week";
        weekly.repo = "nirvana-applets/hacker-news"; weekly.appletId = "hn-bookmarks";
        weekly.happened = "Group saved stories under week headings."; weekly.updatedAt = System.currentTimeMillis() - 26L * 60 * 60 * 1000; weekly.preview = true;
        list.add(weekly);
        return list;
    }

    /** (P) The canned AI-drafting exchange: the user's words and the assistant's draft. */
    public static String[] aiDraft(String appletName, boolean feature) {
        if (feature) {
            return new String[] {"I want saved stories grouped by week",
                "Here's a draft for " + appletName + ": \"Group Saved stories by week\". As a reader, I want my saved stories grouped under week "
                    + "headings, so I can find what I saved around a given time. Acceptance: headings like \"This week\", newest first; "
                    + "the home feed is unchanged."};
        }
        return new String[] {"Upvoting on a story page does nothing",
            "I found an input failure in the logs: vote → NOT_FOUND at 14:02. I've drafted \"Upvote fails with NOT_FOUND on item pages\" for "
                + appletName + ", with the steps and the log lines attached."};
    }

    static String capitalize(String text) {
        if (text == null || text.isEmpty()) return text;
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
