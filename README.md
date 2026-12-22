# Moksha

Build Android apps that use an existing website through its browser interface. Design the screen in Kotlin, Java, Flutter or React Native. Write a page adapter in JavaScript or TypeScript to read the site and carry out actions. Users can reveal the original website for sign-in or a page the applet leaves unchanged.

## Choose a build

- **Standalone** includes its renderer. Install the applet APK and launch it directly.
- **Lite** uses the renderer in the Moksha app. Install Moksha and the Lite APK. Open the applet and review the access request. Revoke access in Moksha under Settings, then Runtime. A small Moksha badge marks the Lite icon. You can hide the badge for each applet there.

Both versions keep the browser and private data in the applet. They have different Android package IDs. Installing both creates two independent profiles. They do not share logins, bookmarks or drafts.

Moksha also supports Git accounts, repository views and local settings. The manager keeps archived records separate from installed apps. See [using Moksha](docs/using-moksha.md) for sign-in, consent and launcher settings.

## Build an applet

Start with [the workspace setup](CONTRIBUTING.md#set-up-the-workspace) and [the native applet guide](CONTRIBUTING.md#build-a-native-android-applet). The [build guide](docs/building.md) covers APKs and releases. The workspace builds local SDKs. For published packages and registry verification see [the SDK guide](sdk/README.md).

## Explore the source

Read [how a page becomes a native screen](HOWITWORKS.md) or [generate a working example](examples/). The [SDKs](sdk/) are organized by what you build. The [runtime](runtime/) implements sessions and services. The Moksha app lives under [apps](apps/). Gradle configuration stays in [android](android/). The [CLI](cli/) and [Factory](factory/) create and check projects.
