---
name: moksha-set-up-workspace
description: Prepare a Moksha clone or worktree, add an applet repository to the workspace, and install or repair the branch name hooks. Use for a fresh clone, after cloning another applet repository, when `npm run workspace -- check` fails, or when two applets share one id.
---

# Set up the workspace

The workspace is a clone of `nirvanacp/moksha` with the framework in its `hacklet/` submodule and applet repositories cloned into the untracked `applets/` folder. [CONTRIBUTING.md](../../../CONTRIBUTING.md) lists the required tool versions. Paths are relative to the Moksha root.

## A clone or a new worktree

1. `npm run setup`. It checks out the submodule, sets `submodule.recurse` so checkouts and pulls keep the submodule at its pin, creates `applets/`, installs the framework's dependencies and the branch name hooks.
2. `npm ci` for Moksha's own tools.
3. `npm run workspace -- check` verifies the layout. `npm run workspace -- applets` lists the applets it finds, and `node tools/workspace.mjs repositories` prints Moksha, Hacklet and every applet repository.
4. The development records directory `.developer/` needs no setup: an agent creates it the first time it saves a record ([moksha-developer-records](../moksha-developer-records/SKILL.md)). A team that shares a records repository clones it into `.developer/` instead.

`hacklet.workspace.json` says where the framework checkout and the applets folder are, relative to the Moksha root or absolute; by default `hacklet` and `applets`.

## Adding an applet repository

1. Clone it into `applets/<owner>/<repository>`. Moksha finds its applets by the `id` in each `applet.json`, not by folder name; a repository holds one applet at its root or several in folders up to 6 levels below it.
2. Run `npm run setup` again (or `sh tools/git-hooks/install.sh`), so the new clone gets the branch name hooks.
3. Two applets with one id in the applets folder fail the build. Keep one of them; ask the user which when both hold work.
4. Treat the repository as private unless its own instructions or the user say it is public.
5. To build it against this checkout's framework, run `node <moksha>/hacklet/scripts/link-framework.mjs .` from the applet repository; it installs the checkout's `hacklet` package there.

## The branch name hooks

`tools/git-hooks/install.sh` links two hooks into Moksha, Hacklet and every applet repository:

- `reference-transaction` refuses to create a branch with a bad name, through `git branch`, `git switch -c`, `git checkout -b` or `git worktree add -b`.
- `pre-push` refuses to push a new remote branch with a bad name, because git does not show the new name of `git branch -m` to the first hook.

Branches that already exist are never blocked. Never bypass a hook with `--no-verify`, `core.hooksPath` or a `sudo/` name of your own choosing; choose a valid name instead (see **Branch names** in the Moksha `AGENTS.md`).
