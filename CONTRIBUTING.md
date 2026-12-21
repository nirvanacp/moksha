# Contributing to Moksha

## Set up the workspace

Install the [build prerequisites](docs/building.md#requirements) and JDK 17. Run these commands from a clone of this repository.

```sh
npm run setup
npm run workspace -- check
node packages/cli/bin/moksha.mjs doctor
```

Setup installs locked dependencies, builds local packages and installs branch hooks. The [workspace map](.agents/references/workspace.md) describes each directory. Moksha owns the browser packages, CLI, Go library, Factory templates, Rust runtime and Android shell. The neutral example builds without external repositories. Applet and shared service repositories under `applets/` keep their own history.

## Build a hosted applet

Set `MOKSHA_HOME` to the absolute checkout path. Choose a new directory outside the checkout. For a plain JavaScript applet replace `react-web` with `web`.

```sh
export MOKSHA_HOME="$PWD"
node packages/cli/bin/moksha.mjs applet create ../reader --target react-web --mode hosted
(cd ../reader && npm install && npm run check && npm run build)
```

The CLI checks the local archives in `target/local` against their SHA-256 digests and stages them under the applet's `.moksha` directory. Run `npm run build:local` in Moksha after SDK edits. Set `MOKSHA_SERVELETS_DIR` to a shared service directory if required.

## Build a standalone Android applet

Set `ANDROID_HOME` to your Android SDK directory. Start from the prepared checkout. Choose a new target directory. Use `kotlin` for Compose, `java` for Views, `react-native` for React Native or `flutter` for Dart. Install JDK 17 and Android SDK 37. React Native uses NDK 28.2.13676358 and CMake 3.22.1. Flutter needs the `flutter` command with Dart 3.6 or later. Run `npm run build:local` before generating projects.

```sh
export MOKSHA_HOME="$PWD"
node packages/cli/bin/moksha.mjs applet create ../reading-room --target kotlin --mode embedded
node packages/cli/bin/moksha.mjs applet check ../reading-room
node packages/cli/bin/moksha.mjs applet build ../reading-room
```

The build prints the developer APK path and application ID. It links the Android modules from this checkout and requires an Android System WebView with isolated profiles. The manager can be absent. Each APK owns its cookies and receives runtime fixes when rebuilt.

Edit `moksha.json` and `page.ts` in every project. Run the CLI build after a change. The React Native reader uses `index.js` and bundles its JavaScript in the APK. Flutter uses `lib/main.dart` and a local path plugin. The developer APK uses ahead-of-time Dart compilation with the release engine for both 64-bit architectures and the Android debug signer. Both read local Android artifacts exported during the build and use a list with stable IDs. Regenerate the staged packages when adopting a new SDK. The samples use embedded WebView sessions and support arm64 and x86-64.

For Kotlin and Java, edit the Activity in `src/main/java/applet/`. Run `applet build` after changing the configuration, page module or SDK. It generates `Bindings.java` and asset digests, then stages the exported Maven libraries and catalog under `.moksha/sdk/` for Gradle. All four native targets use these local files. The demo button changes only a local bookmark in the current document. Open the notebook to edit the note or choose an image. Android can restore this screen after process death. File grants belong to the old window and expire when it closes. A system picker can stop the Activity. The runtime holds file results in memory until all previously verified sites prove the same account again. If verification fails or the window closes, ask the user to choose again. On stop, clear private UI state. Re-verify and subscribe again on return before displaying private rows or sending account-bound actions. The note uses durable installation storage shared across website account changes. Keep account-private rows out of that storage. The local service counts saved characters. Replace the public demo principal with a live account reader before enabling private data or account-specific actions.

For confirmed actions, call `verifyAccount` and then `actionRevision` for the command and target. The evidence reader must return the current decimal revision before input. After input it must independently read a newer revision, target, submission ID, attempt ID and acceptance. Keep the full submission identity for recovery. An uncertain outcome requires reconciliation before another attempt.

Run `npm run check:sdks` from Moksha to build all four standalone sample apps in temporary directories. For the combined emulator gate, assemble Moksha Dev first. Use an assigned disposable emulator with empty Dev and sample slots. The runner installs and removes its own samples and exercises the hosted readers, upgrades and invalid replacements.

```sh
ANDROID_SERIAL="$serial" npm run verify:android -- --suite sdks --device "$serial" --application computer.nirvana.moksha.dev
```

For targeted Kotlin and Java tests, use the instructions below. The [Java SDK notes](android/sdk-java/README.md) explain callback threading and cancellation.

The full `--suite embedded` run expects empty Kotlin and Java sample slots. It builds, installs and removes its own copies. To run only the lower-level `consumers` check manually, follow these steps.

Build the default Kotlin and Java samples in different empty directories. Verify the printed Dev IDs and install both developer APKs in empty slots on the assigned emulator. The tests background and kill each sample process while retaining the Android task. They check that the notebook reopens in a new process and that Back reaches the reader.

```sh
MOKSHA_DISPOSABLE_SAMPLES=1 ANDROID_SERIAL="$serial" npm run verify:android -- --suite consumers --device "$serial" --application computer.nirvana.moksha.dev
```

For Kotlin and Java, run `applet build` first and then use `android/gradlew -p <sample-directory> assembleRelease` to build an unsigned release APK. Keep signing and distribution separate.

### Standalone session isolation

Build the manager developer APK first. On the assigned API 37 emulator, leave the Dev slot empty. The isolation suite builds two disposable apps and uses a local HTML page to set a synthetic session in one profile. It checks the other profile before and after installing the manager, rotates the display, opens split screen and checks that one app keeps working after the others are removed. The runner removes its own installs. No packager or website login is needed.

```sh
ANDROID_SERIAL="$serial" npm run verify:android -- --suite isolation --device "$serial" --application computer.nirvana.moksha.dev
```

## Checks

```sh
cargo build --workspace --locked
cargo clippy --workspace --locked -- -D warnings
cargo test --workspace --locked
npm run build:local
npm test
npm run check:packages
npm run check:instructions
npm run check:names
npm run check:example
npm run build
android/gradlew -p android lint :app:assembleDeveloper
```

See the [verification procedure](.agents/skills/moksha-verify-platform/SKILL.md) for device checks. Compare changes to builder workflows with Factory guidance and follow the permission rules in [AGENTS.md](AGENTS.md).

## Branches, commits and pull requests

- Branch names are `<type>/<name>`, where the type is `feat`, `fix`, `proto`, `chore`, `docs` or `backup`, for example `fix/session-restore`. The git hooks refuse other names. Use the same branch name in every repository one task touches.
- Commit messages read `<type>/(<area>): short message`, where the type is `feat`, `fix`, `docs`, `chore` or `build`, such as `fix/(host): drop replies from stale documents`.
- Pull requests go to `develop` in each repository.
- Leave versions alone. The maintainers choose the app, crate, package and contract versions.
- Rulesets on GitHub protect the integration branches, and only users with the Maintain or Admin role can change them. `main` accepts changes only through a pull request merged by a maintainer; nobody pushes to it directly. `develop` takes merged pull requests and direct pushes from maintainers only. Nobody force pushes or deletes either.
- Only maintainers merge, and only maintainers release. A merge to `main` releases the app (see [docs/building.md](docs/building.md#releases)).

## Testing on a device

Develop and test in Moksha Dev, and leave the production app alone. Pass `--application computer.nirvana.moksha.dev` to the applet tools, which reject other application IDs.

Use an emulator. An Android 8.0 or later image works; the team tests on API 37 Google Play images. Pass the serial to every command (`adb -s <serial>`, `--device <serial>`, `ANDROID_SERIAL=<serial>` for Gradle), because Gradle installs on every connected device otherwise. Debug builds and Moksha Dev let desktop Chrome inspect every WebView from `chrome://inspect`, which is the fastest way to see what a page module sees.

### Optimized provider verification

For provider packaging changes and release checks, run
`npm run verify:android -- --suite optimized-providers --device "$ANDROID_SERIAL" --application computer.nirvana.moksha.dev`.
This launches disposable minified Kotlin and Java Dev apps on the selected emulator
and checks the provider registration in each unsigned release APK offline.
Routine feature checks can skip this suite.
