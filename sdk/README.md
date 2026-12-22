# Build with Moksha

Choose [Kotlin](applet/kotlin/), [Java](applet/java/), [React Native](applet/react-native/) or [Flutter](applet/flutter/) for the Android screen. Use the [page SDK](applet/page/) for website interactions and the [Go SDK](servelet/go/) for optional local services.

## Local builds

Run `npm run build:local` after editing the JavaScript packages. This builds the CLI, checks generated contracts and records package hashes in target/local/manifest.json.

When you build an applet with the workspace CLI, it runs exportEmbeddedSdk or exportSharedSdk in the Android Gradle project. These tasks build the requested Android libraries into target/local/android. The CLI stages them under .moksha/sdk/android inside the applet. The generated Gradle settings resolve computer.nirvana.moksha exclusively there. Other groups still use their configured repositories.

A local build can therefore use a change before publication. Rebuild the applet to pick up the change. An installed APK retains the libraries it was built with.

See [examples](../examples/) for runnable commands and [build instructions](../CONTRIBUTING.md#build-a-native-android-applet) for Lite signing requirements.

## Rehearse the npm release

After the local build, run `node tools/release/npm.mjs`. The printed directory contains a SHA-256 manifest and two tarballs. Install both tarballs together in a new project. Use the installed moksha command without MOKSHA_HOME. It reads the public SDK through @nirvanacp/moksha and its page, core, contracts, react and react-native subpaths.

For an unpublished Android SDK, export the libraries with `android/gradlew -p android exportAndroidSdk` and set MOKSHA_MAVEN_REPOSITORY to the absolute path of target/local/android. The packaged CLI otherwise uses Maven Central. For Lite development, set MOKSHA_RUNTIME_APK to the trusted Moksha (Dev) APK. A release requires the certificate of the Moksha app the developer intends to distribute.

## SDK release workflow

Run **SDK release** manually with the default `preview` option. Inspect the staged Maven repository, npm tarballs, checksums and manifest commit. The preview is unsigned. A preview never publishes a package. Android applications stay private.

Configure the GitHub environments `maven` and `npm` for main only, with required approval. Use a dedicated Central token and publication PGP key in the Maven environment. Configure both npm packages for trusted publishing from `sdk-release.yml` with the npm environment. Each publication run needs the full reviewed main commit. Select `maven` first, then `moksha`, then `cli`. Check each result before starting the next. If a job fails after upload, reconcile registry state before retrying. Existing versions block another upload.

Protect the tag patterns `sdk/servelet/go/v*` and `flutter-v*`. Only the developer creates these tags on the reviewed main commit. The Go tag makes the module available immediately. The SDK tags workflow downloads it into a clean module cache and compiles a servelet. After the developer publishes Flutter for the first time, configure pub.dev automated publishing and protect the `pub-dev` environment with approval and the Flutter tag pattern. A matching future tag checks the package and Maven dependencies before publishing.
