---
name: moksha-worktrees
description: Create, pair and remove git worktrees in the Moksha workspace, where Moksha and each applet repository are separate repositories. Use when a task needs its own checkout, when several agents would otherwise write in one working tree, or when a worktree must be removed or pruned.
---

# Worktrees

A git worktree belongs to one repository. The workspace finder takes the applets folder of the main checkout when the worktree's own `applets/` holds no repository. Branch names follow **Branch names** in the Moksha `AGENTS.md`; use the same name in every repository of one task.

## Moksha

- Make a Moksha worktree with `git worktree add -b <branch> <path>`, then run `npm run setup` inside it, which installs the local npm workspaces and branch hooks.
- Applets and ordinary records default to the main checkout. Run `node tools/workspace.mjs records` and read the returned directory's instructions. Only pair a records worktree if that policy requires it. Resolve again and check its path and branch before writes. Remove any paired records worktree before removing Moksha. Use the main checkout's personal preferences when the worktree has none.
- The branch name hooks are installed once per clone (`npm run setup`, or `sh tools/git-hooks/install.sh`). Every worktree of a repository uses that repository's hooks.

## Applets

- Make a worktree of the applet repository with `git -C applets/<owner>/<repository> worktree add -b <branch> <path>`.
- To build it with a Moksha worktree, point that worktree's uncommitted `moksha.workspace.json` at a folder that holds the applet worktree, with an absolute `applets.directory`.
- Never symlink or copy a repository's working tree in place of a worktree; that shares one working tree between agents or splits its history.

## Committing and removing

- In a detached worktree, create a branch with `git -C <path> switch -c <branch>` before committing.
- `git worktree remove` refuses while changes are uncommitted. Commit the work first, then remove each worktree with `git -C <main checkout> worktree remove <worktree>`.
- When a worktree folder was already deleted, run `git -C <main checkout> worktree prune`.

When the work moves to another thread or agent, hand it off with [moksha-handoff](../moksha-handoff/SKILL.md).
