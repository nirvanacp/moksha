# Example

A Hacklet applet over https://example\.com, kept in the Moksha repository as the reference for a new applet: it is what `hacklet applet create` writes, unchanged. Start a real applet with `create` in its own repository, not from a copy of this folder. The current state is in [.specs/current.md](.specs/current.md).

## Build

From the Moksha root, against the framework submodule:

```sh
npm run check:example
```

It installs the framework from `hacklet/` into this folder, writes the guidance kit into `hacklet/` here (ignored), then checks and builds the applet into `dist/`. To try it on a phone:

```sh
npx hacklet applet dev install . --device <serial> --application computer.nirvana.moksha.dev
```

Setup is described in [hacklet/factory/applets/guides/getting-started.md](hacklet/factory/applets/guides/getting-started.md).
