# Verify the journey

**QA-01** Verify kit identity, check the project and build from local sources. Use the stack page for dependencies. Run `moksha applet check .` and `moksha applet build .` from an applet. For a servelet use `moksha servelet check .` in its own directory. A build does not verify behavior.

Run the selected target on the assigned emulator following [local distribution](distribution.md). Confirm the Dev applet is in front before each input sequence. Use synthetic fixtures for writes. Check launch, foreground return, rotation with a draft, process restoration and an account switch during a read. Trigger a duplicate gesture, slow reply and changed document. Check the receipt and recovery. Try unknown routes and in-page history. Repeat the primary journey after a fresh launch.

## Look at the result

**QA-02** Review every changed screen on the emulator. Use synthetic content and inspect the screenshots yourself.

1. Capture loading, empty, one row, full, failure and offline in each theme. Compare loading and populated images side by side for shifting text, images and dividers. Check contrast on dark backgrounds. Include signed-in variants and denied access.
2. Repeat at narrow width with 200% text, long labels, missing images and right-to-left layout. Open the keyboard. Follow focus with a keyboard and TalkBack. Check that actions remain reachable and each control is announced once.
3. Watch the transition and press feedback at normal speed and with animations off. Scroll, open a detail, go Back and refresh. Check the same row and offset. Reselect the active tab. Try tap, long press and swipe on nested controls and stale results. Exercise Undo and check the crash log.
4. Test [website handoff](navigation.md) with a slow page, a redirect, an outside link and a file offer. Cancel during loading. Check Close and system Back separately after following links. Confirm the originating screen returns, private content stays hidden until verified and no cancelled page opens later.

Fix defects and repeat affected steps. Verify cleanup. Record the exact command, build identity, expected and observed result, redacted evidence and remaining gaps. Distinguish a mock, a real public read and a live change. Never claim an unrun check. See [records](records.md).
