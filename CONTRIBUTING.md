# Contributing to Moksha

This guide is for people who change the platform: the Android app, the Rust host, the servelet runtime, the `hacklet` package or the workspace tooling. If you want to build an applet, start from the [Hacklet quick start](https://github.com/nirvanacp/hacklet#quick-start) instead. You don't need this repository for that.

## Three kinds of work

Every change in the workspace belongs to one of three layers. Each layer has an instruction file, written for coding agents and just as useful for people:

| Layer | What you change | Rules |
| --- | --- | --- |
| Platform | `android/`, `crates/`, `tools/` here, and everything in `hacklet/` | [AGENTS.md](AGENTS.md) |
| Applets | An applet's page module, screens, rules and stored data | `hacklet/factory/applets/AGENTS.md` |
| Servelets | An applet's Go backend | `hacklet/factory/servelets/AGENTS.md` |

[AGENTS.md](AGENTS.md) applies to every task in every repository of the workspace. Read it once before your first pull request. It also governs agents, but the parts a person needs are the repository map, **Workspace repositories**, **Branch names** and **Version control**.

It holds the rules. The step-by-step procedures, such as opening pull requests across the repositories, making worktrees and getting an emulator, are skills in [.agents/skills/](.agents/skills/), which an agent reads only when a task needs one; each is a plain Markdown file a person can follow too.

Your own preferences for your agents (response style, thread titles, the skills you like) go in `AGENTS.local.md` in the Moksha root. It is untracked, agents read it when it exists, and it cannot relax the shared rules on pushing, merging, versions, private repositories and devices.

## Set up the workspace

You need Node 24.15.0, npm 11.14.1, Rust 1.94.0 with `cargo-ndk` 4.1.2, the Android SDK with NDK 28.2.13676358 and `ANDROID_HOME` set, and Go 1.24 or later. [docs/building.md](docs/building.md#requirements) lists them with the files that pin them.

```sh
git clone -b develop https://github.com/nirvanacp/moksha.git
cd moksha
npm run setup                 # checks out hacklet/, installs its dependencies, creates applets/, installs the git hooks
npm ci

# Applets listed in moksha.packages.json are bundled into the APK. A debug build
# builds each one from source when its repository is in applets/:
git clone -b develop https://github.com/nirvana-applets/hacker-news.git applets/nirvana-applets/hacker-news
npm run setup                 # again, so the new clones get the branch name hooks

npm run workspace -- check    # confirms hacklet/ and applets/ are in place
npm run build                 # native library, packages and bundled applets
ANDROID_SERIAL=emulator-5554 android/gradlew -p android :app:installDebug -Pmoksha.applicationId=computer.nirvana.moksha.dev
```

The last option installs your build as Moksha Dev, `computer.nirvana.moksha.dev`. Without it a debug build has the id of the production app, `computer.nirvana.moksha`, and installs over it.

When you pause website JavaScript in a debugger, set `debug.moksha.hang_probe=off` on your assigned emulator before starting Moksha Dev. Otherwise the automatic checks can treat a breakpoint as a stalled page. An explicit Restart website still probes the page. Restore the previous property value and restart Moksha Dev after debugging.

You end up with one folder holding several git repositories:

```
moksha/                      nirvanacp/moksha
├── hacklet/                 nirvanacp/hacklet, a submodule pinned to one commit
└── applets/
    ├── example.com/         the reference applet, tracked by Moksha
    └── <owner>/<repo>/      each applet repository, its own clone, ignored by Moksha
```

Coding agents also keep a `.developer/` folder in the Moksha root for your plans, research, reviews and a short record of each platform change, so later work can build on earlier decisions. It is yours: Moksha ignores it, and nothing in it is pushed with your changes. [AGENTS.md](AGENTS.md#development-records) has the rules, including never writing credentials or personal data into it.

Each repository has its own history, remote and pull requests. Run git for one of them with `git -C <path>`, and commit each file in the repository that contains it. A change under `hacklet/` is a framework commit: push it there first, then record the new pin in Moksha with `git add hacklet`.

## Find your way around the code

Follow one watch, the most common thing an applet does, from the screen to the website and back:

1. The applet UI calls `hacklet.context("primary").watch(...)`. The client lives in `hacklet/packages/hacklet/src/sdk/client/` and sends the call over the bridge in `src/sdk/bridge.ts`.
2. The Java shell receives it. `android/app/src/main/java/computer/nirvana/moksha/Bridge.java` passes every shell event to the Rust host through `NativeBridge.java` and the JNI binding in `android/native/src/lib.rs`.
3. The host turns events into commands. Start at `crates/host/src/host.rs`, then `rpc.rs` (method dispatch), `documents.rs` (which page load is current) and `watches.rs` (opening the watch in every document of the context).
4. `Router.java` runs the host's commands on the right window. The page call reaches the website's WebView (`WebViewPage.java` or `GeckoPage.java`).
5. Inside the website, the page agent (`hacklet/packages/hacklet/src/sdk/page/agent.ts`) reads the page into records with the applet's page module and sends them back the same way. The host drops any reply from a document the user already left.

Types that both sides must agree on live twice: in TypeScript in `hacklet/packages/hacklet/src/contracts/` and in Rust in `crates/contracts/`. `npm run check:packages` fails when the compatibility tables drift apart.

Servelets take a separate path. `crates/host/src/servelets.rs` manages their databases and membership, and `crates/servelet-runtime/` runs the WebAssembly module over SQLite. `cargo run -p moksha-servelet-runtime --bin servelet-run` runs one on your computer.

## Checks

Run the checks for what you changed before you commit. CI runs the same ones on every pull request.

| You changed | Run, from the Moksha root unless noted |
| --- | --- |
| `crates/contracts`, `crates/host`, `android/native` | `cargo build --workspace`, `cargo clippy --workspace -- -D warnings`, `cargo test --workspace` |
| `crates/servelet-runtime` | `cargo test -p moksha-servelet-runtime` and the clippy line above |
| Agent instructions, skills or kit | `npm run check:instructions` and the manual scenarios in the [verification skill](.agents/skills/moksha-verify-platform/SKILL.md#manual-instruction-scenarios) |
| `hacklet/` | In `hacklet/`: `npm run check:names`, `npm run typecheck`, `npm test` |
| `android/app` | `android/gradlew -p android :app:assembleDebug` |
| Anything | `npm run workspace -- check`, `npm run typecheck`, `npm run check:packages`, `npm run check:names`, `npm run check:example` |

A change that alters what applet or servelet authors can do also updates the matching guide in `hacklet/factory/` in the same change. The `moksha-verify-platform` skill in `.agents/skills/` has the build order behind these checks and the checklist for changes that reach a device.

## Branches, commits and pull requests

- Branch names are `<type>/<name>`, where the type is `feat`, `fix`, `proto`, `chore`, `docs` or `backup`, for example `fix/session-restore`. The git hooks refuse other names. Use the same branch name in every repository one task touches.
- Commit messages read `<type>/(<area>): short message`, where the type is `feat`, `fix`, `docs`, `chore` or `build`, such as `fix/(host): drop replies from stale documents`.
- Pull requests go to `develop` in each repository. When a Moksha pull request needs a Hacklet one, say so in its description ("Needs nirvanacp/hacklet#9").
- Leave versions alone. The maintainers choose the app, crate, package and contract versions.
- Rulesets on GitHub protect the integration branches, and only users with the Maintain or Admin role can change them. `main` accepts changes only through a pull request merged by a maintainer; nobody pushes to it directly. `develop` takes merged pull requests and direct pushes from maintainers only. Nobody force pushes or deletes either.
- Only maintainers merge, and only maintainers release. A merge to `main` releases the app (see [docs/building.md](docs/building.md#releases)).

## Testing on a device

Develop and test in Moksha Dev, and leave the production app alone. Pass `--application computer.nirvana.moksha.dev` to the applet tools, which target the production app without it.

Use an emulator. An Android 8.0 or later image works; the team tests on API 37 Google Play images. Pass the serial to every command (`adb -s <serial>`, `--device <serial>`, `ANDROID_SERIAL=<serial>` for Gradle), because Gradle installs on every connected device otherwise. Debug builds and Moksha Dev let desktop Chrome inspect every WebView from `chrome://inspect`, which is the fastest way to see what a page module sees.
