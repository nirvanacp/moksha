# Building Moksha

This guide covers building the Moksha app from source, choosing a build type, resolving local SDKs and preparing private Android releases. [CONTRIBUTING.md](../CONTRIBUTING.md) covers the first-time setup and the day-to-day checks.

## Requirements

- Node 24.15.0 and npm 11.14.1 (`.nvmrc` names the Node version)
- Rust 1.94.0 (`rust-toolchain.toml` installs the toolchain and Android targets) and `cargo-ndk` 4.1.2
- JDK 17 and the Android SDK with platform 37, NDK 28.2.13676358, and `ANDROID_HOME` set
- Android SDK Platform 37.2 alongside 37.0 for React Native applet builds
- Go 1.24 or later, for local servelet builds

`tools/build/android.mjs` checks each version and prints the install command for a missing one.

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

The developer variant of the Moksha app uses `computer.nirvana.moksha.dev`. Production uses `computer.nirvana.moksha`. The debug variant also uses the production ID unless you override it. Only use Dev for verification. Each contains the renderer that Lite applets share. Developer Lite builds connect to Dev and release Lite builds connect to production. Applets are independent APKs.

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

Lite uses the renderer inside Moksha. Build Moksha (Dev) with `android/gradlew -p android :app:assembleDeveloper`. Lite verifies the Moksha package and its signing certificate before binding. Release applets must pin the production certificate installed on users’ phones. For Play distribution this can differ from the upload certificate. Standalone contains its own renderer and does not need Moksha. Install each variant separately. Changing distribution does not migrate data.

### Browser support

Both variants include WebView support and can load GeckoView from the matching Moksha. When it has a signer, the CLI writes the channel and signing certificate digest to each variant's generated `moksha-runtime.txt` asset.

- For developer builds, the workspace CLI reads the local Moksha (Dev) APK built above. The packaged CLI reads the APK at `MOKSHA_RUNTIME_APK`. Both use `apksigner` under `ANDROID_HOME` to verify the APK and read its certificate.
- For release builds, set `MOKSHA_RUNTIME_RELEASE_SHA256` to the installed production certificate's SHA-256 digest as 64 lowercase hexadecimal digits without separators.

Release builds and Lite fail without a signer. A Standalone developer build without one warns and can only use WebView.

The Gradle project must also package the Standalone asset folders. Without them, a developer build warns and can only use WebView, and a release build fails. For older Gradle projects, copy the [variant assets](../sdk/README.md#upgrading-an-applet).

### Applet names

Both variants use the name you give the applet, and developer builds add "(Dev)". The Lite icon carries a small Moksha badge in its bottom right corner. The badge has a maroon background in production and a white one in developer builds. See [the CLI templates](../cli/moksha/templates/native/) for the icon files.

## Releases

Merging to `main` does not publish Android apps. The manual Check workflow builds unsigned release variants without uploading them. Maintainers sign private builds locally and provide the matching Moksha APK and certificate digest to developers who need Lite or GeckoView. Choose Standalone for people who do not have Moksha.

`npm run app:version` shows `versionName`, `versionCode`, the crate version and the `package.json` version. `npm run app:version -- set <x.y.z>` updates those versions, the local SDKs, workspace dependencies and both lockfiles. It raises `versionCode` by one. Only the maintainers choose a new version. Run `npm run app:version -- check --base origin/main` before proposing a version change.

### Private Android releases on macOS

The developer runs setup and signing personally in Terminal. A coding agent can run the unsigned check. A release here creates a local archive. It never installs apps, publishes packages, creates tags or pushes commits.

This workflow pairs Moksha with one independent Android applet. Use the checkout containing the intended local SDK and the applet's reviewed source. Install the dependencies in each checkout first. The applet needs an Android project under `android/`, a matching package version, `npm run verify:source` and a build script accepting `--release --runtime all`. Its own build handles any required services. Set MOKSHA_SERVELETS_DIR for a nonstandard service checkout.

Start with a trusted folder of signed reference APKs. It needs `Moksha.apk` and `LABEL-Standalone.apk`, or an archive created by this command. The applet must use a different certificate from Moksha. The first enrollment assumes you have independently confirmed these identities against your original signing keys. Use the existing keys for updates. Keep encrypted backups and recovery details outside Git.

Run from the platform root. Replace APPLET_ROOT with the applet repository directory, REFERENCES with the trusted folder, and LABEL with the applet filename prefix.

1. Run `npm run release:private -- check APPLET_ROOT REFERENCES LABEL` to verify the signed references and build three unsigned candidates. This mode does not use the signing configuration or Keychain. It may check a working diff.
2. Personally run `npm run release:private -- setup APPLET_ROOT REFERENCES LABEL` once. Supply existing keystore paths and aliases at the prompts. Type SETUP and enter the existing passwords into the macOS prompts. Choose a separate key password only if it differs from the store password. Keep password arguments out of the shell.
3. From clean checkouts, personally run `npm run release:private`. Check the source revisions, application IDs and versions. Type SIGN only when you want to sign this build. Allow the expected Keychain requests individually. Any other answer cancels before credential lookup.
4. In the printed folder under `~/Releases/moksha/`, run `shasum -a 256 -c SHA256SUMS`. Keep the three APKs, manifest and checksums together. Confirm the installed signer before an in-place upgrade.

The setup saves paths, aliases, public certificate pins and Keychain item names in a private `~/.android-signing/config.json`. Passwords stay in the default macOS Keychain under the configured service names with accounts `store` and, when needed, `key`. Existing items are reused after interrupted setup. Correct a password in Keychain Access. To change paths or re-enroll, personally move the configuration aside and repeat setup with trusted references. No command moves your keystores. Keep the references available for unsigned checks.

Lite embeds the previously verified Moksha certificate. The archive is completed only when the newly signed Moksha matches that pin, both applet signatures match the applet pin, and package, provider, version, alignment and checksum checks pass. If a check fails, correct the inputs and run again. Never distribute intermediate APKs from the build directories.

### Private standalone applets on macOS

Use `release:applet` to build one private Kotlin APK with its own renderer. It leaves the paired Moksha and Lite workflow above unchanged. Run the commands from the Moksha root. Only the developer runs setup and signing in Terminal. Automation can run help and check.

1. Prepare the platform with `npm run setup`. Set `APPLET` to the absolute path of the applet Git root. Use a trusted checkout with an explicit Android version name and positive version code. For a project with `moksha.json` at the root, the workspace CLI builds the applet and runs `tools/service.mjs` after preparation if present. For a project with `android/moksha.json`, install its dependencies first. Its `verify:source` and `build` npm scripts must support release verification through `npm run build -- --release --runtime all`. Set `MOKSHA_SERVELETS_DIR` if the service checkout is outside the usual location.
2. Set `MOKSHA_REFERENCE_APK` to the absolute path of a trusted production Moksha APK. The CLI checks both variants and uses its public certificate to verify Lite. Only Standalone goes into the archive. Run `npm run release:applet -- check "$APPLET"`. Check the app ID, version, source revisions and unsigned APK. Resolve any failure before continuing. The check does not need a signing identity.
3. Enroll the identity once. Choose the matching case below. Confirm the package ID before typing `SETUP`. The command keeps the identity under `~/.android-signing/applets/<application-id>/`. Keep encrypted backups outside the checkout. Never put a password on the command line.
   - **First release only.** Run `npm run release:applet -- setup "$APPLET" --first`. Type `CREATE` and choose a strong password at the keytool prompts. Enter it again when exporting the certificate. Back up the new keystore and keep the password separately. If interrupted, repeat setup to reuse the existing file.
   - **Existing app.** Run `npm run release:applet -- setup "$APPLET" "$TRUSTED_APK"` with a trusted signed standalone APK from an earlier release. Enter the original keystore path and alias. Confirm the certificate fingerprint against a trusted record. Never generate a replacement key to fix an update failure.
4. From clean checkouts run `npm run release:applet -- sign "$APPLET"`. Review the rebuilt package and revisions. Type `SIGN` only if correct. Enter passwords directly at the Android signer prompts. Cancel if any input looks wrong. The command checks alignment, package, version, embedded provider and signing identity before keeping the archive.
5. In the printed archive directory run `shasum -a 256 -c SHA256SUMS`. Keep the APK, manifest and checksums together. On a signer mismatch, verify the original key and alias before retrying. This command neither installs the APK nor publishes it.
