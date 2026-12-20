---
name: customize-applet
description: Change an existing applet to match a preference. Excludes new scaffolds or kit upgrades.
---

# Change an existing applet to match a preference

Inputs include requested delta, current spec and preserved journeys.

1. Reproduce the existing behavior. Identify the smallest affected layer and capture a baseline.
2. Change only the selected layer. Compare the result against the request and rerun adjacent flows, including Back and denied access.
3. Run `moksha applet check .`. Resolve failures before reporting success. A passing command covers only its own checks.

Consult [records](../../common/records.md), [design](../../common/design.md), [verification](../../common/verification.md) as needed.

Return before and after, retained behavior and checks.
