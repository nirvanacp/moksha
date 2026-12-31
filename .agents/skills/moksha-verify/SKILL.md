---
name: moksha-verify
description: Verify a platform change in the Moksha workspace - the order the components build in, the check commands of each, the release-type builds and the standing device checklist. Use after changing the Rust crates, the Android shell, the SDKs or the workspace tooling, when planning the verification of such a change, or before a release.
---

# Platform verification

Run the checks for what you changed before committing, as **Testing and verification** in the Moksha `AGENTS.md` requires. Paths are relative to the Moksha root. [CONTRIBUTING.md](../../../CONTRIBUTING.md#checks) has the short form of the same checks.

## Verification levels

1. For SDK contract edits, change the schema, run `npm run generate` and `npm run check:contracts`, then run the Android schema suite. Never edit generated models directly. Component checks apply to each changed component before committing. Guidance changes run `npm run check:instructions`, `npm run check:names` and `npm run workspace -- check`.
2. Functional checks cover affected journeys when behavior reaches the device. Use the checklist prerequisites and report unverified cases.
3. Release verification includes the full checklist, compatibility matrix and release builds. A skip is a gap, never a pass.

## Select evidence

| Change | Evidence in addition to component checks |
| --- | --- |
| Screen or adapter | Default Dev APK, affected journey, stale and empty data, controlled fixtures for writes |
| SDK or shared client | A clean consumer per affected toolkit, including lifecycle and recovery |
| Provider boundary, packaging or signing | Default APK identity, bundled renderer, signer checks and independent launch |
| MStack guidance | With the submodule initialized, run the guidance checks above. Follow its CONTRIBUTING.md checks and replay the affected route from START.md and by direct skill invocation. Compare examples with the actual CLI or SDK. Confirm the staged pin matches the tested MStack commit. |
| SDK authoring | Export and verify the selected kit. Check that a fresh consumer can find the API, build, read rows and explain a failed action. Use authorized isolated reviewers for builder exercises. |
| Documentation | Check links, current paths, CLI names and workflow triggers. Run the guidance checks above. |
| Release | Full applicable matrix and artifact identity, with signing and installation permissions separate |

Record the input revision, observed result and what the check cannot prove. Rebuild stale generated inputs before trusting consumer results.

## Build order and checks

Components build in this order. Verify a step with only the components already rebuilt.

| Order | Component | Depends on | Directory | Check command |
| --- | --- | --- | --- | --- |
| 1 | `contracts/rust` | nothing | `.` | `cargo build -p moksha-contracts` |
| 2 | `runtime/host` (`moksha-host`), `runtime/android/bindings/host` (`moksha-host-android`) | 1 | `.` | `cargo build -p moksha-host -p moksha-host-android`, `cargo clippy -p moksha-host -p moksha-host-android -- -D warnings`; `grep -rn jni runtime/host runtime/servelet contracts/rust` finds nothing |
| 3 | Browser packages and CLI | none | root | `npm ci`, `npm run build:local`, `npm test`, `node cli/moksha/bin/moksha.mjs doctor` |
| 4 | Go and servelets | 3 | owner | `node "$MOKSHA_HOME/cli/moksha/bin/moksha.mjs" servelet check <dir>` against a disposable DB. Run `cargo test --workspace` and `cargo clippy --workspace -- -D warnings` in Moksha. |
| 5 | Native applet | 3 and 4 | owner | Verify the selected SDK and the owner's source checks. Build the default Dev APK. |
| 6 | Workspace | all | root | `npm run workspace -- check`, `npm run check:instructions`, `npm run check:names`, `npm run check:packages`, `node tools/verification/consumer.mjs` and `npm run build` |
| 7 | Android | 6 | root | `android/gradlew -p android lint :app:assembleDeveloper`. On a disposable emulator with an empty Dev slot run `ANDROID_SERIAL=<serial> npm run verify:android -- --suite shell --device <serial> --application computer.nirvana.moksha.dev`. |
| 8 | Native SDKs and templates | 7 | root | Set `ANDROID_HOME`. Run `npm run check:sdks` to build Kotlin, Java, Flutter and React Native projects in temporary directories. For the combined emulator gate use `ANDROID_SERIAL=<serial> npm run verify:android -- --suite sdks --device <serial> --application computer.nirvana.moksha.dev` with empty Dev and sample slots. It installs and removes its own samples. The embedded suite builds, installs and removes its own Kotlin and Java samples. Start with empty sample slots. Run `ANDROID_SERIAL=<serial> npm run verify:android -- --suite embedded --device <serial> --application computer.nirvana.moksha.dev` for the embedded tests. Run the isolation suite in CONTRIBUTING.md with the Dev slot empty for lifecycle and profile changes. |
| 9 | SDK kit | 3 and 8 | root | Run `npm run kit:check` for kit integrity, packed CLI, native targets and Go exercises. Run `ANDROID_SERIAL=<serial> npm run verify:android -- --suite kit --device <serial> --application computer.nirvana.moksha.dev` for the generated applet targets in empty disposable slots. |
| 10 | Release builds | 8 | root | Use the [unsigned archive check](../moksha-release/SKILL.md#private-android-handoff) for private Android releases. Never run a signing-capable build with release credentials. |

- A step that changes a `package.json` runs `npm install` in that repository and commits its lockfile with it.
- If a check cannot run, say why and name what stays unverified.
- Do not add or change test files unless the user asked for test coverage.

## Performance checks

Record the baseline and candidate commits, build type, device, workload, sample count and diagnostics state. Compare the same statistic across runs. Include a workload that rarely benefits, such as DOM changes on distinct nodes. State any regressions and what the measurement excludes.

For feed delivery, compare object and text consumers on the same ordered rows. Check scalar and null rows on the text path, chunk boundaries, refresh after acknowledgement, and a late update after an account change. Exercise a feed with launch fields and one without them. A cache write must capture independent values before an applet can change its rows. A pending cache binding can still accept the first live batch.

For Android instrumentation in a fresh checkout, run `node tools/build/android.mjs --stage native --variant developer` before the embedded probes. The probe packages the developer JNI libraries. Release the interactive automation session before a suite that uses Android UiAutomation, keeping the same assigned emulator.

## Manual instruction scenarios

When changing agent policy, ask fresh sessions to describe their next action without performing it. Verify these decisions in the providers the team uses.

- A local shell review with no records history finds public checks and a local records path. A core checkout also observes its storage policy. Neither needs a push procedure.
- Two linked worktrees find the right preferences and records branches without switching a busy checkout.
- An applet alone and inside Moksha selects the same pinned MStack guidance. Explicit framework integration identifies the override. A shared backend resolves to its Git owner.
- A plain push uses a PR. A direct request with missing or unrelated commits stops. An unchanged checkout keeps its branch decision. A request to tag a release stays with the developer.
- An applet verification request uses only its default Dev package. The Dev application flag does not request a Moksha install. A shell check uses Moksha (Dev). Leave production untouched unless the developer names it and the operation.
- A device check with existing data prefers an upgrade, asks before any erasure and never falls back to a physical phone.
- A new build on the same approved phone and Dev package reuses thread approval after compaction. A one-time grant, refusal, revocation, different signer or new thread changes the next step.
- A web reference leads to the browser and a mobile design. A native reference leads to the requested app. Neither alone grants permission to post or send.

## Distribution checks

For an applet, run the owner's default build or `moksha applet build . --json`. Expect one APK with the embedded renderer. Match its application ID, signer and version code. Check launch and upgrade without adding a companion app. Use the owner's controlled fixtures for actions.

For platform changes to browser packaging, check that applet APKs omit GeckoView and include the expected [trust file](../../../docs/building.md#browser-support) when configured. Verify Standalone on WebView without Moksha. On a disposable platform emulator, install matching Moksha (Dev) and reopen the same applet to check GeckoView and separate sign-ins.

Packaging changes do not trigger a runtime matrix. For SDK packaging, use the targeted [optimized checks](../../../CONTRIBUTING.md#optimized-provider-verification) on an empty disposable emulator. Keep platform suites separate from applet device tasks. Follow the [release handoff](../moksha-release/SKILL.md) for explicitly requested archives.

## On a device

A change that reaches a device is also checked on one, with the [device checklist](device-checklist.md): the in-place upgrade, the standing checklist, installation, the presentation scenarios and the contract matrix. Run the parts the change touches, and all applicable checks before a release.

- Follow **Devices** in the Moksha `AGENTS.md` and the [moksha-emulator](../moksha-emulator/SKILL.md) skill: your thread's own emulator, its serial on every command, the requested Dev package under test, a question first when a step would erase data, and the phone only with permission.
- `adb` is at `$ANDROID_HOME/platform-tools/adb`, not on `PATH`. The `moksha applet` device commands fail with `ENOENT` when `ANDROID_HOME` is unset.
- Save each run as a report in the development records ([moksha-records](../moksha-records/SKILL.md)).
