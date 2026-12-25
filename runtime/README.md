# Runtime

The runtime is the code behind the SDKs. It runs the website, processes requests from the screen and stores local data. App developers use an [SDK](../sdk/README.md) and do not call this code directly.

| Folder | What it does |
| --- | --- |
| `host/` | The Rust renderer. It handles documents, requests, storage and services. It contains no Android code. |
| `servelet/` | Runs optional Go modules as WebAssembly with a SQLite connection. |
| `android/api/` | The interface that every provider implements. |
| `android/client/` | Session lifecycle, requests and feed delivery for the SDKs. |
| `android/session/` | Browser sessions and the native host inside the app. |
| `android/browser/` | The WebView and GeckoView layers. |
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

## Optional session operations

Both providers handle [Kotlin session operations](../sdk/README.md#kotlin-sessions) inside the applet. The provider interface preserves ordinary attachment and mounting when no profile or custom options are requested.

A provider that inherits the defaults rejects named profiles, profile removal and nondefault `SiteOptions` with `FailureCode.incompatible`. Never silently substitute the ordinary profile. The defaults return false for `place` and `flushProfile` and null for `accountScope` and `control`. The client maps a null control reply to `FailureCode.unavailable`.
