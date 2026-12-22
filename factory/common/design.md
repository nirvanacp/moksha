# Design a usable screen

**UI-01** Start from the primary task and choose a reading order, type scale and density. For example, try a 20 sp heading, 16 sp body, 14 sp secondary text and spacing in 4 dp increments on Android. Adjust for the product, script and reading distance. Reserve thumbnails at their final aspect ratio. Align text baselines and keep metadata quieter than primary actions. Preserve the existing product's identity when customizing.

**UI-02** Give each control a clear name, role and state. Target at least 48 by 48 dp for Android touch areas. Aim for contrast of 4.5 to 1 for normal text and 3 to 1 for large text and controls. Pair color with a visible cue. Test light and dark, 200% text, right-to-left layout, keyboard focus and TalkBack order. Place content inside safe insets and let focused fields scroll above the keyboard. Keep the Back path and primary action reachable on a narrow screen.

**UI-03** Show structure immediately. Match a loading placeholder to the expected layout and hide decorative skeletons from accessibility. Replace it with actual content, an informative empty state, or a recovery action. Distinguish stale, offline, signed-out, denied and failed states. Label uncertain writes separately. Preserve focus and scroll anchors on refresh. Supply pressed and disabled feedback, respect reduced motion, and avoid repeated animations while idle.

Review a screenshot of each state with synthetic content. Compare long strings, missing images, a dense list and one row. Check that titles wrap, controls never overlap and each action gives feedback before a slow browser response.
