# create-moksha-app

Create an Android app with your own screen on top of a website, built with [Moksha](https://github.com/nirvanacp/moksha).

```sh
npm create moksha-app@latest
```

`npx create-moksha-app@latest` does the same. pnpm, Yarn and Bun work too, for example `pnpm create moksha-app`.

It asks where to put the project, what the app is called, which website it is built on, which stack to use and whether to start a Git repository. Press Enter to take each default. The result is a working app with its own screen that needs nothing else installed. It is connected to [example.com](https://example.com) and ready for you to change.

| Question | Choices |
| --- | --- |
| Stack | **Java** with Android Views, Kotlin with Compose, React Native, Flutter |
| Git repository | **Yes** starts one and makes the first commit. No leaves the app unversioned. |

## Version control and MStack

The Git question appears whenever Git is installed. Choose **Yes** or pass `--git` to initialize the app repository. The generator adds [MStack](https://github.com/nirvanacp/mstack) as a submodule and commits the starter as `Initial commit` using your Git identity. After cloning the app, run `git submodule update --init -- mstack`.

Choose **No** or pass `--no-git` to leave the app unversioned. The generator clones MStack into an ignored `mstack/` directory. Inside an existing repository No comes first, so that repository can track the app. Yes starts a separate repository inside it. `--yes` takes the same defaults. Without Git, the command creates the app and says that no repository was started.

Start an agent with `AGENTS.md`. It points to `mstack/START.md`. The project root also contains `SPEC.md` for the intended experience and `TODO.md` for the work list. Fetching the guides needs Git and access to GitHub. If setup fails, the command keeps the app and prints recovery steps. You can build without the guides.

## Requirements

- Node.js 24.15 or later
- JDK 17
- Android SDK 37, with `ANDROID_HOME` set to its directory
- For Flutter, the `flutter` command. For React Native, NDK 28.2.13676358 and CMake 3.22.1.

The command tells you if the JDK, `ANDROID_HOME`, `adb` or Flutter is missing.

## Without questions

Options answer the questions in advance. `--yes` takes the default for the rest.

```sh
npx create-moksha-app@latest my-app --stack kotlin --yes
npm create moksha-app@latest my-app -- --stack kotlin --yes
```

npm needs the extra `--` before options. Run `npx create-moksha-app@latest --help` for the full list.
