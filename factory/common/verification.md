# Verify the journey

**QA-01** Verify kit identity, check the project and build from local sources. Use the stack page for dependencies. Run `moksha applet check .` and `moksha applet build .` from an applet. For a servelet use `moksha servelet check .` in its own directory. A build does not verify behavior.

Run the selected target on the assigned emulator following [local distribution](distribution.md). Use synthetic fixtures for writes. Check launch, populate, refresh, empty, stale, offline, denied, account switch, foreground return, rotation, process restoration and Back. Trigger a duplicate gesture, slow response and changed document. Inspect the website fallback, receipt outcome and accessibility. Verify cleanup and repeat the primary journey after a fresh launch.

Record the exact command, build identity, expected and observed result, redacted evidence and remaining gaps. Distinguish a mock, a real public read and a live change. Never claim an unrun check. See [records](records.md).
