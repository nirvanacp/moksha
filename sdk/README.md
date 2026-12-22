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

Merging into `main` releases the SDKs. The **SDK release** workflow reads the version in `package.json` and publishes it to each registry that does not have it yet. A merge that leaves the version unchanged finds nothing to do. Published versions cannot be replaced, so fix a bad release with a new version. Android applications stay private.

The workflow runs these jobs in order. A failed job stops the ones after it.

1. `plan` compares the version with each registry.
2. `build` rebuilds the SDKs, runs the checks and records checksums. It holds no credentials.
3. `maven` signs the Android libraries, uploads them to Maven Central and waits until they are public.
4. `npm` publishes `@nirvanacp/moksha`, then `@nirvanacp/cli`.
5. `tags` creates `sdk/servelet/go/v<VERSION>` and `flutter-v<VERSION>` on the merged commit. It starts **SDK tags** on each one. The Go run downloads the module and compiles a servelet. The Flutter run publishes to pub.dev.

If a job fails, fix the cause and choose **Re-run failed jobs**. Versions that are already public are skipped. If the Maven upload timed out, check the deployment in the Central Portal first.

To rehearse, run **SDK release** by hand from the Actions tab. It builds unsigned packages, attaches them to the run and publishes nothing.

### Set up the registries once

| GitHub environment | Allowed ref | Secrets |
| --- | --- | --- |
| `maven` | branch `main` | `CENTRAL_USERNAME`, `CENTRAL_PASSWORD`, `MAVEN_GPG_PRIVATE_KEY`, `MAVEN_GPG_PASSPHRASE` |
| `npm` | branch `main` | `NPM_TOKEN`, for the first release only |
| `pub-dev` | tag `flutter-v*` | none |

Add required reviewers to an environment only if you want to approve each release by hand.

- **Maven Central.** Verify the namespace that belongs to the domain `nirvana.computer` and create a user token. Use a PGP key made for publishing, never an Android signing key, and send its public half to a key server.
- **npm.** A trusted publisher can only be added to a package that exists. The first release therefore uses a short-lived token that can write to the `@nirvanacp` scope. For later releases add a trusted publisher to both packages with the repository `nirvanacp/moksha`, the workflow `sdk-release.yml`, the environment `npm` and permission to run `npm publish`. npm expects a first publish from it within two days, so add it just before a release. Then delete the token.
- **pub.dev.** Publish the first version by hand after Maven Central has it. From the released commit run `flutter pub publish` in `sdk/applet/flutter`. Then open the package's Admin tab, move it to the verified publisher and enable publishing from GitHub Actions. Use the repository `nirvanacp/moksha`, the tag pattern `flutter-v{{version}}`, `workflow_dispatch` events and the environment `pub-dev`.
- **Go.** The tag is the release. It needs no account.
