# Build an applet with Moksha

Start in the project that owns the applet. Read its instructions, current specification and this kit's kit.json. Compare the listed SDK with the installed local package and check the target against the foreground code. If either differs, export the matching kit into an empty directory and use that version. Keep product decisions outside generated files.

Read [safety](common/safety.md), then use the task table in kit.json to open one skill. For a screen or adapter, use the [applet entry](applets/AGENTS.md) and the single stack page named by the index. For server work start at the [servelet entry](servelets/AGENTS.md). Open topics linked from the chosen skill only as needed. Treat a mixed change as separate tasks with separate checks.

The project specification controls product choices. The installed contract and build checks determine which operations are available. A sample illustrates one choice. If an example conflicts with the installed contract, record the mismatch and use the supported path. Run commands from the project directory unless a command names a new destination. Use the local `moksha` executable or substitute `node "$MOKSHA_HOME/packages/cli/bin/moksha.mjs"` for it. No registry release is required.
