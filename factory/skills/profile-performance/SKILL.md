---
name: profile-performance
description: Investigate latency or scrolling. Excludes feature design without a performance symptom.
---

# Investigate latency or scrolling

Inputs include journey, device and comparison build.

1. Repeat cold, warm and cached runs with diagnostics off. Record first useful content and input latency.
2. Trace a slow run separately. Change one contributor and repeat with the same data and device. Check for stale results and dropped interactions.
3. Run `moksha applet check .`. Build with `moksha applet build .` and verify on the assigned emulator. Repeat the same gesture and compare input-to-paint and slow frames in the paired traces.

Consult [performance](../../common/performance.md), [data](../../common/data.md), [debug](../../common/debug.md) as needed.

Return run count, timings, frame evidence and tradeoffs.
