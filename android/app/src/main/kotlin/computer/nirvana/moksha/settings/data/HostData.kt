package computer.nirvana.moksha.settings.data

import android.content.Context
import android.content.pm.PackageManager.NameNotFoundException
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.text.TextUtils
import android.text.format.DateFormat
import androidx.webkit.WebViewCompat
import computer.nirvana.moksha.Fetcher
import computer.nirvana.moksha.WebFeatures.supported
import computer.nirvana.moksha.git.Accounts
import computer.nirvana.moksha.git.Credential
import computer.nirvana.moksha.git.GitProvider
import computer.nirvana.moksha.ui.Ui
import computer.nirvana.moksha.ui.Ui.Actions
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Arrays
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.function.Consumer
import java.util.function.LongConsumer
import kotlin.collections.ArrayList
import kotlin.collections.HashSet
import kotlin.collections.LinkedHashMap
import kotlin.collections.MutableList
import kotlin.collections.MutableMap
import kotlin.collections.MutableSet
import kotlin.collections.dropLastWhile
import kotlin.collections.sort
import kotlin.collections.toTypedArray
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * [Data] from what Moksha has: the host's launcher entries (`Ui.applets`), the
 * shell's actions ([Actions]), the detailed-log files and Settings' own preferences.
 * Everything Moksha doesn't report yet comes from [DemoData] and is marked preview.
 *
 *
 * Applets are parsed once per [.invalidate], which `SettingsApp.refresh()` calls
 * when the host sends new entries.
 */
class HostData(context: Context, private val ui: Ui, private val previews: Previews) : Data {
    private val context: Context
    private val actions: Actions
    private val git: GitLive = GitLive.Companion.get()
    private val main = Handler(Looper.getMainLooper())
    private val io: ExecutorService =
        Executors.newSingleThreadExecutor(ThreadFactory { runnable: Runnable? ->
            val thread = Thread(runnable, "moksha-settings-io")
            thread.setDaemon(true)
            thread
        })

    private var applets: MutableList<Models.Applet>? = null
    private var hostProblem: String? = null
    private val hiddenDemoDrafts: MutableSet<String?> = HashSet<String?>()

    /** Applets whose erase the user started here and the host hasn't answered yet. */
    private val erasing: MutableSet<String?> = HashSet<String?>()

    init {
        this.context = context.getApplicationContext()
        this.actions = ui.actions
    }

    /** Forgets the parsed applets, so the next read parses the host's newest entries. */
    fun invalidate() {
        applets = null
    }

    override fun previews(): Previews {
        return previews
    }

    // -----------------------------------------------------------------------------------------
    // Applets
    override fun applets(): MutableList<Models.Applet> {
        if (applets == null) {
            val parsed: MutableList<Models.Applet> = ArrayList<Models.Applet>()
            val present: MutableSet<String?> = HashSet<String?>()
            for (entry in ui.entries()) {
                val applet: Models.Applet = parse(entry)
                applet.erasing = erasing.contains(applet.id)
                present.add(applet.id)
                parsed.add(applet)
            }
            // A removed applet's erase is over once its entry is gone.
            erasing.retainAll(present)
            applets = parsed
        }
        return ArrayList(requireNotNull(applets))
    }

    override fun applet(id: String?): Models.Applet? {
        if (id == null) return null
        for (applet in applets()) if (id == applet.id) return applet
        return null
    }

    override fun updates(): MutableList<Models.Applet> {
        val result: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        for (applet in applets()) if (applet.hasUpdate()) result.add(applet)
        return result
    }

    override fun updatesCheckedAt(): Long {
        return ui.updatesCheckedAt
    }

    override fun healthy(): Boolean {
        if (hostProblem != null) return false
        for (applet in applets()) if (applet.incompatible) return false
        return true
    }

    override fun hostProblem(message: String?) {
        hostProblem = if (message == null) "" else message
    }

    override fun markErasing(appletId: String?) {
        if (appletId == null) return
        erasing.add(appletId)
        applets = null
    }

    override fun erasingDone() {
        if (erasing.isEmpty()) return
        erasing.clear()
        applets = null
    }

    override fun runtime(appletId: String?): Models.AppletRuntime {
        val applet = applet(appletId)
        val runtime = DemoData.runtime(appletId, if (applet == null) null else applet.name)
        // The engine is wired.
        runtime.engine = if ("gecko" == actions.engine(appletId)) "GeckoView" else "WebView"
        return runtime
    }

    override fun liveApplets(): MutableList<String> {
        return ArrayList<String>()
    }

    // -----------------------------------------------------------------------------------------
    // Storage
    override fun storageTotal(result: LongConsumer) {
        actions.storageSize(result)
    }

    override fun storage(): Models.StorageBreakdown {
        return DemoData.storage(applets())
    }

    override fun storage(appletId: String?): Models.StorageBreakdown {
        val applet = applet(appletId)
        return DemoData.storage(appletId, if (applet == null) Models.UNKNOWN else applet.sizeBytes)
    }

    // -----------------------------------------------------------------------------------------
    // Servelets
    override fun servelets(): MutableList<Models.Servelet> {
        val byId: MutableMap<String?, Models.Servelet> = LinkedHashMap<String?, Models.Servelet>()
        for (applet in applets()) {
            for (id in applet.localServices) {
                var servelet = byId.get(id)
                if (servelet == null) {
                    servelet = Models.Servelet()
                    servelet.id = id
                    byId.put(id, servelet)
                }
                val member = Models.ServeletMember()
                member.appletId = applet.id
                member.name = applet.name
                member.accent = applet.accent
                member.icon = applet.icon
                servelet.members.add(member)
            }
        }
        val result: MutableList<Models.Servelet> = ArrayList<Models.Servelet>()
        for (servelet in byId.values) {
            DemoData.fillServelet(servelet)
            result.add(servelet)
        }
        return result
    }

    override fun servelet(id: String?): Models.Servelet? {
        for (servelet in servelets()) if (servelet.id == id) return servelet
        return null
    }

    // -----------------------------------------------------------------------------------------
    // Logs
    override fun logState(appletId: String?): Models.LogState {
        val state = Models.LogState()
        state.on = actions.debugLog(appletId)
        state.exists = actions.debugLogExists(appletId)
        if (state.on) {
            val since: Any? =
                context.getSharedPreferences("hacklet-shell", Context.MODE_PRIVATE).getAll()
                    .get("debugLog:" + appletId)
            val left: Long =
                if (since is Long) LOG_ON_MS - (System.currentTimeMillis() - since) else LOG_ON_MS
            state.daysLeft = max(1, (left + 86399999L) / 86400000L).toInt()
        }
        val files = logFolder(appletId).listFiles()
        for (file in files.orEmpty()) state.bytes += file.length()
        return state
    }

    override fun logFolder(appletId: String?): File {
        return File(File(context.getFilesDir(), "logs"), requireNotNull(appletId))
    }

    override fun logs(
        appletId: String?,
        limit: Int,
        result: Consumer<MutableList<Models.LogLine>>
    ) {
        val ids: MutableList<String> = ArrayList<String>()
        val names = mutableMapOf<String, String>()
        for (applet in applets()) names.put(applet.id, applet.name)
        if (appletId != null) ids.add(appletId)
        else ids.addAll(names.keys)
        io.execute(Runnable {
            val lines: MutableList<Models.LogLine> = ArrayList<Models.LogLine>()
            for (id in ids) {
                for (i in 0..<LOG_FILES) Companion.read(
                    File(logFolder(id), "log-" + i + ".jsonl"),
                    id,
                    names[id] ?: id,
                    lines
                )
            }
            lines.sortByDescending { it.time }
            val kept: MutableList<Models.LogLine> =
                ArrayList<Models.LogLine>(lines.subList(0, min(limit, lines.size)))
            main.post(Runnable { result.accept(kept) })
        })
    }

    override fun recentProblems(): MutableList<Models.LogLine> {
        return DemoData.recentProblems()
    }

    // -----------------------------------------------------------------------------------------
    // Diagnostics
    override fun diagnostics(result: Consumer<MutableList<Models.DiagnosticCheck>>) {
        val info = runtimeInfo()
        val installed = applets()
        val checkedAt = updatesCheckedAt()
        io.execute(Runnable {
            val checks: MutableList<Models.DiagnosticCheck> = ArrayList<Models.DiagnosticCheck>()
            val webViewOk = info.webViewVersion != null && supported()
            checks.add(
                Models.DiagnosticCheck(
                    "webview",
                    "Android System WebView",
                    if (info.webViewVersion == null) "Not found on this phone" else if (webViewOk) info.webViewPackage else "Too old to run applets · update it from Google Play",
                    if (info.webViewVersion == null) "—" else major(info.webViewVersion),
                    if (webViewOk) Models.CheckState.OK else Models.CheckState.FAILED,
                    false
                )
            )
            checks.add(
                Models.DiagnosticCheck(
                    "gecko",
                    "GeckoView",
                    "Built into Moksha",
                    major(info.geckoVersion),
                    if (info.geckoVersion == null) Models.CheckState.FAILED else Models.CheckState.OK,
                    false
                )
            )
            var compatible = 0
            for (applet in installed) if (!applet.incompatible) compatible++
            checks.add(
                Models.DiagnosticCheck(
                    "bundles",
                    "Applet bundles",
                    if (compatible == installed.size) "Every applet can run on this version of Moksha" else "Some applets need an update",
                    compatible.toString() + " / " + installed.size,
                    if (compatible == installed.size) Models.CheckState.OK else Models.CheckState.WARNING,
                    false
                )
            )
            for (applet in installed) {
                if (!applet.incompatible) continue
                val why =
                    if (applet.mismatches.isEmpty()) "Can't run on this version of Moksha" else java.lang.String.join(
                        " ",
                        applet.mismatches
                    )
                checks.add(
                    Models.DiagnosticCheck(
                        "applet:" + applet.id,
                        applet.name,
                        why,
                        "Needs update",
                        Models.CheckState.WARNING,
                        false
                    )
                )
            }
            val stat = StatFs(context.getFilesDir().getPath())
            val free = stat.getAvailableBytes()
            checks.add(
                Models.DiagnosticCheck(
                    "storage",
                    "Storage",
                    Copy.megabytes(free) + " free",
                    if (free < 500L * 1024 * 1024) "Low" else "OK",
                    if (free < 500L * 1024 * 1024) Models.CheckState.WARNING else Models.CheckState.OK,
                    false
                )
            )
            val date = LongArray(1)
            checks.add(network(date))
            checks.add(clock(date[0]))
            checks.add(
                Models.DiagnosticCheck(
                    "updates",
                    "Update check",
                    if (checkedAt <= 0) "Not checked since Moksha started" else "Last checked " + Copy.ago(
                        checkedAt
                    ),
                    if (checkedAt <= 0) "—" else "OK",
                    if (checkedAt <= 0) Models.CheckState.INFO else Models.CheckState.OK,
                    false
                )
            )
            checks.add(rateLimit())
            checks.addAll(DemoData.diagnostics())
            main.post(Runnable { result.accept(checks) })
        })
    }

    override fun runtimeInfo(): Models.RuntimeInfo {
        val info = Models.RuntimeInfo()
        info.packageName = context.getPackageName()
        try {
            info.versionName =
                context.getPackageManager().getPackageInfo(info.packageName, 0).versionName
        } catch (ignored: NameNotFoundException) { /* Our own package. */
        }
        try {
            val webView = WebViewCompat.getCurrentWebViewPackage(context)
            if (webView != null) {
                info.webViewPackage = webView.packageName
                info.webViewVersion = webView.versionName
            }
        } catch (ignored: RuntimeException) { /* No WebView provider. */
        }
        info.geckoVersion = org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION
        info.debuggable = previews.debuggable()
        info.developerBuild = info.packageName.endsWith(".dev")
        info.buildType =
            if (info.developerBuild) "developer" else if (info.debuggable) "debug" else "release"
        DemoData.fillRuntimeInfo(info)
        return info
    }

    // -----------------------------------------------------------------------------------------
    // Sites
    override fun sites(): MutableList<Models.Site> {
        val byHost: MutableMap<String?, Models.Site> = LinkedHashMap<String?, Models.Site>()
        for (applet in applets()) {
            for (origin in applet.origins) {
                val host = Ui.host(origin)
                var site = byHost.get(host)
                if (site == null) {
                    site = Models.Site()
                    site.origin = origin
                    site.host = host
                    try {
                        val grants = actions.sitesFor(applet.id).grants().describe(origin)
                        if (grants != null) site.grants.add(grants)
                        site.signedIn = if (actions.sitesFor(applet.id)
                                .readsCookies()
                        ) actions.sitesFor(applet.id).hasCookies(origin) else null
                    } catch (ignored: RuntimeException) { /* No engine yet: unknown. */
                    }
                    byHost.put(host, site)
                }
                site.appletIds.add(applet.id)
                site.appletNames.add(applet.name)
            }
        }
        return ArrayList<Models.Site>(byHost.values)
    }

    // -----------------------------------------------------------------------------------------
    // Factory
    //
    // Without a real account Factory shows the repositories Moksha knows (installed and added) and,
    // when signed in to the preview account, sample data. With one (live) it reads from GitHub or
    // GitLab through GitLive and shows no sample data. Live reads never block: a value that isn't
    // read yet is null or empty, and the screen rebuilds when it arrives.
    override fun live(): Boolean {
        return !Accounts.accounts().isEmpty()
    }

    override fun liveLoading(): Boolean {
        return live() && git.loading()
    }

    override fun liveProblem(): Models.LiveProblem? {
        return if (live()) git.problem() else null
    }

    override fun liveRetry() {
        git.retry()
    }

    override fun repos(): MutableList<Models.Repo> {
        val byName: MutableMap<String?, Models.Repo> = LinkedHashMap<String?, Models.Repo>()
        for (applet in applets()) {
            val repository = applet.repository ?: continue
            var repo = byName[repository.lowercase()]
            if (repo == null) {
                repo = Models.Repo()
                repo.fullName = repository
                if (applet.fromGitlab()) {
                    repo.provider = GitProvider.GITLAB.label
                    repo.webUrl = GitProvider.GITLAB.webBase + "/" + applet.repository
                }
                byName.put(repo.fullName.lowercase(), repo)
            }
            repo.installedApplets.add(applet.id)
        }
        for (name in addedRepos()) {
            var repo = byName.get(name.lowercase())
            if (repo == null) {
                repo = Models.Repo()
                repo.fullName = name
                byName.put(name.lowercase(), repo)
            }
            repo.added = true
        }
        if (live()) {
            for (provider in GitProvider.entries) {
                val own = liveRepos(provider)
                if (own == null) continue
                for (repo in own) {
                    val key = repo.fullName.lowercase()
                    byName.put(key, liveCopy(repo, byName.get(key)))
                }
            }
            // Installed and added repositories that aren't the user's own: read them from their provider one by one.
            for (entry in byName.entries) {
                val repo = entry.value
                if (repo.live) continue
                val provider =
                    if (GitProvider.GITLAB.label == repo.provider) GitProvider.GITLAB else GitProvider.GITHUB
                val read = if (Accounts.has(provider))
                    git.get<Models.Repo?>(
                        provider,
                        "repo:" + entry.key,
                        GitLive.Companion.TTL_MS,
                        GitLive.Loader { account: Credential ->
                            GitApi.repo(
                                account,
                                repo.fullName
                            )
                        })
                else
                    null
                if (read != null) entry.setValue(liveCopy(read, repo))
                else DemoData.fillRepo(repo)
            }
            return ArrayList<Models.Repo>(byName.values)
        }
        for (repo in byName.values) DemoData.fillRepo(repo)
        if (previews.previewSignedIn()) {
            for (sample in DemoData.repos()) byName.putIfAbsent(sample.fullName.lowercase(), sample)
        }
        return ArrayList<Models.Repo>(byName.values)
    }

    override fun repo(fullName: String?): Models.Repo? {
        if (fullName == null) return null
        for (repo in repos()) if (repo.fullName.equals(fullName, ignoreCase = true)) return repo
        return null
    }

    override fun ownRepos(): MutableList<Models.Repo>? {
        val result: MutableList<Models.Repo> = ArrayList<Models.Repo>()
        var waiting = false
        for (provider in GitProvider.entries) {
            if (!Accounts.has(provider)) continue
            val own = liveRepos(provider)
            if (own == null) waiting = true
            else result.addAll(own)
        }
        return if (waiting && result.isEmpty()) null else result
    }

    /** The account's own repositories, or null when the provider has no usable account or they aren't read yet. */
    private fun liveRepos(provider: GitProvider): MutableList<Models.Repo>? {
        return if (Accounts.has(provider)) git.get<MutableList<Models.Repo>>(
            provider,
            "repos",
            GitLive.Companion.TTL_MS,
            GitLive.Loader { obj: Credential -> GitApi.repos(obj) }) else null
    }

    /**
     * The provider a live repository is read from: the one whose account lists it, else GitLab for
     * an applet installed from GitLab, else GitHub when signed in there. Null when none.
    */
    private fun providerOf(fullName: String?): GitProvider? {
        if (fullName == null) return null
        for (provider in GitProvider.entries) {
            val own = liveRepos(provider)
            if (own == null) continue
            for (repo in own) if (repo.fullName.equals(fullName, ignoreCase = true)) return provider
        }
        for (applet in applets()) {
            if (applet.fromGitlab() && fullName.equals(applet.repository, ignoreCase = true)) {
                return if (Accounts.has(GitProvider.GITLAB)) GitProvider.GITLAB else null
            }
        }
        return if (Accounts.has(GitProvider.GITHUB)) GitProvider.GITHUB else null
    }

    private fun addedRepos(): MutableList<String> {
        val result: MutableList<String> = ArrayList<String>()
        try {
            val array = JSONArray(previews.prefs().getString(Previews.KEY_REPOS, "[]"))
            for (i in 0..<array.length()) result.add(array.optString(i))
        } catch (ignored: JSONException) { /* Starts over empty. */
        }
        return result
    }

    override fun addRepo(fullName: String?) {
        val repos = addedRepos()
        for (repo in repos) if (repo.equals(fullName, ignoreCase = true)) return
        repos.add(fullName ?: return)
        previews.prefs().edit().putString(Previews.KEY_REPOS, JSONArray(repos).toString()).apply()
    }

    override fun removeRepo(fullName: String?) {
        val repos = addedRepos()
        repos.removeIf { repo: String? -> repo.equals(fullName, ignoreCase = true) }
        previews.prefs().edit().putString(Previews.KEY_REPOS, JSONArray(repos).toString()).apply()
    }

    /** The overviews of every usable account that are read already. */
    private fun overviews(): MutableList<GitApi.Overview> {
        val result: MutableList<GitApi.Overview> = ArrayList<GitApi.Overview>()
        for (provider in GitProvider.entries) {
            if (!Accounts.has(provider)) continue
            val overview = git.get<GitApi.Overview?>(
                provider,
                "overview",
                GitLive.Companion.TTL_MS,
                GitLive.Loader { obj: Credential -> GitApi.overview(obj) })
            if (overview != null) result.add(overview)
        }
        return result
    }

    override fun pulls(repo: String?): MutableList<Models.Pull> {
        val result: MutableList<Models.Pull> = ArrayList<Models.Pull>()
        if (live()) {
            if (repo == null) {
                val seen: MutableSet<String?> = HashSet<String?>()
                for (overview in overviews()) {
                    for (list in Arrays.asList<MutableList<Models.Pull>>(
                        overview.review,
                        overview.mine
                    )) {
                        for (pull in list) if (seen.add(pull.repo.orEmpty().lowercase() + "#" + pull.number)) result.add(
                            pull
                        )
                    }
                }
                result.sortByDescending { it.updatedAt }
                return result
            }
            val provider = providerOf(repo)
            val read: MutableList<Models.Pull>? = if (provider == null)
                null
            else
                git.get<MutableList<Models.Pull>>(
                    provider,
                    "pulls:" + repo.lowercase(),
                    GitLive.Companion.TTL_MS,
                    GitLive.Loader { account: Credential -> GitApi.pulls(account, repo) })
            if (read != null) result.addAll(read)
            return result
        }
        for (pull in DemoData.pulls()) if (repo == null || pull.repo.equals(
                repo,
                ignoreCase = true
            )
        ) result.add(pull)
        return result
    }

    override fun pull(repo: String?, number: Int): Models.Pull? {
        if (live()) {
            val provider = providerOf(repo)
            return if (provider == null || repo == null)
                null
            else
                git.get<Models.Pull?>(
                    provider,
                    "pull:" + repo.lowercase() + "#" + number,
                    GitLive.Companion.TTL_MS,
                    GitLive.Loader { account: Credential -> GitApi.pull(account, repo, number) })
        }
        for (pull in pulls(repo)) if (pull.number == number) return pull
        return null
    }

    override fun issues(repo: String?): MutableList<Models.Issue> {
        val result: MutableList<Models.Issue> = ArrayList<Models.Issue>()
        if (live()) {
            if (repo == null) {
                for (overview in overviews()) result.addAll(overview.issues)
                result.sortByDescending { it.updatedAt }
                return result
            }
            val provider = providerOf(repo)
            val read: MutableList<Models.Issue>? = if (provider == null)
                null
            else
                git.get<MutableList<Models.Issue>>(
                    provider,
                    "issues:" + repo.lowercase(),
                    GitLive.Companion.TTL_MS,
                    GitLive.Loader { account: Credential -> GitApi.issues(account, repo) })
            if (read != null) result.addAll(read)
            return result
        }
        for (issue in DemoData.issues()) if (repo == null || issue.repo.equals(
                repo,
                ignoreCase = true
            )
        ) result.add(issue)
        return result
    }

    override fun issue(repo: String?, number: Int): Models.Issue? {
        if (live()) {
            val provider = providerOf(repo)
            return if (provider == null || repo == null)
                null
            else
                git.get<Models.Issue?>(
                    provider,
                    "issue:" + repo.lowercase() + "#" + number,
                    GitLive.Companion.TTL_MS,
                    GitLive.Loader { account: Credential -> GitApi.issue(account, repo, number) })
        }
        for (issue in issues(repo)) if (issue.number == number) return issue
        return null
    }

    override fun releases(repo: String?): MutableList<Models.Release> {
        val found = repo(repo)
        if (found == null) return ArrayList<Models.Release>()
        if (!found.live) return ArrayList<Models.Release>(found.releases)
        val provider = GitProvider.of(found.provider)
        val read = git.get<MutableList<Models.Release>>(
            provider, "releases:" + found.fullName.lowercase(), GitLive.Companion.TTL_MS,
            GitLive.Loader { account: Credential -> GitApi.releases(account, found.fullName) })
        return if (read == null) ArrayList<Models.Release>() else ArrayList<Models.Release>(read)
    }

    override fun needsYou(): MutableList<Models.FactoryItem> {
        if (!live()) return DemoData.needsYou()
        val items: MutableList<Models.FactoryItem> = ArrayList<Models.FactoryItem>()
        val seen: MutableSet<String?> = HashSet<String?>()
        for (overview in overviews()) {
            for (pull in overview.review) {
                if (!seen.add("review " + pull.repo + "#" + pull.number)) continue
                items.add(
                    item(
                        "review",
                        "Review " + shortName(pull.repo) + " #" + pull.number,
                        pull.title + (if (pull.author == null) "" else " · from " + pull.author),
                        pull.repo,
                        pull.number,
                        pull.updatedAt
                    )
                )
            }
            for (pull in overview.mine) {
                if (pull.checks != Models.CheckStatus.FAILING || !seen.add("failing " + pull.repo + "#" + pull.number)) continue
                items.add(
                    item(
                        "failing",
                        "Checks failing on " + shortName(pull.repo) + " #" + pull.number,
                        pull.title,
                        pull.repo,
                        pull.number,
                        pull.updatedAt
                    )
                )
            }
        }
        items.sortByDescending { it.at }
        return items
    }

    override fun activity(): MutableList<Models.FactoryItem> {
        if (!live()) return DemoData.activity()
        val items: MutableList<Models.FactoryItem> = ArrayList<Models.FactoryItem>()
        for (overview in overviews()) {
            for (pull in overview.mine) {
                val kind = if (pull.checks == Models.CheckStatus.FAILING)
                    "failing"
                else
                    if (pull.checks == Models.CheckStatus.PASSING) "passed" else "pull"
                val checks =
                    if ("failing" == kind) " · checks failing" else if ("passed" == kind) " · checks passed" else ""
                items.add(
                    item(
                        kind,
                        pull.title,
                        place(pull.repo, pull.number, pull.updatedAt) + checks,
                        pull.repo,
                        pull.number,
                        pull.updatedAt
                    )
                )
            }
            for (pull in overview.merged) {
                items.add(
                    item(
                        "merged",
                        "Merged: " + pull.title,
                        place(pull.repo, pull.number, pull.updatedAt),
                        pull.repo,
                        pull.number,
                        pull.updatedAt
                    )
                )
            }
            for (issue in overview.issues) {
                items.add(
                    item(
                        "issue",
                        issue.title,
                        place(issue.repo, issue.number, issue.updatedAt),
                        issue.repo,
                        issue.number,
                        issue.updatedAt
                    )
                )
            }
        }
        items.sortByDescending { it.at }
        return if (items.size > 8) ArrayList<Models.FactoryItem>(items.subList(0, 8)) else items
    }

    override fun factoryBadge(): Int {
        if (live()) return needsYou().size
        return if (previews.previewSignedIn()) DemoData.needsYou().size else 0
    }

    // -----------------------------------------------------------------------------------------
    // You and Assistant
    override fun accounts(): MutableList<Models.Account> {
        if (!live()) return if (previews.previewSignedIn()) DemoData.accounts() else ArrayList<Models.Account>()
        val result: MutableList<Models.Account> = ArrayList<Models.Account>()
        for (saved in Accounts.accounts()) {
            val account = Models.Account()
            account.preview = false
            account.provider = saved.provider.label
            account.login = saved.login
            account.handle = saved.handle()
            account.name = if (saved.name == null || saved.name.trim { it <= ' ' }
                    .isEmpty()) saved.login else saved.name.trim { it <= ' ' }
            account.initials = initials(account.name.orEmpty())
            account.host = Uri.parse(saved.provider.webBase).getHost()
            account.scopes =
                if (saved.scopes.isEmpty()) null else TextUtils.join(", ", saved.scopes)
            account.avatarUrl = saved.avatarUrl
            account.needsToken = saved.needsSignIn()
            account.primary = result.isEmpty()
            result.add(account)
        }
        return result
    }

    override fun signedIn(): Boolean {
        return live() || previews.previewSignedIn()
    }

    override fun deviceCode(): String {
        return DemoData.DEVICE_CODE
    }

    override fun drafts(): MutableList<Models.Draft> {
        val result = storedDrafts()
        if (previews.on()) {
            for (draft in DemoData.drafts()) if (!hiddenDemoDrafts.contains(draft.id)) result.add(
                draft
            )
        }
        result.sortByDescending { it.updatedAt }
        return result
    }

    override fun draft(id: String?): Models.Draft? {
        for (draft in drafts()) if (draft.id == id) return draft
        return null
    }

    override fun saveDraft(draft: Models.Draft) {
        if (draft.preview) {
            // Editing a sample draft keeps a real copy and hides the sample.
            hiddenDemoDrafts.add(draft.id)
            draft.preview = false
            draft.id = null
        }
        if (draft.id == null) draft.id = System.currentTimeMillis().toString(36)
        draft.updatedAt = System.currentTimeMillis()
        val stored = storedDrafts()
        stored.removeIf { existing -> existing.id == draft.id }
        stored.add(draft)
        writeDrafts(stored)
    }

    override fun deleteDraft(id: String?) {
        hiddenDemoDrafts.add(id)
        val stored = storedDrafts()
        stored.removeIf { existing -> existing.id == id }
        writeDrafts(stored)
    }

    private fun storedDrafts(): MutableList<Models.Draft> {
        val result: MutableList<Models.Draft> = ArrayList<Models.Draft>()
        try {
            val array = JSONArray(previews.prefs().getString(Previews.KEY_DRAFTS, "[]"))
            for (i in 0..<array.length()) {
                val json = array.optJSONObject(i)
                if (json != null && !json.isNull("id")) result.add(Models.Draft.Companion.fromJson(json))
            }
        } catch (ignored: JSONException) { /* Starts over empty. */
        }
        return result
    }

    private fun writeDrafts(drafts: MutableList<Models.Draft>) {
        val array = JSONArray()
        for (draft in drafts) array.put(draft.toJson())
        val editor = previews.prefs().edit()
        editor.putString(Previews.KEY_DRAFTS, array.toString()).apply()
    }

    companion object {
        /** The detailed log is on for this long after the user turns it on (mirrors `DebugLog.ON_MS`). */
        private val LOG_ON_MS = 7L * 24 * 60 * 60 * 1000
        private const val LOG_FILES = 4

        fun parse(entry: JSONObject): Models.Applet {
            val applet = Models.Applet()
            applet.entry = entry
            applet.id = entry.optString("appletId")
            applet.name = Ui.str(entry, "name") ?: applet.id
            applet.accent = Ui.str(entry, "accent")
            applet.icon = Ui.str(entry, "icon")
            applet.version = Ui.str(entry, "version")
            applet.source = Ui.str(entry, "source")
            applet.sourceKind = Ui.str(entry, "sourceKind")
            applet.repository = Ui.str(entry, "repository")
            if (applet.repository == null && applet.fromRepository()) applet.repository =
                Ui.repositoryOf(applet.source)
            applet.privateRepo = entry.optBoolean("private")
            applet.updateProblem = Ui.str(entry, "updateProblem")
            applet.path = Ui.str(entry, "path")
            applet.publisher = Ui.str(entry, "publisher")
            applet.bundleSha256 = Ui.str(entry, "bundleSha256")
            applet.origins = Ui.strings(entry.optJSONArray("origins"))
            applet.services = Ui.strings(entry.optJSONArray("services"))
            applet.localServices = Ui.strings(entry.optJSONArray("localServices"))
            applet.storage = entry.optBoolean("storage")
            applet.installedAt = entry.optLong("installedAt")
            applet.incompatible = "incompatible" == entry.optString("status")
            applet.notificationsDeclared = entry.optJSONObject("notifications") != null
            val mismatches = entry.optJSONArray("mismatches")
            var i = 0
            while (mismatches != null && i < mismatches.length()) {
                val mismatch = mismatches.optJSONObject(i)
                if (mismatch != null) {
                    applet.mismatches.add(
                        mismatch.optString("field") + ": " + mismatch.optString("applet") + " → " + mismatch.optString(
                            "host"
                        )
                    )
                }
                i++
            }
            val update = entry.optJSONObject("update")
            if (update != null) {
                val parsed = Models.Update()
                parsed.version = Ui.str(update, "version")
                parsed.incompatible = Ui.str(update, "incompatible")
                parsed.prerelease = update.optBoolean("prerelease")
                parsed.withdrawn = update.optBoolean("withdrawn")
                parsed.gainsStorage = update.optBoolean("gainsStorage")
                parsed.newOrigins = Ui.strings(update.optJSONArray("newOrigins"))
                parsed.newServices = Ui.strings(update.optJSONArray("newServices"))
                applet.update = parsed
            }
            val branch = Ui.str(entry, "branch")
            applet.channel =
                if (branch != null) "Branch " + branch else Copy.channel(applet.sourceKind)
            applet.channelPreview = false
            DemoData.fillExtras(applet)
            return applet
        }

        private fun read(
            file: File,
            appletId: String,
            appletName: String,
            into: MutableList<Models.LogLine>
        ) {
            if (!file.isFile()) return
            try {
                BufferedReader(
                    InputStreamReader(
                        FileInputStream(file),
                        StandardCharsets.UTF_8
                    )
                ).use { reader ->
                    while (true) {
                        val text = reader.readLine() ?: break
                        if (text.isEmpty()) continue
                        try {
                            into.add(line(JSONObject(text), text, appletId, appletName))
                        } catch (ignored: JSONException) { /* A torn last line. */
                        }
                    }
                }
            } catch (ignored: IOException) { /* The log rotated while reading. */
            }
        }

        /** One detailed-log line, with its level, category and type pill from the plan's mapping. */
        fun line(
            json: JSONObject,
            text: String?,
            appletId: String?,
            appletName: String?
        ): Models.LogLine {
            val line = Models.LogLine()
            line.json = text
            line.time = json.optLong("t")
            line.src = json.optString("src")
            line.event = json.optString("ev")
            line.appletId = appletId
            line.appletName = appletName
            val detail = json.optJSONObject("d")
            line.code = if (detail == null) null else Ui.str(detail, "code")
            line.documentId =
                if (detail == null) null else firstOf(detail, "document", "documentId", "doc")
            line.requestId =
                if (detail == null) null else firstOf(detail, "request", "requestId", "id")
            val message: String? =
                if (detail == null) null else firstOf(detail, "message", "msg", "text", "url")
            line.message =
                if (message != null) message else if (detail == null || detail.length() == 0) line.event else line.event + " " + detail

            val src = line.src.orEmpty()
            val event = line.event.orEmpty().lowercase()
            if (src == "client") line.category = Models.Category.APPLET_UI
            else if (src.startsWith("page:")) line.category = Models.Category.PAGE
            else if (src == "shell") line.category = Models.Category.ANDROID
            else if (src.startsWith("service.")) line.category =
                if (event.contains("fetch") || event.contains("http")) Models.Category.NETWORK else Models.Category.SERVELET
            else if (event.contains("install") || event.contains("update")) line.category =
                Models.Category.INSTALL
            else line.category = Models.Category.RUNTIME

            if (event.endsWith("error") || event.endsWith("failed") || line.code != null) line.level =
                Models.Level.ERROR
            else if (event.contains("deadline") || event.contains("dropped")) line.level =
                Models.Level.WARNING
            else line.level = Models.Level.INFO

            if (event.contains("console")) line.type = "CONSOLE"
            else if (event.contains("snapshot")) line.type = "SNAPSHOT"
            else if (event.contains("nav") || event.contains("route")) line.type = "NAV"
            else if (event.contains("input") || event.contains("click") || event.contains("type")) line.type =
                "INPUT"
            else if (src.startsWith("service.")) line.type = "SERVELET"
            else line.type = "HOST"
            return line
        }

        private fun firstOf(`object`: JSONObject?, vararg keys: String?): String? {
            for (key in keys) {
                val value = Ui.str(`object`, key)
                if (value != null) return value
            }
            return null
        }

        /** A HEAD to api.github.com within 5 s; `date[0]` gets its Date header, 0 without one. */
        private fun network(date: LongArray): Models.DiagnosticCheck {
            val start = System.currentTimeMillis()
            var connection: HttpURLConnection? = null
            try {
                connection = URL("https://api.github.com/").openConnection() as HttpURLConnection
                connection.requestMethod = "HEAD"
                connection.setConnectTimeout(5000)
                connection.setReadTimeout(5000)
                val code = connection.getResponseCode()
                date[0] = connection.getHeaderFieldDate("Date", 0)
                val ms = System.currentTimeMillis() - start
                return Models.DiagnosticCheck(
                    "network",
                    "Network reachability",
                    "api.github.com · " + ms + " ms",
                    if (code < 500) "OK" else "HTTP " + code,
                    if (code < 500) Models.CheckState.OK else Models.CheckState.WARNING,
                    false
                )
            } catch (e: Exception) {
                return Models.DiagnosticCheck(
                    "network",
                    "Network reachability",
                    "Can't reach api.github.com",
                    "Offline",
                    Models.CheckState.FAILED,
                    false
                )
            } finally {
                if (connection != null) connection.disconnect()
            }
        }

        /** The phone's clock against GitHub's Date header; more than 5 minutes apart breaks sign-in and checks. */
        private fun clock(serverTime: Long): Models.DiagnosticCheck {
            if (serverTime <= 0) return Models.DiagnosticCheck(
                "clock",
                "Clock",
                "Needs the network check to pass",
                "—",
                Models.CheckState.INFO,
                false
            )
            val skew = abs(System.currentTimeMillis() - serverTime)
            val minutes = skew / 60000
            val off = skew > 5 * 60000
            return Models.DiagnosticCheck(
                "clock",
                "Clock",
                if (off) "This phone's clock is " + minutes + " min off" else "Matches GitHub's clock",
                if (off) minutes.toString() + " min" else "OK",
                if (off) Models.CheckState.WARNING else Models.CheckState.OK,
                false
            )
        }

        /** The last GitHub rate limit Moksha saw on a fetch. */
        private fun rateLimit(): Models.DiagnosticCheck {
            val remaining = Fetcher.lastRateRemaining
            val reset = Fetcher.lastRateReset
            if (remaining == null) return Models.DiagnosticCheck(
                "rate",
                "GitHub rate limit",
                "No GitHub request since Moksha started",
                "—",
                Models.CheckState.INFO,
                false
            )
            val resets =
                if (reset == null) "" else " · resets " + DateFormat.format("HH:mm", reset * 1000)
            return Models.DiagnosticCheck(
                "rate",
                "GitHub rate limit",
                remaining.toString() + " requests left" + resets,
                remaining.toString(),
                if (remaining == 0) Models.CheckState.WARNING else Models.CheckState.OK,
                false
            )
        }

        private fun major(version: String?): String {
            if (version == null) return "—"
            val dot = version.indexOf('.')
            return if (dot < 0) version else version.substring(0, dot)
        }

        /** A copy of a cached live repository with the local flags (installed applets, added) of `local`. */
        private fun liveCopy(read: Models.Repo, local: Models.Repo?): Models.Repo {
            val copy = Models.Repo()
            copy.fullName = read.fullName
            copy.provider = read.provider
            copy.webUrl = read.webUrl
            copy.live = true
            copy.extrasPreview = false
            copy.kind = read.kind
            copy.summary = read.summary
            copy.defaultBranch = read.defaultBranch
            copy.releaseBranch = read.releaseBranch
            copy.visibility = read.visibility
            copy.openPulls = read.openPulls
            copy.openIssues = read.openIssues
            copy.stars = read.stars
            copy.servelets = read.servelets
            copy.appletNames = ArrayList<String>(read.appletNames)
            if (local != null) {
                copy.installedApplets = ArrayList<String>(local.installedApplets)
                copy.added = local.added
                if (!copy.installedApplets.isEmpty()) copy.kind = "Applet"
            }
            return copy
        }

        private fun item(
            kind: String?,
            title: String?,
            detail: String?,
            repo: String?,
            number: Int,
            at: Long
        ): Models.FactoryItem {
            val item = Models.FactoryItem(kind, title, detail, repo, number)
            item.at = at
            return item
        }

        /** "hacker-news #42 · 2 h ago". */
        private fun place(repo: String?, number: Int, at: Long): String {
            val ago = Copy.ago(at)
            return shortName(repo) + " #" + number + (if (ago == null) "" else " · " + ago)
        }

        private fun shortName(repo: String?): String {
            if (repo == null) return ""
            val slash = repo.lastIndexOf('/')
            return if (slash < 0) repo else repo.substring(slash + 1)
        }

        private fun initials(name: String): String {
            val result = StringBuilder()
            for (word in name.split("[\\s._-]+".toRegex()).dropLastWhile { it.isEmpty() }
                .toTypedArray()) {
                if (word.isEmpty()) continue
                result.appendCodePoint(Character.toUpperCase(word.codePointAt(0)))
                if (result.length >= 2) break
            }
            return if (result.length == 0) "?" else result.toString()
        }
    }
}
