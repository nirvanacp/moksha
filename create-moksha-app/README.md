# create-moksha-app

Create an Android app with your own screen on top of a website, built with [Moksha](https://github.com/nirvanacp/moksha).

```sh
npm create moksha-app@latest
```

`npx create-moksha-app@latest` does the same. pnpm, Yarn and Bun work too, for example `pnpm create moksha-app`.

It asks where to put the project, what the app is called, which website it is built on, which stack to use and how the app should run. Press Enter to take each default. The result is a working app with its own screen, connected to [example.com](https://example.com) and ready for you to change.

| Question | Choices |
| --- | --- |
| Stack | **Java** with Android Views, Kotlin with Compose, React Native, Flutter |
| How it runs | **Standalone** works on its own. Lite is smaller and needs the Moksha app on the same device. |

## Requirements

- Node.js 24.15 or later
- JDK 17
- Android SDK 37, with `ANDROID_HOME` set to its directory
- For Flutter, the `flutter` command. For React Native, NDK 28.2.13676358 and CMake 3.22.1.

The command tells you if the JDK, `ANDROID_HOME`, `adb` or Flutter is missing.

## Without questions

Options answer the questions in advance. `--yes` takes the default for the rest.

```sh
npx create-moksha-app@latest my-app --stack kotlin --build standalone --yes
npm create moksha-app@latest my-app -- --stack kotlin --build standalone --yes
```

npm needs the extra `--` before options. Run `npx create-moksha-app@latest --help` for the full list.
