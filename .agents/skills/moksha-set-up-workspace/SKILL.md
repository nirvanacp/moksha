---
name: moksha-set-up-workspace
description: Prepare a Moksha clone or worktree, add an applet repository to the workspace, and install or repair the branch name hooks. Use for a fresh clone, after cloning another applet repository, when `npm run workspace -- check` fails, or when two applets share one id.
---

# Set up the workspace

Use Node and npm from the root package manifest. Install Rust with the repository toolchain and configure the Android SDK as in [CONTRIBUTING.md](../../../CONTRIBUTING.md).

1. In the new checkout run `npm run setup`. It installs the locked workspaces, builds the JavaScript packages, creates the applets directory and installs the branch hooks.
2. Run `npm run workspace -- check` and `npm run build:local`. The latter creates ignored artifacts in `target/local`. Use `node cli/moksha/bin/moksha.mjs doctor` to check the artifacts.
3. Keep the records policy in the root instructions. Resolve `node tools/workspace.mjs records` for every linked worktree.
4. Clone independent applets into `applets/<owner>/<repository>`. List them with `node tools/workspace.mjs applets`. Resolve duplicate IDs with the developer before continuing. Discovery reads only this checkout's `applets/` folder and has no override.
5. Reinstall hooks with `sh tools/git-hooks/install.sh` after adding an applet. Verify `node tools/workspace.mjs repositories`. The reference-transaction and pre-push hooks enforce branch names. Never disable them or bypass a refusal.
