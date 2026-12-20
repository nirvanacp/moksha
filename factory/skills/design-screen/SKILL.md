---
name: design-screen
description: Build a screen or revise its appearance. Excludes changing write semantics.
---

# Build a screen or revise its appearance

Inputs include screen goal, density preference and supported states.

1. Sketch the primary action, content order and spacing. Use the selected stack's local state for gestures.
2. Implement state variants and restoration. Compare light, dark, large text, narrow width and keyboard screenshots. Check traversal order.
3. Run `moksha applet check .`. Resolve failures before reporting success. A passing command covers only its own checks.

Consult [design](../../common/design.md), [navigation](../../common/navigation.md), [performance](../../common/performance.md) as needed.

Return state matrix, visual checks and unresolved accessibility issues.
