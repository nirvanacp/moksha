# Moksha

Moksha is an Android app that runs **applets**: phone apps you build on top of websites you already use, without the website's API or source code.

An applet draws its own screens. Underneath, Moksha keeps the real website open in a hidden WebView, signed in as you. The applet reads the website's pages into small JSON records and acts on them by clicking and filling the website's own controls. A page the applet doesn't redesign shows up as the website itself, in the same session and history, so nothing the website can do is lost.

Applets are built with [Hacklet](https://github.com/nirvanacp/hacklet), usually by a coding agent working from a plain request such as "a Hacker News app with a saved library and categories".

Moksha is an alpha. It runs five example applets today. Expect breaking changes until the first stable release.

## Why it exists

Plenty of websites are awkward on a phone, and you can't write your own app for a website you don't own because you can't reach its server API. You can still open its pages in a browser, signed in, with your data on screen. A person can read that data and press those buttons, and Moksha lets your code do the same thing, then draws your screens over the result.

The split of responsibility is the core idea:

- **The website keeps** its sign-in, cookies, server rules and history.
- **The applet owns** the screens, any extra data (categories for bookmarks, reminders on emails) and the rules you asked for.

## How it works

```
┌─────────────────────────────────────────────────────────┐
│ Applet UI: your web app, in any framework               │  visible
│ screens, application rules, stored records              │
└──────────────┬──────────────────────────────────────────┘
               │ watches, inputs, navigation  (hacklet/sdk)
┌──────────────▼──────────────────────────────────────────┐
│ Moksha                                                  │
│ Rust host: routes every message, deadlines, limits,     │
│            storage, services                            │
│ Java shell: windows, WebViews, Back, menus, downloads   │
└──────┬─────────────────────┬───────────────────┬────────┘
       │                     │                   │
┌──────▼───────┐     ┌───────▼──────┐     ┌──────▼───────┐
│ Context      │     │ Context      │     │ Servelet     │
│ real website │ ... │ real website │     │ Go + SQLite  │
│ + page agent │     │ + page agent │     │ (WebAssembly)│
└──────────────┘     └──────────────┘     └──────────────┘
```

- A **context** is one live website session, a WebView (or GeckoView) with its own history and your cookies. An applet declares one or more. A context stays hidden while the applet shows its own screen and appears in place when it doesn't.
- The **page agent** runs inside every page on the applet's declared origins, before the website's scripts. It turns the page into keyed records and runs inputs (click, fill, submit). It refuses password, one-time-code and payment fields.
- The **applet UI** is a web app in its own WebView. For each page it decides whether to show its own screen or the website.
- The **host** is a Rust core that every message passes through. It treats each page load as a new document, so a reply from a page the user already left is dropped. It owns storage, deadlines and limits.
- The **shell** is the Android app in Java: windows, WebViews, the Moksha menu, Back, downloads, uploads, permissions and notifications.
- A **servelet** is an applet's optional backend, a Go service with a SQLite database compiled to WebAssembly and run on the phone. Nothing to host.

Website HTML never reaches the applet UI, only the records a reader extracted. The website's scripts never see Moksha's message channel.

## The repositories

Moksha is developed as one workspace made of several git repositories:

| Repository | Where it sits in a clone | What it holds |
| --- | --- | --- |
| [nirvanacp/moksha](https://github.com/nirvanacp/moksha) | the root | This repository: the Java shell (`android/app`), the Rust host and servelet runtime (`crates/`), the JNI binding (`android/native`), the APK build and the workspace tooling (`tools/`) |
| [nirvanacp/hacklet](https://github.com/nirvanacp/hacklet) | `hacklet/`, a git submodule | The framework: the `hacklet` npm package (SDK, contracts, `hacklet applet` and `hacklet servelet` commands), the Go servelet library and the instructions coding agents follow to build applets |
| Applet repositories, such as [nirvana-applets/hacker-news](https://github.com/nirvana-applets/hacker-news) | `applets/<owner>/<repository>/`, untracked | One or more applets each, with their servelets. Moksha bundles some of them into the APK |

`applets/example.com/` is the reference applet, tracked here. It is what `hacklet applet create` writes and CI checks it on every pull request.

## Where to go next

| You want to | Read |
| --- | --- |
| Build an applet | The [Hacklet quick start](https://github.com/nirvanacp/hacklet#quick-start). You need the Moksha Dev APK, not this repository |
| Install the app or test applets | [docs/using-moksha.md](docs/using-moksha.md): which APK, development installs, website engines, servelet rules and limits |
| Work on Moksha or Hacklet itself | [CONTRIBUTING.md](CONTRIBUTING.md): set up the workspace, find your way around the code, run the checks |
| Build the APK, sign it or cut a release | [docs/building.md](docs/building.md) |

## Example applets

| Applet | Website | What it adds |
| --- | --- | --- |
| [Hacker News](https://github.com/nirvana-applets/hacker-news) | news.ycombinator.com | Home, Search, Post, Saved and Me tabs, with a Saved library and categories stored in a servelet |
| [X](https://github.com/nirvana-applets/xlet) | x.com | Home, Explore, Notifications, Saved and Profile, a photo composer, and a private Categories library in a servelet |
| [Instagram](https://github.com/nirvana-applets/instagram) | instagram.com | Feed, stories tray, posts, comments, profiles, Explore, search, notifications and messages |
| [Spotify](https://github.com/nirvana-applets/spotify) | open.spotify.com | A native player frame over the web player: tabs, mini-player, Now Playing, albums, playlists, artists and search. In progress |
| [Discord](https://github.com/nirvana-applets/discord) | discord.com | Direct messages, servers, channels and chat in a phone UI over the signed-in Discord session |

## Download

Get the APKs from the [releases page](https://github.com/nirvanacp/moksha/releases). `moksha-<version>.apk` is the app. `moksha-<version>-developer.apk` is Moksha Dev, which installs beside it and accepts applets from your computer. Moksha runs on Android 8.0 (API 26) and later. [docs/using-moksha.md](docs/using-moksha.md#installing) explains every file on a release and how to verify it.

## Status

Works today, on Android emulators and a physical Samsung phone:

- the runtime: manifest schema 6, bundle format 3, document protocol 3, page control API 1;
- one or more website contexts per applet, on WebView or GeckoView;
- applet storage, HTTPS services with pinned certificates, and servelets on the phone;
- installing applets from GitHub releases or bundle files, with review and updates;
- browser features inside applets: downloads, file uploads, popups, HTTP authentication and permission prompts;
- release workflows for the signed app, Moksha Dev and the `hacklet` npm package.

Not done yet: publisher signing for applets, applet UIs in React Native or native Kotlin, servelets in JavaScript or in the cloud, and iOS.

## Licence

MIT, see [LICENSE](LICENSE).
