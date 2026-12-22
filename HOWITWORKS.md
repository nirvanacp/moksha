# How Moksha works

Written for Moksha 0.7.2 on Hacklet 0.0.6. This explainer follows one real example, the Hacker News applet, from the website's page to the applet's screen and back.

## The pieces

When you open an applet, Moksha runs two kinds of browser windows (Android WebViews) side by side.

1. **The UI window.** This is the applet's own web page, written in React or any other framework. It's loaded from the installed applet bundle, not from the internet. This is what the user sees and taps.
2. **Website windows, called contexts.** Each applet has one to three. Each is the real website, for example `news.ycombinator.com`, loaded normally with the user's cookies and sign-in. They usually sit hidden behind the UI window.

These two windows never talk to each other directly. Everything passes through a middle layer:

```
 ┌─────────────────────┐                                    ┌──────────────────────────┐
 │ UI window           │                                    │ Website window (context) │
 │ applet's React app  │                                    │ news.ycombinator.com     │
 │ + Hacklet "client"  │                                    │ + injected "page agent"  │
 └─────────┬───────────┘                                    │   + applet's page module │
           │ JSON text messages                             └────────────┬─────────────┘
           ▼                                                             ▲
 ┌──────────────────────────────────────────────────────────────────────┴─────────────┐
 │ Java shell (apps/manager): creates WebViews, moves them around, carries messages    │
 │        │                                                                           │
 │        ▼                                                                           │
 │ Rust host (runtime/host): decides what's allowed, tracks deadlines, caches data    │
 └────────────────────────────────────────────────────────────────────────────────────┘
```

- **The Java shell** handles Android plumbing. It creates the WebViews, shows or hides them, and passes message strings along without reading them.
- **The Rust host** makes the decisions. It checks whether a message is allowed, whether it's about the current page, and whether it ran out of time. It also caches the last data each screen saw.
- **The page agent** is a script that Moksha injects into every website page before the website's own scripts run. It's generic platform code in [hacklet/packages/hacklet/src/sdk/page/](https://github.com/nirvanacp/hacklet/blob/hacklet-v0.0.6/packages/hacklet/src/sdk/page/agent.ts).
- **The page module** is the applet's site-specific code, bundled into the same injected script. It knows where things are in the page and which buttons to click. For Hacker News it's [page/module.ts](https://github.com/nirvana-applets/hacker-news/blob/develop/src/page/module.ts).

The platform code never contains a CSS selector for any website. All knowledge of a particular website lives in the applet.

Messages travel through a bridge object, `window.__hackletBridge`, which the shell installs in each WebView. In a website page, the page agent takes the bridge and then deletes it from `window`. The website's own scripts therefore can't send messages pretending to be the agent.

## Reading: how the UI gets filled with data

Here's how the Hacker News front page becomes the applet's story list.

1. **The website loads in the hidden window.** The page agent starts and sends `hello`. The host replies `bound` and gives this page a generation number. The generation goes up by one every time the website window loads a new page.
2. **The page module reads the page.** Its `start` function reads the page's HTML and publishes the result under a name, which the code calls a feed. The front page's stories are published as `page.feed("stories", key).publish(records)` ([hn.ts:92](https://github.com/nirvana-applets/hacker-news/blob/develop/src/page/hn.ts)). A record is plain JSON such as `{ title, points, link }`.
3. **The UI screen subscribes.** The feed screen calls `useFeed("stories", key)` ([feed.tsx:98](https://github.com/nirvana-applets/hacker-news/blob/develop/src/screens/feed.tsx)). The client sends `watch.subscribe` to the host once. The host opens the watch in the current page, and opens it again automatically in every later page that context loads.
4. **The data streams back.** The agent first sends a full snapshot. After that it sends patches that contain only the records that changed, for example a story whose points went from 128 to 129. The agent groups changes and sends them after 150 ms without further changes, or at least once per second. The host stamps each message with the generation and forwards it to the UI, and React re-renders.
5. **The host caches the last value.** It keeps the last value of each watch ([store.rs](runtime/host/src/store.rs)). When the user comes back to a screen, it shows the cached data straight away, marked as cached, and replaces it with live data when the page reads it. Websites often render after the first read, so an empty read doesn't erase good cached data for 15 seconds.

There are two ways to describe what to read:

- a JSON description, such as "every `tr.athing` row, keyed by its `id` attribute, with the title taken from `.titleline > a`" (see Read specifications in [protocol.md](https://github.com/nirvanacp/hacklet/blob/hacklet-v0.0.6/factory/applets/guides/protocol.md));
- code in the page module, called readers and feeds.

Screens are meant to use feeds. The JSON form is for small, one-off checks.

Only those JSON values leave the website page. Cookies, account tokens and the page's own scripts stay inside it.

## Writing: how a tap in the UI changes the website

Here's what happens when the user taps upvote on a story.

1. **The UI asks for a command.** The client sends `page.call` with `op: "invoke"`, `command: "setVoted"`, the story id, `voted: true`, the signed-in account name, and the generation the UI last saw.
2. **The host checks the request.** If the website window has loaded a new page since then, the generation doesn't match and the call fails with `CONTEXT_REPLACED`, so a click never lands on the wrong page. The host also limits inputs to a burst of 20, then one per second, and starts a deadline. Then it forwards the call to the page agent.
3. **The page module returns a plan.** First, `allowCommand` checks that the page's signed-in account matches the one the UI named. Then `setVoted` ([read.ts:283](https://github.com/nirvana-applets/hacker-news/blob/develop/src/adapter/read.ts)) inspects the page. If the story already shows as voted, it returns `{ satisfied: true }` and nothing is clicked. Otherwise it returns `{ steps: [click on #up_<id>], until: page shows voted }`. Commands never click anything themselves. They describe the clicks, and the agent performs them.
4. **The agent performs the steps.** It checks that the target is visible, enabled and not covered, then clicks it. By default the click is a JavaScript event. Some websites ignore JavaScript-generated events, so an applet can ask for trusted input instead. The agent then sends the click to the Java shell, which injects real Android touch events into the hidden WebView ([Input.java](apps/manager/src/main/java/computer/nirvana/moksha/Input.java)).
5. **The agent reports what happened.** It waits for the `until` condition and answers with one of four outcomes:
   - `observed`: it worked.
   - `failed`: nothing happened.
   - `unknown`: the click reached the page, but nothing proves it worked.
   - `cancelled`: the call stopped before any input.

   The UI must show `unknown` honestly, not as a success.
6. **The UI updates.** The stories watch notices the vote arrow change in the page and sends a patch, so the UI's count updates.

Hacker News's vote link contains the account's secret vote token. Because the agent clicks the site's own link, that token never leaves the page.

The same approach covers filling forms, typing, scrolling and "load more". A search is simpler: the UI navigates the website window to the search results URL and reads that page.

## When the applet has no screen for a page

Each applet has a route table, a list of URL patterns mapped to screens ([routes.ts](https://github.com/nirvana-applets/hacker-news/blob/develop/src/routes.ts)). When the website window navigates, the router matches the URL:

- If a screen matches, the UI shows it.
- If no screen matches, the shell reveals the website itself. It moves the hidden WebView in front, under a bar with a Done button.

It's the same WebView and the same session, so sign-in and history carry over. Login, payments and CAPTCHAs always stay on the website this way.

## The applet's own data

Folders, notes and saved lists don't belong to the website. The UI stores them through Moksha's storage, or through a servelet: a small Go backend compiled to WebAssembly that runs on the phone with its own SQLite database. Page agents can't reach storage or servelets. Only the UI can.

## What matters to the project lead

- **Everything carries a version stamp.** Generations, views (page changes within one loaded document) and sequence numbers let the host and client drop stale answers. Applets don't need their own checks for late replies.
- **Website changes break applets, not the platform.** Readers depend on each site's HTML. When a site changes its markup, the applet's adapter breaks, and fixing it is applet work.
- **Security limits are deliberate:**
  - Password fields are never read, and selectors that test the `value` attribute are banned.
  - Applet code never fills in credentials.
  - File picking, sharing and downloads need a real user tap within the last 3 seconds.
  - A hidden website can't show dialogs or open other apps.
- **Hidden websites cost battery.** The host sets each hidden page to `awake`, `running` or `resting`. It stops image downloads in hidden pages. At most three applets stay live at once.
- **Compatibility is strict.** If the UI or page agent uses a different protocol number than the installed app, the host refuses it. An outdated applet shows "Needs update" instead of opening.

The full message reference is the [protocol guide](https://github.com/nirvanacp/hacklet/blob/hacklet-v0.0.6/factory/applets/guides/protocol.md). The [interactions guide](https://github.com/nirvanacp/hacklet/blob/hacklet-v0.0.6/factory/applets/guides/interactions.md) and the [page modules guide](https://github.com/nirvanacp/hacklet/blob/hacklet-v0.0.6/factory/applets/guides/page-modules.md) cover writes and reads from an applet builder's side.

## Next topics

1. A page change in detail, step by step, including Back.
2. How a write survives an app restart, using the write journal and the `unknown` outcome.
3. How an applet is built, packaged and installed.
