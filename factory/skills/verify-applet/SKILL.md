---
name: verify-applet
description: Qualify a completed journey. Excludes publishing or production changes.
---

# Qualify a completed journey

Inputs include build identity, acceptance cases and assigned emulator.

1. Verify the kit and build. Confirm the intended package before installing.
2. Run the journey and recovery matrix. Inspect accessibility and performance. Clean up temporary installs under the owner's rules.
3. Run `moksha applet check .`. Resolve failures before reporting success. A passing command covers only its own checks.

Consult [verification](../../common/verification.md), [distribution](../../common/distribution.md), [performance](../../common/performance.md) as needed.

Return pass, fail or untested per case with redacted evidence.
