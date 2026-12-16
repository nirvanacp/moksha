# AGENTS.md

This folder is a Hacklet workspace. It is not a repository: each folder in it is its own repository, or holds repositories, with its own remote, history and instructions.

| Folder | Repository | What it is |
| --- | --- | --- |
| `runtime/` | `nirvanacp/runtime` | Everything that runs applets on a device: today the Moksha Android app, its Rust host and the APK build |
| `hacklet/` | `nirvanacp/hacklet` | The framework applets and servelets are built with: packages, tools, the Go servelet library and the builder guidance |
| `applets/` | none, a plain folder | Applet repositories at any depth, such as `nirvana-applets/hacker-news`; a servelet lives in its applet's repository under `servelets/<id>/` |
| `.developer/` | private | The maintainer workspace, present only for maintainers |

Before any task, read [runtime/AGENTS.md](runtime/AGENTS.md). It holds the rules for every repository of this workspace: layers, branches, commits, worktrees, devices and versions. Then read the instructions of the layer the task belongs to, which it names: `hacklet/factory/applets/AGENTS.md` for applet work, `hacklet/factory/servelets/AGENTS.md` for servelet work, and `.developer/AGENTS.md` for platform work when that file exists. Each repository's own `AGENTS.md` adds to these for its files.

This file is a copy of `runtime/workspace/AGENTS.md`. Change it there; never commit it here, because this folder is not a repository.
