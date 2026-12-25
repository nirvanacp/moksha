# Build with Moksha

Choose [Kotlin](kotlin/), [Java](java/), [React Native](react-native/) or [Flutter](flutter/) for the Android screen. Use the [page SDK](page/) for website interactions and the [Go SDK](servelet/go/) for optional local services.

## Choose dependencies

| Task | Published dependency |
| --- | --- |
| Build a Kotlin or Java screen | Maven group `computer.nirvana.moksha`, with `sdk-kotlin` or `sdk-java` |
| Select Standalone or Lite | `provider-embedded` or `provider-shared` in the same group |
| Read the website or build a React Native screen | `@nirvanacp/moksha` on npm |
| Start a project | `npm create moksha-app@latest`, the package [create-moksha-app](../cli/create-moksha-app/) on npm |
| Generate, check or build a project | `@nirvanacp/cli` on npm |
| Build a Flutter screen | `moksha` on pub.dev |
| Build a local service | Go module under [servelet/go](servelet/go/) |

The Android SDK and provider bring in the other libraries as needed. The client and runtime API define the session boundary. The runtime and browser handle website work. Runtime IPC carries Lite messages, and diagnostics supports local troubleshooting. Let the CLI stage a compatible set.

## Website sessions

Check the installed signatures with `moksha applet kit api --target kotlin --json`. Substitute your target for `kotlin`.

### Move within a site

Use `openPath` for a hidden single-page site with an account reader. Supply a root-relative path and optional query, such as `/items?page=2`. Omit the origin and fragment. The page agent uses browser history and a `popstate` event. With `back` set to true it goes back one entry if a move is needed. Supply the expected previous path and query.

A running action finishes first. Only the newest waiting move survives. True means the site reached the requested path and query and proved the account at that exact address. A redirect, replacement document, newer move or failed proof can leave the result false even if the site moved. A cancelled caller can stop waiting without undoing a move. Use `loadPath` for a full load only if the same navigation is still wanted, then verify the account again.

Use `showWebsite` for a visible site interaction and `openLink` for a separate browser without the site's session. A [window opened by the site](../runtime/README.md#webview-windows) shares its profile. A fully covered page can skip drawing while its scripts still run. Wait for data with a deadline instead of counting animation frames.

### Read website replies

In the page module's `start({ net })`, check `net.supported`. Call `net.tap(["/items"], handler)` to copy the document's own fetch and XMLHttpRequest replies. Patterns are nonempty substrings of the final URL. Validate the origin and operation before using a match. Call the returned function to unsubscribe.

The handler receives `url`, `method`, `status` and text `body`. The tap skips bodies over 4 MiB, opaque responses and event streams. To match a submission, check the target and optional `sentAt` timestamp against the start of the action. If needed, pass `{ requestBody: true }` as the third argument. Request text is optional even then and limited to 65,536 UTF-8 bytes. Missing evidence is inconclusive. Never log or publish request bodies.

For the current hidden document, `net.block({ types: ["font"], urls: ["https://example.com/media/*"] })` replaces the previous rule. Types are `image`, `media` and `font`. Patterns match the whole URL. WebView throws a `RangeError` above 64 patterns, 512 characters per pattern or eight wildcards per pattern. Showing the site suspends blocking. Use `net.block({})` to clear it.

### Attach picked files

Declare `files` and pass live picker handles to an `attachFiles` step in a declared command. A grant contains a handle and expiry. The page agent handles `page.files` in two steps on WebViews with binary message support.

1. With `describe: true`, the runtime reads and stages the selection for that call. It returns each outgoing name, MIME type and byte size. The agent checks file input restrictions before requesting bytes.
2. Once the step is allowed, the runtime checks the same action, page, ordered handles and live grants before posting bytes. The agent rechecks the target before attachment. Verify the upload separately and release the handles when done.

A batch holds up to 16 files and 16 MiB total after conversion. The runtime generates new names. It can read up to 32 MiB per supported photo source and samples still images for decoding within 4,096 pixels per edge and 12,600,000 pixels overall. It corrects orientation and re-encodes stills as JPEG or PNG. Unconverted files must fit the remaining batch budget.

Previews require `media` and an image source of at most 4 MiB. Kotlin and Java accept sizes up to 2,048 pixels per edge and 1,048,576 pixels total. Flutter and React Native accept up to 256 pixels per edge. Preview decoding ignores EXIF rotation. Provide a placeholder for video or a failed preview.

### Confirm actions

Save the entire submission identity, including both IDs and the starting revision, before calling `perform`. A change of address invalidates account proof and ends the pending confirmation. If the page moves before input can begin, the runtime can cancel the action. Once input may have reached the site, the receipt can be `uncertain` even if the site accepted the change.

Reverify the same owner, call `lookup` with the original identity and check fresh site evidence for that submission. A receipt lookup cannot recover evidence the page lost. Keep the draft unconfirmed if evidence or storage is unavailable. Never replay the action automatically. Call `markReviewed` only after applying the result or explicit acknowledgement.

### Size and subscription limits

Measure JSON in UTF-8 bytes. Leave room for keys and metadata.

| Operation | Limit and behavior |
| --- | --- |
| List feed `publish` | Drops records over 48,000 bytes with a console warning. Trims the list to its configured record limit and 200,000 bytes, from the end on replacement or the start on merge. |
| Value feed `set` | Throws above 200,000 bytes. |
| Snapshot or patch | 32,768 bytes each. A published record can still be too large for delivery. Split large values before publishing. |
| Live streams | 32 per renderer client. Close unused subscriptions. |
| Stored document | 32,768 bytes per JSON value. Use `get` and revision-checked `put`. |
| Action receipts | 4,096 awaiting review per applet and owner. Across owners an applet can have at most 64 dispatched and 256 dispatched or uncertain combined. |

## Kotlin sessions

Both Standalone and Lite support these calls. The Java session and the React Native and Flutter toolkits do not expose them. Check the [provider defaults](../runtime/README.md#optional-session-operations) when supporting other providers.

### Keep sign-ins separate

Without a profile, `Session.open` uses the applet's ordinary browser profile. For separate sign-ins, generate 16 random bytes per person, store them as 32 lowercase hexadecimal digits and pass that handle as `profile` on each open. Never derive it from an account. Call `session.flushProfile()` right after sign-in to ask the browser to persist the session.

A person can switch accounts within one profile. Call `session.accountScope(context)` to verify the account and get an opaque key for applet storage. The key is stable for that account within that profile. Keep private data hidden on null or failure. The runtime separates private launch rows by owner even within one profile.

To remove a named profile, block reuse, close its sessions and erase the applet's own data for it. At process start before opening any session, call `Session.removeProfile(context, configurationHash, moduleHash, profile)` to delete browser data and launch rows. Keep deletion pending if it returns false.

### Show a page inside the applet

Size and clip the mounted container in the applet. Pass `SiteOptions(autoplay = true)` to `session.mount` only if the player needs to start without a page gesture. This option defaults to false and applies only while the page is in place. Covering a page does not issue a pause.

Call `session.place(context, place)` with a `PagePlace` value. Check for false if the page is unavailable.

| Value | Input and display |
| --- | --- |
| `COVERED` | The applet covers the page. |
| `PICTURE` | The page draws in its container. The applet keeps input and commands remain available. |
| `TOUCH` | The person interacts with the page directly. Account checks can run but commands are refused. |

For local playback or page navigation, define a named function in the page module's `controls`. It receives an argument object and the document and returns JSON or a promise of JSON. Call `session.control(context, name, arguments, codec, decoder)` with arguments that encode a JSON object. Controls bypass the input queue, account checks and action log. Never use them for writes. Use a command and verify the outcome.

## Local builds

Run `npm run build:local` after editing the JavaScript packages. This builds the CLI, checks generated contracts and records package hashes in target/local/manifest.json.

When you build an applet with the workspace CLI, it runs exportEmbeddedSdk or exportSharedSdk in the Android Gradle project. These tasks build the requested Android libraries into target/local/android. The CLI stages them under .moksha/sdk/android inside the applet. The generated Gradle settings resolve computer.nirvana.moksha exclusively there. Other groups still use their configured repositories.

A local build can therefore use a change before publication. Rebuild the applet to pick up the change. An installed APK retains the libraries it was built with.

See [examples](../docs/examples.md) for runnable commands and [build instructions](../CONTRIBUTING.md#build-a-native-android-applet) for Lite signing requirements.

## Rehearse the npm release

After the local build, run `node tools/release/npm.mjs`. The printed directory contains a SHA-256 manifest and three tarballs. Install them together in a new project. Use the installed moksha and create-moksha-app commands without MOKSHA_HOME. It reads the public SDK through @nirvanacp/moksha and its page, core, contracts, react and react-native subpaths.

For an unpublished Android SDK, export the libraries with `android/gradlew -p android exportAndroidSdk` and set MOKSHA_MAVEN_REPOSITORY to the absolute path of target/local/android. The packaged CLI otherwise uses Maven Central. For Lite development, set MOKSHA_RUNTIME_APK to the trusted Moksha (Dev) APK. A release requires the certificate of the Moksha app the developer intends to distribute.

## SDK release workflow

The [SDK release workflow](../.github/workflows/sdk-release.yml) runs on a push to `main`. Protect that branch against direct pushes to require a reviewed merge. The **SDK release** workflow reads the version in `package.json` and publishes it to each registry that does not have it yet. If every registry already has that version, there is nothing to publish. A missing artifact can still trigger work at an unchanged version. Published versions cannot be replaced, so fix a bad release with a new version. Android applications stay private.

The workflow runs these jobs in order. A failed job stops the ones after it.

1. `plan` compares the version with each registry.
2. `build` rebuilds the SDKs, runs the checks and records checksums. It holds no credentials.
3. `maven` signs the Android libraries, uploads them to Maven Central and waits until they are public.
4. `npm` publishes `@nirvanacp/moksha`, then `@nirvanacp/cli`, then `create-moksha-app`. It skips `create-moksha-app` with a warning until that package exists on npm.
5. `tags` creates `sdk/servelet/go/v<VERSION>` and `flutter-v<VERSION>` on the merged commit. It starts **SDK tags** on each one. The Go run downloads the module and compiles a servelet. The Flutter run publishes to pub.dev.

The registry checks repeat a request that gets a temporary error. If a job fails, fix the cause and choose **Re-run failed jobs**. Versions that are already public are skipped. If the Maven upload timed out, check the deployment in the Central Portal first.

Check the separate [SDK tags](../.github/workflows/sdk-tags.yml) runs and public registry entries before declaring success. Dispatching that workflow can publish.

Every pull request into `main` runs the `build` job as a preview. It appears as **Build and check**, and `main` accepts the merge only once it passes. A new commit starts it again. The preview attaches unsigned packages to the run and publishes nothing. Run **SDK release** by hand from the Actions tab to preview another branch.

If the preview fails, fix the cause on `develop` and the pull request checks itself again. Use **Re-run failed jobs** for a temporary fault.

### Set up the registries once

| GitHub environment | Allowed ref | Secrets |
| --- | --- | --- |
| `maven` | branch `main` | `CENTRAL_USERNAME`, `CENTRAL_PASSWORD`, `MAVEN_GPG_PRIVATE_KEY`, `MAVEN_GPG_PASSPHRASE` |
| `npm` | branch `main` | `NPM_TOKEN`, for the first release only |
| `pub-dev` | tag `flutter-v*` | none |

Add required reviewers to an environment only if you want to approve each release by hand.

- **Maven Central.** Verify the namespace that belongs to the domain `nirvana.computer` and create a user token. Use a PGP key made for publishing, never an Android signing key, and send its public half to a key server.
- **npm.** A trusted publisher can only be added to a package that exists. The first release therefore uses a short-lived token that can write to the `@nirvanacp` scope. For later releases add a trusted publisher to all three packages with the repository `nirvanacp/moksha`, the workflow `sdk-release.yml`, the environment `npm` and permission to run `npm publish`. npm expects a first publish from it within two days, so add it just before a release. Then delete the token.
- **create-moksha-app.** This package has no scope, because `npm create moksha-app` looks for exactly that name. Publish its first version by hand once `@nirvanacp/cli` has the same version. Download `sdk-preview` from the release run, check it against `SHA256SUMS` and run `npm publish ./create-moksha-app-<VERSION>.tgz --access public --ignore-scripts`. Then add the trusted publisher. Never publish the `cli/create-moksha-app` folder itself, whose dependency has a workspace-only name.
- **pub.dev.** Publish the first version by hand after Maven Central has it. From the released commit run `flutter pub publish` in `sdk/flutter`. Then open the package's Admin tab, move it to the verified publisher and enable publishing from GitHub Actions. Use the repository `nirvanacp/moksha`, the tag pattern `flutter-v{{version}}`, `workflow_dispatch` events and the environment `pub-dev`.
- **Go.** The tag is the release. It needs no account.

## Operator checklist

Before a first release, verify registry ownership and create the environments above. Check that GPG and the GitHub CLI are available before preparing Maven credentials. The signing key and its passphrase come from the same GPG key pair. CENTRAL_USERNAME and CENTRAL_PASSWORD are the two fields of one generated Sonatype token. Each prompt takes only the named value. A saved secret name cannot confirm its contents. If an export fails, stop before saving it. Keep signing backups and revocation material in secure storage.

For recurring releases, confirm that all three npm packages have a trusted publisher and that Flutter automation is enabled. Review credential expiry privately. Compare the preview revision with the proposed merge. After publication verify the exact Maven coordinates, npm versions, pub.dev archive and Go module using a clean consumer. Keep Android app signing separate.
