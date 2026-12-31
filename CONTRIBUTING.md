# Contributing to Moksha

## Set up the workspace

Install the [build prerequisites](docs/building.md#requirements) and JDK 17. Run these commands from a clone of this repository.

```sh
npm run setup
npm run workspace -- check
node cli/moksha/bin/moksha.mjs doctor
```

Setup installs locked dependencies, builds local packages and installs branch hooks. The [workspace map](.agents/references/workspace.md) describes each directory. Moksha owns the SDKs, CLI, project templates, runtime, contracts and the Moksha app. The [examples](docs/examples.md) build without external repositories. Applet and shared service repositories under `applets/` keep their own history.

## Choosing a Kotlin feed decoder

For an object feed, `session.observeObjects(query, range)` returns a `Subscription<JSONObject>`. It passes each parsed row to the applet without writing and parsing the same JSON again. A non-object row fails the subscription with `invalidInput`. Use `session.observe(query, range, decoder)` for strings, numbers, arrays, mixed values or a custom decoder.

Keep the range bounded and close the subscription when leaving the screen. Treat the objects in the current state as read-only. A change to a nested array does not notify Compose. Map expensive display models off the main thread and discard late results when the active account or query changes. Check the installed declarations with `moksha applet kit api --target kotlin --json` before adopting the object path.

## Build a native Android applet

Use the default build for development and verification. It bundles the renderer and produces one Dev APK. Keep the generated application ID stable so updates preserve data. To enable optional GeckoView, build the matching Moksha (Dev) APK before building the applet. See [browser support](docs/building.md#browser-support).

Set `ANDROID_HOME` to your Android SDK directory. Start from the prepared checkout. Choose a new target directory. Use `kotlin` for Compose, `java` for Views, `react-native` for React Native or `flutter` for Dart. Install JDK 17 and Android SDK 37. React Native uses NDK 28.2.13676358 and CMake 3.22.1. Flutter needs the `flutter` command with Dart 3.6 or later. Run `npm run build:local` before generating projects.

```sh
export MOKSHA_HOME="$PWD"
node cli/moksha/bin/moksha.mjs applet create ../my-app --target kotlin --mode embedded
node cli/moksha/bin/moksha.mjs applet check ../my-app
node cli/moksha/bin/moksha.mjs applet build ../my-app
```

The build prints the developer APK path and application ID. It links the Android modules from this checkout and requires an Android System WebView with isolated profiles. The Moksha app can be absent. Each APK owns its cookies and receives runtime fixes when rebuilt.

Edit `moksha.json` and `page.ts` in every project. Run the CLI build after a change. The React Native reader uses `index.js` and bundles its JavaScript in the APK. Flutter uses `lib/main.dart` and a local path plugin. The developer APK uses ahead-of-time Dart compilation with the release engine for both 64-bit architectures and the Android debug signer. Both read local Android artifacts exported during the build and use a list with stable IDs. Regenerate the staged packages when adopting a new SDK. The samples use embedded WebView sessions and support arm64 and x86-64.

For Kotlin and Java, edit the Activity in `src/main/java/applet/`. Run `applet build` after changing the configuration, page module or SDK. It generates `Bindings.java` and asset digests, then stages the exported Maven libraries and catalog under `.moksha/sdk/` for Gradle. All four native targets use these local files. A local demonstration control changes only the current document. When adding file selection, remember that file grants belong to the current window and expire when it closes. A system picker can stop the Activity. The runtime holds file results in memory until all previously verified sites prove the same account again. If verification fails or the window closes, ask the user to choose again. On stop, clear private UI state. Re-verify and subscribe again on return before displaying private rows or sending account-bound actions. Installation storage can outlive a change of website account. Keep account-private data scoped to its verified owner. Replace the public demo principal with a live account reader before enabling private data or account-specific actions.

For confirmed actions, call `verifyAccount` and then `actionRevision` for the command and target. The evidence reader must return the current decimal revision before input. After input it must independently read a newer revision, target, submission ID, attempt ID and acceptance. Keep the full submission identity for recovery. An uncertain outcome requires reconciliation before another attempt.

Run `npm run check:sdks` from Moksha to build all four sample apps in temporary directories. For the combined emulator gate, assemble Moksha (Dev) first. Use an assigned disposable emulator with empty Dev and sample slots. The runner installs and removes its own samples and exercises the generated Android projects, upgrades and invalid replacements.

```sh
ANDROID_SERIAL="$serial" npm run verify:android -- --suite sdks --device "$serial" --application computer.nirvana.moksha.dev
```

For targeted Kotlin and Java tests, use the instructions below. The [Java SDK notes](sdk/java/README.md) explain callback threading and cancellation.

The full `--suite embedded` run expects empty Kotlin and Java sample slots. It builds, installs and removes its own copies. To run only the lower-level `consumers` check manually, follow these steps.

Build the default Kotlin and Java samples in different empty directories. Verify the printed Dev IDs and install both developer APKs in empty slots on the assigned emulator. The tests background and kill each sample process while retaining the Android task. They check that the active screen reopens in a new process and that Back restores the previous screen.

```sh
MOKSHA_DISPOSABLE_SAMPLES=1 ANDROID_SERIAL="$serial" npm run verify:android -- --suite consumers --device "$serial" --application computer.nirvana.moksha.dev
```

Use the [release procedure](.agents/skills/moksha-release/SKILL.md) only for an explicit release request.

### Applet session isolation

Build the Moksha (Dev) APK first. On the assigned API 37 emulator, leave the Dev slot empty. The isolation suite builds two disposable apps and uses a local HTML page to set a synthetic session in one profile. It checks the other profile before and after installing the Moksha app, rotates the display, opens split screen and checks that one app keeps working after the others are removed. The runner removes its own installs. No packager or website login is needed.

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
npm run check:contracts
npm run check:packages
npm run check:instructions
npm run check:names
node tools/verification/consumer.mjs
npm run build
android/gradlew -p android :sdk-kotlin:testDebugUnitTest lint :app:assembleDeveloper
```

Unit tests stay beside the code they cover. See [integration checks](tests/README.md) for the tests that span components and [contracts](contracts/README.md) for generated types. See the [verification procedure](.agents/skills/moksha-verify/SKILL.md) for device checks. For applet guidance initialize the optional MStack submodule with `git submodule update --init -- mstack` and read `mstack/START.md`. Compare changes to builder workflows with MStack guidance and follow the permission rules in [AGENTS.md](AGENTS.md).

## Branches, commits and pull requests

- Branch names are `<type>/<name>`, where the type is `feat`, `fix`, `proto`, `chore`, `docs` or `backup`, for example `fix/session-restore`. The git hooks refuse other names. Use the same branch name in every repository one task touches.
- Commit messages read `<type>/(<area>): short message`, where the type is `feat`, `fix`, `docs`, `chore` or `build`, such as `fix/(host): drop replies from stale documents`.
- Pull requests go to `develop` in each repository.
- Leave versions alone. The maintainers choose the app, crate, package and contract versions.
- Rulesets on GitHub protect the integration branches, and only users with the Maintain or Admin role can change them. `main` accepts changes only through a pull request merged by a maintainer; nobody pushes to it directly. `develop` takes merged pull requests and direct pushes from maintainers only. Nobody force pushes or deletes either.
- Only maintainers merge, and only maintainers release. Android builds stay private (see [docs/building.md](docs/building.md#releases)).

## Testing on a device

Install only the default applet Dev APK for an applet check. Leave production alone. Pass `--application computer.nirvana.moksha.dev` to the platform verification driver. Install Moksha (Dev) only for shell checks or a platform suite that requires it.

Use an emulator. An Android 8.0 or later image works; the team tests on API 37 Google Play images. Pass the serial to every command (`adb -s <serial>`, `--device <serial>`, `ANDROID_SERIAL=<serial>` for Gradle), because Gradle installs on every connected device otherwise. Keep remote inspection out of release builds.

### Optimized provider verification

For SDK packaging changes on an empty disposable emulator, run
`npm run verify:android -- --suite optimized-providers --device "$ANDROID_SERIAL" --application computer.nirvana.moksha.dev`.
This launches disposable minified Kotlin and Java Dev apps on the selected emulator
and checks the provider registration in each unsigned release APK offline.
Routine feature checks can skip this suite.
