# Device verification

The standing checklist for a platform change that reaches a device. Run the build order and per-component checks in [SKILL.md](SKILL.md) first. Record each run in a report in the development records (`reports/`), with the build, the Android System WebView version, the device, each check and its result (pass, fail with the fix commit, or skipped with the reason). Fix a failure in the component that owns it.

## Setup

Use the emulator skill and the root device rules. Choose this thread's emulator and substitute its verified serial for `<serial>` everywhere. Set `adb="$ANDROID_HOME/platform-tools/adb"`. Physical devices require explicit current permission. Let the operator sign in. Only start a backend when explicitly asked, using the applet's instructions and selected serial.

Run every check on Moksha (Dev), `computer.nirvana.moksha.dev`, with the install commands of the emulator skill. Pass `--application computer.nirvana.moksha.dev` to every `dev install` and `dev status`. The checks that need the production app say so. Run those only when the developer explicitly names the production app in the current request, otherwise report them as skipped.

Prefer an in-place upgrade with the same signer. For a clean run use an empty disposable emulator. Never remove or clear pre-existing data or replace a signer without the specific approval required by the root rules. This applies to erase, remove and replacement scenarios below. Use disposable data for those checks.

Start with the launcher, settings, navigation and a public example without sign-in. Resolve local sources by manifest id with `node tools/workspace.mjs applets`. Substitute the returned directory for `<dir>`. Check for the required source, service, release fixture and account before each scenario. Record missing prerequisites as skipped and flag any required coverage still outstanding.

During checks, never post, vote, follow or change account settings unless the operator approves a disposable account for that check, and keep account names, handles, credentials and screenshots of private data out of records. A check that needs a mutation and has no approved account is reported as skipped.

## In-place upgrade

Use a disposable Dev reference and the same signer. Check the package, version code and APK digest before replacing it. Preserve a synthetic archived record, settings and draft. Open the manager after upgrade. Confirm the record remains manageable and that no hosted code runs on launch, incoming file, old shortcut or notification. Never copy an account or login between installations. If a disposable slot is occupied, identify the owner before proceeding. Follow the root approval rules before erasing any existing data.

## Checks by owner

- Manager. Run `shell-direct` and `manager` on a disposable emulator with an empty manager slot. Check the launcher, rejection of hosted files, repository authentication boundaries, search, issue drafts and all four themes. Preserve backups, the Git account store and explicit deletion controls.
- Applet. Use the selected provider for daily work. Check launch, public content, focus, large text, keyboard, Back, rotation, resumption, website reveal, offline recovery and diagnostics export without private data. Verify gestures and accessibility actions reach the same outcome.
- Browser and SDK. Run `embedded` for lifecycle, input grants, picker cancellation and media ownership. Check `adapter` for DOM extraction and quiet feed recovery, `cache` for account proof and expiry, `receipts` for input uncertainty, `debug` for retention and redaction, and `react-sdk` for subscription cleanup. Use only local fixtures for mutations.
- Provider changes and releases. Run `provider-service`, `provider`, `native-matrix` and `optimized-providers`. Use empty sample and service slots. Confirm consent, rejection, process loss, revocation, missing Moksha and explicit reconnect. Confirm the badge appears only on the Lite icon. Hide it and show it again in Moksha under Settings, Runtime, Applets that use Moksha, and open the applet each time. Confirm Dev builds show "(Dev)" and the white badge, and release builds show the plain name and the maroon badge. Confirm Standalone still opens independently. Inspect each release artifact for the correct ID, certificate policy, provider and native libraries.
- Measure performance with diagnostics disabled on the same emulator. Alternate cold and warm launches. Record visible feedback, readiness, CPU, PSS, missed frames, transfer sizes and failures. Include the service process for Lite. Record installed bytes separately using `installed-size`.

## Contract matrix

Use controlled applet pages and the native SDK. Check the visible result and event revision. Never log raw page content.

| Contract | Check | Expected |
| --- | --- | --- |
| Same-route query change | Change the query on the same route, first with a full navigation and then with a same-document history change | The next view shows the new query without rows from the previous visit |
| Duplicate or late navigation events | Back twice quickly | Two `context.navigated` with distinct indexes; the store's history serves both; no double pop |
| Snapshot before navigated | Throttle the main thread so a watch snapshot arrives before `doUpdateVisitedHistory` | The client applies it; one presentation change |
| Resync race | Call `watch.resync` while a patch is in flight | The patch is applied or the store asks for a resync by `seq`; the later snapshot wins; at most one resync per second per watch |
| Root replacement | Replace the list container on a controlled page | The reader finds the new root and updates membership and order |
| Readiness flip | Remove the fixture element used to indicate readiness, then restore it | The route reports loading, then ready. Private data still requires matching proof |
| Single-row update | Change one row in a controlled feed | One reread, one patch with one upsert and one changed row in the UI |
| Auth change | Sign out on a revealed fixture page | Invalidate account proof, hide private rows, check affected history and reloads, and reconcile in-flight input as `unknown` when unconfirmed |
| Cross-context destination | Open a destination in a second context, then press Back | Return to the previous visit in the correct context |
| Input retirement | Dispatch a fixture action and immediately navigate away | Unconfirmed input remains uncertain without automatic retry |
| Navigating input success | Submit a valid fixture form | Check `page.progress` for `navigating`, then `observed` only when the destination satisfies the configured `expect` reader |
| Navigating input rejected | Leave a required field empty | The form remains visible, the error watch reports validation and the `expect` check prevents an `observed` outcome |
| Navigating input to sign-in | Submit while signed out | Show the sign-in page without claiming success |
| Partial execution | A `run` whose second step targets a missing locator | `unknown` (a failure after input was dispatched is never `failed`) with `completedSteps: 1` |
| Load more at the end | Request another range after the final row | The list settles without duplicates or an endless loading indicator |
| Stale deadline | Navigate twice within `documentReadyMs` | The first view's deadline never turns the second view into the website |
| User pin across routes | View website, follow three links | The website stays until Done |
| Replace mode | Replace a visit in place | The back stack does not grow |
| Renderer loss | Kill the renderer with the applet open (`"$adb" -s <serial> shell kill` on the WebView sandboxed renderer process; the spike used `WebViewRenderProcess.terminate()`) | Launcher with the "pages stopped" dialog; Reload opens the applet at its last URLs with its session; no blank screen |
| Trusted input | A `click` with `input: "trusted"` in a hidden context, then the same while that context is revealed | The page sees trusted events and the soft keyboard stays closed; revealed, `INPUT_UNAVAILABLE` |
| Resting context | Idle on a controlled page for 10 seconds, then measure app and renderer CPU for 10 seconds | Use the approved budget for the selected workload. Record a gap if the fixture has no baseline. Check at most 30 ms/s five seconds after Android Home and verify the first gesture on return |
| Hold | If supported, play continuous media on a controlled page while navigating for two minutes | Playback continues across a media change, the UI follows within 1.5 seconds and `context.hold` changes from `running` to `null` on pause |
| Compat mirror | Edit one constant in `contracts/rust`, run `npm run check:packages`, revert | The check fails naming the constant |

## Tools

Use the assigned Device panel for interactive verification. Run automated suites with `ANDROID_SERIAL=<serial> npm run verify:android -- --suite <suite> --device <serial> --application computer.nirvana.moksha.dev`. Check fresh test results and cleanup, including failures.

## Feed continuity

Check a dropped last event with no further changes, a dropped acknowledgement, a lost resync, a reopened watch with an old queued snapshot and an account change during deferred close. Test a queued action across an account change and return. No old delivery may restore private rows. Check ambiguous results using simulated inputs only. Keep process counters separate from presented-frame and input latency measurements.
