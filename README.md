# Moksha

Moksha is an Android app that runs applets built with [Hacklet](https://github.com/nirvanacp/hacklet) on top of the websites you already use.

You describe the app you want to a coding agent: "a Hacker News app with a saved library and categories", "Gmail, but every email can become a reminder". The agent writes an **applet**, a phone UI that reads the real website underneath, signed in as you, and acts on it. Screens you designed look and behave like a native app. Pages you didn't redesign show the website itself, in the same session and history, so nothing the website can do is lost.

Moksha is an alpha. It runs five example applets today, and expect breaking changes until the first stable release. See [download](#download) and [status](#status).

## Why

Many websites are hard to use on a phone. Some have no app, and the apps that exist rarely do exactly what you want. You can't build your own app for a website you don't own, because you have no access to its server API.

The website does give you one thing. Its pages already open in a browser, signed in as you, with all your data on screen, and a person can read that data and press those buttons. Moksha lets your own code do the same, then draws your screens over the result. The website keeps its sign-in, cookies, server rules and history. Your applet owns the screens, the extra data and the rules you asked for.

An applet can:

- show a website's pages as native screens, with tabs, loading skeletons, transitions and an Android Back button that works as expected;
- act on the website: vote, follow, post with photos, fill and submit forms, using the website's own requests and your session;
- add features the website doesn't have, such as categories for bookmarks, reminders on emails or search over saved items, with the data kept on the phone;
- combine several websites in one app;
- hand anything it doesn't customize back to the real website, including sign-in, captchas and settings.

## How it works

```
┌─────────────────────────────────────────────────────────┐
│ Applet UI: your web app, in any framework               │  visible
│ screens, application rules, stored records              │
└──────────────┬──────────────────────────────────────────┘
               │ watches, inputs, navigation  (hacklet/sdk)
┌──────────────▼──────────────────────────────────────────┐
│ Moksha                                                  │
│ Rust host: routes every message, deadlines, limits,     │
│            storage, services                            │
│ Java shell: windows, WebViews, Back, menus, downloads   │
└──────┬─────────────────────┬───────────────────┬────────┘
       │                     │                   │
┌──────▼───────┐     ┌───────▼──────┐     ┌──────▼───────┐
│ Context      │     │ Context      │     │ Servelet     │
│ real website │ ... │ real website │     │ Go + SQLite  │
│ + page agent │     │ + page agent │     │ (WebAssembly)│
└──────────────┘     └──────────────┘     └──────────────┘
```

- **Contexts** are the live website sessions an applet declares, one or more. Each is an Android WebView (or GeckoView, chosen per applet) with its own history, loading the real website with your cookies. A context stays hidden while the applet shows its own screen for the page, and appears in place when it doesn't.
- **The page agent** is Moksha code that runs inside every page on the applet's declared origins, before the website's scripts. The UI asks it to read the page into keyed JSON records, either with a JSON read specification or with readers in the applet's own page module. A watch sends the records once, then only what changes. The page agent also runs inputs on the page: click, fill, type, select, submit and more. It refuses password, one-time-code and payment fields.
- **The applet UI** is a web app in its own WebView, built with any web framework. React bindings are included. For each page it decides whether to show its own screen or the website; the router helper makes that choice from a route table unless the applet sets its own rules.
- **The host** is a Rust core that every message passes through. It counts each page load as a separate document, so an answer from a page the user has already left is dropped instead of shown. It owns the applet's storage, the deadlines and the limits.
- **The shell** is the Android app in Java. It creates the windows and WebViews, the Moksha menu and the website bar, and handles Back, downloads, file uploads, permission prompts, sharing and notifications.
- **Servelets** are an applet's optional backend: a small Go service with a SQLite database, compiled to WebAssembly and run by Moksha on the phone. There is no server to host and no account to create. Moksha keeps one database per servelet id, shared by the applets that bundle the same build of it, and tells the servelet which applet sent each request.

Website HTML never reaches the applet UI. The UI only sees the records a reader chose to extract. The website's own scripts never get Moksha's message channel, and page code can't reach the applet's storage or services.

## The projects

This repository is the Moksha workspace: a clone of it holds the framework as a git submodule, and the applet repositories you work on are cloned into its untracked `applets/` folder.

| Project | Location | What it is |
| --- | --- | --- |
| Moksha | this repository | Everything that runs applets on a device. Today that is the Moksha Android app: the Java shell, the Rust host, the servelet runtime and the APK build |
| [Hacklet](https://github.com/nirvanacp/hacklet) | `hacklet/`, a git submodule | The framework applets and servelets are built with: the `hacklet` npm package (the SDK, the contracts and the `hacklet applet` and `hacklet servelet` commands), the Go servelet library, and the instructions coding agents follow |
| Applets | `applets/<owner>/<repository>/` | Applet repositories, each its own clone and untracked here, such as the [examples](#example-applets). A repository holds one applet at its root, or several in folders at any depth. An applet's servelet lives in its repository, under `servelets/<id>/` beside its `applet.json`. `applets/example.com/` is the reference applet, tracked here |

If you want to build an app, you only need the `hacklet` package and the Moksha Dev build. You don't need this repository, and you don't need to read any Java or Rust.

## Download

Each release on the [Moksha releases page](https://github.com/nirvanacp/moksha/releases) holds:

| File | What it is |
| --- | --- |
| `moksha-<version>.apk` | The app, `computer.nirvana.moksha` |
| `moksha-<version>-developer.apk` | Moksha Dev, `computer.nirvana.moksha.dev`: the same app and bundled applets, debuggable, and it accepts development installs from the applet tools. It installs beside the app. Install it to build applets |
| `moksha-<version>.aab` | The Android App Bundle of the app, for app stores |
| `moksha-<version>-native-symbols.zip` | The unstripped native libraries, for reading crash reports |
| `moksha-<version>.sigstore.json` | The build provenance attestation of the two APKs and the App Bundle |
| `SHA256SUMS` | The checksums of the files above |

Moksha 0.7.0 is a new Android app. Releases up to 0.6.0 were the Hacklet app, `hacklet.nirvana.computer`, with files named `hacklet-<version>…` and a different signing key. Moksha installs beside it and does not take over its applets, data or sign-ins: install your applets in Moksha again, sign in again, then uninstall the Hacklet app.

Check the files you downloaded, then install over `adb` or by opening the APK on the phone:

```sh
shasum -a 256 --check --ignore-missing SHA256SUMS
gh attestation verify moksha-<version>.apk --owner nirvanacp --bundle moksha-<version>.sigstore.json
adb -s <serial> install moksha-<version>.apk
```

The attestation bundle on the release lets anyone with the GitHub CLI check that a file was built by the Moksha release workflow. The attestations are also stored in this repository, so `gh attestation verify moksha-<version>.apk --repo nirvanacp/moksha` works without `--bundle`.

A version with a `-`, such as `0.5.0-beta.1`, is published as a prerelease. Moksha runs on Android 8.0 (API 26) and later.

## Example applets

| Applet | Website | What it adds |
| --- | --- | --- |
| [Hacker News](https://github.com/nirvana-applets/hacker-news) | news.ycombinator.com | Home, Search, Post, Saved and Me tabs, with a Saved library and categories stored in a servelet |
| [X](https://github.com/nirvana-applets/xlet) | x.com | Home, Explore, Notifications, Saved and Profile, a photo composer, and a private Categories library in a servelet |
| [Instagram](https://github.com/nirvana-applets/instagram) | instagram.com | Feed, stories tray, posts, comments, profiles, Explore, search, notifications and messages |
| [Spotify](https://github.com/nirvana-applets/spotify) | open.spotify.com | A native player frame over the web player: tabs, mini-player, Now Playing, albums, playlists, artists and search. In progress |
| [Discord](https://github.com/nirvana-applets/discord) | discord.com | Direct messages, servers, channels and chat in a phone UI over the signed-in Discord session |

Each one is its own repository with the applet at its root. The Hacker News and X applets keep their ids, `hn-bookmarks` and `x-bookmarks`, which are what Moksha and `hacklet.packages.json` know them by.

## For applet developers and testers

This section is for people who build or test applets and only need the app, not its source.

### What Moksha is

Moksha is the Android app that runs applets. An applet is a bundle built with [Hacklet](https://github.com/nirvanacp/hacklet). It holds:

- its own UI, a web app;
- a page module that runs inside the website's pages;
- an optional servelet.

Moksha opens the applet's websites in its contexts, hidden while the applet shows its own screens. Each applet has a Moksha menu with:

- **Open Moksha**, back to the list of applets, where **Add applet** installs one;
- **Reload**, **Open in browser** and **Copy link**;
- **View website**, which shows the website itself;
- **Service connections**;
- **Applet info**: version, sites, website engine, data and removal.

### Installing the APK

Moksha needs Android 8.0 (API 26) or later. Pick the APK from the [Moksha releases page](https://github.com/nirvanacp/moksha/releases) by what you do:

| You want to | Install | Package |
| --- | --- | --- |
| Use applets, or test released applets as users get them | `moksha-0.7.0.apk` | `computer.nirvana.moksha` |
| Build applets and install your own builds over `adb` | `moksha-0.7.0-developer.apk` (Moksha Dev) | `computer.nirvana.moksha.dev` |

The two install side by side, each with its own applets and data. Install with `adb -s <serial> install <file>`, or open the APK on the phone and allow installs from that source.

### Developer installs

Moksha Dev, and debug builds from source, accept applets from your computer. The regular app refuses them. The commands come from the `hacklet` package. Each needs `--device <serial>` (from `adb devices`) and, for Moksha Dev, `--application computer.nirvana.moksha.dev`:

| Command | What it does |
| --- | --- |
| `hacklet applet dev install <dir>` | Copies the build into Moksha's private folder with `adb run-as`, opens Moksha, and waits up to 15 s for the receipt. It fails when Moksha refuses the bundle or lists it as incompatible |
| `hacklet applet dev status [<applet-id>]` | Lists the installed applets with their revision and status, and each mismatched version for an incompatible one |
| `hacklet applet dev cookies <dir>` | Copies the sign-in cookies for the applet's websites from a desktop Chrome started with `--remote-debugging-port=9222`. Only Android WebView sees them |

When no receipt comes back (`UNKNOWN_STATUS`), open Moksha on the phone and run `dev status`.

### Website engines

Each applet picks the engine that shows its websites, in **Moksha menu > Applet info > Website engine**:

| Engine | What it is |
| --- | --- |
| Android WebView (default) | The phone's system WebView |
| GeckoView | Firefox's engine, included in Moksha |

The applet's own screens always use Android WebView. Switching reopens the applet. Each engine keeps its own sign-ins, so you sign in again after a switch. When a feature needs the other engine, Moksha offers to switch:

| Feature | WebView | GeckoView |
| --- | --- | --- |
| Google sign-in | No: Google refuses embedded WebViews | Yes |
| Sign-in import (`dev cookies`) | Yes | No |
| A separate sign-in per applet | Only where the phone's WebView supports profiles | Yes |

GeckoView has no colour picker, and its full screen covers only the page that asked for it.

### How servelets run

A servelet is a Go backend compiled to WebAssembly and bundled in the applet. The applet calls it as a local service, with `hacklet.services.request`.

| Rule | Detail |
| --- | --- |
| One per id | Moksha keeps one database per servelet id. The first applet that uses it becomes a member, and another applet joins only when it bundles the module (the same SHA-256) a member runs now. An applet that may not join gets a database of its own. Applets with the same build share one running instance |
| Updates | A member keeps the database when its build changes: a newer build opens it and migrates it |
| The caller | Each request carries the id of the applet that sent it. The servelet reads it with `servelet.Caller(r)`; an applet cannot set it |
| Owners | A servelet shared by several applets keeps each applet's data apart by the caller. A common pattern gives each namespace an owner: the applet that created it. Another applet's namespace answers 404, a request that would take it answers 409, and a namespace without an owner goes to the first applet that writes to it |
| Clearing data | Clearing an applet's data deletes the database of a servelet only that applet bundles. For a shared one, Moksha instead sends the servelet an `ERASE` request for that applet, the servelet deletes what that applet owns, and the applet stops being a member; the database goes with its last member |
| Removing an applet | Same as clearing for a shared servelet. When no installed applet bundles the servelet any more, its database is deleted |
| Lifetime | A servelet starts with its first request and stops when no open applet uses it. Timers do not run between requests |
| One thread | Every servelet runs on one worker thread, one request at a time |

### Limits

| Limit | Value |
| --- | --- |
| Website contexts per applet | No limit; each started one is a live WebView, so `hacklet applet check` warns above 3 |
| Servelet request body and reply body | 256 KiB each |
| Servelet time per request | 5 s (10 times more for the module's start) |
| Servelet memory | 256 MiB |
| Servelet SQL | 10 000 rows and 4 MiB per query |
| Servelet log line | 4096 bytes |
| Queued servelet requests | 64 in all and 32 per applet, then `QUOTA_EXCEEDED` |
| Servelet instances kept running | 3; the least recently used one stops first |
| Stored document | 32 768 bytes |
| Message between the applet and Moksha | 262 144 bytes |
| Picked files | 16 files of at most 64 MiB each |

A servelet whose `servelet.json` is not valid, whose interface version differs, or whose module does not match its recorded hash fails with `SERVICE_FAILURE`. The applet shows "This feature is temporarily unavailable. Try again in a moment."

## Build your own applet

Applets are built with [Hacklet](https://github.com/nirvanacp/hacklet), in any directory; its [quick start](https://github.com/nirvanacp/hacklet#quick-start) takes you from nothing to an applet on a device. You need Node 24.15.0 or later, a device or emulator with the Moksha developer build ([download](#download)) reachable over `adb`, and Go 1.24 or later if your app needs a servelet. You don't need this repository.

```sh
npx hacklet@0.0.3 applet create my-applet --origin https://example.com --name "Example"
cd my-applet
npm install
npm run check                              # manifest, compatibility, TypeScript and page module
npm run build                              # writes dist/ with the bundle
npx hacklet applet dev install . --device emulator-5554 --application computer.nirvana.moksha.dev
```

`dev install` sends the last build to Moksha Dev, which imports it and answers with a receipt. The new applet carries the instructions for coding agents in `hacklet/`; give an agent `hacklet/AGENTS.md` and a request in your own words:

> Read hacklet/AGENTS.md. Build an app for https://example.com that keeps my reading list with tags and lets me search it.

The agent decides whether the app needs a servelet, inspects the website, writes the page module, the screens and the backend, and checks the result on the device. The [getting started guide](https://github.com/nirvanacp/hacklet/blob/develop/factory/applets/guides/getting-started.md) walks through the first watch and the first input, and the [publishing guide](https://github.com/nirvanacp/hacklet/blob/develop/factory/applets/guides/publishing.md) covers releases that people add to Moksha from GitHub.

## Build the Moksha app

Requirements:

- Node 24.15.0 and npm 11.14.1 (`.nvmrc` names the Node version)
- Rust 1.94.0 (`rust-toolchain.toml` installs the toolchain and Android targets) and `cargo-ndk` 4.1.2
- The Android SDK with NDK 28.2.13676358, and `ANDROID_HOME` set
- Go 1.24 or later, to build the servelets of bundled applets

`android/tools/build.mjs` checks each version and prints the install command for a missing one.

A debug build builds the bundled applets from their source, so it needs the applet repositories too. Clone Moksha, set it up, and clone each applet repository into `applets/<owner>/<repository>` ([applets/README.md](applets/README.md) lists them):

```sh
git clone -b develop https://github.com/nirvanacp/moksha.git
cd moksha
npm run setup                  # the hacklet/ submodule, its dependencies, applets/ and the git hooks
git clone -b develop https://github.com/nirvana-applets/hacker-news.git applets/nirvana-applets/hacker-news   # and any other applet

npm ci
npm run typecheck
npm run workspace -- check     # Hacklet and the applets are where hacklet.workspace.json says
npm run check:packages
npm run build                  # native library, packages and bundled applets

# Build the APK and install it on one device.
ANDROID_SERIAL=emulator-5554 android/gradlew -p android :app:installDebug
```

A selected applet missing from the applets folder is taken from its pinned release instead. A release-type build takes every bundled applet from its pinned published release, so it needs this repository and the framework submodule, but no applet source:

```sh
git clone --recurse-submodules -b main https://github.com/nirvanacp/moksha.git
cd moksha
(cd hacklet && npm ci)
npm ci
android/gradlew -p android :app:assembleRelease     # app-release.apk; :app:bundleRelease writes the .aab
android/gradlew -p android :app:assembleDeveloper   # app-developer.apk, Moksha Dev
```

### Build types

| Build type | Application id | Bundled applets | Development installs |
| --- | --- | --- | --- |
| `debug` | `computer.nirvana.moksha` | Built from source, or the pinned release when the source is missing | Accepted |
| `release` | `computer.nirvana.moksha` | Pinned published releases only | Refused |
| `developer` | `computer.nirvana.moksha.dev`, version name ending in `-dev`, label "Moksha Dev" | The same pinned releases as `release` | Accepted |

`release` and `developer` are signed with the key that four values name. Each comes from an environment variable, otherwise from the Gradle property after it, for example in `~/.gradle/gradle.properties`:

| Environment variable | Gradle property |
| --- | --- |
| `MOKSHA_KEYSTORE_FILE` | `moksha.keystore.file` |
| `MOKSHA_KEYSTORE_PASSWORD` | `moksha.keystore.password` |
| `MOKSHA_KEY_ALIAS` | `moksha.key.alias` |
| `MOKSHA_KEY_PASSWORD` | `moksha.key.password` |

Without all four, `release` is unsigned and `developer` is signed with the debug key, so it still installs.

### Releases

A merge to `main` runs [app-release.yml](.github/workflows/app-release.yml), which releases `versionName` from `android/app/build.gradle.kts` unless this repository already has the tag `v<versionName>`. It checks this repository out with the framework submodule, fails unless the submodule pins the framework release tag `hacklet-v<version>`, runs the checks, builds `assembleRelease`, `bundleRelease` and `assembleDeveloper`, signs them with the key in the repository's secrets, makes the build provenance attestations, and publishes the files listed under [download](#download) as a GitHub release of this repository, tagged `v<versionName>` on the released commit. A merge that leaves `versionName` unchanged releases nothing. Running the workflow by hand on `main` releases the same way; from another branch it is a dry run: it signs with a throwaway key and keeps the files as a workflow artifact.

`main` is the source of truth for the Moksha version: a release, its tag `v<versionName>` and its GitHub release exist only for a commit merged to `main`. Pushes to `develop` and other branches run checks only. `npm run app:version` shows `versionName`, `versionCode`, the crate version in `Cargo.toml` and the `package.json` version. To release a new version, run `npm run app:version -- set <x.y.z>` on a branch, which sets them all and raises `versionCode` by one, then merge it through `develop` into `main`. The check on pull requests fails when the crate version and `versionName` differ, and, for a pull request into `main` that changes `versionName`, when the tag `v<versionName>` exists already or `versionCode` did not rise.

### Applets in the app

A debug or developer build accepts `hacklet applet dev install` over `adb`. A release build refuses it. Release builds install the applets bundled into the APK and the applets people add from **Add applet** in the Moksha menu, from a public GitHub repository or a downloaded bundle file. A repository may hold one applet at its root or several in folders at any depth; a link to a folder (`/tree/<branch>/<folder>`) offers the applets in it or below it, and a link to a file offers the applet that holds it. Moksha shows each build's origins and capabilities for review before installing it, and offers updates from the same source. In an applet repository, CI rebuilds every tagged version and publishes the release only when the rebuild matches the committed build; the [publishing guide](https://github.com/nirvanacp/hacklet/blob/develop/factory/applets/guides/publishing.md) covers versions, tags and the reusable workflows, which live in the Hacklet repository.

`hacklet.packages.json` lists the applets bundled into the APK, by applet id: the `id` in the applet's `applet.json`, wherever its repository sits in the applets folder. An entry such as `{ "id": "hn-bookmarks", "drawer": true }` also gives that applet its own icon in the Android app drawer, drawn from the manifest's `shell.icon` and accent color. An entry's `release` object pins the applet's published GitHub release:

```json
{ "id": "hn-bookmarks", "drawer": true,
  "release": { "repository": "nirvana-applets/hacker-news", "tag": "v0.0.7", "sha256": "<SHA-256 of applet-hn-bookmarks.bundle.json>" } }
```

A release or developer build bundles only pinned releases, and fails when a selected applet has no `release` pin. It downloads `applet-<id>.bundle.json` and `applet-<id>.release.json` from the release into `target/hacklet/releases/`, and fails unless the bundle's SHA-256 matches the pin and the release record, and the record is valid and names the applet and the pinned tag's version. A cached download that still passes these checks is reused, so a rebuild works offline; a damaged one is downloaded again. Each download times out after a minute. A debug build builds an applet from source when the applets folder has an applet with that id, and uses the pinned release otherwise. Two applets with one id in the applets folder fail the build.

## Workspace

The framework is the git submodule `hacklet/`: Moksha records the framework commit it builds with. `develop` may pin any framework commit on a branch of the framework repository; `main` pins a release, the tag `hacklet-v<version>`, and the checks on pull requests into `main` and the release workflow fail otherwise. `npm run setup` checks the submodule out and sets `submodule.recurse`, so `git pull` and `git switch` keep it at the pin. To move the pin, check out another commit in `hacklet/` and commit `hacklet` here.

`hacklet.workspace.json` says where the framework checkout and the applets folder are. Each `directory` is relative to this repository or absolute; the defaults are `hacklet` and `applets`. In a linked worktree, whose own `applets/` holds no repository, the default is the main checkout's `applets/`. `npm run workspace -- <command>` reads it:

| Command | What it does |
| --- | --- |
| `path [hacklet\|applets]` | Prints the framework checkout or the applets folder (default) |
| `applets` | Lists every applet in the applets folder: its id and directory. The finder looks up to six folders deep, stops at a folder with `applet.json`, and skips hidden folders, `node_modules`, build output, kit copies and `servelets` |
| `repositories` | Prints this repository, the framework checkout and every git repository in the applets folder |
| `check` | Fails with what to fix when the framework checkout or the applets folder is missing, or two applets share an id |
| `typecheck` | Builds and typechecks the `hacklet` package in the framework checkout (also `npm run typecheck`) |
| `pin [--release]` | Prints the framework commit the submodule pins and its `hacklet` version; with `--release`, fails unless that commit is the tag `hacklet-v<version>` |

`npm run check:example` checks and builds the reference applet `applets/example.com` against the framework submodule.

The framework is its own npm workspace with its own lockfile; Moksha has no npm dependencies of its own and imports the `hacklet` package's tools from the framework checkout. Each applet repository installs the framework from the checkout with `node hacklet/scripts/link-framework.mjs <applet repository>`, which packs `hacklet/packages/hacklet` and installs it into the applet's `node_modules` without saving. A debug build of Moksha runs it by itself for each bundled applet when the framework files changed since the last run. `hacklet applet publish` refuses a `hacklet` package that differs from the applet's committed lockfile, so a local framework never reaches a release.

## Repository map

| Path | What it is |
| --- | --- |
| `android/app/` | The Java shell: the manager window, one window per applet, context WebViews and GeckoView pages, the website bar, the Moksha menu, the service HTTPS client |
| `android/native/` | `hacklet-host-android`, the JNI binding built into `libhacklet_host.so`: it passes the shell's messages to the host and delivers the host's events and log lines back |
| `android/tools/` | The APK asset and native build (`build.mjs`), the service helpers and the benchmark |
| `crates/host/` | `hacklet-host`, the portable Rust host with no Android code: applets, contexts, documents, messages, storage, services, compatibility, installs. A platform binding implements its `EventSink` and `Logger` traits |
| `crates/contracts/` | `hacklet-contracts`: shell events and commands, document messages, manifest and bundle types, limits, error codes |
| `crates/servelet-runtime/` | `hacklet-servelet-runtime`: runs a servelet's WebAssembly module over its SQLite database, with fuel, time and memory limits. `servelet-run` runs one on the computer |
| `tools/` | The setup, the workspace finder, the package checks, the name check, the reference applet check and the git hooks |
| `hacklet/` | The framework, a git submodule pinned to the commit Moksha builds with |
| `applets/` | Untracked applet repositories; only [applets/README.md](applets/README.md) and the reference applet `applets/example.com/` are tracked |
| `hacklet.workspace.json` | Where the framework checkout and the applets folder are |
| `hacklet.packages.json` | The applets bundled into the APK |

Other device runtimes are meant to sit beside `android/`, sharing `crates/`.

## Status

What works today, on Android emulators and a physical Samsung phone:

- the runtime: manifest schema 6, bundle format 3, document protocol 3, page control API 1, with the `hacklet` package at `0.0.3`;
- one or more website contexts per applet, on WebView or GeckoView;
- applet storage, HTTPS services with pinned certificates, and servelets on the phone;
- installing applets from GitHub releases or bundle files, with review and updates;
- a release workflow that builds the signed app, the App Bundle and Moksha Dev when a new version reaches `main`;
- the `hacklet` package ready to publish to npm, tagged `hacklet-v<version>`, when a new version reaches `main` of the framework repository;
- browser features inside applets, including downloads, file uploads, popups, HTTP authentication and permission prompts.

Not done yet:

- publisher signing for applets;
- applet UIs in React Native or native Java or Kotlin, servelets in JavaScript, and servelets in the cloud;
- iOS.

Moksha refuses an applet built for another version of the runtime and marks it as needing an update.

## Contributing

Work in this workspace falls into three layers, each with its own instructions:

| Layer | Covers | Instructions |
| --- | --- | --- |
| Platform | This repository and the framework's package, tools and guidance | [AGENTS.md](AGENTS.md) |
| Applets | An applet's page module, screens, rules and data | `hacklet/factory/applets/AGENTS.md` |
| Servelets | An applet's Go backend | `hacklet/factory/servelets/AGENTS.md` |

The instructions are written for coding agents and read just as well for people. [AGENTS.md](AGENTS.md) holds the rules for every repository of the workspace, so an agent started in the Moksha root finds it. They cover the workspace repositories, worktrees, branch names (`feat/…`, `fix/…`, `docs/…`), the commit format `feat/(<area>): message`, and the checks to run before committing. Pull requests go to `develop`, where [check.yml](.github/workflows/check.yml) runs `npm run check:names`, the typecheck, the package checks, the reference applet check and the Rust build, lints and tests. `npm run setup` installs the branch name hooks in every repository of the workspace; run it again after cloning another applet repository.

## Licence

MIT, see [LICENSE](LICENSE).

## Optional foreground capabilities

Check each flag on `hacklet.limits` before offering its control. `secrets`, `outbound`, `mediaSave`, `fileTransfer`, `clipboard`, `haptics`, `bars`, `browser` default to false, including when absent. These flags are reserved pending device verification. New optional wrappers return `{ ok: false, reason: "unavailable" }` for `UNKNOWN_METHOD` after launch. Older hosts reject unfamiliar manifest keys before launch.

### Native secret entry

Wait for `limits.secrets`. Declare `capabilities.secrets: { names: ["key"] }` with up to 16 unique names matching `[a-z][a-z0-9-]{0,31}`. A provider header must reference the name. Pass `{name, account, outbound}` to `hacklet.secrets.has` for `{present}` or `.delete` for `{deleted}`. Use the verified account partition, 1–64 ASCII letters, digits, underscores or hyphens. Call `hacklet.secrets.set` with that binding from a fresh tap, adding `origin` only for a custom provider. Native entry returns `{status: "saved" | "cancelled"}`. There is no read operation. Delete explicitly on account erase. Cache eviction preserves keys. Invalid bindings, unknown providers and storage errors reject with `INVALID_ARGUMENT`, `CONFIGURATION_REQUIRED` and `STORAGE_FAILURE` respectively.

### Provider requests

Wait for `limits.outbound`. Declare `capabilities.outbound: [{id:"provider", label:"Provider", origin:"https://api.example.org", methods:["POST"], paths:["/v1/"], headers:{Authorization:"Bearer {secret:key}"}, stream:true}]`. IDs follow secret naming rules. Use one declared placeholder per header at most. The provider receives the key, so choose one you trust. Replace origin with `userOrigin:true` for custom destinations. Confirm them through native key entry or, without keys, `hacklet.outbound.confirmOrigin({id, account, origin})` on a tap.

Subscribe with `hacklet.outbound.onChunk`, `.onDone` and `.onError` before `.request({id,account,method,path,contentType?,accept?,body?})`. Each listener returns an unsubscribe function. Send a string body with POST. Content types are application/json or text/plain. Accept also allows text/event-stream. The 256 KiB message budget includes JSON framing. Five concurrent requests per applet, 120 seconds each, 4 MiB of UTF-8 response data. Only public HTTPS outside site domains is allowed. No redirects, cookies or compressed bodies.

Match `{requestId}` to `outbound.chunk {requestId,seq,data}` starting at zero, then `outbound.done {requestId,status}` or `outbound.error {requestId,reason,status?}`. Reasons are unavailable, not-confirmed, refused-destination, too-large, timeout, cancelled, network or http. Invalid calls reject before a request starts. On account loss call `.cancel({requestId})` for each request and clear caches. Changing account on the next request also cancels prior work.

### Outside links

When `limits.browser` is true, call `hacklet.browser.open({url})` once from a tap. Pass an HTTP or HTTPS URL outside the declared site origins, without credentials. Prefer HTTPS. Invalid URLs reject with `INVALID_ARGUMENT` and a missing tap with `USER_ACTION_REQUIRED`. Android looks for a generic browser with Custom Tabs, preferring the default when available. Otherwise it tries a regular browser window. The browser uses its own sign-in. Expect `{opened:true}` or `{ok:false,reason:"unavailable"}`. Offer Copy Link or Share when no browser opens the link.

### Generated files

Check `limits.fileTransfer`. Prepare one file per applet with `hacklet.files.begin({name,mime,size})` for `{transferId}`. Use a plain filename and JSON, plain text, Markdown, CSV or PNG up to 16 MiB. Await each `files.chunk({transferId,seq,data})` in order from zero. Encode fewer than 192 KiB per chunk as base64, allowing for the 256 KiB message including JSON. Cancel with `files.cancel({transferId})`. Transfers expire after five minutes.

From a fresh tap call either `files.save({transferId})` for the system picker and `{saved}` or `files.share({transferId})` for `{opened:true}`. Opening the chooser does not prove delivery. Its temporary read grant ends when the file expires or the applet retires. A second transfer conflicts, invalid chunks reject with `INVALID_ARGUMENT` and incomplete or expired files with `FILE_UNAVAILABLE`.

### Gallery saves

On Android 10 or newer check `limits.mediaSave` and declare `capabilities.mediaSave: {origins:["https://media.example.org"]}` with up to eight distinct HTTPS origins. Verify that the selected URL works without credentials. Subscribe with `hacklet.media.onProgress`, `.onSaved` and `.onFailed` before calling `hacklet.media.save({url,kind,name})` from a tap. One image (JPEG, PNG, GIF, WebP up to 32 MiB) or video (MP4 up to 512 MiB) per tap. Use kind `image` or `video`. Undeclared origins reject with `ORIGIN_NOT_DECLARED`.

Match the returned `{saveId}` to `media.progress {saveId,received,total?}`, then `media.saved {saveId}` or `media.failed {saveId,reason}`. Reasons include network, http, type, too-large, storage and cancelled. Cancel via `hacklet.media.cancel({saveId})`. Only saved confirms publication. The older Downloads action confirms a start only.

### Haptic feedback

When `limits.haptics` is true, call `hacklet.haptics.tick({kind:"selection"})` on a selection, or choose `light` or `medium`. Never await it or depend on vibration to communicate an outcome. Android honors the system preference. The foreground RPC rejects other kinds with `INVALID_ARGUMENT`. The SDK treats feedback as best effort.

### System bars

With `limits.bars`, call `hacklet.shell.setBars({status:"#ffffff",navigation:"#ffffff",darkIcons:true})` when the theme changes. Use six hexadecimal digits after the hash. Invalid colors reject with `INVALID_ARGUMENT`. The shell restores its colors while a website or native page covers the applet and when the window leaves the foreground.
