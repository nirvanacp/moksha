# Building Moksha

How to build the APK from source, how the build types differ, how signing and releases work, and how the workspace finds the framework and the applets. [CONTRIBUTING.md](../CONTRIBUTING.md) covers the first-time setup and the day-to-day checks.

## Requirements

- Node 24.15.0 and npm 11.14.1 (`.nvmrc` names the Node version)
- Rust 1.94.0 (`rust-toolchain.toml` installs the toolchain and Android targets) and `cargo-ndk` 4.1.2
- The Android SDK with NDK 28.2.13676358, and `ANDROID_HOME` set
- Go 1.24 or later, to build the servelets of bundled applets

`android/tools/build.mjs` checks each version and prints the install command for a missing one.

## A debug build

A debug build builds the bundled applets from their source, so it needs the applet repositories too. Clone each one into `applets/<owner>/<repository>` ([applets/README.md](../applets/README.md) lists them):

```sh
git clone -b develop https://github.com/nirvanacp/moksha.git
cd moksha
npm run setup                  # the hacklet/ submodule, its dependencies, applets/ and the git hooks
git clone -b develop https://github.com/nirvana-applets/hacker-news.git applets/nirvana-applets/hacker-news   # and any other applet

npm ci
npm run typecheck
npm run workspace -- check     # Hacklet and the applets are where moksha.workspace.json says
npm run check:packages
npm run build                  # native library, packages and bundled applets

# Build the APK and install it on one device, as Moksha Dev.
ANDROID_SERIAL=emulator-5554 android/gradlew -p android :app:installDebug -Pmoksha.applicationId=computer.nirvana.moksha.dev
```

Without `-Pmoksha.applicationId=computer.nirvana.moksha.dev` the debug build has the id of the production app and installs over it.

A bundled applet missing from the applets folder is taken from its pinned release instead.

## A release-type build

A release-type build takes every bundled applet from its pinned published release, so it needs this repository and the framework submodule, but no applet source:

```sh
git clone --recurse-submodules -b main https://github.com/nirvanacp/moksha.git
cd moksha
(cd hacklet && npm ci)
npm ci
android/gradlew -p android :app:assembleRelease     # app-release.apk; :app:bundleRelease writes the .aab
android/gradlew -p android :app:assembleDeveloper   # app-developer.apk, Moksha Dev
```

## Build types

| Build type | Application id | Bundled applets | Development installs |
| --- | --- | --- | --- |
| `debug` | `computer.nirvana.moksha`, or the id in `-Pmoksha.applicationId` | Built from source, or the pinned release when the source is missing | Accepted |
| `release` | `computer.nirvana.moksha` | Pinned published releases only | Refused |
| `developer` | `computer.nirvana.moksha.dev`, version name ending in `-dev`, label "Moksha Dev" | The same pinned releases as `release` | Accepted |

## Signing

`release` and `developer` are signed with the key that four values name. Each comes from an environment variable, otherwise from the Gradle property after it, for example in `~/.gradle/gradle.properties`:

| Environment variable | Gradle property |
| --- | --- |
| `MOKSHA_KEYSTORE_FILE` | `moksha.keystore.file` |
| `MOKSHA_KEYSTORE_PASSWORD` | `moksha.keystore.password` |
| `MOKSHA_KEY_ALIAS` | `moksha.key.alias` |
| `MOKSHA_KEY_PASSWORD` | `moksha.key.password` |

Without all four, `release` is unsigned and `developer` is signed with the debug key, so it still installs.

## Bundled applets

`moksha.packages.json` lists the applets bundled into the APK, by the `id` in each applet's `applet.json`. An entry such as `{ "id": "hn-bookmarks", "drawer": true }` also gives that applet its own icon in the Android app drawer, drawn from the manifest's `shell.icon` and accent colour. The `release` object pins the applet's published GitHub release:

```json
{ "id": "hn-bookmarks", "drawer": true,
  "release": { "repository": "nirvana-applets/hacker-news", "tag": "v0.0.7", "sha256": "<SHA-256 of applet-hn-bookmarks.bundle.json>" } }
```

A release or developer build fails when a selected applet has no `release` pin. It downloads `applet-<id>.bundle.json` and `applet-<id>.release.json` into `target/moksha/releases/` and fails unless the bundle's SHA-256 matches the pin and the release record names the applet and the pinned version. A cached download that still passes these checks is reused, so a rebuild works offline. Two applets with one id in the applets folder fail the build.

Release builds refuse `hacklet applet dev install`. They install the bundled applets and the ones people add from **Add applet**: a public GitHub repository (a link to a folder offers the applets below it, a link to a file the applet that holds it) or a downloaded bundle file. Moksha shows each build's origins and capabilities for review before installing it, and offers updates from the same source. The Hacklet [publishing guide](https://github.com/nirvanacp/hacklet/blob/develop/factory/applets/guides/publishing.md) covers how an applet repository releases.

## Releases

`main` is the source of truth for the Moksha version. A merge to `main` runs [app-release.yml](../.github/workflows/app-release.yml), which releases `versionName` from `android/app/build.gradle.kts` unless the tag `v<versionName>` exists. It checks the repository out with the submodule, fails unless the submodule pins the framework release tag `hacklet-v<version>`, runs the checks, builds `assembleRelease`, `bundleRelease` and `assembleDeveloper`, signs them with the key in the repository secrets, attests them, and publishes the files as a GitHub release. A merge that leaves `versionName` unchanged releases nothing. Running the workflow by hand from another branch is a dry run with a throwaway key.

`npm run app:version` shows `versionName`, `versionCode`, the crate version and the `package.json` version. `npm run app:version -- set <x.y.z>` sets them all and raises `versionCode` by one. Only the maintainers choose a new version. The pull request check fails when the crate version and `versionName` differ, and, for a pull request into `main` that changes `versionName`, when the tag exists already or `versionCode` did not rise.

## The workspace

The framework is the git submodule `hacklet/`, and Moksha records the framework commit it builds with. `develop` may pin any framework commit on a branch of the framework repository; `main` pins a release tag `hacklet-v<version>`. `npm run setup` checks the submodule out and sets `submodule.recurse`, so `git pull` and `git switch` keep it at the pin. To move the pin, check out another commit in `hacklet/` and commit `hacklet` here.

`moksha.workspace.json` says where the framework checkout and the applets folder are. Each `directory` is relative to this repository or absolute; the defaults are `hacklet` and `applets`. In a linked worktree whose own `applets/` holds no repository, the default is the main checkout's `applets/`. `npm run workspace -- <command>` reads it:

| Command | What it does |
| --- | --- |
| `path [hacklet\|applets]` | Prints the framework checkout or the applets folder (default) |
| `applets` | Lists every applet in the applets folder: its id and directory. The finder looks up to six folders deep, stops at a folder with `applet.json`, and skips hidden folders, `node_modules`, build output, kit copies and `servelets` |
| `repositories` | Prints this repository, the framework checkout and every git repository in the applets folder |
| `check` | Fails with what to fix when the framework checkout or the applets folder is missing, or two applets share an id |
| `typecheck` | Builds and typechecks the `hacklet` package in the framework checkout (also `npm run typecheck`) |
| `pin [--release]` | Prints the framework commit the submodule pins and its `hacklet` version; with `--release`, fails unless that commit is the tag `hacklet-v<version>` |

The framework is its own npm workspace with its own lockfile. Moksha has no npm dependencies of its own and imports the `hacklet` tools from the framework checkout. An applet repository installs the framework from the checkout with `node hacklet/scripts/link-framework.mjs <applet repository>`, which packs `hacklet/packages/hacklet` into the applet's `node_modules` without saving it. A debug build runs this for each bundled applet when the framework files changed. `hacklet applet publish` refuses a `hacklet` package that differs from the applet's committed lockfile, so a local framework never reaches a release.

`npm run check:example` checks and builds the reference applet `applets/example.com` against the submodule.
