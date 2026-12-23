# Keep input independent of the browser

**PERF-01** Paint a useful shell first. Read only what is visible plus a small measured prefetch range. Keep gestures, selection, typing and animation local. Coalesce DOM changes and apply bounded immutable snapshots. Return delivery credit after committing the update. Stop observing off-screen work, cancel obsolete reads and release listeners on disposal. Reject late results by session and generation. Avoid re-rendering the entire list for one row. Move large decodes and repeated field scans off the UI thread so they cannot stall the first frame of a page change.

**PERF-02** Measure the same synthetic journey before and after one change. Record build variant, device, refresh rate, dataset size, network condition and sample count. Include cold start, warm return, first usable rows, input to paint, slow frames, idle redraws, memory and sustained scrolling. Separate UI latency from website completion. Report median and p95 with raw counts and identify cold samples separately. Use small sets only for smoke checks.

When [phone testing](safety.md) is explicitly authorized, measure cold start on the phone. Name the build you measured. An unoptimized developer build can start much more slowly than a release build.

On Android use a system trace and frame timeline. Measure browser work separately from native frame time. Compare equal runs with diagnostics off and on. Look for UI-thread I/O, repeated full DOM walks, unbounded image decoding, bridge traffic per frame and subscriptions that survive navigation. Retest the same path after the fix. See [reporting](debug.md) and [acceptance](verification.md).
