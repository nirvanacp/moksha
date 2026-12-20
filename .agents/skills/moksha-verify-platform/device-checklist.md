# Device verification

The standing checklist for a platform change that reaches a device. Run the build order and per-component checks in [SKILL.md](SKILL.md) first. Record each run in a report in the development records (`reports/`), with the build, the Android System WebView version, the device, each check and its result (pass, fail with the fix commit, or skipped with the reason). Fix a failure in the component that owns it.

## Setup

Use the emulator skill and the root device rules. Choose this thread's emulator and substitute its verified serial for `<serial>` everywhere. Set `adb="$ANDROID_HOME/platform-tools/adb"`. Physical devices require explicit current permission. Let the operator sign in. Only start a backend when explicitly asked, using the applet's instructions and selected serial.

Run every check on Moksha Dev, `computer.nirvana.moksha.dev`, with the install commands of the emulator skill. Pass `--application computer.nirvana.moksha.dev` to every `dev install` and `dev status`. The checks that need the production app say so. Run those only when the developer explicitly names the production app in the current request, otherwise report them as skipped.

Prefer an in-place upgrade with the same signer. For a clean run use an empty disposable emulator. Never remove or clear pre-existing data or replace a signer without the specific approval required by the root rules. This applies to erase, remove and replacement scenarios below. Use disposable data for those checks.

Start with the launcher, settings, navigation and a public example without sign-in. Resolve local sources by manifest id with `node tools/workspace.mjs applets` (for example `example-com`, `hn-bookmarks`, `x-bookmarks`). Substitute the returned directory for `<dir>`. Check for the required source, service, release fixture and account before each scenario. Record missing prerequisites as skipped and flag any required coverage still outstanding.

During checks, never post, vote, follow or change account settings unless the operator approves a disposable account for that check, and keep account names, handles, credentials and screenshots of private data out of records. A check that needs a mutation and has no approved account is reported as skipped.

## In-place upgrade

Use a compatible, signed Dev reference on a disposable emulator. Install a synthetic reference applet and verify it works. Upgrade in place with the same signing key. Check that the old applet remains listed and incompatible after a breaking format change. Verify the mismatch details, install the current build with an explicit serial and Dev ID and check its data. Use `tools/verification/reference.md` only for the frozen comparison build.

The monorepo suite requires an empty Dev slot and removes its own temporary install on exit. For the local packages run `npm run verify:android -- --suite monorepo --device <serial> --application computer.nirvana.moksha.dev` with ANDROID_SERIAL set. Set MOKSHA_TEST_SERVELET and MOKSHA_SERVELETS_DIR only on an empty disposable emulator to execute an owner's synthetic checks. The suite writes to that service's database.

If a run is interrupted after installation, the next run will refuse the occupied slot. Check the emulator serial, the prior run's install evidence and the Dev package identity. Remove only a confirmed task-created test installation. If ownership is uncertain, leave it installed and follow the root data protection rules.

Examples below describe optional applet journeys. Substitute compatible fixtures for projects unavailable in this checkout. Record uncovered cases separately.

## Checklist

1. On the installed build check the launcher against the bundled index. From the selected applet with dependencies installed run `node "$MOKSHA_HOME/packages/cli/bin/moksha.mjs" applet build .` then `node "$MOKSHA_HOME/packages/cli/bin/moksha.mjs" applet dev install . --device <serial> --application computer.nirvana.moksha.dev`. Confirm it appears without restarting. Use the public example when optional applets are unavailable.
2. Hacker News: the Home tab shows the front page within 15 seconds, skeletons first. Switch between the feeds and the Post and Me tabs. Open a story: comments render nested, a branch collapses, a same-page comment link reveals its target. The story's external link shows the article as the website in the same context; Back returns to the story at the same scroll position. Save a story into a category, read it back in Saved, delete the category (the story stays as Uncategorized) and remove the story. Back from a detail screen returns to the previous page; Back on the Home tab's start page returns to the screen the applet was opened from (the Moksha list when opened there).
3. X: Home, Explore, Notifications, Saved and Profile render. Open a post: the conversation renders; open an image in the media viewer and page Next and Previous (replace mode, see the matrix). Saved shows Bookmarks, Likes and Categories. Add a post to a category, read it back after leaving Home and reopening, then remove it. Profile renders the signed-in account. A page no route maps, such as compose, shows as the website; Done returns to the screen that opened it. Like and bookmark change X state, so run them only with an account the operator approves for it.
4. Lifecycle: with an overlay open, press Home, wait 40 seconds and reopen; the overlay and the active context's URL return (`restored: true`) and the pages publish again. Force-stop Moksha and relaunch; saved records persist. Rotate the device and switch the system appearance while a detail screen is open; the screen survives.
5. Services: stop the backends with `--stop`; Saved and Categories show their unavailable message without crashing. Start them again; they work without restarting Moksha.
6. Negative: a link to a non-web scheme inside a revealed context opens the Android app or browser for it. A page module reader that throws shows the watch's error state, not a blank screen (induce it once by editing a page module, then revert).
7. The eight presentation scenarios below, and the contract matrix.
8. Applet windows: open Hacker News from the list; Recents shows a Moksha card and a Hacker News card with its name, icon and color. Back on the Home tab's start page returns to the screen that was under it, and reopening the card within 30 seconds shows the same screen live (after 30 seconds, restored). Open Moksha from the Moksha menu shows the list in the Moksha card. With "Hide in recent apps" on in Applet info, the card's preview is blank. Press Home, then `"$adb" -s <serial> shell am kill computer.nirvana.moksha.dev`; the Hacker News card restores from `resume.json`. Swiping the card away and opening the applet again starts it fresh. Removing the applet removes its card.
9. Shortcuts: Add to home screen from Hacker News's Applet info; the launcher confirms and Moksha says "Added to home screen". The icon opens Hacker News in its own card; tapping it again while it is open brings back the same screen without the splash. Long-pressing the Moksha icon lists recent applets, and launcher search finds Hacker News. Sharing a Hacker News link from Chrome offers Hacker News in the direct-share row, which opens the link in its card. Removing Hacker News greys out its home-screen icon with "This applet was removed"; adding it again enables the icon.
10. Notifications (a throwaway local edit of Hacker News declares `"notifications": {}` and calls `useNotifications().post` from a button; not committed): Applet info shows Notifications, off. Turning it on asks Android on 13+; refusing twice turns the switch back off and offers Android's settings. With it on, the button shows a notification under Hacker News in Android's notification settings, with the applet's icon; tapping it opens the Hacker News card at the `url`. With it off, nothing shows and the call still answers `{posted: true}`. For polling, declare `service` and `path` against a local test backend connected through `service-<appletId>-<serviceId>.json`, turn notifications on, find the job with `"$adb" -s <serial> shell dumpsys jobscheduler | grep -i notifications` and run it with `"$adb" -s <serial> shell cmd jobscheduler run -f computer.nirvana.moksha.dev <jobId>`: the backend's notifications show (at most 5) and the next request carries `since=<cursor>`. Turning the switch off removes the job.
11. Several live applets: open Hacker News, scroll, switch to X Bookmarks from Recents, and return: Hacker News shows at once, without the splash, at the same place. Open a third applet and return to each: all three are live. Open a fourth: the one suspended longest restores from its resume target when reopened, and the others stay live. Split screen with Hacker News and X Bookmarks: both update, and Back and the Moksha menu in each act on its own applet. With both in the background, `"$adb" -s <serial> shell am send-trim-memory computer.nirvana.moksha.dev RUNNING_LOW` leaves them live; `BACKGROUND` retires both, and each restores when reopened.
12. Drawer entries (a throwaway local edit marks Hacker News `{ "id": "hn-bookmarks", "drawer": true }` and gives it a `shell.icon`; not committed): after installing the debug build under the id of Moksha Dev (the emulator skill has the command) the app drawer lists Hacker News with its name and icon next to Moksha. It opens the Hacker News card; tapping it again while it is open brings back the same screen. Removing Hacker News removes the drawer entry; adding it again brings it back. Check on the Pixel launcher and one OEM launcher.
13. Local servelet (Hacker News's `bookmarks` service): with no backend running and nothing listening on port 8787, save a story into a new category, read it back in Saved, move it with Edit, rename and delete a category. Force-stop and relaunch, and reinstall the same build: everything persists. `"$adb" -s <serial> logcat -s servelet` shows each request with its time; the first request after launch opens the module (a few hundred ms), later ones take tens of ms. With X installed beside it on the same build, both use `files/servelets/_shared/bookmarks/data.sqlite3`, `members.json` beside it lists both, and neither sees the other's namespaces. Clear data in Applet info empties Saved but keeps X's bookmarks; with Hacker News the only user, it deletes the shared directory and the next request creates the database again. Remove behaves the same. Service connections does not list the local service.
14. Renderer split and light pages: with Hacker News open, `"$adb" -s <serial> shell ps -A | grep sandboxed_process` shows two renderers (the UI's `hacklet-ui` profile and the websites'). Open an article as the website: its images load; Done covers it again. With `debug.moksha.ui_profile off` one renderer remains and every check above still passes. Measure idle cost with `node android/tools/bench.mjs --device <serial> --package computer.nirvana.moksha.dev --applet hn-bookmarks --scenario idle --seconds 60` for the record, on the debug build under the id of Moksha Dev.
15. Stale first: open X Bookmarks (persisted home watch), scroll, force-stop and reopen: the timeline shows at once from the phone, marked stale, and is replaced by the live read without a blank list, also when the page's first read is empty. After a cross-document Back to Home the list keeps its rows and position for at least 20 s (`watch.continue` in the debug log). Sign out in Settings › Sites & sign-ins (or Clear data): the next start shows no cached timeline.
16. Covered UI page: reveal a website for 2 minutes. With the debug log on, it shows `foreground.shown` and `foreground.rest` (rest within a few seconds, a wake every 30 s); with it off, the idle benchmark from check 14 keeps the app near its idle cost. Back and Done show the UI at once and it responds. A held context (Spotify playing) keeps playing when the applet is reopened after more than 30 s in the background.
17. Debug log: off by default (no `files/logs/<id>/` after use). Turn it on in Applet info → Troubleshooting, use the applet, then Share debug log: the file holds JSON lines from `host`, `shell`, `client` and `page:<context>`, with URLs cut to origin and path and no page text, typed text, cookies or query strings. With it on, check 16 still rests and logs no `frame.long` while covered. Delete debug log removes the files; turning it off stops new lines.

## Publishing and installing

Run this when a change touches publishing, the release record, fetching, the review flows or bundled staging. Use the developer APK (`android/gradlew -p android :app:assembleDeveloper`) for the install checks. It adds the local example to the release selection. Check 6 installs the release APK, which is the production app, so it needs the developer's explicit request.

1. From a disposable checkout of the applet repository with its committed lockfile, run `npm ci`, `node "$MOKSHA_HOME/packages/cli/bin/moksha.mjs" applet applets .` using the local CLI. The CLI does not publish applets. Verify the published artifacts against the release record. Do not create tags or releases.
2. Bundling: `assembleRelease` prints `published release <version>` for each bundled applet, and the APK's `assets/bundles/` holds the bundle byte-identical to `published/` beside its `.release.json`. `assembleDebug` prints `built from source`.
3. Fresh install of the developer APK: the bundled applets appear with their version and open. Upgrading over an APK from before applet publishing keeps every applet and its data (legacy adoption).
4. Add from file: `"$adb" -s <serial> push` a `published/` bundle and its record to Downloads, pick both through Add applet, Add from file. The review shows Install, the source, origins and storage; install and open. Picking the same file again says it is already installed or offers Reinstall. A modified bundle with the original record is refused for its hash.
5. Replace: `dev install` the same applet over the file install. The review offers keep and erase; check both, and that erase deletes the stored records.
6. Confirm the CLI refuses a production application ID before reaching adb. Never target an installed production app.
7. Remove each applet from its long-press options. A removed bundled applet stays removed after a force-stop and relaunch.
8. GitHub updates require a public repository with existing releases. Install an older fixture and check that updating to the published version retains data. Use prearranged fixtures for withdrawn releases and check repeated requests against the cache. Never publish or delete a release for this check.
9. Branch channel: a public repository with `published/` files and no releases installs from its head commit.

## Presentation scenarios

Run on Hacker News (contexts `primary`, `post` and `me`).

1. Custom feed, tap a link to an unrouted HN page such as `/changepw`: the website shows in the same WebView. Tap the "Hacker News" logo: the custom feed. Back: the `/changepw` website. Back: the feed. Back: the screen the applet was opened from.
2. View website from the Moksha menu on the feed pins the website; following stories and comments keeps the website through several route changes; Done returns to the custom screen for the current page.
3. Signed out, the Me tab's page needs an account: the context navigates to the sign-in page and the website is pinned. After sign-in the website returns to the Me page, it becomes ready with an account, presentation returns to custom, and the other contexts reload because the account changed. Done or Back on the sign-in page instead goes back past the page that needed the account, or to the primary context from a tab's start page.
4. A comment posted in the website redirects to its item page; the custom item screen shows the new comment without a reload. Needs an approved account.
5. No flicker: scroll a custom feed while HN updates rows; presentation never changes.
6. From the Post context's submit page, tap the HN logo: the feed appears as custom in the Post context; Back returns to submit.
7. Tap an article link in the custom feed: the article (undeclared origin) shows as the website in the same context; Back returns to the custom feed at the same scroll position.
8. Open Saved (an overlay) over the Home context, press Home, wait 40 seconds and reopen: Saved shows; Back closes it and shows the Home context at its URL.

## Contract matrix

Manual or temporary-script checks; no test files are added. Watch messages, patch sizes and resyncs are visible in the foreground page through WebView DevTools. The checks below that name a vote or a submit use HN's page module commands through the client.

| Contract | Check | Expected |
| --- | --- | --- |
| Same-route query change | On `/item?id=A`, follow a link to `/item?id=B` (HN does full navigations; simulate same-document with a scratch `history.pushState` in DevTools) | New view, full page, no rows of A |
| Duplicate or late navigation events | Back twice quickly | Two `context.navigated` with distinct indexes; the store's history serves both; no double pop |
| Snapshot before navigated | Throttle the main thread so a watch snapshot arrives before `doUpdateVisitedHistory` | The client applies it; one presentation change |
| Resync race | Call `watch.resync` while a patch is in flight | The patch is applied or the store asks for a resync by `seq`; the later snapshot wins; at most one resync per second per watch |
| Root replacement | HN "More" replaces the list | The reader resolves its root again, membership and order update |
| Readiness flip | Remove `#hnmain` in DevTools, then restore it | The route's status turns `loading` with stale values, then `ready` |
| Vote cost | Vote on the feed (approved account) or toggle a comment branch | One re-read, one patch with one upsert, one row committed in React |
| Auth change | Sign out in a revealed Me context | The router sees signed out; the other contexts reload; history cleared; inputs in flight settle `unknown` |
| Cross-context destination | X Explore context, open a post, Back | The post shows its screen in `explore`; Back returns to the search results |
| Input retirement | Dispatch a vote, then navigate away at once | Outcome `unknown`, no error dialog, no retry |
| Navigating input success | Submit a story (approved account) | `page.progress` `navigating`, then `observed` once the item page's `expect` read is truthy |
| Navigating input rejected | Submit with an empty title | HN shows the form again: the `expect` read fails, the outcome is not `observed`, and the form's error watch shows the message |
| Navigating input to sign-in | Submit while signed out | Not `observed`; the router pins the website at the sign-in page |
| Partial execution | A `run` whose second step targets a missing locator | `unknown` (a failure after input was dispatched is never `failed`) with `completedSteps: 1` |
| Load more at the end | Scroll an X timeline to its end | Load more settles with an outcome other than `observed` and the screen shows "no more right now" |
| Stale deadline | Navigate twice within `documentReadyMs` | The first view's deadline never turns the second view into the website |
| User pin across routes | View website, follow three links | The website stays until Done |
| Replace mode | Page X photos | `copyBackForwardList().getSize()` stays the same |
| Renderer loss | Kill the renderer with the applet open (`"$adb" -s <serial> shell kill` on the WebView sandboxed renderer process; the spike used `WebViewRenderProcess.terminate()`) | Launcher with the "pages stopped" dialog; Reload opens the applet at its last URLs with its session; no blank screen |
| Incompatible import | Import a format 2 file, a file with an unsafe path, a file with a future format, and a bundle from the tool before the open SDK | "Needs update"; `ENVELOPE_INVALID` with nothing written; "Needs a newer version of Moksha"; `INVALID_ARGUMENT` with the installed revision kept |
| Trusted input | A `click` with `input: "trusted"` in a hidden context, then the same while that context is revealed | The page sees trusted events and the soft keyboard stays closed; revealed, `INPUT_UNAVAILABLE` |
| Resting context | Open X, idle 10 s on Home; measure CPU of Moksha and its renderers over 10 s | At most 400 ms/s on X, 250 Spotify, 50 HN, 60 Gmail; at most 30 ms/s 5 s after Android Home; the first tap on a like or a tab still acts |
| Hold | Play a track in Spotify, browse the applet for 2 min across a track change | Audio continues through the track change and the now-playing bar follows within 1.5 s; log shows `context.hold` `running` while playing and `null` after pause |
| Staged start | Cold open an applet with three contexts with `debug.moksha.perf.trace=1` | The active context's `CreateView` first, the others about 3 s after the previous one bound; a tap on another tab starts its context at once |
| Switch off | `setprop debug.moksha.activity off`, relaunch, repeat the journeys | Every context awake and started together; behavior as the build before the controller |
| Compat mirror | Edit one constant in `crates/contracts`, run `npm run check:packages`, revert | The check fails naming the constant |

## Tools

- agent-device, through the T3 device tools, for taps, text and screenshots. Applets reload from the Moksha menu, Reload applet.
- WebView DevTools: `"$adb" -s <serial> forward tcp:9333 localabstract:webview_devtools_remote_<pid>`, then `curl localhost:9333/json` lists the foreground and context pages. Reading context pages this way exposes account content; keep it out of records.
- `node "$MOKSHA_HOME/packages/cli/bin/moksha.mjs" applet dev status . --device <serial> --application computer.nirvana.moksha.dev` shows the installed index with each applet's status and mismatches, and the last install receipt.

## Developer upgrade and watch continuity

Record the revision, installation source and bundle digest before replacing the developer APK. Use the same signer and a nondecreasing version code. After staging, check every explicit development install again. A debuggable APK keeps the development source. A release APK can replace development code with its bundled source.

Check a dropped last event with no further changes, a dropped acknowledgement, a lost resync, a reopened watch with an old queued snapshot and an account change during deferred close. Test a queued action across an account change and return. No old delivery may restore private rows. Check ambiguous results using simulated inputs only. Keep process counters separate from presented-frame and input latency measurements.
