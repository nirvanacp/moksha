---
name: moksha-handoff
description: Write and verify a workspace reference when work in the Moksha workspace moves between threads, agents or machines. Use when handing work to another thread or agent, briefing a delegated agent or a reviewer, receiving a handoff, or resuming after context compaction in a checkout you did not create.
---

# Workspace handoffs

A workspace reference tells the receiving agent exactly which checkout, branch and commit the work is in, for every repository it touches.

## Writing a reference

- Carry a workspace reference when handing related work to another thread or agent, together with the problem identity when the developer's preferences define one. Include it near the top of newly created problem-specific documents that depend on a checkout, and refresh it when handing work back. A problem can span several worktrees; its identity stays the same. Workspace details belong in the handoff, not the thread title.
- Do not assume another thread receives this conversation or can read a referenced file; include the reference in its opening message or task brief.
- For each repository needed by the next task, record its repository identity, machine, absolute checkout path, branch or detached HEAD, full handoff commit SHA, and working-tree state. Include every workspace repository the task touches, including each applet and servelet repository; each has independent state. Name the development records directory the receiver writes to (`npm run workspace -- records`), with its branch and commit when its `AGENTS.md` makes it a repository, and give the path of each plan or record the task depends on.
- For a review, also specify the base commit and intended scope.
- State whether required commits are local-only or available from a remote branch. If work is uncommitted, list the affected tracked and untracked paths and explain how the receiving agent can access it; a commit SHA alone does not include it.
- Record the AVD name and adb serial of an emulator the work depends on (see **Devices** in the Moksha `AGENTS.md`).

## Receiving a reference

- Treat the reference as a snapshot. Before reviewing, editing, or resuming after compaction, verify the actual repository and checkout with `git worktree list`, `git -C <path> branch --show-current`, `git -C <path> rev-parse HEAD` and `git -C <path> status --short`, and read its applicable instructions. Confirm the handoff commit exists there.
- If HEAD or local changes differ, establish whether the task targets the recorded snapshot or the newer work before making dependent changes. A matching identity, branch name or current directory alone does not identify the right checkout.
- If the checkout is missing, inspect the repository's worktree list and the supplied references. Paths on another machine are location hints, not accessible checkouts. If the required commits or uncommitted changes remain unavailable, report what is missing and ask for access or an updated handoff; do not silently review or change another checkout. Do not push unpublished work merely to transfer context.

## Sharing a checkout

- Reuse the referenced worktree for fixes only when no other agent is writing there. Concurrent writers use separate worktrees based on the required handoff commit, as [moksha-worktrees](../moksha-worktrees/SKILL.md) and **Branches** in the Moksha `AGENTS.md` describe, including the workspace layout for several repositories.
- If a thread cannot change its bound workspace, use the appropriate workspace mechanism or hand back the required location; do not claim the thread moved.
- Never stash, discard or reset someone else's work to reuse a checkout.

## Public and private details

Keep machine names, absolute paths and private repository details in conversation handoffs or documents whose audience permits them. Public documents use portable repository, branch and commit references for public work only; supply local and private checkout details separately in the handoff. Follow the existing layer-specific document locations. Do not create a registry or extra document solely for workspace metadata, or retrofit historical documents unless requested.

## At completion or handoff

Identify the checkout and resulting commits per repository, remaining uncommitted work, and whether another agent is still writing there or that state is unknown. Update the workspace reference when work moves or its branch changes, and preserve the problem identity.

## Resume work

Include the requested finish line, settled decisions, completed milestones with evidence, running checks, blockers and next independent step. Distinguish permissions still valid for this task from actions requiring a fresh request. Identify missing attachments. Recheck changed revisions before relying on earlier results.
