# Runtime

The runtime is the code behind the SDKs. It runs the website, processes requests from the screen and stores local data. App developers use an [SDK](../sdk/README.md) and do not call this code directly.

| Folder | What it does |
| --- | --- |
| `host/` | The Rust renderer. It handles documents, requests, storage and services. It contains no Android code. |
| `servelet/` | Runs optional Go modules as WebAssembly with a SQLite connection. |
| `android/api/` | The interface that every provider implements. |
| `android/client/` | Session lifecycle, requests and feed delivery for the SDKs. |
| `android/session/` | Browser sessions and the native host inside the app. |
| `android/browser/` | WebView support and the engine connector in applets, plus GeckoView in Moksha. |
| `android/bindings/` | The Rust libraries that Kotlin loads. `host/` wraps the renderer and `local/` serves Lite apps. |
| `android/ipc/` | The Binder messages between a Lite app and the Moksha app. |
| `android/diagnostics/` | Local debug controls and redacted reports. |
| `android/providers/` | The two ways to reach a renderer, described below. |

## Providers

A provider connects an app to a renderer. Each build includes exactly one.

- `providers/embedded/` starts the renderer inside the app. Standalone builds use it.
- `providers/shared/` connects to the renderer in the Moksha app after the user grants access. Lite builds use it.
- `providers/common/` holds source that several modules compile. It is not a Gradle module.

With either provider the browser, website session, input and private files stay inside the app.

`android/settings.gradle.kts` at the repository root maps each Gradle module to its folder here. Module names such as `:runtime` and `:provider-shared` do not follow the folder names.

## Browser engines

Standalone and Lite include Android System WebView support and `:browser-engine`. Only Moksha includes `:browser-gecko`. In the applet, `MokshaEngine` verifies the package and signing certificate against the [build policy](../docs/building.md#browser-support). It loads one class, `computer.nirvana.moksha.engine.Entry`, and checks that it accepts the applet's contract number. Keep earlier contracts working when updating Moksha so the two apps can upgrade independently.

GeckoView starts on demand in the applet's own processes. The applet owns its profiles. No browser service runs in Moksha. If the engine is missing, untrusted, incompatible or fails to start, the window uses WebView. A failed start requires an applet restart before another attempt. Lite still requires a renderer connection.

## Page addresses

Bind a document at the browser's current address. A site can change its path before the page agent's first message arrives. The agent counts subsequent changes relative to the bound address. Compare the canonical URL, including query and fragment, and the document generation and navigation count. The host accepts at most 8,192 UTF-8 bytes per observed address.

Standalone reports the address to its local renderer. For Lite, the applet normally reports the origin followed by a salted digest of the full URL. Declaring any `websiteRoutes` exposes the encoded path on every observation so the renderer can match routes. With a query or fragment, the applet appends present, declared query names with empty values and a digest, subject to the address limit. It omits query values and fragment text. Keep sensitive data out of routed paths.

## WebView windows

Only a user gesture on the visible site can open a window. For a plain HTTPS anchor, WebView keeps the new window hidden for up to one second. If the first main-frame navigation it can intercept is a GET for the exact tapped URL, the original view loads it. The page module runs only on its configured origin.

A different destination, a form that starts loading directly or a timeout keeps the separate window. Without a qualifying anchor the window appears immediately. It shares the site's profile and has no page module, bridge or nested windows. Back dismisses it. Use [openLink](../sdk/README.md#website-sessions) when the applet needs an isolated browser.

## Browser audio

On WebView providers supporting `MUTE_AUDIO`, a mounted context can mute its site, popup and outside link. New pages in that mount inherit the setting, including after renderer replacement. Unmounting ends the policy. A provider without support returns false. The runtime never restores sound on resume or navigation. Browser output and the website's own playback state are separate.

## Protected media

The applet WebView denies identifier requests unless the player opts in with `SiteOptions.protectedMedia`. Both the request and the top page must match the exact HTTPS start origin. A covered request waits until the site is visible and the window resumes. Only the person using the applet can grant the request. Loading a new document cancels it. Covering or pausing an open prompt cancels it too. Mixed permissions, concurrent requests and popups are refused. Consent does not establish playback rights.

## Optional session operations

Both providers handle [Kotlin and Java session operations](../sdk/README.md#kotlin-and-java-sessions) inside the applet. The provider interface preserves ordinary attachment and mounting when no profile or custom options are requested.

A provider that inherits the defaults rejects named profiles, profile removal and nondefault `SiteOptions` with `FailureCode.incompatible`. Never silently substitute the ordinary profile. The defaults return false for `place` and `flushProfile` and null for `accountScope` and `control`. The client maps a null control reply to `FailureCode.unavailable`.
