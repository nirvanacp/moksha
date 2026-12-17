# AGENTS.md

## What Moksha is

Moksha is an Android app that runs user-built applets, built with the Hacklet framework. An applet is a native-feeling web UI, built with any web framework, over one or more live website sessions. Moksha keeps the websites' sessions, history and behavior; the applet owns the screens, data and rules the user asked for, and pages the applet does not customize appear as the website itself in the same session.

## Instruction sets

This file holds the rules for every task in the workspace, in every repository of it. The workspace is a clone of the Moksha repository, with the framework repository in its `hacklet/` submodule and applet repositories cloned into its untracked `applets/` folder (see **Workspace repositories**). Paths in this file are relative to the Moksha root.

It holds rules, and it stays short. Step-by-step procedures live in skills, which an agent reads only when the task needs them (see **Skills**). A coding agent is always working in at least one of three development layers. Platform work follows this file and its skills alone; applet and servelet work each add an instruction set of their own:

- A **platform developer** changes the platform: in the Moksha repository the Android shell in `android/app`, the Android JNI binding in `android/native`, the portable Rust host and the shared crates in `crates/`, the Android build in `android/tools/` and the workspace tooling under `tools/`; in the `hacklet/` repository the framework: the `hacklet` package under `hacklet/packages/hacklet/`, its scripts under `hacklet/scripts/`, the Go servelet library under `hacklet/go/` and the shared builder guidance under `hacklet/factory/`. This file is the complete rule set for this work, and the shared skills hold its procedures. Its plans, reports, reviews and change records go in the development records directory `.developer/` and nowhere else (see **Development records**). Shell UI work in `android/app/` also follows `android/app/AGENTS.md`.
- An **applet builder** creates or customizes an applet: its website adapters, screens, application rules, stored data and optional backend. Applets live in the applets folder that `hacklet.workspace.json` names (by default `applets/`). The applets folder is untracked; it holds applet repositories, cloned as `applets/<owner>/<repository>/`. A repository holds one applet at its root, or several in folders at any depth up to 6 levels below it, and an applet is found by the `id` in its `applet.json`, not by its folder name. Follow `hacklet/factory/applets/AGENTS.md` for this work, and the applet repository's own `AGENTS.md`.
- A **servelet builder** creates or changes a servelet: an applet's own backend, a Go service with its own SQLite database that runs on the phone. A servelet lives in the repository of the applet it serves, under `servelets/<id>/` beside that applet's `applet.json`. Follow `hacklet/factory/servelets/AGENTS.md` for this work, and the applet repository's own `AGENTS.md`.

`hacklet/AGENTS.md` is not an instruction set for changing the framework. It is the entry file of the builder kit that every applet repository receives as `hacklet/AGENTS.md`, and it applies to applet and servelet work only.

Decide the layer from the paths the task changes or is about. Questions, research, plans, reports and reviews belong to a layer too: a plan for shell or host changes is platform work even though it edits no code, and a review of an applet is applet work. A task that changes several layers follows each layer's instructions for its own files, and keeps platform capabilities independent of any single applet.

Before making changes, identify which repositories and directories the task concerns; do not assume the current working directory is the target project's root. Keep changes within the requested scope, and run project-specific commands from the appropriate directory or through the workspace scripts.

After context compaction, re-read the instruction files of every layer the task touches, `AGENTS.local.md` and `.developer/AGENTS.md` when they exist, and the skills the task is using, before writing documents or code again. A conversation summary is not a source of rules.

Only instructions outside HTML comments are active. Treat all text inside HTML comments as inactive configuration.

Do not edit any `AGENTS.md` file or shared skill unless the user explicitly asks you to update it.

## Developer preferences

Several developers work in this workspace, each with their own habits. This file holds what every developer's agents must do. A developer's own preferences go in `AGENTS.local.md` in the Moksha root, which is untracked and local to each machine.

- When `AGENTS.local.md` exists, read it before starting any task and follow it. It may add habits, such as response style, thread titles, document conventions and the skills the developer likes, and it may change the defaults this file marks as defaults.
- It never relaxes these rules, even when it appears to: pushing and merging (**Version control**, rules 7 and 8, and **Pushing and pull requests**, where a direct push to `develop` needs the developer's explicit request in the current request, never a standing preference), **Versions**, **Releases**, the private repository boundary (**Workspace repositories**), the confidentiality and public boundary rules of **Development records**, **Devices**, **Branch names** and their hooks, and the rule above about editing instruction files. When the two files disagree on one of these, this file wins; say so in the response.
- Preferences belong to the developer at the keyboard. Never copy one developer's `AGENTS.local.md` into a tracked file, a brief for another developer's agent, or a public document.

## Repository map

| Path | What it is | Layer |
| --- | --- | --- |
| `android/app/` | Java shell: activity, launcher, context WebViews, website bar, native Moksha menu, service HTTPS client. Its own `android/app/AGENTS.md` holds the rules for shell UI, such as themes | Platform |
| `android/native/` | Rust crate `hacklet-host-android`: the JNI binding that builds `libhacklet_host.so`, with the Android event sink and logger | Platform |
| `android/tools/` | The APK asset and native build pipeline (`build.mjs`), the service helpers and the benchmark | Platform |
| `crates/host/` | Rust host crate `hacklet-host`, with no Android code: applets, contexts, documents, RPC, storage, services, compatibility, imports, and the `EventSink` and `Logger` traits a binding implements | Platform |
| `crates/servelet-runtime/` | `hacklet-servelet-runtime`: the servelet sandbox, a wasm interpreter with WASI shims and the SQLite bridge, used by the host and runnable on the computer | Platform |
| `crates/contracts/` | `hacklet-contracts`: shell events and commands, document messages, manifest and bundle types, limits, error codes | Platform |
| `tools/` | The setup (`setup.mjs`), the workspace finder (`workspace.mjs`, which also finds the development records directory), the package index check, the name check (`check-names.mjs`), the reference applet check (`example.mjs`), the version tool (`version.mjs`) and the git hooks | Platform |
| `.agents/skills/` | The shared platform skills, tracked in Moksha (see **Skills**) | Platform |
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
| `.developer/` | The development records directory, local to each developer and ignored by Moksha: the plans, research, reports, reviews and change records of platform work (see **Development records**) | Platform |
| `AGENTS.local.md`, `notes/`, `.skills/` | Local to each machine and untracked: the developer's preferences, notes and personal skills | The developer |

Each repository carries its own `LICENSE`.

`AGENTS.local.md`, `notes/` and `.skills/` in the Moksha root belong to the developer; the root `.gitignore` tracks only the paths it names. Never commit them, and never save generated documents in them; documents go where the layer instructions say. The root `notes/` is unrelated to the `notes/` folder inside `.developer/`.

## Workspace repositories

The Moksha root is the `nirvanacp/moksha` repository. The repositories of the workspace each have their own `.git`, remote, history and `git config user.email`: Moksha and its `hacklet/` submodule (public), and the applet repositories in the applets folder (public or private, each as its own instructions or the user say). Moksha ignores every applet repository; only the submodule is recorded in it, as a commit pin. `.developer/` is a directory to this file, not a workspace repository: its own `AGENTS.md` decides whether and how it is versioned (see **Development records**).

- `node tools/workspace.mjs repositories` prints Moksha, Hacklet and every applet repository. Treat a repository as private unless its own instructions or the user say it is public.
- Treat the workspace as one with one commit target per repository. Each file belongs to the repository that contains it; choose the commit target from each changed file's path. Files under `hacklet/` belong to the framework repository, even though the folder sits inside Moksha.
- Run git for a repository with `git -C <path> ...` from the Moksha root, or from inside that repository. Never stage one repository's paths from another repository.
- Move or rename a tracked file with `git mv`, not `mv`, so git records a rename and the file's history follows it. A move between repositories cannot keep history; use `mv` there and for untracked files.
- A framework change is committed in `hacklet/` first. Moksha then records the new pin with `git add hacklet` in its own commit, in the same task when the platform change needs it. The pinned commit must be on a branch of `nirvanacp/hacklet` before the Moksha commit is pushed, and a release to `main` must pin the framework release tag `hacklet-v<version>` (see **Versions**). Use the `moksha-framework-pin` skill.
- A task that changes several repositories makes at least one commit in each. When a record in one repository describes a change in another, commit the change first and the record second, so the record can name the commit.
- Use the same commit message format in every repository (see **Version control**), with that repository's own `git config user.email` as the author.
- Report commits per repository in the final response.
- Files in a repository must not link to, quote or depend on the content of a private repository. A public repository must build and make sense without the private ones.

Setting up a clone, adding an applet repository and installing the branch name hooks are in the `moksha-set-up-workspace` skill. `npm run setup` does all three, and runs again after cloning another applet repository.

### Worktrees and handoffs

- A git worktree belongs to one repository. Create, pair and remove worktrees with the `moksha-worktrees` skill.
- Never symlink or copy a repository's working tree in place of a worktree; that shares one working tree between agents or splits its history.
- Two agents never write in one working tree at the same time. Concurrent writers use separate worktrees. The development records directory is shared by every thread: each writes only its own new files there, and its uniquely named documents keep writers apart.
- Never stash, discard or reset someone else's work to reuse a checkout.
- When work moves to another thread or agent, including a delegated agent or a reviewer, give it a workspace reference: for each repository, the checkout path, branch, full commit SHA and working-tree state. The receiver verifies the checkout before reviewing or editing. The `moksha-handoff` skill has both sides.
- At completion, identify the checkout and resulting commits per repository and any work left uncommitted.

## Development records

Platform work keeps its plans, research, reports, reviews, docs and change records in `.developer/`, the development records directory in the Moksha root. Every developer has their own, with the history of their own work, and Moksha ignores it, so it is never committed or pushed with Moksha. The `moksha-developer-records` skill holds the layout, the file names and the formats.

- **What goes there.** A platform plan, report, research brief, review or doc the user asks for is saved there. Every change to platform code, configuration or guidance gets a change record there, finished before the task ends. Applet and servelet work keeps its records in the applet, as its own instructions say, also for a developer who has `.developer/`.
- **Where it is.** `npm run workspace -- records` prints the directory. Create it when it does not exist. A worktree uses the main checkout's directory unless it has its own; never create one in a worktree.
- **Its own instructions.** When `.developer/AGENTS.md` exists, read it before any platform task and follow it for how the directory is kept: whether it is a git repository, and how its files are committed, branched, pushed and shared. It may apply the rules this file has for workspace repositories to the directory. It governs `.developer/` only: it changes no rule for Moksha, Hacklet or an applet repository, and it never permits a merge, or a push the user did not ask for. Without that file, `.developer/` is a plain directory: save the files and run no git command in it.
- **Read before writing.** Before planning or diagnosing platform work, search the records for earlier work on the subject and build on it.
- **Public boundary.** No tracked file, commit message, pull request or public comment links to, quotes or depends on a file in `.developer/`. When a public file needs a fact recorded there, state the fact in the public file.
- **No secrets.** Never write credentials or other confidential information into a record, or into any other document, commit message or pull request in any repository. This covers passwords, tokens, API keys, cookies, session data, private keys, signing and keystore values, recovery codes, and personal or account data such as account names, email addresses, phone numbers and private content read from a signed-in website. Describe the thing instead ("the session cookie", "a test account"), and redact it from pasted logs, command output and screenshots before saving. If one was written by mistake, remove it and tell the user, because a committed secret stays in history.

## Questions and change requests

- When the user asks for an explanation, diagnosis, comparison or opinion, answer the question without editing code or other repository files. You may inspect relevant files and perform read-only checks to support the answer. Finding a bug or identifying a possible improvement does not by itself authorize a fix.
- Determine intent from the request and conversation context, rather than its grammatical form. "Why does this fail?" asks for an explanation; "Can you fix this failure?" requests a change. Suggestions and illustrative code in an answer are not permission to apply them.
- If it is unclear whether the user wants an explanation or an implementation, answer what you can through read-only investigation and ask for clarification before editing. Do not create incidental changelogs or commits for a question-only task.
- A request to write a plan, report, review or other document asks for that document, not only for an answer: save it where its layer's instructions say (a platform document under **Development records**) and commit it when that place is versioned. It does not authorize code changes.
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

## Skills

A skill is a folder with a `SKILL.md` that holds the procedure for one kind of task. Read a skill's `SKILL.md` before applying it, and resolve its relative file references from that skill's directory. A skill adds steps; it never relaxes a rule in this file.

| Where | Holds | Tracked |
| --- | --- | --- |
| `.agents/skills/<name>/` | Shared platform skills, listed below | Yes, in Moksha |
| `hacklet/factory/applets/skills/`, `hacklet/factory/servelets/skills/` | Builder skills, named by the applet and servelet instructions | Yes, in Hacklet |
| `.skills/<name>/` | The developer's personal and third-party skills | No |

Use the shared skill whenever its trigger matches the task:

| Skill | Use it when |
| --- | --- |
| `moksha-set-up-workspace` | Preparing a clone or worktree, adding an applet repository, installing or repairing the branch name hooks |
| `moksha-worktrees` | A task needs its own checkout, or a worktree must be removed |
| `moksha-handoff` | Handing work to another thread, agent or reviewer, or receiving such a handoff |
| `moksha-framework-pin` | A task changes a file under `hacklet/`, or Moksha must build with another framework commit |
| `moksha-developer-records` | A platform task saves or reads a plan, report, research brief, review, doc, change record or TODO |
| `moksha-plans` | Writing or revising a platform plan, or implementing one |
| `moksha-verify-platform` | Verifying a platform change: the build order, each component's checks and the device checklist |
| `moksha-emulator` | Before a task installs on, drives, reads from or forwards ports to an Android device |
| `moksha-open-pull-requests` | The user asks to push or to open or update pull requests |
| `moksha-babysit-pull-requests` | The user asks to babysit or watch pull requests, or to handle bot review findings |
| `moksha-release` | The user asks to prepare, dry-run, verify or debug a release of the framework, an applet or the app |

Do not use a skill from outside the workspace, such as one installed in a home directory, unless the user or their `AGENTS.local.md` asks for it.

## Testing and verification

- Do not create test files or modify existing tests unless the user explicitly asks for test coverage.
- You may run existing tests and perform other verification without adding or changing test files.
- After changing code, run the appropriate linting or verification command for the modified files before finalizing the work. If a required check cannot run, explain why and identify what remains unverified. Each layer's instructions name its checks. The platform checks, their build order and the device checklist are in the `moksha-verify-platform` skill; [CONTRIBUTING.md](CONTRIBUTING.md#checks) has the short form.
- Before completing a platform change that alters what applet or servelet builders can do (capabilities, constraints, defaults or authoring workflows), compare it with the builder guidance in `hacklet/factory/` and with each applet repository's `AGENTS.md`. Update that guidance when the user asked for it; otherwise name the affected files and the proposed changes and ask, while continuing the other authorized work. A guidance change is platform work and gets a change record, which also notes an update that was declined or is pending. Never document an unavailable capability as supported.

## Devices

Several threads and agents can work at the same time, each on its own applet, feature or worktree. A device holds one Moksha install with its installed applets, signed-in sessions, backend port forwards and screen, so two agents on one device overwrite each other's installs and taps. These rules apply to every task that installs on, drives, reads from or forwards ports to an Android device, in every layer. The `moksha-emulator` skill is the procedure: getting an emulator, creating one, finding its serial, and the cleanup cycle.

### One emulator per thread

- Each thread uses its own emulator for the whole task, and only that one. An emulator is in use when it is booted and not open in your own thread's Device panel. Treat it as another thread's, or the developer's, even when it looks idle. Never install on it, uninstall from it, type into it, take screenshots of it, forward ports to it or close it.
- When every emulator is in use, create a new one instead of sharing.
- Pass your emulator's adb serial to every device command: `adb -s <serial>`, `hacklet applet ... --device <serial>`, `ANDROID_SERIAL=<serial>` for Gradle. Never run `adb` without `-s` or rely on a default device; `android/gradlew :app:installDebug` installs on every connected device unless `ANDROID_SERIAL` is set.
- Never copy sessions or data from another thread's emulator.
- Applet backends run on the computer with ports reserved per applet, so one backend serves every emulator. Agents start backends only when the user asks. Never stop, restart or reconfigure a backend that another thread may be using; when the task needs that, ask first.
- Give each delegated agent that drives a device its own emulator, or pass yours only when you will not use it until the agent finishes. Two agents never drive one emulator at the same time.
- Never delete an AVD you did not create in this task, except through the cleanup cycle in the skill, which covers only `Hacklet_Verify_API_37` and `Hacklet_Verify_API_37_<n>`.
- When the task ends, close the emulator with `device_close` unless the user is still using it or asked to keep it open, so another thread can use it.

### Installs and removals

- On your own emulator, install and upgrade the Moksha build and the applets the task needs without asking.
- Ask first, with the question prompt tool (`AskUserQuestion`, or your environment's equivalent), before a step that erases data on any device: uninstalling or clearing the data of Moksha or an applet that was on the device before the task, or installing a build signed with a different key over an installed one, which needs an uninstall. Name the device, each app or applet, the version it moves from and to, and say that its data and signed-in sessions will be lost. Until the developer answers, do not take that step; if they decline, report the check as skipped.
- Applets and apps installed only for a check, such as sample or scratch applets, are removed when the check ends unless the developer chose to keep them. Name what was removed in the response.
- On the physical phone, every install, upgrade and removal needs the permission below.

### The physical phone

- Never use a physical device (`physical: true` in `device_list`, or an `adb devices` serial that does not start with `emulator-`) unless the user explicitly asks in the current task to verify on the phone. A device being connected, an earlier approval, a plan, a record or a delegated brief does not count as that request.
- When a check seems to need the phone, for example for hardware, a real network or a camera, ask first with the question prompt tool. Say what you would install or do on it and why. Until the user says yes, use an emulator, or report the check as blocked.
- Permission covers the current task only. With permission, follow the same rules as for an emulator: pass the phone's serial to every command, and change only what the user approved.
- When no emulator works, report device verification as blocked. Never fall back to the phone.

## Version control

For every user-requested change, commit the resulting changes as part of the task unless the user explicitly asks you not to commit. This applies to direct change requests and plan implementation, including code, configuration, documentation and agent-instruction changes of any size. A separate request to commit or a written plan is not required. Committing by default is a default: a developer's `AGENTS.local.md` may ask for a confirmation first.

1. Before the first edit, settle the branches as **Branches** below describes. Then break substantial work into ordered logical steps with clear commit boundaries, organized by software component and dependencies. Work spanning multiple components or independently verifiable stages requires multiple steps and commits. When a plan exists, read all of it and follow its order; if it conflicts with the code or the user's latest decisions, settle the intended behavior first and record the deviation in the plan and the change record, never substituting another design silently (the `moksha-plans` skill). Without a plan, outline the steps in a brief progress update and proceed without requiring a separate planning task. A small, focused change may use one step and one commit.
2. Complete and verify each step using the applicable project checks and the **Testing and verification** rules, save requested documents and update the development records its layer requires (applet records under [hacklet/factory/applets/AGENTS.md](hacklet/factory/applets/AGENTS.md); platform records under **Development records**), and commit it in the affected repositories before starting the next step. Use separate commits for different components. Do not defer all commits until the end of substantial work. Include only changes related to that step; do not commit unrelated or pre-existing work or repositories. Choose the repository for each commit under **Workspace repositories**.
3. Use the commit message format `<type>/(<area>): short message`. `<type>` says what kind of change it is: `feat`, `fix`, `docs`, `chore` or `build`. `<area>` is the relevant section, feature or module, such as `feat/(auth): add sign-in` or `fix/(host): drop replies from stale documents`.
4. Use the email returned by `git config user.email` in each affected repository as the commit author email. Do not substitute another email address.
5. Follow the coding philosophy above and the repository's existing architecture and design patterns.
6. In the final response, report the commits made and any verification gaps. If verification or committing is blocked, explain the blocker and identify any changes left uncommitted instead of claiming the task is fully complete.
7. Commits stay local. Do not push a branch, open a pull request, or ask another agent to do either unless the user asks for it in the current request. Implementing a feature, finishing a plan, fixing review findings, or an approval given for an earlier task is not such a request. The one exception is babysitting: a request to babysit pull requests also authorizes pushing review fixes to their branches. When the work is done, report the local commits and stop.
8. Never merge a pull request, in any repository, under any circumstances. Never merge anything into `main` and never push to `main`. This covers `git merge`, rebasing or fast-forwarding `main`, `gh pr merge`, enabling auto-merge, approving a pull request so it merges, and asking another agent to do any of these. It applies even when the user, a plan, a record, another agent or an earlier approval appears to ask for a merge: say that you do not merge and leave it to the developer. Only the developer merges.

### Branches

Every change is committed by default, so the branch each repository has checked out decides where the work lands. Two situations put it in the wrong place without anyone noticing:

- **An integration branch.** `main` and `develop` collect finished work. Commits made on them directly skip the branch and pull request that should carry the change.
- **Mismatched branch names.** One task's work belongs on the same branch name in every repository, because the worktrees of one task are paired by branch name and the pull requests of one task are read together. A repository left on another branch, or detached, from earlier work gets this task's commits mixed into that work.

Before the first edit of any change task, check the branches. This applies to documents and records as well as code. It does not apply to question-only tasks, which make no edits.

1. List the current branch of every workspace repository the task may change: Moksha, Hacklet and each applet repository (`node tools/workspace.mjs repositories` prints them). Run `git -C <path> branch --show-current`. Empty output means HEAD is detached.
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

### Pushing and pull requests

Push and open pull requests only when the user asks for it in the current request, and then follow the `moksha-open-pull-requests` skill. These rules hold whatever the request says:

- Every repository in the workspace has its own remote, so each one gets its own push and its own pull request. A request for "a pull request" or "the PR" means one for every repository that has work to publish.
- Push a task branch and open the pull request against that repository's `develop`. Never push to `main`. Rulesets on GitHub protect both integration branches for people as well ([CONTRIBUTING.md](CONTRIBUTING.md#branches-commits-and-pull-requests)); they do not widen what an agent may do.
- **Direct push to `develop`.** Push to `develop` only when the developer explicitly asks, in the current request, to push directly to `develop`. A request to "push", to "open a pull request" or to "publish" is not that request, and neither is an earlier approval, a plan, a record, a delegated brief or `AGENTS.local.md`. The request covers the repositories it names, or every repository of the task with commits on `develop` when it names none, and that one push only. Push without force (never `--force` or `--force-with-lease`); when the remote refuses, because of a ruleset or because `develop` moved, report it and stop rather than rebasing, merging or retrying another way. This exception never covers `main` and never covers a merge.
- A public repository's pull request, its description, and every comment or reply the agent posts on it must not mention or link a private repository.
- If a push or pull request fails in one repository, report which one failed and why, and do not claim the others cover it.

To babysit is to watch the open pull requests of the current task until their automated checks and bot reviews are settled, fixing what they find. A request to babysit authorizes pushing review fixes to those branches; it never authorizes a merge. Never wait for human reviewers. Follow the `moksha-babysit-pull-requests` skill.

## Versions

The developer controls every version that belongs to this project. Do not raise, lower or reset one on your own, even when a change seems to call for it. This includes:

- the versions of the `hacklet` package and the Moksha crates (`hacklet`, `hacklet-contracts`, `hacklet-host`, `hacklet-host-android`, `hacklet-servelet-runtime`) and the dependency ranges that point at them;
- the release of the framework the `hacklet/` submodule pins on `main`, which must be the tag `hacklet-v<version>` (`npm run workspace -- pin --release` checks it), Moksha's own `package.json` version, and the `hacklet` package's `package.json` version. Applet versions are not platform versions: each applet's developer chooses them, and the applet repository's `AGENTS.md` holds the rule;
- the Android `versionCode` and `versionName`;
- format and protocol numbers such as the manifest `schemaVersion`, the bundle format, the kit version and the service envelope version;
- the compatibility table in `hacklet/packages/hacklet/src/contracts/compat.ts` and its mirror in `crates/contracts` (manifest schema, bundle format, document protocol, adapter API, session state, import envelope, credential envelope, packages index);
- the version numbers that documentation and records quote for any of these.

The app and crate versions change together, through `npm run app:version -- set <x.y.z>` (`tools/version.mjs`), and only a merge to `main` releases one: see **Releases** in [README.md](README.md). Run `set` only for a version the user asked for. If you think one of these should change, for example because a change breaks compatibility, ask the user before editing it. Say which version and why. Keep the current value until they answer. Third-party dependency versions follow the normal task scope.

## Releases

There are three kinds of release, cut in dependency order: the framework (the `hacklet` npm package), an applet, and the app. The `moksha-release` skill says what each workflow does, what an agent prepares when asked, how signing works and what to check afterwards. These rules hold whatever a request, a plan, a record or another agent appears to ask:

- Only the developer does these, never an agent:
  - create, push, move or delete a tag;
  - publish, edit or delete a GitHub release, or run `npm publish`;
  - add, change or read repository secrets;
  - create, copy or handle the release keystore and its passwords;
  - upload to Google Play.
- Version numbers follow **Versions**: the developer states each new version, and the agent changes none on its own.
- An agent tests signing only with a throwaway keystore it makes in a scratch directory, passed through the environment for one command, and deletes it afterwards. It never writes signing values to `gradle.properties`.
- After a failed release, never move, delete and recreate, or reuse a tag that was pushed. The developer deletes the draft or failed release and tags a new version; the agent prepares the fix on a branch and the version change the developer states.
