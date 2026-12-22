---
name: verify-applet
description: Qualify a completed journey. Excludes publishing or production changes.
---

# Qualify a completed journey

Inputs include build identity, acceptance cases and assigned emulator.

1. Verify the kit and build. Confirm the intended package before installing.
2. Follow the [journey and visual review](../../common/verification.md). Check performance. Clean up temporary installs under the owner's rules.
3. Run `moksha applet check .`. Resolve failures before reporting success. A passing command covers only its own checks.

Consult [distribution](../../common/distribution.md), [performance](../../common/performance.md) as needed.

Return pass, fail or untested per case with redacted evidence.
