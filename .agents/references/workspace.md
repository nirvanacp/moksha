# Moksha workspace

Paths are relative to the [Moksha root](../../AGENTS.md).

## Repository map

| Path | What it is | Layer |
| --- | --- | --- |
| `runtime/android/browser/` | Applets use `webview/` and the `engine/` connector. Moksha supplies `gecko/`. Both browsers run in the applet. See [browser engines](../../runtime/README.md#browser-engines). | Platform |
| `runtime/android/api/` and `runtime/android/client/` | Provider interface, session lifecycle, requests and feed delivery | Platform |
| `runtime/android/diagnostics/` | Local debug controls, redacted events and report sharing | Platform |
| `runtime/android/providers/embedded/` and `runtime/android/session/` | Standalone provider, browser sessions and native host | Platform |
| `sdk/kotlin/` and `sdk/java/` | Kotlin and Java clients for either distribution | Platform |
| `cli/moksha/templates/native/` | Compose and View starter projects | Platform |
| `apps/moksha/` | Moksha app: shared renderer service and consent for Lite, account access, settings and archived records | Platform |
| `runtime/android/bindings/host/` | Rust crate `moksha-host-android`: the JNI binding that builds `libmoksha_host.so`, with the Android event sink and logger | Platform |
| `tools/build/` | Browser package compilation (`javascript.mjs`), Android build stages (`android.mjs`) and local package assembly (`local.mjs`) | Platform |
| `runtime/host/` | Rust host crate `moksha-host`, with no Android code: applets, contexts, documents, RPC, storage, services, compatibility, imports, and the `EventSink` and `Logger` traits a binding implements | Platform |
| `runtime/servelet/` | `moksha-servelet-runtime`: the servelet sandbox, a wasm interpreter with WASI shims and the SQLite bridge, used by the host and runnable on the computer | Platform |
| `contracts/rust/` | `moksha-contracts`: shell events and commands, document messages, manifest and bundle types, limits, error codes | Platform |
| `tools/` | The setup (`setup.mjs`), the workspace finder (`workspace.mjs`, which also finds the development records directory), the version tool (`version.mjs`) and the git hooks | Platform |
| `.agents/skills/` | The shared platform skills, tracked in Moksha (see **Skills**) | Platform |
| `runtime/android/providers/shared/`, `runtime/android/ipc/` | Lite client, Binder negotiation and the icon badge | Platform |
| `contracts/typescript/src/` | Browser protocol, manifest and bundle validation. Compare compatibility with Rust. | Platform |
| `sdk/core/`, `sdk/page/`, `sdk/react/`, `sdk/react-native/` | Transport, website adapter and native React bindings | Platform |
| `sdk/flutter/` | Flutter plugin for Android applets | Platform |
| `cli/moksha/`, `cli/create-moksha-app/` | The `moksha` command for applets and servelets, and the public project generator | Platform |
| `android/` | The Gradle build, wrapper and version catalog. `android/settings.gradle.kts` maps each module to its source folder. `android/spikes/` holds experiments | Platform |
| `contracts/schema/`, `contracts/generated/` | The message definitions and the files generated from them (see [contracts](../../contracts/README.md)) | Platform |
| `tests/` | Android integration projects and fixtures shared across languages (see [tests](../../tests/README.md)). Unit tests stay beside their component | Platform |
| `docs/` | Public guides, screenshots, third-party attribution and archived documents | Platform |
| `mstack/` | Optional Git submodule with applet and servelet guidance | MStack |
| `cli/moksha/templates/`, `sdk/servelet/go/` | Builder templates and Go library | Platform |
| `tools/checks/`, `tools/test/` | Package, guidance, name and syntax checks, and the tests of the maintainer scripts | Platform |
| `tools/verification/` | Generated native consumers, release matrix, adapter fixtures and the historical benchmark | Platform |
| `applets/<owner>/<repository>/` | One independently owned repository per checkout. Each Moksha checkout, linked worktrees included, finds only the applets in its own `applets/` folder | Applets |
| `applets/<owner>/<repository>/<applet directory>/servelets/<id>/` | An applet's servelet, beside its `moksha.json`; the applet directory is the repository root for a single-applet repository | Servelets |
| `applets/servelets/` | A shared repository can hold multiple servelets | Servelets |
| `.developer/` | The development records directory, local to each developer and ignored by Moksha: the plans, research, reports, reviews and change records of platform work (see **Development records**) | Platform |
| `AGENTS.local.md`, `notes/`, `.skills/` | Local to each machine and untracked: the developer's preferences, notes and personal skills | The developer |

Each repository carries its own `LICENSE`.

`AGENTS.local.md`, `notes/` and `.skills/` in the Moksha root belong to the developer; the root `.gitignore` tracks only the paths it names. Never commit them, and never save generated documents in them; documents go where the layer instructions say. The root `notes/` is unrelated to the `notes/` folder inside `.developer/`.

## Testing platform changes in an applet

Identify which build the applet actually consumes. Follow [component verification](../skills/moksha-verify/SKILL.md) and rebuild affected artifacts in the selected Moksha checkout. For local SDK packages run `npm run build:local` there. Use the applet's supported local dependency setup and set `MOKSHA_HOME` to that checkout where required. Verify the CLI, declarations, generated bindings and resolved Android artifacts used by the applet. A guide pin alone cannot select SDK code.

Build the default Dev applet and replay the original journey within device permissions. For optimization compare the same journey before and after. Report both revisions, what the build consumed and any checks still open. Keep machine paths out of committed dependencies and verify independent builds before publication.

## Maintaining MStack

1. If the submodule is absent, initialize it as described under [Builder kits](#builder-kits). Trace the affected author task through `mstack/START.md`. Check SDK calls, CLI commands, scaffold defaults, account and storage rules, service contracts and build instructions where relevant. A changed CLI flag can require a guide edit. An internal refactor with the same public behavior usually needs none.
2. Check the [branch and owner](../skills/moksha-branches/SKILL.md) before editing. Read `mstack/AGENTS.md` and `mstack/CONTRIBUTING.md`. Edit the authoritative reference and only the skills, workflows or templates that depend on it. Keep site choices and platform maintenance policy out of MStack.
3. [Verify the guidance](../skills/moksha-verify/SKILL.md) and commit inside MStack first. In Moksha stage only the intended submodule revision with `git add -- mstack`. Inspect `git diff --cached --submodule=log -- mstack` before committing the pin. Leave independent applet pins alone.
4. Record the MStack revision and Moksha pin commit in the platform change record. If guidance is blocked, record the affected path, missing update and reason. For authorized publication follow the [MStack PR procedure](../skills/moksha-open-pr/SKILL.md#mstack).

## Builder kits

Discovery stops six levels below this checkout's `applets/` directory, including owner and repository.

Read the owner’s instructions and its pinned `mstack/START.md` first. Otherwise use the workspace copy for applet and servelet tasks. In a fresh checkout initialize it with `git submodule update --init -- mstack`. Check the installed API with `moksha applet kit api --target <target> --json`. For SDK snapshot checks use the CLI. Run `npm run kit:export -- --target <target> --out <empty-directory>` and `npm run kit:verify -- <directory> --target <target>` with the selected stack or servelet. If unavailable, locate the corresponding version before relying on version-specific instructions. For explicit integration use the selected Moksha workspace and identify any mismatch. Keep project choices outside generated files.
