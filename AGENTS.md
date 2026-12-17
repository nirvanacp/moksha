# AGENTS.md

## What Moksha is

Moksha is an Android app that runs user-built applets, built with the Hacklet framework. An applet is a native-feeling web UI, built with any web framework, over one or more live website sessions. Moksha keeps the websites' sessions, history and behavior; the applet owns the screens, data and rules the user asked for, and pages the applet does not customize appear as the website itself in the same session.

## Instruction sets

This file holds the rules for every task in the workspace, in every repository of it. The workspace is a clone of the Moksha repository, with the framework repository in its `hacklet/` submodule and applet repositories cloned into its untracked `applets/` folder (see **Workspace repositories**). Paths in this file are relative to the Moksha root. Three more instruction sets add to it, one for each development layer, and a coding agent is always working in at least one layer:

- A **Hacklet developer** changes the platform: in the Moksha repository the Android shell in `android/app`, the Android JNI binding in `android/native`, the portable Rust host and the shared crates in `crates/`, the Android build in `android/tools/` and the workspace tooling under `tools/`; in the `hacklet/` repository the framework: the `hacklet` package under `hacklet/packages/hacklet/`, its scripts under `hacklet/scripts/`, the Go servelet library under `hacklet/go/` and the shared builder guidance under `hacklet/factory/`. Follow `.developer/AGENTS.md` in the Moksha root for this work. That file exists only in maintainer workspaces. When it exists, read it before starting any platform task, including questions, research, plans, reports and reviews: it defines where every generated platform document (plans, reports, research, reviews, docs) and change record goes, and they go nowhere else. Without it, this file is the complete instruction set for platform work; give platform plans and reports in the response, or ask the user where to save them, and never invent a location.
- An **applet builder** creates or customizes an applet: its website adapters, screens, application rules, stored data and optional backend. Applets live in the applets folder that `hacklet.workspace.json` names (by default `applets/`). The applets folder is untracked; it holds applet repositories, cloned as `applets/<owner>/<repository>/`. A repository holds one applet at its root, or several in folders at any depth up to 6 levels below it, and an applet is found by the `id` in its `applet.json`, not by its folder name. Follow `hacklet/factory/applets/AGENTS.md` for this work, and the applet repository's own `AGENTS.md`.
- A **servelet builder** creates or changes a servelet: an applet's own backend, a Go service with its own SQLite database that runs on the phone. A servelet lives in the repository of the applet it serves, under `servelets/<id>/` beside that applet's `applet.json`. Follow `hacklet/factory/servelets/AGENTS.md` for this work, and the applet repository's own `AGENTS.md`.

Decide the layer from the paths the task changes or is about. Questions, research, plans, reports and reviews belong to a layer too: a plan for shell or host changes is platform work even though it edits no code, and a review of an applet is applet work. A task that changes both layers follows both files for their respective files, and keeps platform capabilities independent of any single applet.

Before making changes, identify which repositories and directories the task concerns; do not assume the current working directory is the target project's root. Keep changes within the requested scope, and run project-specific commands from the appropriate directory or through the workspace scripts.

After context compaction, re-read the instruction files of every layer the task touches before writing documents or code again. A conversation summary is not a source of rules.

Only instructions outside HTML comments are active. Treat all text inside HTML comments as inactive configuration.

Do not edit any `AGENTS.md` file unless the user explicitly asks you to update it.

## Repository map

| Path | What it is | Layer |
| --- | --- | --- |
| `android/app/` | Java shell: activity, launcher, context WebViews, website bar, native Moksha menu, service HTTPS client. Its own `android/app/AGENTS.md` holds the rules for shell UI, such as themes | Platform |
| `android/native/` | Rust crate `hacklet-host-android`: the JNI binding that builds `libhacklet_host.so`, with the Android event sink and logger | Platform |
| `android/tools/` | The APK asset and native build pipeline (`build.mjs`), the service helpers and the benchmark | Platform |
| `crates/host/` | Rust host crate `hacklet-host`, with no Android code: applets, contexts, documents, RPC, storage, services, compatibility, imports, and the `EventSink` and `Logger` traits a binding implements | Platform |
| `crates/servelet-runtime/` | `hacklet-servelet-runtime`: the servelet sandbox, a wasm interpreter with WASI shims and the SQLite bridge, used by the host and runnable on the computer | Platform |
| `crates/contracts/` | `hacklet-contracts`: shell events and commands, document messages, manifest and bundle types, limits, error codes | Platform |
| `tools/` | The setup (`setup.mjs`), the workspace finder (`workspace.mjs`), the package index check, the name check (`check-names.mjs`), the reference applet check (`example.mjs`) and the git hooks | Platform |
| `hacklet.workspace.json` | Where the framework checkout and the applets folder are, relative to the Moksha root or absolute; by default `hacklet` and `applets`. `npm run workspace -- check` verifies the layout, `applets` lists the applets it finds, `pin` prints the framework commit the submodule pins | Platform |
| `hacklet.packages.json` | Applets bundled into the APK, by applet id, with their pinned releases | Platform |
| `hacklet/` | Git submodule: the framework repository `nirvanacp/hacklet`, at the commit Moksha builds with | Platform |
| `hacklet/packages/hacklet/` | The `hacklet` npm package. `src/contracts/` (`hacklet/contracts`): manifest validation, route matching, presentation coordinator, compatibility table, protocol types including page control (locators, read specifications, operations), bundle format, error codes (TypeScript, no DOM). `src/sdk/` (`hacklet/sdk`): the framework-free client (`connect`, contexts, watches, storage, services), the page agent and page modules (`/page`), the data layer (`/data`), the router helper (`/router`) and React bindings (`/react`). `tools/applet/`: the `hacklet applet` commands: create, check (including compatibility), build with local servelets, device install, services, kit export. `tools/servelet/`: the `hacklet servelet` commands: create, build, check and run Go servelets | Platform |
| `hacklet/go/servelet/` | The Go library servelets import | Platform |
| `hacklet/scripts/` | `link-framework.mjs`, which installs the checkout's `hacklet` package into an applet repository, and `applet-servers.mjs`, an applet's computer-side backend launcher | Platform |
| `hacklet/factory/` | Applet-builder (`applets/`) and servelet-builder (`servelets/`) instructions, guides, skills and templates | Platform (shared guidance) |
| `applets/example.com/` | The reference applet, tracked in Moksha: what `hacklet applet create` writes, checked and built by `npm run check:example`. It does not change with applet work | Platform |
| `applets/<owner>/<repository>/` | One applet repository each, untracked by Moksha, such as `nirvana-applets/hacker-news` (applet id `hn-bookmarks`) and `nirvana-applets/xlet` (`x-bookmarks`). [applets/README.md](applets/README.md) lists them | Applets |
| `applets/<owner>/<repository>/<applet directory>/servelets/<id>/` | An applet's servelet, beside its `applet.json`; the applet directory is the repository root for a single-applet repository | Servelets |
| `applets/servelets/<id>/` | A servelet shared by several applets, in its own repository | Servelets |
| `.developer/` | The private maintainer workspace, cloned into the Moksha root and ignored there | Platform |

Each repository carries its own `LICENSE`.

The folders `notes/` and `.skills/` in the Moksha root stay local to each machine and belong to the developer; the root `.gitignore` tracks only the paths it names. Never commit them, and never save generated documents in them; documents go where the layer instructions say. The root `notes/` is unrelated to any notes folder in the developer workspace.

## Workspace repositories

The Moksha root is the `nirvanacp/moksha` repository. The repositories of the workspace each have their own `.git`, remote, history and `git config user.email`: Moksha and its `hacklet/` submodule (public), `.developer/` (private), and the applet repositories in the applets folder (public or private, each as its own instructions or the user say). Moksha ignores `.developer/` and every applet repository; only the submodule is recorded in it, as a commit pin.

- `npm run setup` prepares a clone: it checks out the submodule, sets `submodule.recurse` so checkouts and pulls keep the submodule at its pin, creates `applets/`, installs the framework's dependencies and the branch name hooks.
- `node tools/workspace.mjs repositories` prints Moksha, Hacklet and every applet repository. Treat a repository as private unless its own instructions or the user say it is public.
- Clone a new applet repository into `applets/<owner>/<repository>`; Moksha finds its applets by their ids. Two applets with one id in the applets folder fail the build, so keep one of them.
- Treat the workspace as one with one commit target per repository. Each file belongs to the repository that contains it; choose the commit target from each changed file's path. Files under `hacklet/` belong to the framework repository, even though the folder sits inside Moksha.
- Run git for a repository with `git -C <path> ...` from the Moksha root, or from inside that repository. Never stage one repository's paths from another repository.
- Move or rename a tracked file with `git mv`, not `mv`, so git records a rename and the file's history follows it. A move between repositories cannot keep history; use `mv` there and for untracked files.
- A framework change is committed and pushed in `hacklet/` first. Moksha then records the new pin with `git add hacklet` in its own commit, in the same task when the platform change needs it. Moksha's `develop` may pin any framework commit that is on a branch of `nirvanacp/hacklet`; a release to `main` must pin the framework release tag `hacklet-v<version>` (see **Versions**).
- A task that changes several repositories makes at least one commit in each. When a record in one repository describes a change in another, commit the change first and the record second, so the record can name the commit.
- Use the same `feat/(_x): message` format in every repository, with that repository's own `git config user.email` as the author.
- Report commits per repository in the final response.
- Files in a repository must not link to, quote or depend on the content of a private repository, except the pointer to the developer instructions in this file. A public repository must build and make sense without the private ones.

### Worktrees

A git worktree belongs to one repository. A worktree of Moksha gets its own submodule checkout, and the workspace finder takes the applets folder of the main checkout when the worktree's own `applets/` holds no repository.

- Make a Moksha worktree with `git worktree add -b <branch> <path>`, then run `npm run setup` inside it, which checks out `hacklet/` at the pin and installs its dependencies. `.developer/` and the applet repositories stay in the main checkout; read `.developer/` there by its path in the main checkout.
- Install the branch name hooks once per clone with `npm run setup`, or `sh tools/git-hooks/install.sh`. It links them (see **Branch names**) into Moksha, Hacklet and every applet repository. Every worktree of a repository uses that repository's hooks. Run it again after cloning another applet repository.
- A framework change in a Moksha worktree is made in that worktree's `hacklet/` submodule: switch it to the task's branch with `git -C hacklet switch -c <branch>`, commit there, and push it before Moksha records the pin.
- For an applet change, make a worktree of the applet repository with `git -C applets/<owner>/<repository> worktree add -b <branch> <path>`. To build it with a Moksha worktree, point that worktree's uncommitted `hacklet.workspace.json` at a folder that holds the applet worktree, with an absolute `applets.directory`. Never symlink or copy a repository's working tree in place of a worktree; that shares one working tree between agents or splits its history.
- In a detached worktree, create a branch with `git -C <path> switch -c <branch>` before committing.
- `git worktree remove` refuses while changes are uncommitted. Commit the work first, then remove each worktree with `git -C <main checkout> worktree remove <worktree>`; a Moksha worktree with a submodule needs `--force` once its work is committed and pushed. When a worktree folder was already deleted, run `git -C <main checkout> worktree prune`.

### Worktree handoffs

- Carry a workspace reference alongside the problem identity from **Thread titles** when handing related work to another thread or agent. Include it near the top of newly created problem-specific documents that depend on a checkout, and refresh it when handing work back. A problem can span several worktrees; its spirit animal stays the same. Workspace details belong in the handoff, not the thread title. Do not assume another thread receives this conversation or can read a referenced file; include the reference in its opening message or task brief.
- For each repository needed by the next task, record its repository identity, machine, absolute checkout path, branch or detached HEAD, full handoff commit SHA, and working-tree state. Include every workspace repository the task touches, such as Hacklet and each applet repository; each has independent state. For a review, also specify the base commit and intended scope. State whether required commits are local-only or available from a remote branch. If work is uncommitted, list the affected tracked and untracked paths and explain how the receiving agent can access it; a commit SHA alone does not include it.
- Treat the reference as a snapshot. Before reviewing, editing, or resuming after compaction, verify the actual repository and checkout with `git worktree list`, `git -C <path> branch --show-current`, `git -C <path> rev-parse HEAD` and `git -C <path> status --short`, and read its applicable instructions. Confirm the handoff commit exists there. If HEAD or local changes differ, establish whether the task targets the recorded snapshot or the newer work before making dependent changes. A matching animal, branch name or current directory alone does not identify the right checkout.
- If the checkout is missing, inspect the repository's worktree list and the supplied references. Paths on another machine are location hints, not accessible checkouts. If the required commits or uncommitted changes remain unavailable, report what is missing and ask for access or an updated handoff; do not silently review or change another checkout. Do not push unpublished work merely to transfer context.
- Reuse the referenced worktree for fixes only when no other agent is writing there. Concurrent writers use separate worktrees based on the required handoff commit, following **Worktrees**, **Branches** and **Branch names**, including the workspace layout for several repositories. If a thread cannot change its bound workspace, use the appropriate workspace mechanism or hand back the required location; do not claim the thread moved. Never stash, discard or reset someone else's work to reuse a checkout.
- Keep machine names, absolute paths and private repository details in conversation handoffs or documents whose audience permits them. Public documents use portable repository, branch and commit references for public work only; supply local and private checkout details separately in the handoff. Follow the existing layer-specific document locations. Do not create a registry or extra document solely for workspace metadata, or retrofit historical documents unless requested.
- At completion or handoff, identify the checkout and resulting commits per repository, remaining uncommitted work, and whether another agent is still writing there or that state is unknown. Update the workspace reference when work moves or its branch changes, and preserve the problem identity.

## Questions and change requests

- When the user asks for an explanation, diagnosis, comparison or opinion, answer the question without editing code or other repository files. You may inspect relevant files and perform read-only checks to support the answer. Finding a bug or identifying a possible improvement does not by itself authorize a fix.
- Determine intent from the request and conversation context, rather than its grammatical form. "Why does this fail?" asks for an explanation; "Can you fix this failure?" requests a change. Suggestions and illustrative code in an answer are not permission to apply them.
- If it is unclear whether the user wants an explanation or an implementation, answer what you can through read-only investigation and ask for clarification before editing. Do not create incidental changelogs or commits for a question-only task.
- A request to write a plan, report, review or other document asks for that document, not only for an answer: save it where its layer's instructions say and commit it. It does not authorize code changes.
- A follow-up question during an already authorized implementation does not cancel that authorization. Answer it and continue within the agreed scope unless the user asks you to pause, stop or change direction.

## Coding philosophy

### Prefer simple solutions

Choose the simplest solution that fully addresses the problem. Avoid unnecessary complexity and abstractions.

### Write readable code

Prioritize code that is easy to read, understand, and maintain:

- Separate distinct responsibilities into focused functions or modules when doing so improves readability.
- Follow the patterns and conventions already used in related code.
- Use clear, descriptive names for variables, functions, and modules.
- Follow established engineering practices to avoid unnecessary technical debt.

## Personal preferences

- If a request is too broad to complete reliably as one task, explain the scope concern and propose smaller, concrete tasks before proceeding.
- After solving a problem, briefly explain the implemented logic and any relevant algorithms in plain language.

### Thread titles

- Format titles as `{animal emoji} {Activity} {specific problem description}`. Aim for at most 40 visible characters and never exceed 50, including spaces and the emoji. Use one animal emoji at the beginning; do not add status emojis.
- Choose the activity from the current request: `Plan` for creating or revising plans; `Implement` for changing code, configuration or instructions; `Review` for evaluating plans, implementations or documents; `Research` for gathering information or exploring approaches; `Analysis` for explanations, diagnosis and reports. Keep the description concise and recognizable across related threads.
- A **spirit animal** identifies a problem, not a thread or activity. Maintain a stable `Problem ID` (a short descriptive identifier), `Problem` description and `Spirit animal` (emoji and animal name). Reuse the same identity across related threads, agents, documents and handoffs.
- Recover identity from the user's explicit assignment first, then a directly referenced source document or source thread when accessible, then the current conversation's established identity. Do not assume other threads or document contents are automatically in context. If sources disagree and the user has not resolved the conflict, ask which identity to preserve. Quoted examples are not assignments to the current problem.
- For a new problem with no existing assignment, choose an animal at random and state its identity once in the conversation. Avoid animals assigned to distinct problems in the available context; do not claim global uniqueness without a shared registry. An animal chosen by automatic title generation is provisional until the working agent checks for an existing assignment.
- Preserve the animal through activity changes, related follow-up questions, context compaction and forks. When an unrelated problem becomes the thread's primary task, recover its identity or assign a new one with a different animal. Do not relabel historical documents for the old problem.
- Include the identity near the top of newly created problem-specific plans, research briefs, reviews, analyses and change records, and in handoff messages for related threads. Use a compact block such as `Problem ID: session-recovery`, `Problem: Recover expired website sessions`, `Spirit animal: 🦦 Otter`. Follow the applicable document locations, filenames and public/private boundaries. Do not create a document or registry solely to store identity, or rewrite existing documents solely to add metadata, unless requested.
- Use available thread-renaming tools to align the title after recovering identity, when the activity or primary problem changes, and after context compaction or a fork. Preserve the established animal when regenerating a title for the same problem. If renaming tools are unavailable, provide the intended title without claiming it was applied. When starting a related thread, include its identity in the opening message so title generation can reuse it before reading files.

## Skills

Project skills live in `.skills/` in the Moksha root. This directory can contain third-party skills and skills written for this project. Each skill is defined by a `SKILL.md` file, usually at `.skills/<skill-name>/SKILL.md`.

Read a skill's `SKILL.md` before applying it. Resolve any relative file references from that skill's directory. The layer instructions name the skills their work uses.

Do not use skills installed outside the project's `.skills/` directory unless the user explicitly requests them. The `unslop` instruction below is an explicit exception.

Use the `unslop` skill whenever you write an explanation in your response. Prefer a project copy if one is available; otherwise, use an installed copy.

## Testing and verification

- Do not create test files or modify existing tests unless the user explicitly asks for test coverage.
- You may run existing tests and perform other verification without adding or changing test files.
- After changing code, run the appropriate linting or verification command for the modified files before finalizing the work. If a required check cannot run, explain why and identify what remains unverified. Each layer's instructions name its checks.

## Devices

Several threads and agents can work at the same time, each on its own applet, feature or worktree. A device holds one Moksha install with its installed applets, signed-in sessions, backend port forwards and screen, so two agents on one device overwrite each other's installs and taps. These rules apply to every task that installs on, drives, reads from or forwards ports to an Android device, in both layers.

### One emulator per thread

- Each thread uses its own emulator for the whole task, and only that one. An emulator is in use when it is booted and not open in your own thread's Device panel. Treat it as another thread's, or the developer's, even when it looks idle. Never install on it, uninstall from it, type into it, take screenshots of it, forward ports to it or close it.
- To get an emulator, call `device_list`, pick an Android emulator with `booted: false` and `physical: false`, and open it with `device_open`. If your thread already has one open (`open` in `device_list`), or your workspace reference names one, reuse it.
- When every emulator is in use, create a new one instead of sharing: a new AVD named `Hacklet_Verify_API_37_<n>`, using the next free `<n>`, with the system image and device profile of `Hacklet_Verify_API_37`: `"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd -n Hacklet_Verify_API_37_<n> -k "system-images;android-37.0;google_apis_playstore;arm64-v8a" -d medium_phone`. Then open it with `device_open`. Never delete an AVD you did not create in this task, except through **Emulator cleanup**.
- Find your emulator's adb serial, such as `emulator-5556`, from `adb devices` and `adb -s <serial> emu avd name`. Pass it to every device command: `adb -s <serial>`, `hacklet applet ... --device <serial>` (with `--application computer.nirvana.moksha.dev` for the developer build), `enter-secret.mjs --device <serial>`. Never run `adb` without `-s` or rely on a default device. `android/gradlew :app:installDebug` installs on every connected device unless `ANDROID_SERIAL` is set, so run it as `ANDROID_SERIAL=<serial> android/gradlew -p android :app:installDebug`.
- A new emulator starts empty. Install the Moksha debug build and the applets the task needs, and sign in with the test accounts skill when a journey needs an account. Never copy sessions or data from another thread's emulator.
- Applet backends run on the computer with ports reserved per applet, so one backend serves every emulator. Agents still start backends only when the user asks. Never stop, restart or reconfigure a backend that another thread may be using; when the task needs that, ask first.
- Record the AVD name and serial in workspace references and handoffs (see **Worktree handoffs**). Give each delegated agent that drives a device its own emulator, or pass yours only when you will not use it until the agent finishes. Two agents never drive one emulator at the same time.
- When the task ends, close the emulator with `device_close` unless the user is still using it or asked to keep it open, so another thread can use it.

### Emulator cleanup

Each emulator takes several gigabytes, so the Hacklet AVDs expire on a 3-day cycle: every 3 days the two most recently used ones stay and the rest are deleted. The cycle covers only `Hacklet_Verify_API_37` and `Hacklet_Verify_API_37_<n>`; never delete any other AVD, such as `Medium_Phone`.

- Before a task opens or creates an emulator, check the marker file `~/.android/avd/.hacklet-avd-cleanup`. When it exists and is less than 3 days old (`find ~/.android/avd/.hacklet-avd-cleanup -mtime -3` prints it), skip the cleanup.
- Otherwise rank the Hacklet AVDs by last use, newest first: `ls -t ~/.android/avd/Hacklet_Verify_API_37*.avd/userdata-qemu.img.qcow2`. The emulator writes this file while it runs; an AVD that has never booted has none and counts as the oldest.
- Keep the first two. Delete each other one with `"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" delete avd -n <name>`, unless it is booted: an AVD that `adb -s <serial> emu avd name` reports for a serial in `adb devices` belongs to a running thread and stays until the next cycle.
- Then `touch ~/.android/avd/.hacklet-avd-cleanup` to start the next 3-day cycle, and name the deleted AVDs in the response.
- A deleted AVD loses its installs and signed-in sessions. When fewer emulators are free than the task needs, create one as **One emulator per thread** describes.

### The physical phone

- Never use a physical device (`physical: true` in `device_list`, or an `adb devices` serial that does not start with `emulator-`) unless the user explicitly asks in the current task to verify on the phone. A device being connected, an earlier approval, a plan, a record or a delegated brief does not count as that request.
- When a check seems to need the phone, for example for hardware, a real network or a camera, ask first with the question prompt tool (`AskUserQuestion`, or your environment's equivalent). Say what you would install or do on it and why. Until the user says yes, use an emulator, or report the check as blocked.
- Permission covers the current task only. With permission, follow the same rules as for an emulator: pass the phone's serial to every command, and change only what the user approved.
- When no emulator works, report device verification as blocked. Never fall back to the phone.

## Version control

For every user-requested change, commit the resulting changes as part of the task unless the user explicitly asks you not to commit. This applies to direct change requests and plan implementation, including code, configuration, documentation and agent-instruction changes of any size. A separate request to commit or a written plan is not required.

1. Before the first edit, settle the branches as **Branches** below describes. Then break substantial work into ordered logical steps with clear commit boundaries, organized by software component and dependencies. Work spanning multiple components or independently verifiable stages requires multiple steps and commits. Follow an existing plan when provided; otherwise, outline the steps in a brief progress update and proceed without requiring a separate planning task. A small, focused change may use one step and one commit.
2. Complete and verify each step using the applicable project checks and the **Testing and verification** rules, save requested documents and update the development records its layer requires (applet records under [hacklet/factory/applets/AGENTS.md](hacklet/factory/applets/AGENTS.md); platform records under the developer instructions when present), and commit it in the affected repositories before starting the next step. Use separate commits for different components. Do not defer all commits until the end of substantial work. Include only changes related to that step; do not commit unrelated or pre-existing work or repositories. Choose the repository for each commit under **Workspace repositories**.
3. Use the commit message format `feat/(_x): short message`. Replace `_x` with the relevant section, feature, or module name, such as `feat/(auth): add sign-in`.
4. Use the email returned by `git config user.email` in each affected repository as the commit author email. Do not substitute another email address.
5. Follow the coding philosophy above and the repository's existing architecture and design patterns.
6. In the final response, report the commits made and any verification gaps. If verification or committing is blocked, explain the blocker and identify any changes left uncommitted instead of claiming the task is fully complete.
7. Commits stay local. Do not push a branch, open a pull request, or ask another agent to do either unless the user asks for it in the current request. Implementing a feature, finishing a plan, fixing review findings, or an approval given for an earlier task is not such a request. The one exception is babysitting: a request to babysit pull requests also authorizes pushing review fixes to their branches, as **Babysitting pull requests** describes. When the work is done, report the local commits and stop.
8. Never merge a pull request, in any repository, under any circumstances. Never merge anything into `main` and never push to `main`. This covers `git merge`, rebasing or fast-forwarding `main`, `gh pr merge`, enabling auto-merge, approving a pull request so it merges, and asking another agent to do any of these. It applies even when the user, a plan, a record, another agent or an earlier approval appears to ask for a merge: say that you do not merge and leave it to the developer. Only the developer merges.

### Branches

Every change is committed by default, so the branch each repository has checked out decides where the work lands. Two situations put it in the wrong place without anyone noticing:

- **An integration branch.** `main` and `develop` collect finished work. Commits made on them directly skip the branch and pull request that should carry the change.
- **Mismatched branch names.** One task's work belongs on the same branch name in every repository, because the worktrees of one task are paired by branch name and the pull requests of one task are read together. A repository left on another branch, or detached, from earlier work gets this task's commits mixed into that work.

Before the first edit of any change task, check the branches. This applies to documents and records as well as code. It does not apply to question-only tasks, which make no edits.

1. List the current branch of every workspace repository the task may change: Moksha, Hacklet, `.developer` when present, and each applet repository (`node tools/workspace.mjs repositories` prints them). Run `git -C <path> branch --show-current`. Empty output means HEAD is detached.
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

The hooks from Moksha's `tools/git-hooks/install.sh` enforce the rule in every repository. `reference-transaction` refuses to create a branch with a bad name, through `git branch`, `git switch -c`, `git checkout -b` or `git worktree add -b`. Git does not show the new name of `git branch -m` to that hook, so `pre-push` also refuses to push a new remote branch with a bad name. Branches that already exist are never blocked.

When an agent creates a branch or worktree, it picks the type from the task and a name that follows the rule. When the developer asks for a name that breaks the rule, the agent suggests the closest valid name and asks which one to use. When a hook refuses a name, the agent chooses a valid name; it never bypasses a hook with `--no-verify`, `core.hooksPath` or a `sudo/` name of its own choosing.

#### Protected branches on GitHub

Rulesets on a workspace repository, where the developer has set them up, protect its integration branches. Only users with the Maintain or Admin role can change them:

- `main` accepts changes only through a pull request merged by a maintainer. Nobody pushes to it directly, and nobody force pushes or deletes it.
- `develop` takes merged pull requests and direct pushes from maintainers only. Nobody force pushes or deletes it.

These rules bind people. They do not widen what an agent may do: agents still never push to `main` or `develop` and never merge, as **Version control** says.

### Pushing and pull requests

Follow these steps only when the user asks you to push or to open pull requests. Every repository in the workspace has its own remote, so each one needs its own push and its own pull request. A request for "a pull request" or "the PR" means one for every repository that has work to publish, not only the repository the conversation started in.

1. Find the repositories that have work to publish. For each workspace repository the task changed, run `git -C <path> fetch origin` and `git -C <path> log --oneline origin/develop..HEAD`. A repository whose current branch has no commits beyond `origin/develop` gets no push and no pull request. Name every repository and its commit count in a progress update before pushing.
2. Finish each layer's steps that must come before a pull request, such as the applet version raise and `hacklet applet publish` in [hacklet/factory/applets/AGENTS.md](hacklet/factory/applets/AGENTS.md). Commit each change in the repository that owns the file. `publish` runs from the applet repository's own installed tools (`npm ci`, committed `package-lock.json`) and records no runtime commit. If a step is blocked in one repository, report the blocker and continue with the repositories it does not affect.
3. For each repository with commits, work on its own branch (never `main` or `develop`), push that branch to its own `origin`, and open a pull request against that repository's `develop`, its default branch. When several repositories have commits, open all their pull requests in the same task, in this order: Hacklet, then the runtime, then the applet repositories (a repository before the ones that depend on it), and a private record repository last, so it can name the public pull requests. A pull request that needs another repository's pull request says so in its description, for example "Needs nirvanacp/hacklet#9".
4. If `git push` over SSH fails with `Permission denied (publickey)` while `gh auth status` shows a signed-in account, push over HTTPS with `gh`'s token for that one command: `git -c credential.helper= -c 'credential.helper=!gh auth git-credential' push https://github.com/<owner>/<repo>.git <branch>`. Do not pass `-u` with a URL and do not change git config. A push to a URL leaves `origin/<branch>` stale, so fetch it back the same way into `refs/remotes/origin/<branch>`.
5. `gh` picks the GitHub repository from the directory it runs in. Run every `gh` command from inside the repository it concerns (`cd <path> && gh pr create --base develop ...`), or pass `--repo` with the repository named by `git -C <path> remote get-url origin`. The workspace folder is not a repository, so `gh` run there fails.
6. If a pull request is already open for the branch, push to update it instead of opening another one.
7. A public repository's pull request, its description, and every comment or reply the agent posts on it must not mention or link a private repository. A private repository's pull request may name the public pull requests it records.
8. In the final response, give the pull request URL for each repository, or say that a repository had nothing to publish. If a push or pull request fails in one repository, report which one failed and why, and do not claim the others cover it.

### Babysitting pull requests

To babysit is to watch the open pull requests of the current task until their automated checks and bot reviews are settled, fixing what they find. It covers every pull request of the task, in every repository, and follows the rules above for each fix's repository, commit format and public boundary. A request to babysit authorizes pushing review fixes to those branches; it never authorizes a merge.

1. **Find the reviewers first.** Right after opening the pull requests, check which repositories have automated checks or a review bot, and babysit only those. Use `gh pr checks <n> --repo <repo>`, `gh pr view <n> --repo <repo> --json comments,reviews,statusCheckRollup` and the repository's `.github/workflows` triggers. Greptile shows a `Greptile Review` check and posts a summary comment within a few minutes of the pull request opening. A repository with neither, or whose workflows run only by hand (`workflow_dispatch`), has nothing to wait for. Say so, stop watching that pull request, and do not count it as pending.
2. **Wait only for automated signals.** Wait on checks and bot reviews. Never wait for human reviewers or human comments. A comment the user writes, such as their own review request, is not a task unless it asks for a change.
3. **Read every finding.** Greptile edits one summary comment in place and puts its findings in inline review comments.
   - Read both kinds: the summary with `gh api repos/<repo>/issues/<n>/comments`, the inline comments with `gh api repos/<repo>/pulls/<n>/comments`.
   - The summary's footer says "Last reviewed commit" and "Reviews (N)". A review counts for the current branch only when that commit is the pull request's head SHA.
   - The Confidence Score runs from 5/5 (merge) down to 0/5. Inline findings carry P0 (critical, must fix), P1 (high, should fix) or P2 (medium, consider).
4. **Act on each finding.** Check each finding against the code or document before changing anything.
   - **Valid:** fix it in the owning repository with that layer's checks and records, commit, and push to the pull request's branch.
   - **Wrong:** do not change the code.
   - **Either way:** reply on the inline thread (`gh api -X POST repos/<repo>/pulls/<n>/comments/<id>/replies -f body=...`). Name the fixing commit, or explain why the finding does not apply; Greptile learns from these replies.
   - Do not resolve threads, and do not react with 👍 or 👎 unless the user asks, because those reactions train the bot.
5. **Ask for a re-review after every pushed fix.** Greptile reviews a pull request when it opens and does not review later pushes on its own. After pushing fixes, comment `@greptile-apps review` on the pull request once. This handle starts a re-review in these repositories; Greptile's documentation names it `@greptileai`, so try that one if the first gets no reaction. A 👀 reaction means it is reviewing, 👍 that it finished, and 😕 that it failed, in which case comment again. Do not ask again while a review is running or when the last reviewed commit already equals the head SHA.
6. **Settle and hand back.** A pull request is settled when every check passes and the last reviewed commit equals its head SHA with no unanswered finding.
   - When every pull request is settled, stop watching them all and hand back.
   - In the final response, give each pull request's URL, head SHA, check state and review outcome, and list any repository left without a reviewer.
   - If the tools stay pending for a long time, or a check fails for reasons outside the change, report that instead of waiting.
   - Review comments handled while babysitting are not review documents and need no saved file.

## Versions

The developer controls every version that belongs to this project. Do not raise, lower or reset one on your own, even when a change seems to call for it. This includes:

- the versions of the `hacklet` package and the Moksha crates (`hacklet`, `hacklet-contracts`, `hacklet-host`, `hacklet-host-android`, `hacklet-servelet-runtime`) and the dependency ranges that point at them;
- the release of the framework the `hacklet/` submodule pins on `main`, which must be the tag `hacklet-v<version>` (`npm run workspace -- pin --release` checks it), Moksha's own `package.json` version, and the `hacklet` package's `package.json` version. Applet versions are not platform versions: each applet's developer chooses them, and the applet repository's `AGENTS.md` holds the rule;
- the Android `versionCode` and `versionName`;
- format and protocol numbers such as the manifest `schemaVersion`, the bundle format, the kit version and the service envelope version;
- the compatibility table in `hacklet/packages/hacklet/src/contracts/compat.ts` and its mirror in `crates/contracts` (manifest schema, bundle format, document protocol, adapter API, session state, import envelope, credential envelope, packages index);
- the version numbers that documentation and records quote for any of these.

The app and crate versions change together, through `npm run app:version -- set <x.y.z>` (`tools/version.mjs`), and only a merge to `main` releases one: see **Releases** in [README.md](README.md). Run `set` only for a version the user asked for. If you think one of these should change, for example because a change breaks compatibility, ask the user before editing it. Say which version and why. Keep the current value until they answer. Third-party dependency versions follow the normal task scope.
