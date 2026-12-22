# Building Moksha

How to build the APK from source, how the build types differ, how signing and releases work, and how the workspace finds the framework and the applets. [CONTRIBUTING.md](../CONTRIBUTING.md) covers the first-time setup and the day-to-day checks.

## Requirements

- Node 24.15.0 and npm 11.14.1 (`.nvmrc` names the Node version)
- Rust 1.94.0 (`rust-toolchain.toml` installs the toolchain and Android targets) and `cargo-ndk` 4.1.2
- The Android SDK with NDK 28.2.13676358, and `ANDROID_HOME` set
- Go 1.24 or later, for local servelet builds

`android/tools/build.mjs` checks each version and prints the install command for a missing one.

## Build from a clean checkout

Use JDK 17. The default package selection needs no additional repositories.

```sh
npm run setup
npm run workspace -- check
npm run check:packages
android/gradlew -p android :app:assembleDeveloper
```

For an unsigned release build run `android/gradlew -p android :app:assembleRelease :app:bundleRelease`. Use only the developer variant for normal emulator checks. A debug build defaults to the production application ID. Always pass `-Pmoksha.applicationId=computer.nirvana.moksha.dev` when installing debug on a development emulator.

## Build types

The manager developer variant uses `computer.nirvana.moksha.dev`. Production uses `computer.nirvana.moksha`. The debug variant also uses the production ID unless you override it. Only use Dev for verification. Runtime has separate IDs `computer.nirvana.moksha.runtime.dev` and `computer.nirvana.moksha.runtime`. Applets are independent APKs.

## Signing

`release` and `developer` are signed with the key that four values name. Each comes from an environment variable, otherwise from the Gradle property after it, for example in `~/.gradle/gradle.properties`:

| Environment variable | Gradle property |
| --- | --- |
| `MOKSHA_KEYSTORE_FILE` | `moksha.keystore.file` |
| `MOKSHA_KEYSTORE_PASSWORD` | `moksha.keystore.password` |
| `MOKSHA_KEY_ALIAS` | `moksha.key.alias` |
| `MOKSHA_KEY_PASSWORD` | `moksha.key.password` |

Without all four, `release` is unsigned and `developer` is signed with the debug key, so it still installs.

## Native distributions

Build the service with `android/gradlew -p android :runtime-service:assembleDeveloper`. Lite verifies the Runtime package and its signing certificate before binding. Release applets must pin the production certificate installed on users’ phones. For Play distribution this can differ from the upload certificate. Standalone needs neither the manager nor Runtime. Install each variant separately. Changing distribution does not migrate data.

## Releases

`main` is the source of truth for the Moksha version. A merge to `main` runs [app-release.yml](../.github/workflows/app-release.yml), which releases `versionName` from `android/app/build.gradle.kts` unless the tag `v<versionName>` exists. It builds the local packages, runs the checks, builds `assembleRelease`, `bundleRelease` and `assembleDeveloper`, signs them with the key in the repository secrets, attests them, and publishes the files as a GitHub release. A merge that leaves `versionName` unchanged releases nothing. Running the workflow by hand from another branch is a dry run with a throwaway key.

`npm run app:version` shows `versionName`, `versionCode`, the crate version and the `package.json` version. `npm run app:version -- set <x.y.z>` updates those versions, the local SDKs, workspace dependencies and both lockfiles. It raises `versionCode` by one. Only the maintainers choose a new version. The pull request check fails when the crate version and `versionName` differ, and, for a pull request into `main` that changes `versionName`, when the tag exists already or `versionCode` did not rise.
