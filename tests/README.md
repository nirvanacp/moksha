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
