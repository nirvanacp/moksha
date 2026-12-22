# Build with Moksha

Choose [Kotlin](applet/kotlin/), [Java](applet/java/), [React Native](applet/react-native/) or [Flutter](applet/flutter/) for the Android screen. Use the [page SDK](applet/page/) for website interactions and the [Go SDK](servelet/go/) for optional local services.

## Local builds

Run `npm run build:local` after editing the JavaScript packages. This builds the CLI, checks generated contracts and records package hashes in target/local/manifest.json.

When you build an applet with the workspace CLI, it runs exportEmbeddedSdk or exportSharedSdk in the Android Gradle project. These tasks build the requested Android libraries into target/local/android. The CLI stages them under .moksha/sdk/android inside the applet. The generated Gradle settings resolve computer.nirvana.moksha exclusively there. Other groups still use their configured repositories.

A local build can therefore use a change before publication. Rebuild the applet to pick up the change. An installed APK retains the libraries it was built with.

See [examples](../examples/) for runnable commands and [build instructions](../CONTRIBUTING.md#build-a-native-android-applet) for Lite signing requirements.
