---
name: debug-run
description: Diagnose a failure with a consented trace. Excludes normal analytics or unattended uploads.
---

# Diagnose a failure with a consented trace

Inputs include reproduction, target and user consent.

1. Start a scoped debug run and reproduce once with synthetic data. Stop collection before reviewing.
2. Inspect the local report and correlate the failed stage to the visible state. Check for leaks and delete unwanted copies.
3. Run `moksha applet check .`. Resolve failures before reporting success. A passing command covers only its own checks.

Consult [debug](../../common/debug.md), [actions](../../common/actions.md) as needed.

Return redacted timeline, diagnosis and retest.
