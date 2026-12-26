# Integration checks

This folder holds checks that span several components. Unit tests stay beside the code they cover, such as `sdk/page/test/` and `cli/moksha/test/`.

| Folder | What it holds |
| --- | --- |
| `android/embedded/` | An Android project that tests the SDKs and the embedded renderer on a device. |
| `android/provider/` | A service app and a client app that test the connection between a Lite app and its renderer. |
| `fixtures/layouts.json` | Folder layouts that the Rust and JavaScript code must both resolve in the same way. |

The two Android projects have their own Gradle settings. The main build in `android/` does not include them.

## Run them

Use the driver from the repository root. Set `ANDROID_HOME` and pass a disposable emulator.

```sh
npm run verify:android -- --suite embedded --device "$serial" --application computer.nirvana.moksha.dev
```

An unknown suite name prints the available suites. See [the contributing guide](../CONTRIBUTING.md#testing-on-a-device) for which suites a change needs.

## WebView exits during emulator startup

If the emulator logs `EGL_BAD_CONFIG: no ES 3.1 support` followed by a Chromium failure in `gl_version_info.cc`, check the graphics backend. A launcher can override the virtual device's graphics setting with `-gpu host`.

For a manual run, shut down only your assigned emulator. Set `avd` to its name and `port` to its free console port. Start it with software rendering and attach the device viewer after boot.

```sh
"$ANDROID_HOME/emulator/emulator" -avd "$avd" -port "$port" -gpu swiftshader -no-snapshot
```

In another terminal, use the same port to check the active renderer.

```sh
adb -s "emulator-$port" shell dumpsys SurfaceFlinger | grep 'GLES:'
```

On the affected API 37 image, SwiftShader exposes OpenGL ES 3.1. Repeat the launch with the same Dev APK and check that the app stays open. Use this setup for functional checks only. Software rendering changes frame timings.
