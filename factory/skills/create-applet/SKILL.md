---
name: create-applet
description: Start a new project. Excludes existing project changes.
---

# Start a new project

Inputs include target, ID, origin and empty path.

1. Choose Kotlin, Java, React Native or Flutter and use --mode embedded. Run the creation command on the selected stack page from the parent directory.
2. Enter the new project. Compare its generated manifest, SDK and kit. Install the stack dependencies and build before replacing sample content. Follow the [applet entry](../../applets/AGENTS.md) for the first screen.
3. Run `moksha applet check .`. Resolve failures before reporting success. A passing command covers only its own checks.

Consult [distribution](../../common/distribution.md), [verification](../../common/verification.md) as needed.

Return path, target, install prerequisites and first build result.
