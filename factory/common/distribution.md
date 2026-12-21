# Local installation

**DIST-01** Use Node 24.15.0 and the project's matching local SDK and CLI. Set MOKSHA_HOME to the SDK workspace when resolving local builds. Run `moksha doctor` there. Obtain rebuilt local artifacts if stale. Keep installed versions aligned with kit.json. Use an empty destination for generation. Retain the local tarballs and Gradle repository required for builds. Publishing is a separate decision.

For a hosted applet use `moksha applet dev install . --device "$SERIAL" --application computer.nirvana.moksha.dev` and the matching status command. Verify the Dev manager identity first. A hosted bundle belongs in the manager.

For embedded targets run `moksha applet build . --json`. Check the returned applicationId and APK manifest against the expected standalone Dev ID, including the .dev suffix. Use the device tools approved by the project to install that APK on the assigned serial. It has its own storage and login. Editing a page or manifest requires another applet build to regenerate bindings and package assets. A direct Gradle invocation may use stale generated data. Recreate a clean scaffold to refresh vendored SDK code after an SDK change.

Apply [device safety](safety.md) before each operation. Never change a signing key or erase an existing installation to resolve a conflict.

For an embedded app with a Go service follow [the Android asset contract](../servelets/service.md). Rebuild the service before packaging and verify a write and read across session restart.
