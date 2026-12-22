---
name: design-screen
description: Build a screen or revise its appearance. Excludes changing write semantics.
---

# Build a screen or revise its appearance

Inputs include screen goal, density preference and supported states.

1. Sketch the main task. Choose or extend the [shared controls](../../common/design.md) on the selected stack.
2. Build the real row and its state variants. Implement [navigation and return](../../common/navigation.md). Keep [gestures local](../../common/performance.md).
3. Run `moksha applet check .` and `moksha applet build .`. Follow the [visual review](../../common/verification.md) on the assigned emulator.

Return the states inspected, defects fixed and remaining gaps.
