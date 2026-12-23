---
name: moksha-open-pull-requests
description: Push authorized task branches and open pull requests across Moksha, MStack and independent applet, servelet and records repositories.
---

# Open pull requests

Follow these steps only when the user asks you to push or to open pull requests. The rules in **Version control** of the Moksha `AGENTS.md` still hold: never push to `main`, never merge, and push to `develop` only as **Direct push to `develop`** below describes. Paths are relative to the Moksha root.

Every repository in the workspace has its own remote, so each one needs its own push and its own pull request. A request for "a pull request" or "the PR" means one for every repository that has work to publish, not only the repository the conversation started in.

## Before and after every push

Apply these checks to normal pushes, direct pushes and review fixes. Verify the expected Git root, branch and HEAD against the task commits. Fetch origin and inspect the complete outgoing range against the actual destination (for a new branch use the intended base). Check that every intended commit is present and every outgoing commit belongs to the requested work. Stop on missing, unexpected or diverged history or a missing base. If a plain push follows local work on `develop`, use the branch selection procedure to create a task branch at the confirmed tip without moving `develop`. Never publish unrelated commits. Recheck after any preparation commits.

After pushing compare `git -C <path> ls-remote origin refs/heads/<branch>` with the intended SHA. Report discrepancies before continuing to dependent repositories. Never infer success from a local tracking ref. Remote policy can be stricter than agent authorization.

## MStack

Check MStack explicitly even when the workspace listing omits it. Inspect the task's MStack commits and `git ls-tree HEAD -- mstack` in the outgoing Moksha revision. A clean submodule can still contain unpublished commits. If the checkout is absent and the pin changed, initialize it before verification.

- For MStack task commits, follow the task branch steps inside `mstack/`. Push to its own origin and open or update its own PR against `develop`. Include the PR URL and verified SHA in the handoff. A Moksha PR cannot carry the submodule's file changes.
- For a pin change alone, verify the selected commit is already available upstream. Do not open an empty MStack PR. If neither changed, skip MStack publication.
- Before publishing a new pin, fetch the MStack remote and verify the exact pinned commit is reachable from the intended remote branch. If unavailable, hold the dependent Moksha push and explain why. Link the MStack PR in the dependent PR when one exists. Before Moksha lands, verify the commit remains reachable on the MStack base branch. If a squash changed the SHA, refresh and recheck the pin against the integrated commit.

For an explicitly authorized direct push, apply the same pin checks and follow the direct push rules below. A direct push alone does not authorize a PR to `main`.

## Task branches

1. **Find the repositories that have work to publish.** For each workspace repository the task changed, run `git -C <path> fetch origin` and `git -C <path> log --oneline origin/develop..HEAD`. A repository whose current branch has no commits beyond `origin/develop` gets no push and no pull request. Name every repository and its commit count in a progress update before pushing.
2. Finish the checks for each changed owner before publication. Validate applets with local SDK packages. Keep unpublished artifacts out of Git. If an owner is blocked, report it and continue independent authorized work.
3. **Push and open, in dependency order.** For each repository with commits, work on its own task branch (not `main` or `develop`), push that branch to its own `origin`, and open a pull request against that repository's `develop`, its default branch. When several repositories have commits, open all their pull requests in the same task, with MStack before a dependent Moksha pin, then shared servelets and the applet repositories (a repository before the ones that depend on it), and the development records directory last, when its `AGENTS.md` makes it a repository with a remote, so it can name the public pull requests. A pull request that needs another repository's pull request says so in its description.
4. **SSH fallback.** If `git push` over SSH fails with `Permission denied (publickey)` while `gh auth status` shows a signed-in account, push over HTTPS with `gh`'s token for that one command: `git -c credential.helper= -c 'credential.helper=!gh auth git-credential' push https://github.com/<owner>/<repo>.git <branch>`. Do not pass `-u` with a URL and do not change git config. A push to a URL leaves `origin/<branch>` stale, so fetch it back the same way into `refs/remotes/origin/<branch>`.
5. **Run `gh` in the right repository.** `gh` picks the GitHub repository from the directory it runs in. Run every `gh` command from inside the repository it concerns (`cd <path> && gh pr create --base develop ...`), or pass `--repo` with the repository named by `git -C <path> remote get-url origin`.
6. **Update, do not duplicate.** If a pull request is already open for the branch, push to update it instead of opening another one.
7. **Keep the public boundary.** A public repository's pull request, its description, and every comment or reply the agent posts on it must not mention or link a private repository. A private repository's pull request may name the public pull requests it records. Nothing public names a file in `.developer/`.
8. **Report.** In the final response, give the pull request URL for each repository, or say that a repository had nothing to publish. If a push or pull request fails in one repository, report which one failed and why, and do not claim the others cover it.


To watch the pull requests afterwards, the user asks for babysitting: see [moksha-babysit-pull-requests](../moksha-babysit-pull-requests/SKILL.md).

## Direct push to `develop`

Use this only when the developer explicitly asks, in the current request, to push directly to `develop` (**Pushing and pull requests** in the Moksha `AGENTS.md`). A plain request to push takes the steps above.

1. For each repository the request covers, confirm it is on `develop` with a clean working tree, run `git -C <path> fetch origin`, and list `git -C <path> log --oneline origin/develop..HEAD`. Name every repository and its commits in a progress update before pushing. A repository on another branch is not pushed to `develop`: that would be a merge, which only the developer does.
2. Push in the dependency order of step 3 above with `git -C <path> push origin develop`, never with force. Use step 4 only for an SSH authentication failure before a push reaches the remote. Never retry a rejected update.
3. If a push is refused, because a ruleset protects the branch or `origin/develop` has commits the local branch lacks, stop the publication sequence and report the refusal. Do not rebase, merge or force.
4. Report each repository's pushed commit range, or why it was not pushed. No pull request is opened.

## Report readiness

Distinguish push order from merge dependencies. For each PR give the base, head, checks, unresolved blockers and consequences of merging. Identify independent PRs. Lead with any reason to wait before giving the merge order. Check the reviewed revision against the preview. A push to main can publish missing SDK versions. See [release preparation](../moksha-release/SKILL.md). Never recommend bypassing branch protections.
