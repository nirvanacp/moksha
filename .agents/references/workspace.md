# Moksha workspace

Paths are relative to the [Moksha root](../../AGENTS.md).

## Repository map

| Path | What it is | Layer |
| --- | --- | --- |
| `android/app/` | Java shell: activity, launcher, context WebViews, website bar, native Moksha menu, service HTTPS client. Its own `android/app/AGENTS.md` holds the rules for shell UI, such as themes | Platform |
| `android/native/` | Rust crate `hacklet-host-android`: the JNI binding that builds `libhacklet_host.so`, with the Android event sink and logger | Platform |
| `android/tools/` | The APK asset and native build pipeline (`build.mjs`), the service helpers and the benchmark | Platform |
| `crates/host/` | Rust host crate `hacklet-host`, with no Android code: applets, contexts, documents, RPC, storage, services, compatibility, imports, and the `EventSink` and `Logger` traits a binding implements | Platform |
| `crates/servelet-runtime/` | `hacklet-servelet-runtime`: the servelet sandbox, a wasm interpreter with WASI shims and the SQLite bridge, used by the host and runnable on the computer | Platform |
| `crates/contracts/` | `hacklet-contracts`: shell events and commands, document messages, manifest and bundle types, limits, error codes | Platform |
| `tools/` | The setup (`setup.mjs`), the workspace finder (`workspace.mjs`, which also finds the development records directory), the package index check, the name check (`check-names.mjs`), the reference applet check (`example.mjs`), the version tool (`version.mjs`) and the git hooks | Platform |
| `.agents/skills/` | The shared platform skills, tracked in Moksha (see **Skills**) | Platform |
| `hacklet.workspace.json` | Where the framework checkout and the applets folder are, relative to the Moksha root or absolute; by default `hacklet` and `applets`. `npm run workspace -- check` verifies the layout, `applets` lists the applets it finds, `pin` prints the framework commit the submodule pins | Platform |
| `hacklet.packages.json` | Applets bundled into the APK, by applet id, with their pinned releases | Platform |
| `hacklet/` | Git submodule: the framework repository `nirvanacp/hacklet`, at the commit Moksha builds with | Platform |
| `hacklet/packages/hacklet/` | The `hacklet` npm package. `src/contracts/` (`hacklet/contracts`): manifest validation, route matching, presentation coordinator, compatibility table, protocol types including page control (locators, read specifications, operations), bundle format, error codes (TypeScript, no DOM). `src/sdk/` (`hacklet/sdk`): the framework-free client (`connect`, contexts, watches, storage, services), the page agent and page modules (`/page`), the data layer (`/data`), the router helper (`/router`) and React bindings (`/react`). `tools/applet/`: the `hacklet applet` commands: create, check (including compatibility), build with local servelets, device install, services, kit export. `tools/servelet/`: the `hacklet servelet` commands: create, build, check and run Go servelets | Platform |
| `hacklet/go/servelet/` | The Go library servelets import | Platform |
| `hacklet/scripts/` | `link-framework.mjs`, which installs the checkout's `hacklet` package into an applet repository, and `applet-servers.mjs`, an applet's computer-side backend launcher | Platform |
| `hacklet/factory/` | Applet-builder (`applets/`) and servelet-builder (`servelets/`) instructions, guides, skills and templates | Platform (shared guidance) |
| `applets/example.com/` | The reference applet, tracked in Moksha: what `hacklet applet create` writes, checked and built by `npm run check:example`. It does not change with applet work | Platform |
| `applets/<owner>/<repository>/` | One applet repository each, untracked by Moksha, such as `nirvana-applets/hacker-news` (applet id `hn-bookmarks`) and `nirvana-applets/xlet` (`x-bookmarks`). [applets/README.md](../../applets/README.md) lists them | Applets |
| `applets/<owner>/<repository>/<applet directory>/servelets/<id>/` | An applet's servelet, beside its `applet.json`; the applet directory is the repository root for a single-applet repository | Servelets |
| `applets/servelets/` | A shared repository can hold multiple servelets | Servelets |
| `.developer/` | The development records directory, local to each developer and ignored by Moksha: the plans, research, reports, reviews and change records of platform work (see **Development records**) | Platform |
| `AGENTS.local.md`, `notes/`, `.skills/` | Local to each machine and untracked: the developer's preferences, notes and personal skills | The developer |

Each repository carries its own `LICENSE`.

`AGENTS.local.md`, `notes/` and `.skills/` in the Moksha root belong to the developer; the root `.gitignore` tracks only the paths it names. Never commit them, and never save generated documents in them; documents go where the layer instructions say. The root `notes/` is unrelated to the `notes/` folder inside `.developer/`.
