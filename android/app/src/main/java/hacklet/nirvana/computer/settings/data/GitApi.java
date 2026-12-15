package hacklet.nirvana.computer.settings.data;

import hacklet.nirvana.computer.settings.data.Models.CheckRun;
import hacklet.nirvana.computer.settings.data.Models.CheckStatus;
import hacklet.nirvana.computer.settings.data.Models.Comment;
import hacklet.nirvana.computer.settings.data.Models.Issue;
import hacklet.nirvana.computer.settings.data.Models.Pull;
import hacklet.nirvana.computer.settings.data.Models.Release;
import hacklet.nirvana.computer.settings.data.Models.Repo;
import hacklet.nirvana.computer.git.Credential;
import hacklet.nirvana.computer.git.GitHttp;
import hacklet.nirvana.computer.git.GitProvider;
import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads GitHub and GitLab for Factory, read-only, on a background thread, and turns the answers
 * into {@link Models}. GitHub's overview is one GraphQL query (searches carry each pull request's
 * check state); everything else is REST. A GitLab project is addressed by its URL-encoded path.
 */
final class GitApi {
    private GitApi() {}

    private static final int LIST = 30;
    private static final int COMMENTS = 5;

    /** What Factory's home shows: review requests, the user's own open pull requests and their open issues. */
    static final class Overview {
        final List<Pull> review = new ArrayList<>(), mine = new ArrayList<>();
        final List<Issue> issues = new ArrayList<>();
        /** Recently merged pull requests of the user's (GitHub only), for Recent activity. */
        final List<Pull> merged = new ArrayList<>();
    }

    // -----------------------------------------------------------------------------------------
    // Overview

    private static final String PR_FIELDS = "... on PullRequest { number title url updatedAt merged state headRefName baseRefName "
        + "author { login } repository { nameWithOwner } comments { totalCount } "
        + "commits(last: 1) { nodes { commit { statusCheckRollup { state } } } } }";
    private static final String ISSUE_FIELDS = "... on Issue { number title url updatedAt state author { login } "
        + "repository { nameWithOwner } comments { totalCount } labels(first: 5) { nodes { name } } }";

    static Overview overview(Credential git) throws IOException {
        return git.provider == GitProvider.GITLAB ? gitlabOverview(git) : githubOverview(git);
    }

    private static Overview githubOverview(Credential git) throws IOException {
        String query = "query {"
            + " review: search(query: \"is:open is:pr archived:false review-requested:@me\", type: ISSUE, first: 20) { nodes { " + PR_FIELDS + " } }"
            + " mine: search(query: \"is:open is:pr archived:false author:@me sort:updated-desc\", type: ISSUE, first: " + LIST + ") { nodes { " + PR_FIELDS + " } }"
            + " merged: search(query: \"is:pr is:merged author:@me sort:updated-desc\", type: ISSUE, first: 5) { nodes { " + PR_FIELDS + " } }"
            + " issues: search(query: \"is:open is:issue archived:false involves:@me sort:updated-desc\", type: ISSUE, first: " + LIST + ") { nodes { " + ISSUE_FIELDS + " } }"
            + " }";
        JSONObject body = new JSONObject();
        try {
            body.put("query", query);
        } catch (JSONException e) {
            throw new IOException(e);
        }
        JSONObject answer = object(GitHttp.postJson(git.graphql(), git, body.toString()));
        JSONObject data = answer.optJSONObject("data");
        if (data == null) {
            JSONArray errors = answer.optJSONArray("errors");
            String message = errors != null && errors.length() > 0 ? errors.optJSONObject(0).optString("message") : "No data";
            throw new GitHttp.GitException(GitHttp.GitException.Kind.HTTP, 200, message);
        }
        Overview overview = new Overview();
        for (JSONObject node : nodes(data.optJSONObject("review"))) overview.review.add(graphPull(node));
        for (JSONObject node : nodes(data.optJSONObject("mine"))) overview.mine.add(graphPull(node));
        for (JSONObject node : nodes(data.optJSONObject("merged"))) overview.merged.add(graphPull(node));
        for (JSONObject node : nodes(data.optJSONObject("issues"))) overview.issues.add(graphIssue(node));
        return overview;
    }

    private static List<JSONObject> nodes(JSONObject search) {
        List<JSONObject> result = new ArrayList<>();
        JSONArray nodes = search == null ? null : search.optJSONArray("nodes");
        if (nodes == null) return result;
        for (int i = 0; i < nodes.length(); i++) {
            JSONObject node = nodes.optJSONObject(i);
            if (node != null && node.has("number")) result.add(node);
        }
        return result;
    }

    private static Pull graphPull(JSONObject node) {
        Pull pull = livePull();
        pull.repo = str(node.optJSONObject("repository"), "nameWithOwner");
        pull.number = node.optInt("number");
        pull.title = str(node, "title");
        pull.webUrl = str(node, "url");
        pull.updatedAt = time(str(node, "updatedAt"));
        pull.merged = node.optBoolean("merged");
        pull.open = "OPEN".equals(str(node, "state"));
        pull.branch = str(node, "headRefName");
        pull.base = str(node, "baseRefName");
        pull.author = login(node.optJSONObject("author"), "login");
        pull.comments = count(node.optJSONObject("comments"));
        pull.checks = CheckStatus.NONE;
        JSONObject commits = node.optJSONObject("commits");
        JSONArray last = commits == null ? null : commits.optJSONArray("nodes");
        if (last != null && last.length() > 0) {
            JSONObject commit = last.optJSONObject(0) == null ? null : last.optJSONObject(0).optJSONObject("commit");
            JSONObject rollup = commit == null ? null : commit.optJSONObject("statusCheckRollup");
            if (rollup != null) pull.checks = rollupStatus(str(rollup, "state"));
        }
        finishPull(pull);
        return pull;
    }

    private static Issue graphIssue(JSONObject node) {
        Issue issue = liveIssue();
        issue.repo = str(node.optJSONObject("repository"), "nameWithOwner");
        issue.number = node.optInt("number");
        issue.title = str(node, "title");
        issue.webUrl = str(node, "url");
        issue.updatedAt = time(str(node, "updatedAt"));
        issue.open = "OPEN".equals(str(node, "state"));
        issue.author = login(node.optJSONObject("author"), "login");
        issue.comments = count(node.optJSONObject("comments"));
        JSONObject labels = node.optJSONObject("labels");
        JSONArray names = labels == null ? null : labels.optJSONArray("nodes");
        if (names != null) for (int i = 0; i < names.length(); i++) {
            String name = names.optJSONObject(i) == null ? null : str(names.optJSONObject(i), "name");
            if (name != null) issue.labels.add(name);
        }
        issue.ago = Copy.ago(issue.updatedAt);
        return issue;
    }

    private static CheckStatus rollupStatus(String state) {
        if (state == null) return CheckStatus.NONE;
        switch (state) {
            case "SUCCESS": return CheckStatus.PASSING;
            case "FAILURE": case "ERROR": return CheckStatus.FAILING;
            case "PENDING": case "EXPECTED": return CheckStatus.RUNNING;
            default: return CheckStatus.NONE;
        }
    }

    private static Overview gitlabOverview(Credential git) throws IOException {
        String api = git.api();
        Overview overview = new Overview();
        for (JSONObject item : array(GitHttp.get(api + "/merge_requests?scope=all&state=opened&per_page=20&reviewer_username="
            + GitHttp.encode(git.login), git))) overview.review.add(labPull(item, null));
        for (JSONObject item : array(GitHttp.get(api + "/merge_requests?scope=created_by_me&state=opened&order_by=updated_at&per_page=" + LIST,
            git))) overview.mine.add(labPull(item, null));
        Map<String, Issue> issues = new LinkedHashMap<>();
        for (String scope : new String[] {"assigned_to_me", "created_by_me"}) {
            for (JSONObject item : array(GitHttp.get(api + "/issues?scope=" + scope + "&state=opened&order_by=updated_at&per_page=" + LIST,
                git))) {
                Issue issue = labIssue(item, null);
                issues.putIfAbsent(issue.repo + "#" + issue.number, issue);
            }
        }
        overview.issues.addAll(issues.values());
        overview.issues.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return overview;
    }

    // -----------------------------------------------------------------------------------------
    // Repositories

    /** The user's repositories, most recently changed first. */
    static List<Repo> repos(Credential git) throws IOException {
        List<Repo> result = new ArrayList<>();
        if (git.provider == GitProvider.GITLAB) {
            for (JSONObject item : array(GitHttp.get(git.api() + "/projects?membership=true&archived=false&order_by=last_activity_at&per_page=50",
                git))) result.add(labRepo(item));
        } else {
            for (JSONObject item : array(GitHttp.get(git.api() + "/user/repos?sort=updated&per_page=50", git))) {
                if (!item.optBoolean("archived")) result.add(hubRepo(item));
            }
        }
        return result;
    }

    /** One repository. */
    static Repo repo(Credential git, String fullName) throws IOException {
        if (git.provider == GitProvider.GITLAB) return labRepo(object(GitHttp.get(project(git, fullName), git)));
        return hubRepo(object(GitHttp.get(git.api() + "/repos/" + fullName, git)));
    }

    private static Repo hubRepo(JSONObject item) {
        Repo repo = liveRepo("GitHub");
        repo.fullName = str(item, "full_name");
        repo.webUrl = str(item, "html_url");
        repo.summary = str(item, "description");
        repo.defaultBranch = str(item, "default_branch");
        repo.visibility = item.optBoolean("private") ? "Private" : "Public";
        repo.stars = item.optInt("stargazers_count");
        // GitHub counts open pull requests in open_issues_count; Factory shows the exact numbers from the lists.
        repo.openIssues = item.optInt("open_issues_count");
        return repo;
    }

    private static Repo labRepo(JSONObject item) {
        Repo repo = liveRepo("GitLab");
        repo.fullName = str(item, "path_with_namespace");
        repo.webUrl = str(item, "web_url");
        repo.summary = str(item, "description");
        repo.defaultBranch = str(item, "default_branch");
        String visibility = str(item, "visibility");
        repo.visibility = visibility == null ? null : visibility.substring(0, 1).toUpperCase(Locale.ROOT) + visibility.substring(1);
        repo.stars = item.optInt("star_count");
        repo.openIssues = item.optInt("open_issues_count");
        return repo;
    }

    private static Repo liveRepo(String provider) {
        Repo repo = new Repo();
        repo.provider = provider;
        repo.live = true;
        repo.extrasPreview = false;
        repo.kind = "Repository";
        return repo;
    }

    /** Open pull requests (merge requests) of one repository, most recently changed first. */
    static List<Pull> pulls(Credential git, String repo) throws IOException {
        List<Pull> result = new ArrayList<>();
        if (git.provider == GitProvider.GITLAB) {
            for (JSONObject item : array(GitHttp.get(project(git, repo) + "/merge_requests?state=opened&order_by=updated_at&per_page=" + LIST,
                git))) result.add(labPull(item, repo));
        } else {
            for (JSONObject item : array(GitHttp.get(git.api() + "/repos/" + repo + "/pulls?state=open&sort=updated&direction=desc&per_page=" + LIST,
                git))) result.add(hubPull(item, repo));
        }
        return result;
    }

    /** Open issues of one repository, without GitHub's pull requests. */
    static List<Issue> issues(Credential git, String repo) throws IOException {
        List<Issue> result = new ArrayList<>();
        if (git.provider == GitProvider.GITLAB) {
            for (JSONObject item : array(GitHttp.get(project(git, repo) + "/issues?state=opened&order_by=updated_at&per_page=" + LIST,
                git))) result.add(labIssue(item, repo));
        } else {
            for (JSONObject item : array(GitHttp.get(git.api() + "/repos/" + repo + "/issues?state=open&sort=updated&per_page=" + LIST,
                git))) {
                if (!item.has("pull_request")) result.add(hubIssue(item, repo));
            }
        }
        return result;
    }

    /** The newest releases of one repository. */
    static List<Release> releases(Credential git, String repo) throws IOException {
        List<Release> result = new ArrayList<>();
        boolean gitlab = git.provider == GitProvider.GITLAB;
        String url = gitlab ? project(git, repo) + "/releases?per_page=10" : git.api() + "/repos/" + repo + "/releases?per_page=10";
        for (JSONObject item : array(GitHttp.get(url, git))) {
            if (item.optBoolean("draft")) continue;
            long at = time(str(item, gitlab ? "released_at" : "published_at"));
            String name = str(item, "name");
            String tag = str(item, "tag_name");
            String detail = (at > 0 ? "Published " + Copy.ago(at) : "Not published") + (name != null && !name.equals(tag) ? " · " + name : "");
            Release release = new Release(tag, detail, false);
            release.prerelease = item.optBoolean("prerelease") || item.optBoolean("upcoming_release");
            result.add(release);
        }
        return result;
    }

    // -----------------------------------------------------------------------------------------
    // Pull requests and issues

    /** One pull request with its checks and latest comments. */
    static Pull pull(Credential git, String repo, int number) throws IOException {
        if (git.provider == GitProvider.GITLAB) return labPullDetail(git, repo, number);
        Pull pull = hubPull(object(GitHttp.get(git.api() + "/repos/" + repo + "/pulls/" + number, git)), repo);
        if (pull.headSha != null) {
            String commit = git.api() + "/repos/" + repo + "/commits/" + pull.headSha;
            try {
                hubCheckRuns(git, commit, pull.checkRuns);
                pull.checks = rollup(pull.checkRuns);
            } catch (GitHttp.GitException refused) {
                // Fine-grained tokens can't read check runs: GitHub answers 403 on private repositories.
                // Show the commit statuses instead, or no checks, rather than failing the whole page.
                if (!refusedOrMissing(refused)) throw refused;
                try {
                    hubStatuses(git, commit, pull.checkRuns);
                    pull.checks = rollup(pull.checkRuns);
                } catch (GitHttp.GitException alsoRefused) {
                    if (!refusedOrMissing(alsoRefused)) throw alsoRefused;
                    pull.checkRuns.clear();
                    pull.checks = CheckStatus.UNKNOWN;
                }
            }
        }
        pull.commentList.addAll(hubComments(git, repo, number, pull.comments));
        return pull;
    }

    private static boolean refusedOrMissing(GitHttp.GitException error) {
        return error.kind == GitHttp.GitException.Kind.NOT_FOUND
            || (error.kind == GitHttp.GitException.Kind.HTTP && error.status == 403);
    }

    private static void hubCheckRuns(Credential git, String commit, List<CheckRun> into) throws IOException {
        JSONArray list = object(GitHttp.get(commit + "/check-runs?per_page=50", git)).optJSONArray("check_runs");
        if (list != null) for (int i = 0; i < list.length(); i++) {
            JSONObject run = list.optJSONObject(i);
            if (run == null) continue;
            CheckStatus status = !"completed".equals(str(run, "status")) ? CheckStatus.RUNNING
                : conclusion(str(run, "conclusion"));
            String conclusion = str(run, "conclusion");
            CheckRun check = new CheckRun(str(run, "name"), status == CheckStatus.RUNNING ? "Running"
                : conclusion == null ? "Done" : capital(conclusion.replace('_', ' ')), status);
            check.duration = duration(time(str(run, "started_at")), time(str(run, "completed_at")));
            into.add(check);
        }
    }

    /** Commit statuses, which fine-grained tokens can read with the Commit statuses permission. */
    private static void hubStatuses(Credential git, String commit, List<CheckRun> into) throws IOException {
        JSONArray list = object(GitHttp.get(commit + "/status?per_page=50", git)).optJSONArray("statuses");
        if (list != null) for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String state = str(item, "state");
            CheckStatus status = rollupStatus(state == null ? null : state.toUpperCase(java.util.Locale.ROOT));
            String description = str(item, "description");
            into.add(new CheckRun(str(item, "context"), description != null ? description
                : state == null ? "Done" : capital(state), status));
        }
    }

    /** One issue with its latest comments. */
    static Issue issue(Credential git, String repo, int number) throws IOException {
        if (git.provider == GitProvider.GITLAB) {
            String base = project(git, repo) + "/issues/" + number;
            Issue issue = labIssue(object(GitHttp.get(base, git)), repo);
            issue.commentList.addAll(labNotes(git, base));
            return issue;
        }
        JSONObject item = object(GitHttp.get(git.api() + "/repos/" + repo + "/issues/" + number, git));
        if (item.has("pull_request")) throw new GitHttp.GitException(GitHttp.GitException.Kind.NOT_FOUND, 404, "That's a pull request");
        Issue issue = hubIssue(item, repo);
        issue.commentList.addAll(hubComments(git, repo, number, issue.comments));
        return issue;
    }

    private static Pull hubPull(JSONObject item, String repo) {
        Pull pull = livePull();
        JSONObject base = item.optJSONObject("base"), head = item.optJSONObject("head");
        pull.repo = repo != null ? repo : base == null ? null : str(base.optJSONObject("repo"), "full_name");
        pull.number = item.optInt("number");
        pull.title = str(item, "title");
        pull.body = blank(str(item, "body"));
        pull.webUrl = str(item, "html_url");
        pull.updatedAt = time(str(item, "updated_at"));
        pull.merged = item.optBoolean("merged") || str(item, "merged_at") != null;
        pull.open = "open".equals(str(item, "state"));
        pull.branch = head == null ? null : str(head, "ref");
        pull.headSha = head == null ? null : str(head, "sha");
        pull.base = base == null ? null : str(base, "ref");
        pull.author = login(item.optJSONObject("user"), "login");
        pull.comments = item.optInt("comments");
        pull.files = item.optInt("changed_files");
        pull.additions = item.optInt("additions");
        pull.deletions = item.optInt("deletions");
        if (pull.files > 0) {
            pull.changes.add(new String[] {"Files changed", String.valueOf(pull.files)});
            pull.changes.add(new String[] {"Lines", "+" + pull.additions + " −" + pull.deletions});
        }
        finishPull(pull);
        return pull;
    }

    private static Issue hubIssue(JSONObject item, String repo) {
        Issue issue = liveIssue();
        issue.repo = repo;
        issue.number = item.optInt("number");
        issue.title = str(item, "title");
        issue.body = blank(str(item, "body"));
        issue.webUrl = str(item, "html_url");
        issue.updatedAt = time(str(item, "updated_at"));
        issue.open = "open".equals(str(item, "state"));
        issue.author = login(item.optJSONObject("user"), "login");
        issue.comments = item.optInt("comments");
        JSONArray labels = item.optJSONArray("labels");
        if (labels != null) for (int i = 0; i < labels.length(); i++) {
            JSONObject label = labels.optJSONObject(i);
            String name = label == null ? labels.optString(i, null) : str(label, "name");
            if (name != null) issue.labels.add(name);
        }
        issue.ago = Copy.ago(issue.updatedAt);
        return issue;
    }

    private static List<Comment> hubComments(Credential git, String repo, int number, int total) throws IOException {
        List<Comment> result = new ArrayList<>();
        if (total <= 0) return result;
        // Comments come oldest first; ask for the last page that holds the newest ones.
        int perPage = 30, page = Math.max(1, (total + perPage - 1) / perPage);
        List<JSONObject> items = array(GitHttp.get(git.api() + "/repos/" + repo + "/issues/" + number + "/comments?per_page=" + perPage
            + "&page=" + page, git));
        for (int i = Math.max(0, items.size() - COMMENTS); i < items.size(); i++) {
            JSONObject item = items.get(i);
            JSONObject user = item.optJSONObject("user");
            boolean bot = user != null && "Bot".equals(str(user, "type"));
            result.add(new Comment(login(user, "login"), bot, Copy.ago(time(str(item, "created_at"))), blank(str(item, "body"))));
        }
        return result;
    }

    private static Pull labPull(JSONObject item, String repo) {
        Pull pull = livePull();
        pull.repo = repo != null ? repo : reference(item, '!');
        pull.number = item.optInt("iid");
        pull.title = str(item, "title");
        pull.body = blank(str(item, "description"));
        pull.webUrl = str(item, "web_url");
        pull.updatedAt = time(str(item, "updated_at"));
        String state = str(item, "state");
        pull.merged = "merged".equals(state);
        pull.open = "opened".equals(state);
        pull.branch = str(item, "source_branch");
        pull.base = str(item, "target_branch");
        pull.author = login(item.optJSONObject("author"), "username");
        pull.comments = item.optInt("user_notes_count");
        String changes = str(item, "changes_count");
        if (changes != null) pull.changes.add(new String[] {"Files changed", changes});
        JSONObject pipeline = item.optJSONObject("head_pipeline");
        if (pipeline != null) pull.checks = pipelineStatus(str(pipeline, "status"));
        finishPull(pull);
        return pull;
    }

    private static Pull labPullDetail(Credential git, String repo, int number) throws IOException {
        String base = project(git, repo) + "/merge_requests/" + number;
        JSONObject item = object(GitHttp.get(base, git));
        Pull pull = labPull(item, repo);
        JSONObject pipeline = item.optJSONObject("head_pipeline");
        if (pipeline == null) {
            pull.checks = CheckStatus.NONE;
        } else {
            for (JSONObject job : array(GitHttp.get(project(git, repo) + "/pipelines/" + pipeline.optLong("id") + "/jobs?per_page=50",
                git))) {
                CheckStatus status = pipelineStatus(str(job, "status"));
                String stage = str(job, "stage");
                CheckRun check = new CheckRun(str(job, "name"), capital(str(job, "status")) + (stage != null ? " · " + stage : ""), status);
                double seconds = job.optDouble("duration", 0);
                if (seconds > 0) check.duration = seconds((long) seconds);
                pull.checkRuns.add(check);
            }
        }
        pull.commentList.addAll(labNotes(git, base));
        return pull;
    }

    private static Issue labIssue(JSONObject item, String repo) {
        Issue issue = liveIssue();
        issue.repo = repo != null ? repo : reference(item, '#');
        issue.number = item.optInt("iid");
        issue.title = str(item, "title");
        issue.body = blank(str(item, "description"));
        issue.webUrl = str(item, "web_url");
        issue.updatedAt = time(str(item, "updated_at"));
        issue.open = "opened".equals(str(item, "state"));
        issue.author = login(item.optJSONObject("author"), "username");
        issue.comments = item.optInt("user_notes_count");
        JSONArray labels = item.optJSONArray("labels");
        if (labels != null) for (int i = 0; i < labels.length(); i++) {
            Object label = labels.opt(i);
            if (label instanceof String) issue.labels.add((String) label);
            else if (label instanceof JSONObject && str((JSONObject) label, "name") != null) issue.labels.add(str((JSONObject) label, "name"));
        }
        issue.ago = Copy.ago(issue.updatedAt);
        return issue;
    }

    /** The newest people's notes (not GitLab's system notes), oldest of them first. */
    private static List<Comment> labNotes(Credential git, String base) throws IOException {
        List<Comment> result = new ArrayList<>();
        for (JSONObject note : array(GitHttp.get(base + "/notes?sort=desc&order_by=created_at&per_page=20", git))) {
            if (note.optBoolean("system")) continue;
            JSONObject author = note.optJSONObject("author");
            boolean bot = author != null && author.optBoolean("bot");
            result.add(0, new Comment(login(author, "username"), bot, Copy.ago(time(str(note, "created_at"))), blank(str(note, "body"))));
            if (result.size() == COMMENTS) break;
        }
        return result;
    }

    /** "group/project" from GitLab's references.full ("group/project!12"), or from the web URL. */
    private static String reference(JSONObject item, char mark) {
        JSONObject references = item.optJSONObject("references");
        String full = references == null ? null : str(references, "full");
        if (full != null && full.lastIndexOf(mark) > 0) return full.substring(0, full.lastIndexOf(mark));
        String web = str(item, "web_url");
        if (web != null) {
            int split = web.indexOf("/-/");
            String path = split > 0 ? web.substring(0, split) : web;
            return path.replaceFirst("^https?://[^/]+/", "");
        }
        return "";
    }

    private static CheckStatus pipelineStatus(String status) {
        if (status == null) return CheckStatus.NONE;
        switch (status) {
            case "success": return CheckStatus.PASSING;
            case "failed": return CheckStatus.FAILING;
            case "canceled": case "skipped": case "manual": return CheckStatus.NONE;
            default: return CheckStatus.RUNNING;
        }
    }

    private static CheckStatus conclusion(String conclusion) {
        if (conclusion == null) return CheckStatus.NONE;
        switch (conclusion) {
            case "success": case "neutral": case "skipped": return CheckStatus.PASSING;
            case "failure": case "timed_out": case "action_required": case "startup_failure": return CheckStatus.FAILING;
            default: return CheckStatus.NONE;
        }
    }

    private static CheckStatus rollup(List<CheckRun> runs) {
        if (runs.isEmpty()) return CheckStatus.NONE;
        boolean running = false;
        for (CheckRun run : runs) {
            if (run.status == CheckStatus.FAILING) return CheckStatus.FAILING;
            if (run.status == CheckStatus.RUNNING) running = true;
        }
        return running ? CheckStatus.RUNNING : CheckStatus.PASSING;
    }

    // -----------------------------------------------------------------------------------------
    // Helpers

    private static Pull livePull() {
        Pull pull = new Pull();
        pull.preview = false;
        pull.hasBuild = false;
        pull.checks = CheckStatus.UNKNOWN;
        return pull;
    }

    private static Issue liveIssue() {
        Issue issue = new Issue();
        issue.preview = false;
        return issue;
    }

    /** Release pull requests merge develop into main (the Hacklet branch model). */
    private static void finishPull(Pull pull) {
        pull.release = "develop".equals(pull.branch) && "main".equals(pull.base);
        pull.ago = Copy.ago(pull.updatedAt);
    }

    private static String project(Credential git, String path) {
        return git.api() + "/projects/" + GitHttp.encode(path);
    }

    static JSONObject object(String body) throws IOException {
        try {
            return new JSONObject(body);
        } catch (JSONException e) {
            throw new GitHttp.GitException(GitHttp.GitException.Kind.HTTP, 200, "The server sent something Moksha can't read");
        }
    }

    private static List<JSONObject> array(String body) throws IOException {
        try {
            JSONArray array = new JSONArray(body);
            List<JSONObject> result = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) if (array.optJSONObject(i) != null) result.add(array.optJSONObject(i));
            return result;
        } catch (JSONException e) {
            throw new GitHttp.GitException(GitHttp.GitException.Kind.HTTP, 200, "The server sent something Moksha can't read");
        }
    }

    static String str(JSONObject json, String key) {
        if (json == null || json.isNull(key)) return null;
        String value = json.optString(key, null);
        return value == null || value.isEmpty() ? null : value;
    }

    private static String login(JSONObject user, String key) {
        String login = str(user, key);
        return login == null ? "ghost" : login;
    }

    private static int count(JSONObject connection) { return connection == null ? 0 : connection.optInt("totalCount"); }

    private static String blank(String text) { return text == null || text.trim().isEmpty() ? null : text.trim(); }

    private static String capital(String text) {
        if (text == null || text.isEmpty()) return "";
        return text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }

    /** An ISO 8601 time in ms since the epoch, 0 when missing or unreadable. */
    static long time(String text) {
        if (text == null) return 0;
        try {
            return Instant.parse(text).toEpochMilli();
        } catch (RuntimeException e) {
            try {
                return OffsetDateTime.parse(text).toInstant().toEpochMilli();
            } catch (RuntimeException again) {
                return 0;
            }
        }
    }

    private static String duration(long start, long end) {
        if (start <= 0 || end <= start) return null;
        return seconds((end - start) / 1000);
    }

    private static String seconds(long seconds) {
        if (seconds < 60) return seconds + " s";
        return (seconds / 60) + " min " + (seconds % 60) + " s";
    }
}
