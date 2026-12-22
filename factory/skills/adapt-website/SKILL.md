---
name: adapt-website
description: Extract or normalize website state. Excludes visual styling or server code.
---

# Extract or normalize website state

Inputs include approved page, fixtures and required fields.

1. Inspect loading, ready, signed-out and changed documents. Choose stable keys and the smallest projection.
2. Implement a bounded reader. Replay fixtures for absence, duplicates and an account switch. Verify retirement of the old observation and replace the document during a pending account check.
3. Run `moksha applet check .`. Resolve failures before reporting success. A passing command covers only its own checks.

Consult [discovery](../../common/discovery.md), [adapter](../../common/adapter.md), [data](../../common/data.md) as needed.

Return field map, bounds and fixture outcomes.
