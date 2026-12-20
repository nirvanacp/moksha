package computer.nirvana.moksha.settings.data

import computer.nirvana.moksha.git.Credential
import computer.nirvana.moksha.git.GitHttp
import computer.nirvana.moksha.git.GitHttp.GitException
import computer.nirvana.moksha.git.GitProvider
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.max

/**
 * Reads GitHub and GitLab for Factory, read-only, on a background thread, and turns the answers
 * into [Models]. GitHub's overview is one GraphQL query (searches carry each pull request's
 * check state); everything else is REST. A GitLab project is addressed by its URL-encoded path.
 */
internal object GitApi {
    private const val LIST = 30
    private const val COMMENTS = 5

    // -----------------------------------------------------------------------------------------
    // Overview
    private val PR_FIELDS =
        ("... on PullRequest { number title url updatedAt merged state headRefName baseRefName "
                + "author { login } repository { nameWithOwner } comments { totalCount } "
                + "commits(last: 1) { nodes { commit { statusCheckRollup { state } } } } }")
    private val ISSUE_FIELDS = ("... on Issue { number title url updatedAt state author { login } "
            + "repository { nameWithOwner } comments { totalCount } labels(first: 5) { nodes { name } } }")

    @Throws(IOException::class)
    fun overview(git: Credential): Overview {
        return if (git.provider == GitProvider.GITLAB) gitlabOverview(git) else githubOverview(git)
    }

    @Throws(IOException::class)
    private fun githubOverview(git: Credential): Overview {
        val query = ("query {"
                + " review: search(query: \"is:open is:pr archived:false review-requested:@me\", type: ISSUE, first: 20) { nodes { " + PR_FIELDS + " } }"
                + " mine: search(query: \"is:open is:pr archived:false author:@me sort:updated-desc\", type: ISSUE, first: " + LIST + ") { nodes { " + PR_FIELDS + " } }"
                + " merged: search(query: \"is:pr is:merged author:@me sort:updated-desc\", type: ISSUE, first: 5) { nodes { " + PR_FIELDS + " } }"
                + " issues: search(query: \"is:open is:issue archived:false involves:@me sort:updated-desc\", type: ISSUE, first: " + LIST + ") { nodes { " + ISSUE_FIELDS + " } }"
                + " }")
        val body = JSONObject()
        try {
            body.put("query", query)
        } catch (e: JSONException) {
            throw IOException(e)
        }
        val answer = `object`(GitHttp.postJson(git.graphql(), git, body.toString()))
        val data = answer.optJSONObject("data")
        if (data == null) {
            val errors = answer.optJSONArray("errors")
            val message = if (errors != null && errors.length() > 0) errors.optJSONObject(0)
                .optString("message") else "No data"
            throw GitException(GitException.Kind.HTTP, 200, message)
        }
        val overview = Overview()
        for (node in nodes(data.optJSONObject("review"))) overview.review.add(graphPull(node))
        for (node in nodes(data.optJSONObject("mine"))) overview.mine.add(graphPull(node))
        for (node in nodes(data.optJSONObject("merged"))) overview.merged.add(graphPull(node))
        for (node in nodes(data.optJSONObject("issues"))) overview.issues.add(graphIssue(node))
        return overview
    }

    private fun nodes(search: JSONObject?): MutableList<JSONObject> {
        val result: MutableList<JSONObject> = ArrayList<JSONObject>()
        val nodes = if (search == null) null else search.optJSONArray("nodes")
        if (nodes == null) return result
        for (i in 0..<nodes.length()) {
            val node = nodes.optJSONObject(i)
            if (node != null && node.has("number")) result.add(node)
        }
        return result
    }

    private fun graphPull(node: JSONObject): Models.Pull {
        val pull = livePull()
        pull.repo = str(node.optJSONObject("repository"), "nameWithOwner")
        pull.number = node.optInt("number")
        pull.title = str(node, "title")
        pull.webUrl = str(node, "url")
        pull.updatedAt = time(str(node, "updatedAt"))
        pull.merged = node.optBoolean("merged")
        pull.open = "OPEN" == str(node, "state")
        pull.branch = str(node, "headRefName")
        pull.base = str(node, "baseRefName")
        pull.author = login(node.optJSONObject("author"), "login")
        pull.comments = count(node.optJSONObject("comments"))
        pull.checks = Models.CheckStatus.NONE
        val commits = node.optJSONObject("commits")
        val last = if (commits == null) null else commits.optJSONArray("nodes")
        if (last != null && last.length() > 0) {
            val commit = if (last.optJSONObject(0) == null) null else last.optJSONObject(0)
                .optJSONObject("commit")
            val rollup = if (commit == null) null else commit.optJSONObject("statusCheckRollup")
            if (rollup != null) pull.checks = rollupStatus(str(rollup, "state"))
        }
        finishPull(pull)
        return pull
    }

    private fun graphIssue(node: JSONObject): Models.Issue {
        val issue = liveIssue()
        issue.repo = str(node.optJSONObject("repository"), "nameWithOwner")
        issue.number = node.optInt("number")
        issue.title = str(node, "title")
        issue.webUrl = str(node, "url")
        issue.updatedAt = time(str(node, "updatedAt"))
        issue.open = "OPEN" == str(node, "state")
        issue.author = login(node.optJSONObject("author"), "login")
        issue.comments = count(node.optJSONObject("comments"))
        val labels = node.optJSONObject("labels")
        val names = if (labels == null) null else labels.optJSONArray("nodes")
        if (names != null) for (i in 0..<names.length()) {
            val name =
                if (names.optJSONObject(i) == null) null else str(names.optJSONObject(i), "name")
            if (name != null) issue.labels.add(name)
        }
        issue.ago = Copy.ago(issue.updatedAt)
        return issue
    }

    private fun rollupStatus(state: String?): Models.CheckStatus {
        if (state == null) return Models.CheckStatus.NONE
        when (state) {
            "SUCCESS" -> return Models.CheckStatus.PASSING
            "FAILURE", "ERROR" -> return Models.CheckStatus.FAILING
            "PENDING", "EXPECTED" -> return Models.CheckStatus.RUNNING
            else -> return Models.CheckStatus.NONE
        }
    }

    @Throws(IOException::class)
    private fun gitlabOverview(git: Credential): Overview {
        val api = git.api()
        val overview = Overview()
        for (item in array(
            GitHttp.get(
                (api + "/merge_requests?scope=all&state=opened&per_page=20&reviewer_username="
                        + GitHttp.encode(git.login)), git
            )
        )) overview.review.add(labPull(item, null))
        for (item in array(
            GitHttp.get(
                api + "/merge_requests?scope=created_by_me&state=opened&order_by=updated_at&per_page=" + LIST,
                git
            )
        )) overview.mine.add(labPull(item, null))
        val issues: MutableMap<String?, Models.Issue> = LinkedHashMap<String?, Models.Issue>()
        for (scope in arrayOf<String?>("assigned_to_me", "created_by_me")) {
            for (item in array(
                GitHttp.get(
                    api + "/issues?scope=" + scope + "&state=opened&order_by=updated_at&per_page=" + LIST,
                    git
                )
            )) {
                val issue = labIssue(item, null)
                issues.putIfAbsent(issue.repo + "#" + issue.number, issue)
            }
        }
        overview.issues.addAll(issues.values)
        overview.issues.sortByDescending { it.updatedAt }
        return overview
    }

    // -----------------------------------------------------------------------------------------
    // Repositories
    /** The user's repositories, most recently changed first. */
    @Throws(IOException::class)
    fun repos(git: Credential): MutableList<Models.Repo> {
        val result: MutableList<Models.Repo> = ArrayList<Models.Repo>()
        if (git.provider == GitProvider.GITLAB) {
            for (item in array(
                GitHttp.get(
                    git.api() + "/projects?membership=true&archived=false&order_by=last_activity_at&per_page=50",
                    git
                )
            )) result.add(labRepo(item))
        } else {
            for (item in array(
                GitHttp.get(
                    git.api() + "/user/repos?sort=updated&per_page=50",
                    git
                )
            )) {
                if (!item.optBoolean("archived")) result.add(hubRepo(item))
            }
        }
        return result
    }

    /** One repository. */
    @Throws(IOException::class)
    fun repo(git: Credential, fullName: String?): Models.Repo {
        if (git.provider == GitProvider.GITLAB) return labRepo(
            `object`(
                GitHttp.get(
                    project(
                        git,
                        fullName
                    ), git
                )
            )
        )
        return hubRepo(`object`(GitHttp.get(git.api() + "/repos/" + fullName, git)))
    }

    private fun hubRepo(item: JSONObject): Models.Repo {
        val repo = liveRepo("GitHub")
        repo.fullName = str(item, "full_name").orEmpty()
        repo.webUrl = str(item, "html_url")
        repo.summary = str(item, "description")
        repo.defaultBranch = str(item, "default_branch")
        repo.visibility = if (item.optBoolean("private")) "Private" else "Public"
        repo.stars = item.optInt("stargazers_count")
        // GitHub counts open pull requests in open_issues_count; Factory shows the exact numbers from the lists.
        repo.openIssues = item.optInt("open_issues_count")
        return repo
    }

    private fun labRepo(item: JSONObject): Models.Repo {
        val repo = liveRepo("GitLab")
        repo.fullName = str(item, "path_with_namespace").orEmpty()
        repo.webUrl = str(item, "web_url")
        repo.summary = str(item, "description")
        repo.defaultBranch = str(item, "default_branch")
        val visibility = str(item, "visibility")
        repo.visibility = if (visibility == null) null else visibility.substring(0, 1)
            .uppercase() + visibility.substring(1)
        repo.stars = item.optInt("star_count")
        repo.openIssues = item.optInt("open_issues_count")
        return repo
    }

    private fun liveRepo(provider: String): Models.Repo {
        val repo = Models.Repo()
        repo.provider = provider
        repo.live = true
        repo.extrasPreview = false
        repo.kind = "Repository"
        return repo
    }

    /** Open pull requests (merge requests) of one repository, most recently changed first. */
    @Throws(IOException::class)
    fun pulls(git: Credential, repo: String?): MutableList<Models.Pull> {
        val result: MutableList<Models.Pull> = ArrayList<Models.Pull>()
        if (git.provider == GitProvider.GITLAB) {
            for (item in array(
                GitHttp.get(
                    project(
                        git,
                        repo
                    ) + "/merge_requests?state=opened&order_by=updated_at&per_page=" + LIST,
                    git
                )
            )) result.add(labPull(item, repo))
        } else {
            for (item in array(
                GitHttp.get(
                    git.api() + "/repos/" + repo + "/pulls?state=open&sort=updated&direction=desc&per_page=" + LIST,
                    git
                )
            )) result.add(hubPull(item, repo))
        }
        return result
    }

    /** Open issues of one repository, without GitHub's pull requests. */
    @Throws(IOException::class)
    fun issues(git: Credential, repo: String?): MutableList<Models.Issue> {
        val result: MutableList<Models.Issue> = ArrayList<Models.Issue>()
        if (git.provider == GitProvider.GITLAB) {
            for (item in array(
                GitHttp.get(
                    project(
                        git,
                        repo
                    ) + "/issues?state=opened&order_by=updated_at&per_page=" + LIST,
                    git
                )
            )) result.add(labIssue(item, repo))
        } else {
            for (item in array(
                GitHttp.get(
                    git.api() + "/repos/" + repo + "/issues?state=open&sort=updated&per_page=" + LIST,
                    git
                )
            )) {
                if (!item.has("pull_request")) result.add(hubIssue(item, repo))
            }
        }
        return result
    }

    /** The newest releases of one repository. */
    @Throws(IOException::class)
    fun releases(git: Credential, repo: String?): MutableList<Models.Release> {
        val result: MutableList<Models.Release> = ArrayList<Models.Release>()
        val gitlab = git.provider == GitProvider.GITLAB
        val url = if (gitlab) project(
            git,
            repo
        ) + "/releases?per_page=10" else git.api() + "/repos/" + repo + "/releases?per_page=10"
        for (item in array(GitHttp.get(url, git))) {
            if (item.optBoolean("draft")) continue
            val at = time(str(item, if (gitlab) "released_at" else "published_at"))
            val name = str(item, "name")
            val tag = str(item, "tag_name")
            val detail =
                (if (at > 0) "Published " + Copy.ago(at) else "Not published") + (if (name != null && name != tag) " · " + name else "")
            val release = Models.Release(tag, detail, false)
            release.prerelease =
                item.optBoolean("prerelease") || item.optBoolean("upcoming_release")
            result.add(release)
        }
        return result
    }

    // -----------------------------------------------------------------------------------------
    // Pull requests and issues
    /** One pull request with its checks and latest comments. */
    @Throws(IOException::class)
    fun pull(git: Credential, repo: String?, number: Int): Models.Pull {
        if (git.provider == GitProvider.GITLAB) return labPullDetail(git, repo, number)
        val pull = hubPull(
            `object`(GitHttp.get(git.api() + "/repos/" + repo + "/pulls/" + number, git)),
            repo
        )
        if (pull.headSha != null) {
            val commit = git.api() + "/repos/" + repo + "/commits/" + pull.headSha
            try {
                hubCheckRuns(git, commit, pull.checkRuns)
                pull.checks = rollup(pull.checkRuns)
            } catch (refused: GitException) {
                // Fine-grained tokens can't read check runs: GitHub answers 403 on private repositories.
                // Show the commit statuses instead, or no checks, rather than failing the whole page.
                if (!refusedOrMissing(refused)) throw refused
                try {
                    hubStatuses(git, commit, pull.checkRuns)
                    pull.checks = rollup(pull.checkRuns)
                } catch (alsoRefused: GitException) {
                    if (!refusedOrMissing(alsoRefused)) throw alsoRefused
                    pull.checkRuns.clear()
                    pull.checks = Models.CheckStatus.UNKNOWN
                }
            }
        }
        pull.commentList.addAll(hubComments(git, repo, number, pull.comments))
        return pull
    }

    private fun refusedOrMissing(error: GitException): Boolean {
        return error.kind == GitException.Kind.NOT_FOUND
                || (error.kind == GitException.Kind.HTTP && error.status == 403)
    }

    @Throws(IOException::class)
    private fun hubCheckRuns(
        git: Credential?,
        commit: String?,
        into: MutableList<Models.CheckRun>
    ) {
        val list = `object`(
            GitHttp.get(
                commit + "/check-runs?per_page=50",
                git
            )
        ).optJSONArray("check_runs")
        if (list != null) for (i in 0..<list.length()) {
            val run = list.optJSONObject(i)
            if (run == null) continue
            val status = if ("completed" != str(run, "status"))
                Models.CheckStatus.RUNNING
            else
                conclusion(str(run, "conclusion"))
            val conclusion = str(run, "conclusion")
            val check = Models.CheckRun(
                str(run, "name"),
                if (status == Models.CheckStatus.RUNNING)
                    "Running"
                else
                    if (conclusion == null) "Done" else capital(conclusion.replace('_', ' ')),
                status
            )
            check.duration = duration(time(str(run, "started_at")), time(str(run, "completed_at")))
            into.add(check)
        }
    }

    /** Commit statuses, which fine-grained tokens can read with the Commit statuses permission. */
    @Throws(IOException::class)
    private fun hubStatuses(git: Credential?, commit: String?, into: MutableList<Models.CheckRun>) {
        val list =
            `object`(GitHttp.get(commit + "/status?per_page=50", git)).optJSONArray("statuses")
        if (list != null) for (i in 0..<list.length()) {
            val item = list.optJSONObject(i)
            if (item == null) continue
            val state = str(item, "state")
            val status = rollupStatus(if (state == null) null else state.uppercase())
            val description = str(item, "description")
            into.add(
                Models.CheckRun(
                    str(item, "context"), if (description != null)
                        description
                    else
                        if (state == null) "Done" else capital(state), status
                )
            )
        }
    }

    /** One issue with its latest comments. */
    @Throws(IOException::class)
    fun issue(git: Credential, repo: String?, number: Int): Models.Issue {
        if (git.provider == GitProvider.GITLAB) {
            val base = project(git, repo) + "/issues/" + number
            val issue = labIssue(`object`(GitHttp.get(base, git)), repo)
            issue.commentList.addAll(labNotes(git, base))
            return issue
        }
        val item = `object`(GitHttp.get(git.api() + "/repos/" + repo + "/issues/" + number, git))
        if (item.has("pull_request")) throw GitException(
            GitException.Kind.NOT_FOUND,
            404,
            "That's a pull request"
        )
        val issue = hubIssue(item, repo)
        issue.commentList.addAll(hubComments(git, repo, number, issue.comments))
        return issue
    }

    private fun hubPull(item: JSONObject, repo: String?): Models.Pull {
        val pull = livePull()
        val base = item.optJSONObject("base")
        val head = item.optJSONObject("head")
        pull.repo = if (repo != null) repo else if (base == null) null else str(
            base.optJSONObject("repo"),
            "full_name"
        )
        pull.number = item.optInt("number")
        pull.title = str(item, "title")
        pull.body = blank(str(item, "body"))
        pull.webUrl = str(item, "html_url")
        pull.updatedAt = time(str(item, "updated_at"))
        pull.merged = item.optBoolean("merged") || str(item, "merged_at") != null
        pull.open = "open" == str(item, "state")
        pull.branch = if (head == null) null else str(head, "ref")
        pull.headSha = if (head == null) null else str(head, "sha")
        pull.base = if (base == null) null else str(base, "ref")
        pull.author = login(item.optJSONObject("user"), "login")
        pull.comments = item.optInt("comments")
        pull.files = item.optInt("changed_files")
        pull.additions = item.optInt("additions")
        pull.deletions = item.optInt("deletions")
        if (pull.files > 0) {
            pull.changes.add(arrayOf<String?>("Files changed", pull.files.toString()))
            pull.changes.add(arrayOf<String?>("Lines", "+" + pull.additions + " −" + pull.deletions))
        }
        finishPull(pull)
        return pull
    }

    private fun hubIssue(item: JSONObject, repo: String?): Models.Issue {
        val issue = liveIssue()
        issue.repo = repo
        issue.number = item.optInt("number")
        issue.title = str(item, "title")
        issue.body = blank(str(item, "body"))
        issue.webUrl = str(item, "html_url")
        issue.updatedAt = time(str(item, "updated_at"))
        issue.open = "open" == str(item, "state")
        issue.author = login(item.optJSONObject("user"), "login")
        issue.comments = item.optInt("comments")
        val labels = item.optJSONArray("labels")
        if (labels != null) for (i in 0..<labels.length()) {
            val label = labels.optJSONObject(i)
            val name = if (label == null) labels.optString(i, null) else str(label, "name")
            if (name != null) issue.labels.add(name)
        }
        issue.ago = Copy.ago(issue.updatedAt)
        return issue
    }

    @Throws(IOException::class)
    private fun hubComments(
        git: Credential,
        repo: String?,
        number: Int,
        total: Int
    ): MutableList<Models.Comment> {
        val result: MutableList<Models.Comment> = ArrayList<Models.Comment>()
        if (total <= 0) return result
        // Comments come oldest first; ask for the last page that holds the newest ones.
        val perPage = 30
        val page = max(1, (total + perPage - 1) / perPage)
        val items = array(
            GitHttp.get(
                (git.api() + "/repos/" + repo + "/issues/" + number + "/comments?per_page=" + perPage
                        + "&page=" + page), git
            )
        )
        for (i in max(0, items.size - COMMENTS)..<items.size) {
            val item = items.get(i)
            val user = item.optJSONObject("user")
            val bot = user != null && "Bot" == str(user, "type")
            result.add(
                Models.Comment(
                    login(user, "login"), bot, Copy.ago(time(str(item, "created_at"))), blank(
                        str(item, "body")
                    )
                )
            )
        }
        return result
    }

    private fun labPull(item: JSONObject, repo: String?): Models.Pull {
        val pull = livePull()
        pull.repo = if (repo != null) repo else reference(item, '!')
        pull.number = item.optInt("iid")
        pull.title = str(item, "title")
        pull.body = blank(str(item, "description"))
        pull.webUrl = str(item, "web_url")
        pull.updatedAt = time(str(item, "updated_at"))
        val state = str(item, "state")
        pull.merged = "merged" == state
        pull.open = "opened" == state
        pull.branch = str(item, "source_branch")
        pull.base = str(item, "target_branch")
        pull.author = login(item.optJSONObject("author"), "username")
        pull.comments = item.optInt("user_notes_count")
        val changes = str(item, "changes_count")
        if (changes != null) pull.changes.add(arrayOf<String?>("Files changed", changes))
        val pipeline = item.optJSONObject("head_pipeline")
        if (pipeline != null) pull.checks = pipelineStatus(str(pipeline, "status"))
        finishPull(pull)
        return pull
    }

    @Throws(IOException::class)
    private fun labPullDetail(git: Credential, repo: String?, number: Int): Models.Pull {
        val base = project(git, repo) + "/merge_requests/" + number
        val item = `object`(GitHttp.get(base, git))
        val pull = labPull(item, repo)
        val pipeline = item.optJSONObject("head_pipeline")
        if (pipeline == null) {
            pull.checks = Models.CheckStatus.NONE
        } else {
            for (job in array(
                GitHttp.get(
                    project(
                        git,
                        repo
                    ) + "/pipelines/" + pipeline.optLong("id") + "/jobs?per_page=50",
                    git
                )
            )) {
                val status = pipelineStatus(str(job, "status"))
                val stage = str(job, "stage")
                val check = Models.CheckRun(
                    str(job, "name"),
                    capital(str(job, "status")) + (if (stage != null) " · " + stage else ""),
                    status
                )
                val seconds = job.optDouble("duration", 0.0)
                if (seconds > 0) check.duration = seconds(seconds.toLong())
                pull.checkRuns.add(check)
            }
        }
        pull.commentList.addAll(labNotes(git, base))
        return pull
    }

    private fun labIssue(item: JSONObject, repo: String?): Models.Issue {
        val issue = liveIssue()
        issue.repo = if (repo != null) repo else reference(item, '#')
        issue.number = item.optInt("iid")
        issue.title = str(item, "title")
        issue.body = blank(str(item, "description"))
        issue.webUrl = str(item, "web_url")
        issue.updatedAt = time(str(item, "updated_at"))
        issue.open = "opened" == str(item, "state")
        issue.author = login(item.optJSONObject("author"), "username")
        issue.comments = item.optInt("user_notes_count")
        val labels = item.optJSONArray("labels")
        if (labels != null) for (i in 0..<labels.length()) {
            val label = labels.opt(i)
            if (label is String) issue.labels.add(label)
            else if (label is JSONObject) str(label, "name")?.let { issue.labels.add(it) }
        }
        issue.ago = Copy.ago(issue.updatedAt)
        return issue
    }

    /** The newest people's notes (not GitLab's system notes), oldest of them first. */
    @Throws(IOException::class)
    private fun labNotes(git: Credential?, base: String?): MutableList<Models.Comment> {
        val result: MutableList<Models.Comment> = ArrayList<Models.Comment>()
        for (note in array(
            GitHttp.get(
                base + "/notes?sort=desc&order_by=created_at&per_page=20",
                git
            )
        )) {
            if (note.optBoolean("system")) continue
            val author = note.optJSONObject("author")
            val bot = author != null && author.optBoolean("bot")
            result.add(
                0, Models.Comment(
                    login(author, "username"), bot, Copy.ago(time(str(note, "created_at"))), blank(
                        str(note, "body")
                    )
                )
            )
            if (result.size == COMMENTS) break
        }
        return result
    }

    /** "group/project" from GitLab's references.full ("group/project!12"), or from the web URL. */
    private fun reference(item: JSONObject, mark: Char): String {
        val references = item.optJSONObject("references")
        val full = if (references == null) null else str(references, "full")
        if (full != null && full.lastIndexOf(mark) > 0) return full.substring(
            0,
            full.lastIndexOf(mark)
        )
        val web = str(item, "web_url")
        if (web != null) {
            val split = web.indexOf("/-/")
            val path = if (split > 0) web.substring(0, split) else web
            return path.replaceFirst("^https?://[^/]+/".toRegex(), "")
        }
        return ""
    }

    private fun pipelineStatus(status: String?): Models.CheckStatus {
        if (status == null) return Models.CheckStatus.NONE
        when (status) {
            "success" -> return Models.CheckStatus.PASSING
            "failed" -> return Models.CheckStatus.FAILING
            "canceled", "skipped", "manual" -> return Models.CheckStatus.NONE
            else -> return Models.CheckStatus.RUNNING
        }
    }

    private fun conclusion(conclusion: String?): Models.CheckStatus {
        if (conclusion == null) return Models.CheckStatus.NONE
        when (conclusion) {
            "success", "neutral", "skipped" -> return Models.CheckStatus.PASSING
            "failure", "timed_out", "action_required", "startup_failure" -> return Models.CheckStatus.FAILING
            else -> return Models.CheckStatus.NONE
        }
    }

    private fun rollup(runs: MutableList<Models.CheckRun>): Models.CheckStatus {
        if (runs.isEmpty()) return Models.CheckStatus.NONE
        var running = false
        for (run in runs) {
            if (run.status == Models.CheckStatus.FAILING) return Models.CheckStatus.FAILING
            if (run.status == Models.CheckStatus.RUNNING) running = true
        }
        return if (running) Models.CheckStatus.RUNNING else Models.CheckStatus.PASSING
    }

    // -----------------------------------------------------------------------------------------
    // Helpers
    private fun livePull(): Models.Pull {
        val pull = Models.Pull()
        pull.preview = false
        pull.hasBuild = false
        pull.checks = Models.CheckStatus.UNKNOWN
        return pull
    }

    private fun liveIssue(): Models.Issue {
        val issue = Models.Issue()
        issue.preview = false
        return issue
    }

    /** Release pull requests merge develop into main (the Hacklet branch model). */
    private fun finishPull(pull: Models.Pull) {
        pull.release = "develop" == pull.branch && "main" == pull.base
        pull.ago = Copy.ago(pull.updatedAt)
    }

    private fun project(git: Credential, path: String?): String {
        return git.api() + "/projects/" + GitHttp.encode(path)
    }

    @Throws(IOException::class)
    fun `object`(body: String): JSONObject {
        try {
            return JSONObject(body)
        } catch (e: JSONException) {
            throw GitException(
                GitException.Kind.HTTP,
                200,
                "The server sent something Moksha can't read"
            )
        }
    }

    @Throws(IOException::class)
    private fun array(body: String?): MutableList<JSONObject> {
        try {
            val array = JSONArray(body)
            val result: MutableList<JSONObject> = ArrayList<JSONObject>()
            for (i in 0..<array.length()) if (array.optJSONObject(i) != null) result.add(
                array.optJSONObject(
                    i
                )
            )
            return result
        } catch (e: JSONException) {
            throw GitException(
                GitException.Kind.HTTP,
                200,
                "The server sent something Moksha can't read"
            )
        }
    }

    fun str(json: JSONObject?, key: String?): String? {
        if (json == null || json.isNull(key)) return null
        val value = json.optString(key)
        return if (value.isEmpty()) null else value
    }

    private fun login(user: JSONObject?, key: String?): String {
        val login = str(user, key)
        return if (login == null) "ghost" else login
    }

    private fun count(connection: JSONObject?): Int {
        return if (connection == null) 0 else connection.optInt("totalCount")
    }

    private fun blank(text: String?): String? {
        return if (text == null || text.trim { it <= ' ' }
                .isEmpty()) null else text.trim { it <= ' ' }
    }

    private fun capital(text: String?): String {
        if (text == null || text.isEmpty()) return ""
        return text.substring(0, 1).uppercase() + text.substring(1)
    }

    /** An ISO 8601 time in ms since the epoch, 0 when missing or unreadable. */
    fun time(text: String?): Long {
        if (text == null) return 0
        try {
            return Instant.parse(text).toEpochMilli()
        } catch (e: RuntimeException) {
            try {
                return OffsetDateTime.parse(text).toInstant().toEpochMilli()
            } catch (again: RuntimeException) {
                return 0
            }
        }
    }

    private fun duration(start: Long, end: Long): String? {
        if (start <= 0 || end <= start) return null
        return seconds((end - start) / 1000)
    }

    private fun seconds(seconds: Long): String {
        if (seconds < 60) return seconds.toString() + " s"
        return (seconds / 60).toString() + " min " + (seconds % 60) + " s"
    }

    /** What Factory's home shows: review requests, the user's own open pull requests and their open issues. */
    internal class Overview {
        val review: MutableList<Models.Pull> = ArrayList<Models.Pull>()
        val mine: MutableList<Models.Pull> = ArrayList<Models.Pull>()
        val issues: MutableList<Models.Issue> = ArrayList<Models.Issue>()

        /** Recently merged pull requests of the user's (GitHub only), for Recent activity. */
        val merged: MutableList<Models.Pull> = ArrayList<Models.Pull>()
    }
}
