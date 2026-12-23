---
name: moksha-branches
description: Select and verify branches before edits, commits or worktree creation in a Moksha task. Use again if a checkout changes.
---

# Branch selection

Run from the Moksha root. For MStack updates explicitly include `mstack/` in the same branch decision. The workspace repository listing omits it. Confirm `git -C mstack rev-parse --show-toplevel` resolves to the submodule itself. Compare its HEAD and status with `git ls-tree HEAD -- mstack`. A fresh submodule can have a detached HEAD. Resolve unexpected differences before editing or staging a pin. Reading unchanged guidance alone requires no branch switch.

Include the Git owner of every affected path, including shared servelets, and the resolved records path only when its instructions opt into version control. Check `git -C <directory> rev-parse --show-toplevel` even when the workspace listing omits a repository. For a linked checkout resolve records policy first, then create any required paired worktree on the selected branch before writing. Never switch a checkout another thread uses.

### Branches

Every change is committed by default, so the branch each repository has checked out decides where the work lands. Two situations put it in the wrong place without anyone noticing:

- **An integration branch.** `main` and `develop` collect finished work. Commits made on them directly skip the branch and pull request that should carry the change.
- **Mismatched branch names.** One task's work belongs on the same branch name in every repository, because the worktrees of one task are paired by branch name and the pull requests of one task are read together. A repository left on another branch, or detached, from earlier work gets this task's commits mixed into that work.

Before the first edit of any change task, check the branches. This applies to documents and records as well as code. It does not apply to question-only tasks, which make no edits.

1. List the current branch of every workspace repository the task may change: Moksha and each applet or servelet repository (`node tools/workspace.mjs repositories` prints them). Run `git -C <path> branch --show-current`. Empty output means HEAD is detached.
2. Ask the developer one question that covers every problem found, when either of these is true:
   - any repository is on `main` or `develop`;
   - the repositories are on different branches, or one is detached.

   Skip the question when the user has already said which branches to use for this task, in the request or earlier in the conversation. Skip it too when every repository is on the same branch and that branch is neither `main` nor `develop`.
3. The question names each repository and its branch, says which problem applies, and offers these choices:
   - **New branch:** the developer types a name, and every repository switches to it. Suggest a name that follows **Branch names**.
   - **One existing branch:** every repository switches to the branch one of them already has, named in the question, usually the branch of the repository the task changes most. Offer this only when the names differ. When that branch is `main` or `develop`, say that this choice keeps the work on that integration branch.
   - **Keep as is:** the work continues on the current branches, mismatched or on `main` or `develop`.
4. To switch a repository, run `git -C <path> switch <branch>` when the branch already exists in it, otherwise `git -C <path> switch -c <branch>`, which creates it from that repository's current commit. Uncommitted changes move with the switch. If git refuses, because the branch is checked out in another worktree or the uncommitted changes conflict, stop, report which repository refused and why, and ask again. Never stash, discard or reset changes to make a switch succeed.
5. Ask once per task. The answer holds for the rest of the task, including after context compaction, until a repository's branch changes again or the developer asks for a different branch. A delegated agent does not ask: it uses the branches its brief names, and if they do not match the checkout it stops and reports.
6. Name the branch of each repository next to its commits in the final response.

Committing locally on `develop` is allowed when the developer chose it in that question or in the request. Pushing to `main` is never an agent's step, and pushing to `develop` needs the developer's explicit request: see **Pushing and pull requests**.

#### Branch names

Every branch in every repository of the workspace is `main`, `develop` or `<type>/<name>`. Use the same name in every repository of one task.

- `<type>` is one of:
  - `feat` for new features and capabilities;
  - `fix` for bug fixes;
  - `proto` for prototypes, such as `proto/settings-screens`;
  - `chore` for tooling, configuration, guidance and other maintenance;
  - `docs` for documents and records only;
  - `backup` for snapshots of another branch, such as `backup/phase-8-3cc5c29`.
- `<name>` uses lowercase letters, digits, `.`, `_` and `-`, and names the task in a few words, such as `feat/website-bar` or `fix/session-restore`. No further `/`.
- Branches that start with `sudo/` skip the rule. They are for the developer only: an agent creates one only when the user names that exact branch.

The hooks from Moksha's `tools/git-hooks/install.sh` enforce the rule in every repository, when a branch is created and when a new branch is pushed. Branches that already exist are never blocked.

When an agent creates a branch or worktree, it picks the type from the task and a name that follows the rule. When the developer asks for a name that breaks the rule, the agent suggests the closest valid name and asks which one to use. When a hook refuses a name, the agent chooses a valid name; it never bypasses a hook with `--no-verify`, `core.hooksPath` or a `sudo/` name of its own choosing.

## Confirm the checkout

After selection record the absolute Git root, branch, HEAD and existing changes per repository. Before every commit compare `git -C <path> rev-parse --show-toplevel`, `branch --show-current`, `rev-parse HEAD` and `status --short` against that snapshot. An unborn branch has no HEAD yet. Inspect the staged diff, exclude unrelated changes and commit only intended paths. Update the expected HEAD and list of task commits after each commit. If the checkout changed unexpectedly, stop dependent edits and resolve the discrepancy. Keep an unchanged decision across steps.
