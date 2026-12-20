package computer.nirvana.moksha.settings.data

import org.json.JSONException
import org.json.JSONObject

/**
 * The plain values screens read through [Data]. Fields are public and mutable so
 * [HostData] and [DemoData] can fill them; screens only read them.
 *
 *
 * `preview` marks a value that comes from [DemoData] rather than from Moksha.
 * On a class it marks the whole value; a class that mixes wired and preview fields says which
 * fields are preview in its Javadoc. A screen shows a preview value only when
 * [Previews.show] allows it.
 */
object Models {
    /** Size not known: render as "—" or hide. */
    const val UNKNOWN: Long = -1

    // -----------------------------------------------------------------------------------------
    // Applets
    /**
     * An installed applet. Wired from the host's launcher entry: id, name, accent, icon, version,
     * source, sourceKind, repository, path, publisher, origins, services, localServices, storage,
     * installedAt, bundleSha256, incompatible, mismatches, notificationsDeclared, update, privateRepo,
     * updateProblem and entry.
     * Preview (see `extrasPreview`): description, sizeBytes, lastUsed, needsSignIn,
     * verified, openIssues, openPulls and the prerelease, branch and PR channels.
    */
    class Applet {
        var id: String = ""
        var name: String = ""
        var accent: String? = null
        var icon: String? = null
        var version: String? = null
        var source: String? = null
        var sourceKind: String? = null
        var repository: String? = null
        var path: String? = null
        var publisher: String? = null
        var bundleSha256: String? = null
        var origins: MutableList<String> = ArrayList<String>()
        var services: MutableList<String> = ArrayList<String>()
        var localServices: MutableList<String> = ArrayList<String>()

        /** Mismatch reasons for an incompatible applet, as the host words them. */
        var mismatches: MutableList<String> = ArrayList<String>()
        var storage: Boolean = false
        var incompatible: Boolean = false
        var notificationsDeclared: Boolean = false

        /** When the current revision was installed, ms since the epoch, 0 when unknown. */
        var installedAt: Long = 0

        /** The offered update, or null. */
        var update: Update? = null

        /** The host's launcher entry as it came, for the flows that need more of it. */
        var entry: JSONObject? = null

        /** The host is erasing this applet's data: it cannot be opened, installed or removed. */
        var erasing: Boolean = false

        /** Installed from a private GitHub or non-public GitLab repository. */
        var privateRepo: Boolean = false

        /** Why the last update check could not check this applet, or null. The installed version keeps working. */
        var updateProblem: String? = null

        /** "Releases", "Pre-release", "Branch …", "PR #n", "Dev build", "File" or "Bundled". */
        var channel: String? = null

        /** Whether [.channel] is a preview (pre-release, branch and PR are, until SYS-1). */
        var channelPreview: Boolean = false

        // Preview fields
        var extrasPreview: Boolean = true
        var description: String? = null
        var lastUsed: String? = null
        var sizeBytes: Long = UNKNOWN
        var needsSignIn: Boolean = false
        var verified: Boolean = false
        var openIssues: Int = 0
        var openPulls: Int = 0

        /** Set when the whole applet is sample data (not used for installed applets). */
        var preview: Boolean = false

        fun dev(): Boolean {
            return "dev" == sourceKind
        }

        fun fromGithub(): Boolean {
            return "github" == sourceKind
        }

        fun fromGitlab(): Boolean {
            return "gitlab" == sourceKind
        }

        /** From a GitHub or GitLab repository, so it has versions and update checks. */
        fun fromRepository(): Boolean {
            return fromGithub() || fromGitlab()
        }

        fun bundled(): Boolean {
            return "bundled" == sourceKind
        }

        fun hasUpdate(): Boolean {
            return update?.let { it.version != null || it.withdrawn || it.incompatible != null } ?: false
        }
    }

    /** An update offered for an applet (wired); `notes` is preview release-note text. */
    class Update {
        var version: String? = null
        var incompatible: String? = null
        var prerelease: Boolean = false
        var withdrawn: Boolean = false
        var gainsStorage: Boolean = false
        var newOrigins: MutableList<String> = ArrayList<String>()
        var newServices: MutableList<String> = ArrayList<String>()

        /** Preview: release notes as light Markdown, and the servelet impact text (ADD-7). */
        var notes: String? = null
        var impact: String? = null

        /** New websites, services or storage the user must look at. */
        fun needsReview(): Boolean {
            return !newOrigins.isEmpty() || !newServices.isEmpty() || gainsStorage
        }

        /** An offered update with nothing new to approve, which "Update all" may install. */
        fun plain(): Boolean {
            return !withdrawn && version != null && !needsReview()
        }
    }

    /** An applet in a repository being added (the multi-applet picker). Wired from the host flow. */
    class Candidate {
        var appletId: String? = null
        var name: String? = null
        var accent: String? = null
        var version: String? = null
        var prerelease: Boolean = false
        var installed: Boolean = false
        var prereleaseOnly: Boolean = false
        var installedVersion: String? = null
        var origins: MutableList<String> = ArrayList<String>()
    }

    /** What an applet is doing now (RT-1 to RT-4). All preview until SYS-2. */
    class AppletRuntime {
        var preview: Boolean = true
        var running: Boolean = false
        var state: String? = null
        var detail: String? = null
        var engine: String? = null
        var memoryBytes: Long = UNKNOWN

        /** The contexts started so far. Lazy contexts start when first used, so this can be fewer than declared. */
        var contexts: MutableList<ContextSlot> = ArrayList<ContextSlot>()

        /** The contexts the manifest declares; an applet may declare any number. */
        var contextsDeclared: Int = 0
        var watches: Int = 0
        var inputsToday: Int = 0
        var pendingRequests: Int = 0
        var pendingMax: Int = 32
        var lastSnapshot: String? = null
        var largestDocument: Long = 0
        var documentMax: Long = (32 * 1024).toLong()
        var failedInputs: MutableList<FailedInput> = ArrayList<FailedInput>()
    }

    /** One live context: a hidden signed-in session of a website. */
    class ContextSlot {
        var name: String? = null
        var url: String? = null
        var document: String? = null
        var ready: Boolean = false
    }

    /** A failed page-agent input. */
    class FailedInput {
        var input: String? = null
        var target: String? = null
        var code: String? = null
        var time: String? = null
    }

    /** A storage summary, phone-wide or for one applet. Preview until SYS-4, except `totalBytes` when `totalWired`. */
    class StorageBreakdown {
        var preview: Boolean = true
        var totalBytes: Long = UNKNOWN
        var totalWired: Boolean = false
        var caption: String? = null

        /** Per-applet or per-kind parts of the stacked bar, largest first. */
        var buckets: MutableList<Bucket> = ArrayList<Bucket>()

        /** Phone-wide only: shared parts (servelet databases, the runtime) and by kind. */
        var shared: MutableList<Bucket> = ArrayList<Bucket>()
        var kinds: MutableList<Bucket> = ArrayList<Bucket>()

        /** One applet only: stored document keys as {key, "214 records"}. */
        var documents: MutableList<Array<String?>> = ArrayList<Array<String?>>()

        /** One applet only: its share of a shared servelet, or null. */
        var servelet: Bucket? = null

        /** What clearing caches frees, UNKNOWN when unknown. */
        var cacheBytes: Long = UNKNOWN
    }

    /** One storage bucket. `appletId` is set for a per-applet bucket. */
    class Bucket {
        var label: String? = null
        var detail: String? = null
        var appletId: String? = null
        var bytes: Long = UNKNOWN

        constructor()

        constructor(label: String?, detail: String?, bytes: Long) {
            this.label = label
            this.detail = detail
            this.bytes = bytes
        }
    }

    // -----------------------------------------------------------------------------------------
    // Servelets
    /**
     * A servelet database. `id` and the members' ids and names are wired (from
     * `localServices`); everything else is preview until the host reports it.
    */
    class Servelet {
        var id: String? = null
        var name: String? = null
        var stack: String? = null
        var members: MutableList<ServeletMember> = ArrayList<ServeletMember>()

        // Preview fields
        var extrasPreview: Boolean = true
        var running: Boolean = false
        var state: String? = null
        var startedAgo: String? = null
        var health: String? = null
        var buildSha: String? = null
        var sourceRepo: String? = null
        var sourceCommit: String? = null
        var sizeBytes: Long = UNKNOWN
        var memoryBytes: Long = UNKNOWN
        var memoryMax: Long = 256L * 1024 * 1024
        var schema: Int = 0
        var requestsToday: Int = 0
        var errorsToday: Int = 0
        var p95Ms: Int = 0
        var libraries: MutableList<Library> = ArrayList<Library>()

        /** Set when the whole servelet is sample data. */
        var preview: Boolean = false

        /** "Hacker News, X". */
        fun memberNames(): String {
            val names: MutableList<String> = ArrayList<String>()
            for (member in members) names.add(member.name.orEmpty())
            return java.lang.String.join(", ", names)
        }
    }

    /** An applet that uses a servelet. Id and name wired; namespace, items, size and build match preview. */
    class ServeletMember {
        var appletId: String? = null
        var name: String? = null
        var accent: String? = null
        var icon: String? = null
        var namespace: String? = null
        var items: Int = 0
        var sizeBytes: Long = UNKNOWN
        var matchesNewest: Boolean = true
    }

    /** A library (namespace) in a servelet database and its owner applet. Preview. */
    class Library(var namespace: String?, var ownerAppletId: String?, var ownerName: String?)

    // -----------------------------------------------------------------------------------------
    // Logs and diagnostics
    enum class Level {
        ERROR, WARNING, INFO, DEBUG
    }

    /** Log categories, the filter chips of Logs (PRD 3g). */
    enum class Category(label: String) {
        APPLET_UI("Applet UI"), PAGE("Page reader"), RUNTIME("Runtime"), ANDROID("Android"),
        SERVELET("Servelet"), NETWORK("Network"), INSTALL("Install & updates");

        val label: String?

        init {
            this.label = label
        }
    }

    /**
     * One log line. Wired lines come from the applet's detailed log files; `preview` marks
     * the sample lines of Recent problems.
    */
    class LogLine {
        var time: Long = 0
        var appletId: String? = null
        var appletName: String? = null
        var src: String? = null
        var event: String? = null
        var message: String? = null
        var code: String? = null
        var documentId: String? = null
        var requestId: String? = null
        var level: Level = Level.INFO
        var category: Category = Category.RUNTIME

        /** The type pill: INPUT, SNAPSHOT, NAV, SERVELET, HOST or CONSOLE. */
        var type: String? = null

        /** The line as it was written. */
        var json: String? = null

        /** Recent problems: a short title such as "Upvote failed". */
        var title: String? = null
        var preview: Boolean = false
    }

    /** The detailed log's state for one applet: on, its days left, and whether files exist. Wired. */
    class LogState {
        var on: Boolean = false
        var exists: Boolean = false

        /** Whole days until the log turns itself off, 0 when off. */
        var daysLeft: Int = 0
        var bytes: Long = 0
    }

    enum class CheckState {
        OK, WARNING, FAILED, INFO, RUNNING
    }

    /** One Diagnostics check. */
    class DiagnosticCheck {
        var id: String? = null
        var title: String? = null
        var detail: String? = null
        var value: String? = null
        var state: CheckState = CheckState.RUNNING
        var preview: Boolean = false

        constructor()

        constructor(
            id: String?,
            title: String?,
            detail: String?,
            value: String?,
            state: CheckState,
            preview: Boolean
        ) {
            this.id = id
            this.title = title
            this.detail = detail
            this.value = value
            this.state = state
            this.preview = preview
        }
    }

    /** Versions and limits for the Runtime and About screens. Versions are wired; schema, formats and limits are preview. */
    class RuntimeInfo {
        var versionName: String? = null
        var packageName: String = ""
        var buildType: String? = null
        var webViewVersion: String? = null
        var webViewPackage: String? = null
        var geckoVersion: String? = null
        var developerBuild: Boolean = false
        var debuggable: Boolean = false

        // Preview fields
        var extrasPreview: Boolean = true
        var manifestSchema: String? = null
        var bundleFormat: String? = null
        var documentProtocol: String? = null
        var sdkVersion: String? = null
        var serveletAbi: String? = null
        var limits: MutableList<Array<String?>> = ArrayList<Array<String?>>()
        var serveletInstances: Int = 0
        var serveletInstancesMax: Int = 3
        var queuedRequests: Int = 0
        var queueMax: Int = 64
    }

    // -----------------------------------------------------------------------------------------
    // Factory
    /** A repository. `fullName` is wired for installed applets' repositories and added ones; the rest is preview. */
    class Repo {
        var fullName: String = ""
        var provider: String = "GitHub"

        /** The repository's web page when it isn't on github.com (live GitLab repositories). */
        var webUrl: String? = null

        /** Read from the signed-in account's provider (live); its lists come from [Data]. */
        var live: Boolean = false

        /** Installed applet ids from this repository (wired). */
        var installedApplets: MutableList<String> = ArrayList<String>()

        /** Added by the user in Factory (pref `settings:repos`). */
        var added: Boolean = false

        // Preview fields
        var extrasPreview: Boolean = true
        var kind: String? = null
        var summary: String? = null
        var defaultBranch: String? = null
        var releaseBranch: String? = null
        var visibility: String? = null
        var openPulls: Int = 0
        var openIssues: Int = 0
        var stars: Int = 0
        var servelets: Int = 0
        var appletNames: MutableList<String> = ArrayList<String>()
        var branches: MutableList<Branch> = ArrayList<Branch>()
        var releases: MutableList<Release> = ArrayList<Release>()
        var checks: MutableList<CheckRun> = ArrayList<CheckRun>()

        /** Servelets referenced from another repository: {id, "From … @ sha"}. */
        var serveletRefs: MutableList<Array<String?>> = ArrayList<Array<String?>>()

        /** Set when the whole repository is sample data. */
        var preview: Boolean = false

        fun owner(): String {
            val slash = fullName.indexOf('/')
            return if (slash < 0) fullName else fullName.substring(0, slash)
        }

        fun shortName(): String {
            val slash = fullName.indexOf('/')
            return if (slash < 0) fullName else fullName.substring(slash + 1)
        }

        fun url(): String {
            return webUrl ?: "https://github.com/" + fullName
        }
    }

    class Branch(var name: String?, var detail: String?, var isDefault: Boolean, passing: Boolean) {
        var passing: Boolean = true

        init {
            this.passing = passing
        }
    }

    class Release(var tag: String?, var detail: String?, var verified: Boolean) {
        var prerelease: Boolean = false
        var withdrawn: Boolean = false
    }

    /** UNKNOWN: not read (live lists don't always carry checks); screens show no pill for it. */
    enum class CheckStatus {
        PASSING, FAILING, RUNNING, NONE, UNKNOWN
    }

    /** One CI check run. Preview, or live on a live pull request. */
    class CheckRun(var name: String?, var detail: String?, status: CheckStatus) {
        var duration: String? = null
        var status: CheckStatus = CheckStatus.PASSING

        init {
            this.status = status
        }
    }

    /** A pull request (a merge request on GitLab). Preview, or live when `preview` is false. */
    class Pull {
        var preview: Boolean = true

        /** The web page when known (live); else github.com's. */
        var webUrl: String? = null

        /** Last updated, ms since the epoch (live). */
        var updatedAt: Long = 0
        var merged: Boolean = false

        /** The head commit (live GitHub), for its checks. */
        var headSha: String? = null
        var repo: String? = null
        var title: String? = null
        var branch: String? = null
        var base: String? = null
        var author: String? = null
        var ago: String? = null
        var meta: String? = null
        var body: String? = null
        var number: Int = 0
        var comments: Int = 0
        var files: Int = 0
        var additions: Int = 0
        var deletions: Int = 0
        var open: Boolean = true
        var release: Boolean = false
        var fromReport: Boolean = false
        var hasBuild: Boolean = true
        var checks: CheckStatus = CheckStatus.PASSING
        var checkRuns: MutableList<CheckRun> = ArrayList<CheckRun>()

        /** "Changes summary" rows: {label, value}. */
        var changes: MutableList<Array<String?>> = ArrayList<Array<String?>>()
        var commentList: MutableList<Comment> = ArrayList<Comment>()
        fun url(): String {
            return webUrl ?: "https://github.com/" + repo + "/pull/" + number
        }
    }

    /** An issue. Preview, except the URL, or live when `preview` is false. */
    class Issue {
        var preview: Boolean = true
        var webUrl: String? = null
        var updatedAt: Long = 0
        var repo: String? = null
        var title: String? = null
        var author: String? = null
        var ago: String? = null
        var meta: String? = null
        var body: String? = null
        var number: Int = 0
        var comments: Int = 0
        var open: Boolean = true
        var fromAssistant: Boolean = false
        var labels: MutableList<String> = ArrayList<String>()

        /** Environment grid: {key, value}. */
        var environment: MutableList<Array<String?>> = ArrayList<Array<String?>>()

        /** Attachments: {name, detail}. */
        var attachments: MutableList<Array<String?>> = ArrayList<Array<String?>>()
        var linkedPull: Int = 0
        var commentList: MutableList<Comment> = ArrayList<Comment>()

        fun bug(): Boolean {
            return labels.contains("bug")
        }

        fun url(): String {
            return webUrl ?: "https://github.com/" + repo + "/issues/" + number
        }
    }

    class Comment(var author: String?, var bot: Boolean, var time: String?, var body: String?)

    /** A Factory home item: Needs you and Recent activity. Preview, or live with a real account. */
    class FactoryItem(
        /** "failing", "review", "release", "passed", "merged", "issue", "pull". */
        var kind: String?,
        var title: String?,
        var detail: String?,
        var repo: String?,
        var number: Int
    ) {
        /** When it last changed, ms since the epoch (live; for ordering). */
        var at: Long = 0
    }

    // -----------------------------------------------------------------------------------------
    // You and Assistant
    /** A signed-in account: the preview account, or a real one (`preview` false). */
    class Account {
        var preview: Boolean = true
        var provider: String? = null
        var handle: String? = null
        var name: String? = null
        var initials: String? = null
        var host: String? = null
        var scopes: String? = null

        /** Real accounts: the login without "@" and the avatar image's address. */
        var login: String? = null
        var avatarUrl: String? = null

        /** The server stopped accepting this account's token (expired or revoked). */
        var needsToken: Boolean = false
        var primary: Boolean = false
    }

    /** Why live Factory data is missing or old: the newest failure of a read. */
    class LiveProblem {
        enum class Kind {
            OFFLINE, RATE_LIMITED, TOKEN, ERROR
        }

        var kind: Kind? = null

        /** "GitHub" or "GitLab". */
        var provider: String? = null
        var message: String? = null

        /** RATE_LIMITED: when the limit resets, ms since the epoch, 0 when unknown. */
        var resetAt: Long = 0
    }

    /** A saved Assistant draft (wired: pref `settings:drafts`). */
    class Draft {
        var id: String? = null
        var kind: String = "bug"
        var title: String? = null
        var repo: String? = null
        var appletId: String? = null
        var happened: String? = null
        var steps: String? = null
        var expected: String? = null
        var updatedAt: Long = 0
        var preview: Boolean = false

        fun toJson(): JSONObject {
            val json = JSONObject()
            try {
                json.put("id", id).put("kind", kind).put("title", title).put("repo", repo)
                    .put("appletId", appletId)
                    .put("happened", happened).put("steps", steps).put("expected", expected)
                    .put("updatedAt", updatedAt)
            } catch (ignored: JSONException) { /* Unreachable for these values. */
            }
            return json
        }

        companion object {
            fun fromJson(json: JSONObject): Draft {
                val draft = Draft()
                draft.id = opt(json, "id")
                draft.kind = json.optString("kind", "bug")
                draft.title = opt(json, "title")
                draft.repo = opt(json, "repo")
                draft.appletId = opt(json, "appletId")
                draft.happened = opt(json, "happened")
                draft.steps = opt(json, "steps")
                draft.expected = opt(json, "expected")
                draft.updatedAt = json.optLong("updatedAt")
                return draft
            }

            private fun opt(json: JSONObject, key: String): String? {
                return if (json.isNull(key)) null else json.optString(key)
            }
        }
    }

    /** A website applets use, for Sites & permissions. Wired, except `sizeBytes`. */
    class Site {
        var origin: String? = null
        var host: String? = null
        var appletIds: MutableList<String> = ArrayList<String>()
        var appletNames: MutableList<String> = ArrayList<String>()

        /** Granted website features, as `SiteGrants` words them. */
        var grants: MutableList<String> = ArrayList<String>()

        /** True, false, or null when the engine can't tell. */
        var signedIn: Boolean? = null
        var sizeBytes: Long = UNKNOWN
    }
}
