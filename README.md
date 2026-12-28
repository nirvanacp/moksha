# Moksha

**Build Android apps with your own interface and an existing website's backend.**

Moksha is an open-source toolkit for developers who want to change how people use a website on Android. You design the screens in Kotlin, Java, React Native or Flutter. Underneath them, a hidden browser tab loads the real website, runs its JavaScript and keeps the user's signed-in session.

You choose which parts of the page to display and how people interact with them. A small script called a **page adapter** reads the page and sends structured data to your UI. When someone taps a control, the adapter can find the corresponding control on the website. The browser performs the interaction, and the site's own code communicates with its servers.

This lets you build a different interface even when a website has no public API for the task. You can change the layout, simplify navigation or make a workflow more accessible while the website continues to handle authentication, permissions and server-side rules.

[Quick start](#quick-start) · [How it works](#how-it-works) · [SDKs](sdk/README.md) · [Contributing](CONTRIBUTING.md) · [License](LICENSE)

## What you build

A Moksha app, called an *applet* in the SDK, is an Android application with its own name, icon and private storage. You decide how much of the website to customize. You can reveal the original page for sign-in, a verification challenge or a step you haven't built a screen for.

| You write | Moksha provides |
| --- | --- |
| Screens, navigation and accessibility behavior | Android project templates and SDKs for four UI toolkits |
| JavaScript or TypeScript that identifies the page data you need | An embedded browser and subscriptions that deliver changes to your screen |
| Commands that identify the intended interaction and how to confirm it | Browser input, account checks and records of attempted actions |
| Optional on-device logic | Local storage and support for Go modules compiled to WebAssembly with SQLite |

**The website is a dependency.** If it changes its markup, the adapter may need an update. A user can only do what the site permits. Make account changes explicit and check the result before offering a retry.

## How it works

Two things run inside the app. The screen is the interface you build. A browser tab underneath it loads the website. Moksha connects them through a **session**.

```mermaid
flowchart LR
    UI["Android screen"] -->|User command| S["Moksha session"]
    S -->|Structured data| UI
    S -->|Run command| A["Page adapter"]
    A -->|Page updates| S
    subgraph Tab["Browser tab inside the app"]
        A -->|Find controls| P["Website page"]
        P -->|Read current values| A
    end
    P <-->|Website requests and responses| B["Website servers"]
```

1. The page adapter defines a named stream of data called a **feed**. It can publish values as the page loads or fetch them on demand.
2. The screen subscribes to the feed. For example, the first subscription to an article ID can start a load for that article. Other subscribers to the same key share the load and receive updates.
3. When the user taps a control, the screen sends a command. The adapter finds the matching control and the browser performs the interaction.
4. The website sends its own request to its servers. The adapter reads the page again to learn the outcome.

A site can accept a submission and navigate away before the adapter confirms it. If the result is uncertain, [check the original submission](docs/command-receipts.md) without sending it again. See the [session and page reference](sdk/README.md#website-sessions) for navigation, network responses, attachments and limits.

[Kotlin and Java sessions](sdk/README.md#show-a-page-inside-the-applet) can call a page control to pause a video or read its position. Use controls only for playback. To change pages use [navigation](sdk/README.md#move-within-a-site). Saving a video to a playlist requires a command.

## Quick start

You need Node.js 24.15 or later, JDK 17 and Android SDK 37, with `ANDROID_HOME` set to the SDK directory.

```sh
npm create moksha-app@latest
```

It asks for a folder, a name, a website, a stack and whether to start a Git repository. The generator also fetches [MStack](https://github.com/nirvanacp/mstack) for coding agents. Press Enter through the questions for a Java app that needs nothing else installed, connected to [example.com](https://example.com). Then connect a device or start an emulator, and run `npm start` in the new folder. `npx create-moksha-app@latest` runs the same command. See [create-moksha-app](cli/create-moksha-app/README.md) for options that skip the questions.

### Build from this repository

To use the SDKs in this checkout, install the [toolchain prerequisites](docs/building.md#requirements), including JDK 17 and Android SDK 37. Set `ANDROID_HOME` to the Android SDK directory in your shell. A generated project outside the checkout cannot use the SDK path in this repository's `local.properties`.

Run these commands at the repository root. Choose an unused project directory.

```sh
npm run setup
export MOKSHA_HOME="$PWD"
node cli/moksha/bin/moksha.mjs applet create ../my-app --target kotlin --mode embedded
node cli/moksha/bin/moksha.mjs applet check ../my-app
node cli/moksha/bin/moksha.mjs applet build ../my-app
```

The build prints the path to a development APK and its Android application ID. It does not install the app. For another toolkit, replace `kotlin` with `java`, `react-native` or `flutter`. See [toolkit requirements](CONTRIBUTING.md#build-a-native-android-applet) and [runnable examples](docs/examples.md).

Start with three parts of a generated project.

1. **`moksha.json`** declares the site origins, browser contexts, data and actions the app uses. Outside links open with `openLink` in a separate browser page without the site's session or adapter.
2. **`page.ts`** runs inside the website. Define how to read the page and recognize the result of an interaction.
3. **The screen** subscribes to that data and sends commands in response to user gestures. In Kotlin, start in `src/main/java/applet/`.

## Choose how to distribute the app

| Build | What the user installs | Where the renderer runs |
| --- | --- | --- |
| **Standalone** (default) | Your APK | Inside your app |
| **Lite** | Your APK and the Moksha app | Inside Moksha, after the user grants access |

The renderer processes requests. Your app draws the screen and owns its browser, input, sign-in and files in both builds. Standalone and Lite use the same client API but have separate Android identities. Installing both creates two independent sets of data. Before declaring website routes, check [which parts of a page address Lite shares](runtime/README.md#page-addresses).

Both builds support Android System WebView. The Moksha app supplies optional GeckoView. Choose the [browser in the applet](docs/using-moksha.md#choosing-a-browser).

The `--mode embedded` option above selects the Android project format. Choose the distribution at build time with `--runtime embedded` or `--runtime shared`. See [building and signing](docs/building.md) and [installing and managing access](docs/using-moksha.md).

## Explore the project

| Folder | What it holds |
| --- | --- |
| [`apps/moksha/`](apps/moksha/) | The Moksha app, which runs the renderer for Lite builds |
| [`sdk/`](sdk/README.md) | One folder for each SDK that an app developer uses |
| [`runtime/`](runtime/README.md) | The renderer, browser and service code behind the SDKs |
| [`contracts/`](contracts/README.md) | Message definitions and the types generated from them |
| [`cli/`](cli/moksha/) | The `moksha` command and the `create-moksha-app` generator |
| [`android/`](android/) | The Gradle project that builds every Android module |
| [`tests/`](tests/README.md) | Checks that span several components |
| [`tools/`](tools/) | Build, check, code generation and release scripts for maintainers |
| [`docs/`](docs/) | Guides, screenshots and archived documents |
| [`brand/`](brand/README.md) | The Moksha logo |
| [`applets/`](applets/README.md) | The place to clone independent applet repositories |
| [`mstack/`](https://github.com/nirvanacp/mstack) | Optional guides for building applets |

- [Architecture in 0.8.0](docs/archive/HOWITWORKS.0.8.0.md) follows a read and an action through the source code of that release, including failure recovery.
- [SDK guide](sdk/README.md) explains local builds and published packages. [MStack](https://github.com/nirvanacp/mstack) provides task-specific guides for developers and coding agents.
- [Contributing](CONTRIBUTING.md) covers setup and checks. The [workspace map](.agents/references/workspace.md) identifies the components and their owners.

## License

Moksha is available under the [MIT License](LICENSE). Notices for included components are in [docs/attribution](docs/attribution/framework-source.md) and [android/gradle/licenses](android/gradle/licenses/README.md).
