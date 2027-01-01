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

## Moksha Settings

Expose the native panel before sign-in and on recovery screens. Call `DebugControls.install(activity)` in Activity setup. Kotlin and Java use `computer.nirvana.moksha.runtime.MokshaSettings.show(activity)` from the diagnostics library. Flutter and React Native export `showMokshaSettings()` independently of a session. The Accessibility menu can also open the panel.

Set application metadata `moksha.browserEngine` to `webview` or `gecko` and `moksha.debugMode` to a boolean. Each valid local choice overrides its installed default until reset. Missing values use Android System WebView and debug mode off. Debug mode offers a consent prompt once per process. Each recording lasts at most 30 minutes. It never enables remote debugging.

Both distributions include WebView support and a connector. Neither APK bundles GeckoView. The metadata sets a preference. Users can change browsers without rebuilding. The applet checks the installed Moksha package and certificate before loading GeckoView. If the check or startup fails, the applet uses WebView and keeps the choice. See [browser recovery](../docs/using-moksha.md#choosing-a-browser).

## Upgrading an applet

The React Native starter uses Android SDK Platform 37.2. In the app module use `compileSdk { version = release(37) { minorApiLevel = 2 } }`. Keep the minimum and target SDKs unchanged.

Remove the Mozilla Maven repository if only GeckoView needed it. Keep the starter's arm64-v8a and x86_64 filters. Copy the variant asset source sets from the [native templates](../cli/moksha/templates/native/). Add `standaloneDeveloper` and `standaloneRelease` alongside the Lite variants. Each reads `build/generated/moksha/<variant>Assets` relative to the project root. Without the [generated trust file](../docs/building.md#browser-support), installing Moksha later cannot enable GeckoView.

## Switching browsers

Switching reopens Activities with separate browser profiles and launch caches. Save drafts first. Check account proof again before showing private rows. GeckoView supports the document bridge and desktop layout. It lacks socket taps, binary page files, popup windows, protected media prompts, forced autoplay, explicit audio mute, cookie flushing and isolated outside links here. Check the operation result before continuing.

## Website sessions

Start with `moksha applet kit api --target kotlin --json`. Substitute your target for `kotlin`. For Kotlin and Java, the kit lists both `mount` signatures, page options, placement, controls and file operations. Both references list browser profile selection, account scope and flushing. Only Kotlin exposes profile removal.

### Choose a client for private data

A browser profile can outlive a website sign-in. Before showing private rows, verify the current account. After backgrounding, sign-out or a change of owner, cancel private subscriptions and hide the old rows, counts, previews and accessibility text. Discard late results. Check the account again on return, including after a file picker closes. Keep drafts and pending submissions with their original owner.

| Operation | Kotlin | [Java](java/README.md) | [Flutter](flutter/README.md) | [React Native](react-native/README.md) |
| --- | --- | --- | --- | --- |
| Named profile | `Session.open` with `profile` | `Builder.profile` | Unavailable | Unavailable |
| Account storage key | `accountScope` | `accountScope` | Unavailable | Unavailable |
| Profile removal | `Session.removeProfile` | Unavailable | Unavailable | Unavailable |
| Page placement | `place` | `place` | Unavailable | Unavailable |
| Local playback | `control` | `control` | Unavailable | Unavailable |
| File sources | Picker and applet files | Picker and applet files | Picker | Picker via `invoke` |
| Preview edge limit | 2,048 px | 2,048 px | 256 px | 256 px |
| Successful receipt lookup | Nullable receipt | Future of `Optional<Receipt>` | Nullable receipt | Nullable `receipt` field |

Standalone embeds the renderer. Lite requires a compatible service and user consent. Both keep the browser, website sign-in and files in the applet. After Lite access returns, reconnect explicitly. Changing distribution starts a separate installation.

- If the app needs separate profiles, use a [client that supports them](#keep-sign-ins-separate). Never substitute the default profile. Keep private storage locked without a verified owner. Keep a failed deletion pending.
- If placement or playback is unavailable, offer the visible website. Use a placeholder for an unavailable [preview](#attach-files). Without a live file grant, require a new selection.
- A failed lookup leaves the submission pending. Follow [receipt recovery](../docs/command-receipts.md) to distinguish an empty result from an uncertain action.

### Mount a desktop page

Kotlin and Java use `mount(context, container, foreground, color, options, error)`. Pass `SiteOptions(desktop = DesktopPage())` in Kotlin or `new SiteOptions(false, new DesktopPage())` in Java. Both types are in `computer.nirvana.moksha.runtime`. The default layout is mobile. A desktop page uses a desktop user agent and a width of 1280 CSS pixels by default. Choose a width between 960 and 1600.

For a temporary page declare the context with `lazy: true`. Only lazy contexts accept `unmount(context)`. Other contexts fail with `invalidInput`. The call returns false while the site or a link is opening, in front, closing or showing a failure notice. It also returns false for a page in `PICTURE` or `TOUCH` or while an action runs.

Dismiss the visit or notice, [cover the page](#show-a-page-inside-the-applet) and let any action finish before unmounting. The profile and receipts survive. Verify the account again after remounting.

### Choose what the renderer sees

Review every path in a context before declaring `websiteRoutes`. By default Lite sends the origin and a digest of the full address. With routes declared, Lite sends the encoded path even on visits that match no route. It can also include declared query names with empty values. It omits query values and fragment text. If paths contain private identifiers, leave routing off for that context. See [page addresses](../runtime/README.md#page-addresses).

### Move within a site

Use `openPath` for a hidden single-page site with an account reader. Supply a root-relative path and optional query, such as `/items?page=2`. Omit the origin and fragment. The page agent uses browser history and a `popstate` event. With `back` set to true it goes back one entry if a move is needed. Supply the expected previous path and query.

A running action finishes first. Only the newest waiting visit survives. A newer visit, a cancelled caller, a replacement document or a move away ends the old visit. Cancellation cannot undo a move already made.

True means the account was proved at the address reached. The runtime retries proof for about three seconds while the site settles. A site can rewrite `/items/` to `/items/42` in place. This counts as arrival if the requested address is a non-root prefix ending in a slash and the browser identifies the same history entry. The page agent remembers up to 64 history entries for this check. Verify the actual item before acting.

False can mean the site moved without proof. Call `loadPath` for a full load only if the destination is still wanted. Its return value tells you whether the load started. Wait for the new document and verify the account again.

Use `showWebsite` for a visible site interaction and `openLink` for a separate browser without the site's session. A [window opened by the site](../runtime/README.md#webview-windows) shares its profile. A fully covered page can skip drawing while its scripts still run. Wait for data with a deadline instead of counting animation frames.

If the account reader finds a different owner in the same document, `verifyAccount` returns false and Moksha reloads the page to clear the previous owner's data. Verify again after the new document loads. Proving the same owner again keeps the page's rows.

### Keep source controls beside an outside link

Kotlin and Java applets can call `session.openLink(context, url, sheet, panel)` with a `computer.nirvana.moksha.runtime.LinkPanel`. For example, let a reader save the original story or expand its discussion while reading a publisher's page. The panel belongs to the applet. The outside page has no access to it.

Supply a new unattached Android view for each call. Start subscriptions when it attaches and release them on detach. A cancelled or failed visit might never attach the view. Use wrap-content height and make long lists scrollable. The runtime adds a grip and navigation inset. It reserves room for page controls and limits the panel to four fifths of the window.

The runtime calls the panel on the main thread. Shrink the row on `compact(true)` and restore it on `compact(false)`. A grip tap restores controls. A downward drag calls `back()`, then compacts the row if the panel had nothing to close. Return true only when the panel handled Back. For example, collapse a discussion on the first press and let the next press close the page.

With a panel attached, the browser puts its controls above the article. A plain `LinkPanel` resizes the page whenever its measured height changes. Use `ExpandableLinkPanel` for a discussion or menu that should open over the article without moving it.

An upward grip drag restores the summary and calls `expand()`. Make repeated calls harmless. Include an accessible way to open the discussion without dragging. Return true from `isExpanded()` while a discussion or menu overlays the page. Read that flag without doing work or changing state during layout. The browser reserves space for the latest summary height, even when a title wraps after attachment.

Pass a useful `WebsiteSheet` as well. Providers without panels use that header. A failed visit can retry with the header alone. Opening a page never confirms an action. Check the original account and item before changing them. For a text editor, return to the applet first. The keyboard hides the panel.

If the reader prefers plain text, call `session.openLink(context, url, sheet, panel, 20)`. The last argument requests Reader view at 16 to 30 pixels. Pass a null panel to keep the standard header. Zero or any value outside that range opens the regular page. The browser tries once after the first page paints. If the provider lacks Reader view, the article is unsuitable or extraction takes too long, it shows the regular page. A true result confirms that the visit opened. It does not say which layout loaded.

If the link opened in Reader view, the close button returns to the applet. System Back does the same after closing any expanded panel. Use "Show original page" in Page options to switch to the publisher's layout. If the person entered Reader view from the menu, Back and the close button restore that page first.

### Load a keyed feed

Declare `feed({ keyed: true, load })`. Pass a nonempty string in the query's `feedKey` argument. Omit it for an unkeyed feed. The first active watch for a key starts `load(key, signal, feed)`. Other watches for that key share the load. Validate the key, pass the signal to `fetch` and use the supplied handle to publish rows or set a value.

When the last watch closes or the page stops, the signal aborts and the handle ignores later writes. A new watch after closure starts a fresh load.

If the first load fails before publishing, Moksha retries it with increasing pauses. An explicit refresh restarts the retry budget. Keep `load` safe to repeat. Android reports private feed errors without page text. A later failure leaves the previous result in place.

A value feed exposes one row keyed `value` with a field named `value`, even for null. For a list, publish the full result with `feed.publish(rows, { complete: true })`. Check both completion and the observed range before treating a window as the whole list.

### Read website replies

In the page module's `start({ net })`, check `net.supported`. Call `net.tap(["/items"], handler)` to copy the document's own fetch and XMLHttpRequest replies. Patterns are nonempty substrings of the final URL. Validate the origin, operation and intended resource before using a match. Keep only the fields you need. When a copy is missing, use a bounded read of the current page or show that the result is unavailable. A missing copy cannot confirm a write. Call the returned function to unsubscribe.

The handler receives `url`, `method`, `status` and text `body`. The tap skips bodies over 4 MiB, opaque responses and event streams. To match a submission, check the target and optional `sentAt` timestamp against the start of the action. If needed, pass `{ requestBody: true }` as the third argument. Request text is optional even then and limited to 65,536 UTF-8 bytes. Missing evidence is inconclusive. Never log or publish request bodies.

In WebView, `net.tapSocket(["/updates"], handler)` copies events from the page's WebSockets. Patterns match substrings of the socket URL without its query. Events arrive in order per socket. Only incoming messages have `data`, a string or an `ArrayBuffer`. Call the returned function to unsubscribe. WebView drops messages over 4 MiB and can miss updates while a protected field is visible. While a blob is being read, each socket can queue up to 1,024 messages totaling at most 16 MiB. WebView drops copies that exceed either limit and logs one warning until the queue drains. Refresh on reconnect and keep a separate read path for GeckoView.

### Limit covered page work

For the current hidden document, `net.block({ types: ["font"], urls: ["https://example.com/media/*"] })` replaces the previous rule. Types are `image`, `media` and `font`. Patterns match the whole URL. WebView throws a `RangeError` above 64 patterns, 512 characters per pattern or eight wildcards per pattern. Showing the site suspends blocking. Use `net.block({})` to clear it.

In WebView, `net.block({ types: ["image"] })` can leave loads pending and retain detached subtrees. Before trimming a removed image, check that it is still disconnected. For an incomplete image, set `loading = "eager"`, remove `srcset` and set `src` to a tiny data image to finish the load. Allow images on upload forms that need previews. Use `net.holdMedia(true)` to pause covered audio and video. Lifting the hold does not start playback.

### Attach files

Declare `files`. Pick files after reaching the upload form, or offer files the applet created with Kotlin `session.offerFiles(context, files)` or Java `session.getFiles().offer(context, files)`. Both return grants. Pass live handles in order in the `files` array of an `attachFiles` step in a declared command.

| Source | Files per request | Maximum window grants after request | Total per step |
| --- | --- | --- | --- |
| Picker | 16 | 32 | 16 MiB after conversion |
| Applet | 20 | 40 | 256 MiB |

Each request counts existing grants from both sources against its window limit. A step accepts up to 20 files in all, with separate byte budgets.

The runtime renames picked files. It reads up to 32 MiB per supported photo source and samples stills for decoding within 4,096 pixels per edge and 12,600,000 pixels overall. It corrects orientation and re-encodes stills as JPEG or PNG. Unconverted files must fit the remaining picker budget.

Offer regular files under the app's `filesDir` or `cacheDir`. Remove unwanted metadata first. The site receives unchanged bytes under a neutral name with the extension. Leave the file unchanged until its grant ends. The applet owns cleanup.

On WebViews with binary message support, every `attachFiles` step requests the files again. Keep each grant live through the last step that uses it. Both sources follow the same sequence.

1. The page agent asks for descriptions with `describe: true`. The runtime stages the ordered handles and returns each outgoing name, MIME type and byte size. The agent checks input restrictions.
2. Once the runtime permits the step, it checks the same action, document and handles. It streams parts of up to 2 MiB and checks the action and live grants before each part. The agent rechecks the target before attachment.
3. Confirm the upload separately. Release handles when done. A cancelled or expired command stops the transfer. Releasing a grant, reaching its five-minute expiry or losing the owning account also stops delivery. Nothing can recall bytes already delivered.

Previews require `media` and an image source of at most 4 MiB. Kotlin and Java accept sizes up to 2,048 pixels per edge and 1,048,576 pixels total. Flutter and React Native accept up to 256 pixels per edge. Preview decoding ignores EXIF rotation. Provide a placeholder for video or a failed preview.

### Confirm actions

Use `openPath` for navigation and Kotlin or Java `control` for local playback. Neither creates a receipt. For a website change, require a deliberate gesture, current account proof and a declared command.

Before each `perform`, even a scroll, save `context`, `command`, `target`, `submissionId`, `attemptId` and `beforeRevision` in private storage under the verified owner. If the reply is lost, verify that owner again and call `lookup` with the saved key. Keep an uncertain draft until review. Never replay the action automatically.

Record the local decision before calling `markReviewed`. If that acknowledgement is lost, retry only `markReviewed` with the same key. See [command receipt recovery](../docs/command-receipts.md) for each possible lookup result.

### Size and subscription limits

Measure JSON in UTF-8 bytes. Leave room for keys and metadata.

| Operation | Limit and behavior |
| --- | --- |
| List feed `publish` | Drops records over 48,000 bytes with a console warning. Keeps up to 150 records by default and at most 200,000 bytes. Trims the end on replacement or the start on merge. |
| Value feed `set` | Throws above 200,000 bytes. |
| Page snapshot or patch | 32,768 bytes each. A published record can still be too large for delivery. Split large values before publishing. |
| Live streams | 32 per renderer client. Close unused subscriptions. |
| Stored document | 32,768 bytes per JSON value. Use `get` and revision-checked `put`. |
| Action receipts | [Review limits and recovery](../docs/command-receipts.md) apply to every granted command. |

## Kotlin and Java sessions

Standalone and Lite support named profiles in Kotlin and Java. React Native and Flutter lack the profile calls. Check the [provider defaults](../runtime/README.md#optional-session-operations) when supporting other providers.

### Keep sign-ins separate

Without a handle, both SDKs use the applet's ordinary browser profile. For separate sign-ins, generate 16 random bytes per person, store them as 32 lowercase hexadecimal digits and reuse that handle on each open. In Kotlin pass `profile` to `Session.open`. In Java call `builder.profile(handle)` before `builder.open(...)`. Never derive it from an account. Call `session.flushProfile()` right after sign-in to ask the browser to persist the session.

A person can switch accounts within one profile. Call `session.accountScope(context)` to verify the account and get an opaque key for applet storage. The key is stable for that account within that profile. Keep private data hidden on failure, a null result in Kotlin or an empty `Optional` in Java. The runtime separates private launch rows by owner even within one profile.

Only Kotlin supports removal. To remove a named profile, block reuse, close its sessions and erase the applet's own data for it. At process start before opening any session, call `Session.removeProfile(context, configurationHash, moduleHash, profile)` to delete browser data and launch rows. Keep deletion pending if it returns false.

## Show a page inside the applet

Kotlin and Java support page placement and playback controls with either provider. React Native and Flutter lack these calls. Size and clip the mounted container in the applet.

For protected playback, pass `SiteOptions(protectedMedia = true)` in Kotlin or `new SiteOptions(false, null, true)` in Java. This is off by default. A covered request waits for a visible site in a resumed window. Offer a way to open the player. See [permission limits](../runtime/README.md#protected-media).

Use `session.setAudioMuted(context, true)` to silence local browser output. Kotlin suspends and Java returns a future. False means that the provider could not confirm the change. Muting does not pause a stream, stop data use or affect remote playback. Request pause separately. Show a visible muted state, and pass false only after a deliberate user action. A new mount starts audible. Keep mute intent in applet state across recreation. If it is set, request mute again after mounting and wait for confirmation before allowing playback. See [browser audio](../runtime/README.md#browser-audio).

If the player needs to start without a page gesture, pass `SiteOptions(autoplay = true)` in Kotlin or `new SiteOptions(true)` in Java to `session.mount`. This option defaults to false and applies only while the page is in place. Covering a page does not issue a pause.

Call `session.place(context, place)` with a `PagePlace` value. A false result means the page is unavailable. Opening the site or an outside link suspends the placement. Moksha restores it automatically when the visit closes.

| Value | Input and display |
| --- | --- |
| `COVERED` | The applet covers the page. |
| `PICTURE` | The page draws in its container. The applet keeps input and commands remain available. |
| `TOUCH` | The person interacts with the page directly. Account checks can run but commands are refused. |

Use the page module's `controls` only for local playback, such as pause, seek or reading the position. Each handler receives an argument object and the document and returns JSON or a promise of JSON. Call `session.control(context, name, arguments, codec, decoder)` with arguments that encode a JSON object. Controls bypass the input queue, account checks and action log. Use [navigation](#move-within-a-site) for page changes. For website writes, use a command and verify the outcome.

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
