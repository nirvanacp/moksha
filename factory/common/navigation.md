# Navigation and website handoff

**NAV-01** Map each supported destination to a declared screen. Parse parameters as untrusted values. Match scheme, exact origin, path segments, allowed query keys and owning context before interception. Show the live site for unsupported routes, auth and challenges. Preserve the same browser session on return. Opening another app requires an explicit gesture and destination validation.

Keep one authority for history. Back dismisses a transient surface first, then steps through the visible website or applet history, then exits at the root. Restore only explicitly safe screens. Preserve list key and offset across detail navigation. Reject stale navigation acknowledgements. Verify redirects, in-page history, unknown links and rotation while a draft is open.
