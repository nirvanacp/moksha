# Applet workspaces

Place independent native applet repositories under `<owner>/<repository>` and shared services under `servelets/`. A clean platform checkout needs no applet repository. The old example contains historical records only.

## Finding an applet

Look under the current Moksha checkout's `applets/<owner>/<repository>/` directory. Run `node tools/workspace.mjs applets` and match `moksha.json` by `appletId`. Verify the Git root and read the owner's instructions and selected MStack kit. For a linked checkout, create the applet's own Git worktree inside that checkout's `applets/<owner>/<repository>/`. Never copy or symlink a working tree. If the ID is missing, report it and check the intended checkout. Do not silently use the main checkout. Check applet-local servelets and `applets/servelets/` separately.
