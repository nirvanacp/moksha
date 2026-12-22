# Moksha

Build Android apps that use an existing website through its browser interface. Design the screen in Kotlin, Java, Flutter or React Native. Write a page adapter in JavaScript or TypeScript to read the site and carry out actions. Users can reveal the original website for sign-in or a page the applet leaves unchanged.

## Choose a build

- **Standalone** includes its renderer. Install the applet APK and launch it directly.
- **Lite** shares a renderer service. Install the matching Moksha Runtime APK and the Lite APK. Open the applet and review the access request. Revoke access in Runtime.

Both versions keep the browser and private data in the applet. They have different Android package IDs. Installing both creates two independent profiles. They do not share logins, bookmarks or drafts.

The optional Moksha manager supports Git accounts, repository views and local settings. Older hosted bundles no longer run. The manager keeps existing records separate from native installations.

## Build an applet

Start with [the workspace setup](CONTRIBUTING.md#set-up-the-workspace) and [the native applet guide](CONTRIBUTING.md#build-a-native-android-applet). The [build guide](docs/building.md) covers APKs and releases. SDKs come from this checkout. No npm publication is required.
