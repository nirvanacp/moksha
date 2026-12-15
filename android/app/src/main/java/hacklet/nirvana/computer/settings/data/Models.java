package hacklet.nirvana.computer.settings.data;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/**
 * The plain values screens read through {@link Data}. Fields are public and mutable so
 * {@link HostData} and {@link DemoData} can fill them; screens only read them.
 *
 * <p>{@code preview} marks a value that comes from {@link DemoData} rather than from Moksha.
 * On a class it marks the whole value; a class that mixes wired and preview fields says which
 * fields are preview in its Javadoc. A screen shows a preview value only when
 * {@link Previews#show(boolean)} allows it.
 */
public final class Models {
    private Models() {}

    /** Size not known: render as "—" or hide. */
    public static final long UNKNOWN = -1;

    // -----------------------------------------------------------------------------------------
    // Applets

    /**
     * An installed applet. Wired from the host's launcher entry: id, name, accent, icon, version,
     * source, sourceKind, repository, path, publisher, origins, services, localServices, storage,
     * installedAt, bundleSha256, incompatible, mismatches, notificationsDeclared, update, privateRepo,
     * updateProblem and entry.
     * Preview (see {@code extrasPreview}): description, sizeBytes, lastUsed, needsSignIn,
     * verified, openIssues, openPulls and the prerelease, branch and PR channels.
     */
    public static final class Applet {
        public String id, name, accent, icon, version, source, sourceKind, repository, path, publisher, bundleSha256;
        public List<String> origins = new ArrayList<>(), services = new ArrayList<>(), localServices = new ArrayList<>();
        /** Mismatch reasons for an incompatible applet, as the host words them. */
        public List<String> mismatches = new ArrayList<>();
        public boolean storage, incompatible, notificationsDeclared;
        /** When the current revision was installed, ms since the epoch, 0 when unknown. */
        public long installedAt;
        /** The offered update, or null. */
        public Update update;
        /** The host's launcher entry as it came, for the flows that need more of it. */
        public JSONObject entry;
        /** The host is erasing this applet's data: it cannot be opened, installed or removed. */
        public boolean erasing;
        /** Installed from a private GitHub or non-public GitLab repository. */
        public boolean privateRepo;
        /** Why the last update check could not check this applet, or null. The installed version keeps working. */
        public String updateProblem;

        /** "Releases", "Pre-release", "Branch …", "PR #n", "Dev build", "File" or "Bundled". */
        public String channel;
        /** Whether {@link #channel} is a preview (pre-release, branch and PR are, until SYS-1). */
        public boolean channelPreview;

        // Preview fields
        public boolean extrasPreview = true;
        public String description, lastUsed;
        public long sizeBytes = UNKNOWN;
        public boolean needsSignIn, verified;
        public int openIssues, openPulls;
        /** Set when the whole applet is sample data (not used for installed applets). */
        public boolean preview;

        public boolean dev() { return "dev".equals(sourceKind); }
        public boolean fromGithub() { return "github".equals(sourceKind); }
        public boolean fromGitlab() { return "gitlab".equals(sourceKind); }
        /** From a GitHub or GitLab repository, so it has versions and update checks. */
        public boolean fromRepository() { return fromGithub() || fromGitlab(); }
        public boolean bundled() { return "bundled".equals(sourceKind); }
        public boolean hasUpdate() { return update != null && (update.version != null || update.withdrawn || update.incompatible != null); }
    }

    /** An update offered for an applet (wired); {@code notes} is preview release-note text. */
    public static final class Update {
        public String version, incompatible;
        public boolean prerelease, withdrawn, gainsStorage;
        public List<String> newOrigins = new ArrayList<>(), newServices = new ArrayList<>();
        /** Preview: release notes as light Markdown, and the servelet impact text (ADD-7). */
        public String notes, impact;

        /** New websites, services or storage the user must look at. */
        public boolean needsReview() { return !newOrigins.isEmpty() || !newServices.isEmpty() || gainsStorage; }

        /** An offered update with nothing new to approve, which "Update all" may install. */
        public boolean plain() { return !withdrawn && version != null && !needsReview(); }
    }

    /** An applet in a repository being added (the multi-applet picker). Wired from the host flow. */
    public static final class Candidate {
        public String appletId, name, accent, version;
        public boolean prerelease, installed, prereleaseOnly;
        public String installedVersion;
        public List<String> origins = new ArrayList<>();
    }

    /** What an applet is doing now (RT-1 to RT-4). All preview until SYS-2. */
    public static final class AppletRuntime {
        public boolean preview = true;
        public boolean running;
        public String state, detail, engine;
        public long memoryBytes = UNKNOWN;
        /** The contexts started so far. Lazy contexts start when first used, so this can be fewer than declared. */
        public List<ContextSlot> contexts = new ArrayList<>();
        /** The contexts the manifest declares; an applet may declare any number. */
        public int contextsDeclared;
        public int watches, inputsToday, pendingRequests, pendingMax = 32;
        public String lastSnapshot;
        public long largestDocument, documentMax = 32 * 1024;
        public List<FailedInput> failedInputs = new ArrayList<>();
    }

    /** One live context: a hidden signed-in session of a website. */
    public static final class ContextSlot {
        public String name, url, document;
        public boolean ready;
    }

    /** A failed page-agent input. */
    public static final class FailedInput {
        public String input, target, code, time;
    }

    /** A storage summary, phone-wide or for one applet. Preview until SYS-4, except {@code totalBytes} when {@code totalWired}. */
    public static final class StorageBreakdown {
        public boolean preview = true;
        public long totalBytes = UNKNOWN;
        public boolean totalWired;
        public String caption;
        /** Per-applet or per-kind parts of the stacked bar, largest first. */
        public List<Bucket> buckets = new ArrayList<>();
        /** Phone-wide only: shared parts (servelet databases, the runtime) and by kind. */
        public List<Bucket> shared = new ArrayList<>(), kinds = new ArrayList<>();
        /** One applet only: stored document keys as {key, "214 records"}. */
        public List<String[]> documents = new ArrayList<>();
        /** One applet only: its share of a shared servelet, or null. */
        public Bucket servelet;
        /** What clearing caches frees, UNKNOWN when unknown. */
        public long cacheBytes = UNKNOWN;
    }

    /** One storage bucket. {@code appletId} is set for a per-applet bucket. */
    public static final class Bucket {
        public String label, detail, appletId;
        public long bytes = UNKNOWN;

        public Bucket() {}

        public Bucket(String label, String detail, long bytes) { this.label = label; this.detail = detail; this.bytes = bytes; }
    }

    // -----------------------------------------------------------------------------------------
    // Servelets

    /**
     * A servelet database. {@code id} and the members' ids and names are wired (from
     * {@code localServices}); everything else is preview until the host reports it.
     */
    public static final class Servelet {
        public String id, name, stack;
        public List<ServeletMember> members = new ArrayList<>();
        // Preview fields
        public boolean extrasPreview = true;
        public boolean running;
        public String state, startedAgo, health, buildSha, sourceRepo, sourceCommit;
        public long sizeBytes = UNKNOWN, memoryBytes = UNKNOWN, memoryMax = 256L * 1024 * 1024;
        public int schema, requestsToday, errorsToday, p95Ms;
        public List<Library> libraries = new ArrayList<>();
        /** Set when the whole servelet is sample data. */
        public boolean preview;

        /** "Hacker News, X". */
        public String memberNames() {
            List<String> names = new ArrayList<>();
            for (ServeletMember member : members) names.add(member.name);
            return String.join(", ", names);
        }
    }

    /** An applet that uses a servelet. Id and name wired; namespace, items, size and build match preview. */
    public static final class ServeletMember {
        public String appletId, name, accent, icon, namespace;
        public int items;
        public long sizeBytes = UNKNOWN;
        public boolean matchesNewest = true;
    }

    /** A library (namespace) in a servelet database and its owner applet. Preview. */
    public static final class Library {
        public String namespace, ownerAppletId, ownerName;

        public Library(String namespace, String ownerAppletId, String ownerName) {
            this.namespace = namespace; this.ownerAppletId = ownerAppletId; this.ownerName = ownerName;
        }
    }

    // -----------------------------------------------------------------------------------------
    // Logs and diagnostics

    public enum Level { ERROR, WARNING, INFO, DEBUG }

    /** Log categories, the filter chips of Logs (PRD 3g). */
    public enum Category {
        APPLET_UI("Applet UI"), PAGE("Page reader"), RUNTIME("Runtime"), ANDROID("Android"),
        SERVELET("Servelet"), NETWORK("Network"), INSTALL("Install & updates");

        public final String label;

        Category(String label) { this.label = label; }
    }

    /**
     * One log line. Wired lines come from the applet's detailed log files; {@code preview} marks
     * the sample lines of Recent problems.
     */
    public static final class LogLine {
        public long time;
        public String appletId, appletName, src, event, message, code, documentId, requestId;
        public Level level = Level.INFO;
        public Category category = Category.RUNTIME;
        /** The type pill: INPUT, SNAPSHOT, NAV, SERVELET, HOST or CONSOLE. */
        public String type;
        /** The line as it was written. */
        public String json;
        /** Recent problems: a short title such as "Upvote failed". */
        public String title;
        public boolean preview;
    }

    /** The detailed log's state for one applet: on, its days left, and whether files exist. Wired. */
    public static final class LogState {
        public boolean on, exists;
        /** Whole days until the log turns itself off, 0 when off. */
        public int daysLeft;
        public long bytes;
    }

    public enum CheckState { OK, WARNING, FAILED, INFO, RUNNING }

    /** One Diagnostics check. */
    public static final class DiagnosticCheck {
        public String id, title, detail, value;
        public CheckState state = CheckState.RUNNING;
        public boolean preview;

        public DiagnosticCheck() {}

        public DiagnosticCheck(String id, String title, String detail, String value, CheckState state, boolean preview) {
            this.id = id; this.title = title; this.detail = detail; this.value = value; this.state = state; this.preview = preview;
        }
    }

    /** Versions and limits for the Runtime and About screens. Versions are wired; schema, formats and limits are preview. */
    public static final class RuntimeInfo {
        public String versionName, packageName, buildType, webViewVersion, webViewPackage, geckoVersion;
        public boolean developerBuild, debuggable;
        // Preview fields
        public boolean extrasPreview = true;
        public String manifestSchema, bundleFormat, documentProtocol, sdkVersion, serveletAbi;
        public List<String[]> limits = new ArrayList<>();
        public int serveletInstances, serveletInstancesMax = 3, queuedRequests, queueMax = 64;
    }

    // -----------------------------------------------------------------------------------------
    // Factory

    /** A repository. {@code fullName} is wired for installed applets' repositories and added ones; the rest is preview. */
    public static final class Repo {
        public String fullName, provider = "GitHub";
        /** The repository's web page when it isn't on github.com (live GitLab repositories). */
        public String webUrl;
        /** Read from the signed-in account's provider (live); its lists come from {@link Data}. */
        public boolean live;
        /** Installed applet ids from this repository (wired). */
        public List<String> installedApplets = new ArrayList<>();
        /** Added by the user in Factory (pref {@code settings:repos}). */
        public boolean added;
        // Preview fields
        public boolean extrasPreview = true;
        public String kind, summary, defaultBranch, releaseBranch, visibility;
        public int openPulls, openIssues, stars, servelets;
        public List<String> appletNames = new ArrayList<>();
        public List<Branch> branches = new ArrayList<>();
        public List<Release> releases = new ArrayList<>();
        public List<CheckRun> checks = new ArrayList<>();
        /** Servelets referenced from another repository: {id, "From … @ sha"}. */
        public List<String[]> serveletRefs = new ArrayList<>();
        /** Set when the whole repository is sample data. */
        public boolean preview;

        public String owner() { int slash = fullName.indexOf('/'); return slash < 0 ? fullName : fullName.substring(0, slash); }
        public String shortName() { int slash = fullName.indexOf('/'); return slash < 0 ? fullName : fullName.substring(slash + 1); }
        public String url() { return webUrl != null ? webUrl : "https://github.com/" + fullName; }
    }

    public static final class Branch {
        public String name, detail;
        public boolean isDefault, passing = true;

        public Branch(String name, String detail, boolean isDefault, boolean passing) {
            this.name = name; this.detail = detail; this.isDefault = isDefault; this.passing = passing;
        }
    }

    public static final class Release {
        public String tag, detail;
        public boolean verified, prerelease, withdrawn;

        public Release(String tag, String detail, boolean verified) { this.tag = tag; this.detail = detail; this.verified = verified; }
    }

    /** UNKNOWN: not read (live lists don't always carry checks); screens show no pill for it. */
    public enum CheckStatus { PASSING, FAILING, RUNNING, NONE, UNKNOWN }

    /** One CI check run. Preview, or live on a live pull request. */
    public static final class CheckRun {
        public String name, detail, duration;
        public CheckStatus status = CheckStatus.PASSING;

        public CheckRun(String name, String detail, CheckStatus status) { this.name = name; this.detail = detail; this.status = status; }
    }

    /** A pull request (a merge request on GitLab). Preview, or live when {@code preview} is false. */
    public static final class Pull {
        public boolean preview = true;
        /** The web page when known (live); else github.com's. */
        public String webUrl;
        /** Last updated, ms since the epoch (live). */
        public long updatedAt;
        public boolean merged;
        /** The head commit (live GitHub), for its checks. */
        public String headSha;
        public String repo, title, branch, base, author, ago, meta, body;
        public int number, comments, files, additions, deletions;
        public boolean open = true, release, fromReport, hasBuild = true;
        public CheckStatus checks = CheckStatus.PASSING;
        public List<CheckRun> checkRuns = new ArrayList<>();
        /** "Changes summary" rows: {label, value}. */
        public List<String[]> changes = new ArrayList<>();
        public List<Comment> commentList = new ArrayList<>();
        public String url() { return webUrl != null ? webUrl : "https://github.com/" + repo + "/pull/" + number; }
    }

    /** An issue. Preview, except the URL, or live when {@code preview} is false. */
    public static final class Issue {
        public boolean preview = true;
        public String webUrl;
        public long updatedAt;
        public String repo, title, author, ago, meta, body;
        public int number, comments;
        public boolean open = true, fromAssistant;
        public List<String> labels = new ArrayList<>();
        /** Environment grid: {key, value}. */
        public List<String[]> environment = new ArrayList<>();
        /** Attachments: {name, detail}. */
        public List<String[]> attachments = new ArrayList<>();
        public int linkedPull;
        public List<Comment> commentList = new ArrayList<>();

        public boolean bug() { return labels.contains("bug"); }
        public String url() { return webUrl != null ? webUrl : "https://github.com/" + repo + "/issues/" + number; }
    }

    public static final class Comment {
        public String author, time, body;
        public boolean bot;

        public Comment(String author, boolean bot, String time, String body) { this.author = author; this.bot = bot; this.time = time; this.body = body; }
    }

    /** A Factory home item: Needs you and Recent activity. Preview, or live with a real account. */
    public static final class FactoryItem {
        /** "failing", "review", "release", "passed", "merged", "issue", "pull". */
        public String kind, title, detail, repo;
        public int number;
        /** When it last changed, ms since the epoch (live; for ordering). */
        public long at;

        public FactoryItem(String kind, String title, String detail, String repo, int number) {
            this.kind = kind; this.title = title; this.detail = detail; this.repo = repo; this.number = number;
        }
    }

    // -----------------------------------------------------------------------------------------
    // You and Assistant

    /** A signed-in account: the preview account, or a real one ({@code preview} false). */
    public static final class Account {
        public boolean preview = true;
        public String provider, handle, name, initials, host, scopes;
        /** Real accounts: the login without "@" and the avatar image's address. */
        public String login, avatarUrl;
        /** The server stopped accepting this account's token (expired or revoked). */
        public boolean needsToken;
        public boolean primary;
    }

    /** Why live Factory data is missing or old: the newest failure of a read. */
    public static final class LiveProblem {
        public enum Kind { OFFLINE, RATE_LIMITED, TOKEN, ERROR }
        public Kind kind;
        /** "GitHub" or "GitLab". */
        public String provider, message;
        /** RATE_LIMITED: when the limit resets, ms since the epoch, 0 when unknown. */
        public long resetAt;
    }

    /** A saved Assistant draft (wired: pref {@code settings:drafts}). */
    public static final class Draft {
        public String id, kind = "bug", title, repo, appletId, happened, steps, expected;
        public long updatedAt;
        public boolean preview;

        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("id", id).put("kind", kind).put("title", title).put("repo", repo).put("appletId", appletId)
                    .put("happened", happened).put("steps", steps).put("expected", expected).put("updatedAt", updatedAt);
            } catch (org.json.JSONException ignored) { /* Unreachable for these values. */ }
            return json;
        }

        public static Draft fromJson(JSONObject json) {
            Draft draft = new Draft();
            draft.id = json.optString("id", null);
            draft.kind = json.optString("kind", "bug");
            draft.title = opt(json, "title");
            draft.repo = opt(json, "repo");
            draft.appletId = opt(json, "appletId");
            draft.happened = opt(json, "happened");
            draft.steps = opt(json, "steps");
            draft.expected = opt(json, "expected");
            draft.updatedAt = json.optLong("updatedAt");
            return draft;
        }

        private static String opt(JSONObject json, String key) {
            return json.isNull(key) ? null : json.optString(key, null);
        }
    }

    /** A website applets use, for Sites & permissions. Wired, except {@code sizeBytes}. */
    public static final class Site {
        public String origin, host;
        public List<String> appletIds = new ArrayList<>(), appletNames = new ArrayList<>();
        /** Granted website features, as {@code SiteGrants} words them. */
        public List<String> grants = new ArrayList<>();
        /** True, false, or null when the engine can't tell. */
        public Boolean signedIn;
        public long sizeBytes = UNKNOWN;
    }
}
