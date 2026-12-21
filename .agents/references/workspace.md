# Moksha workspace

Paths are relative to the [Moksha root](../../AGENTS.md).

## Repository map

| Path | What it is | Layer |
| --- | --- | --- |
| `android/browser/` and `android/browser-gecko/` | Android browser layers, profile isolation, input and recovery | Platform |
| `android/runtime-api/` and `android/client/` | Provider interface, session lifecycle, requests and feed delivery | Platform |
| `android/diagnostics/` | Local debug controls, redacted events and report sharing | Platform |
| `android/provider-embedded/` and `android/runtime/` | Standalone provider, browser sessions and native host | Platform |
| `android/sdk-kotlin/` and `android/sdk-java/` | Coroutine and Java SDKs for standalone applets | Platform |
| `packages/cli/templates/native/` | Compose and View starter projects | Platform |
| `android/app/` | Kotlin shell with activity, launcher, context WebViews, website bar, native Moksha menu, service HTTPS client. Its own `android/app/AGENTS.md` holds the rules for shell UI, such as themes | Platform |
| `android/native/` | Rust crate `moksha-host-android`: the JNI binding that builds `libmoksha_host.so`, with the Android event sink and logger | Platform |
| `android/tools/` | The APK asset and native build pipeline (`build.mjs`), the service helpers and the benchmark | Platform |
| `crates/host/` | Rust host crate `moksha-host`, with no Android code: applets, contexts, documents, RPC, storage, services, compatibility, imports, and the `EventSink` and `Logger` traits a binding implements | Platform |
| `crates/servelet-runtime/` | `moksha-servelet-runtime`: the servelet sandbox, a wasm interpreter with WASI shims and the SQLite bridge, used by the host and runnable on the computer | Platform |
| `crates/contracts/` | `moksha-contracts`: shell events and commands, document messages, manifest and bundle types, limits, error codes | Platform |
| `tools/` | The setup (`setup.mjs`), the workspace finder (`workspace.mjs`, which also finds the development records directory), the package index check, the name check (`check-names.mjs`), local package assembly (`build-local.mjs`), the version tool (`version.mjs`) and the git hooks | Platform |
| `.agents/skills/` | The shared platform skills, tracked in Moksha (see **Skills**) | Platform |
| `moksha.workspace.json` | Applet discovery directory. Local packages build in the root npm workspaces. | Platform |
| `moksha.packages.json` | Applets bundled into the APK, by applet id, with their pinned releases | Platform |
| `contracts/src/` | Browser protocol, manifest and bundle validation. Compare compatibility with Rust. | Platform |
| `packages/web/`, `packages/page/`, `packages/react/` | Web client and router, website agent, React bindings | Platform |
| `packages/cli/` | Local applet and servelet commands | Platform |
| `factory/`, `go/servelet/` | Builder templates and Go library | Platform |
| `applets/example.com/` | The reference applet, tracked in Moksha: what `moksha applet create` writes, checked and built by `npm run check:example`. It does not change with applet work | Platform |
| `applets/<owner>/<repository>/` | One independently owned repository per checkout | Applets |
| `applets/<owner>/<repository>/<applet directory>/servelets/<id>/` | An applet's servelet, beside its `applet.json`; the applet directory is the repository root for a single-applet repository | Servelets |
| `applets/servelets/` | A shared repository can hold multiple servelets | Servelets |
| `.developer/` | The development records directory, local to each developer and ignored by Moksha: the plans, research, reports, reviews and change records of platform work (see **Development records**) | Platform |
| `AGENTS.local.md`, `notes/`, `.skills/` | Local to each machine and untracked: the developer's preferences, notes and personal skills | The developer |

Each repository carries its own `LICENSE`.

`AGENTS.local.md`, `notes/` and `.skills/` in the Moksha root belong to the developer; the root `.gitignore` tracks only the paths it names. Never commit them, and never save generated documents in them; documents go where the layer instructions say. The root `notes/` is unrelated to the `notes/` folder inside `.developer/`.
