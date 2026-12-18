# Using Moksha

This page is for people who install Moksha, test applets or build them. You don't need the source code for any of it.

## Installing

Each release on the [releases page](https://github.com/nirvanacp/moksha/releases) holds:

| File | What it is |
| --- | --- |
| `moksha-<version>.apk` | The app, `computer.nirvana.moksha` |
| `moksha-<version>-developer.apk` | Moksha Dev, `computer.nirvana.moksha.dev`: the same app and bundled applets, debuggable, and it accepts development installs from the applet tools. Install it to build applets |
| `moksha-<version>.aab` | The Android App Bundle of the app, for app stores |
| `moksha-<version>-native-symbols.zip` | The unstripped native libraries, for reading crash reports |
| `moksha-<version>.sigstore.json` | The build provenance attestation of the two APKs and the App Bundle |
| `SHA256SUMS` | The checksums of the files above |

Pick the APK by what you do:

| You want to | Install | Package |
| --- | --- | --- |
| Use applets, or test released applets as users get them | `moksha-<version>.apk` | `computer.nirvana.moksha` |
| Build applets and install your own builds over `adb` | `moksha-<version>-developer.apk` (Moksha Dev) | `computer.nirvana.moksha.dev` |

The two install side by side, each with its own applets and data. Check what you downloaded, then install over `adb` or by opening the APK on the phone:

```sh
shasum -a 256 --check --ignore-missing SHA256SUMS
gh attestation verify moksha-<version>.apk --owner nirvanacp --bundle moksha-<version>.sigstore.json
adb -s <serial> install moksha-<version>.apk
```

The attestation proves the file came from the Moksha release workflow. A version with a `-`, such as `0.5.0-beta.1`, is a prerelease.

Moksha 0.7.0 replaced the Hacklet app, `hacklet.nirvana.computer`, whose releases up to 0.6.0 had files named `hacklet-<version>…` and a different signing key. Moksha installs beside it and does not take over its applets, data or sign-ins. Install your applets in Moksha again, sign in again, then uninstall the Hacklet app.

## The Moksha menu

Each applet has a Moksha menu with:

- **Open Moksha**, back to the list of applets, where **Add applet** installs one from a GitHub repository or a bundle file;
- **Reload**, **Open in browser** and **Copy link**;
- **View website**, which shows the website itself;
- **Service connections**;
- **Applet info**: version, sites, website engine, data and removal.

## Development installs

Moksha Dev and debug builds from source accept applets from your computer. The regular app refuses them. The commands come from the `hacklet` package. Each needs `--device <serial>` (from `adb devices`) and, for Moksha Dev, `--application computer.nirvana.moksha.dev`:

| Command | What it does |
| --- | --- |
| `hacklet applet dev install <dir>` | Copies the build into Moksha's private folder with `adb run-as`, opens Moksha, and waits up to 15 s for the receipt. It fails when Moksha refuses the bundle or lists it as incompatible |
| `hacklet applet dev status [<applet-id>]` | Lists the installed applets with their revision and status, and each mismatched version for an incompatible one |
| `hacklet applet dev cookies <dir>` | Copies the sign-in cookies for the applet's websites from a desktop Chrome started with `--remote-debugging-port=9222`. Only Android WebView sees them |

When no receipt comes back (`UNKNOWN_STATUS`), open Moksha on the phone and run `dev status`.

## Website engines

Each applet picks the engine that shows its websites, in **Moksha menu > Applet info > Website engine**: Android WebView (the default) or GeckoView, Firefox's engine, which ships inside Moksha. The applet's own screens always use Android WebView. Switching reopens the applet, and each engine keeps its own sign-ins.

| Feature | WebView | GeckoView |
| --- | --- | --- |
| Google sign-in | No: Google refuses embedded WebViews | Yes |
| Sign-in import (`dev cookies`) | Yes | No |
| A separate sign-in per applet | Only where the phone's WebView supports profiles | Yes |

GeckoView has no colour picker, and its full screen covers only the page that asked for it. When a feature needs the other engine, Moksha offers to switch.

## How servelets run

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

## Limits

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

Moksha refuses an applet built for another version of the runtime and marks it as needing an update.

The optional capabilities an applet can ask for (secret entry, provider requests, outside links, generated files, gallery saves, haptics and system bar colours) are described in the Hacklet [SDK reference](https://github.com/nirvanacp/hacklet/blob/develop/factory/applets/guides/sdk-reference.md#optional-foreground-capabilities).
