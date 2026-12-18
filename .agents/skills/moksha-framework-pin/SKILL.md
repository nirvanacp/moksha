---
name: moksha-framework-pin
description: Commit a change in the hacklet/ framework submodule and record the new pin in Moksha, in the right order. Use when a task changes any file under hacklet/, or when Moksha must build with a newer or different framework commit.
---

# Framework changes and the pin

`hacklet/` is the framework repository `nirvanacp/hacklet`, checked out as a submodule. Moksha records only the commit it builds with, the pin. Files under `hacklet/` belong to the framework repository even though the folder sits inside Moksha.

1. **Branch.** Put `hacklet/` on the task's branch, the same name Moksha uses: `git -C hacklet switch <branch>`, or `git -C hacklet switch -c <branch>` to create it. A submodule is often detached at the pin; commit only after it is on a branch.
2. **Commit in the framework first.** Run the framework's checks from `hacklet/` (`npm run check:names`, `npm run typecheck`, `npm test`), then commit with `git -C hacklet ...`. Never stage `hacklet/` paths from Moksha.
3. **Record the pin in Moksha.** `git add hacklet` and commit it in Moksha, in the same task when the platform change needs the framework change. The pin commit comes after the framework commit, so it can name it.
4. **Publish in order, when the user asks for a push.** The framework branch is pushed before the Moksha branch, so nobody fetches a Moksha commit whose pin does not exist on `nirvanacp/hacklet`. Commits stay local until the user asks; a local pin to a local framework commit is fine in the meantime. Say in the final response that the pinned commit is local-only.

## Which commits may be pinned

- Moksha's `develop` may pin any framework commit that is on a branch of `nirvanacp/hacklet`.
- A release to `main` must pin the framework release tag `hacklet-v<version>`. `npm run workspace -- pin` prints the pinned commit, and `npm run workspace -- pin --release` checks the release rule.
- The framework version is one of the versions the developer controls: see **Versions** in the Moksha `AGENTS.md`.

## Keeping the submodule in step

`npm run setup` sets `submodule.recurse`, so checkouts and pulls in Moksha move `hacklet/` to the pin. After switching Moksha branches, check `git -C hacklet status` before editing: the submodule may be detached at another commit than the one your framework branch has.
