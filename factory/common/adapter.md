# Read from the live page

**DOM-01** Start at the generated page module and match its exports. Give each declared feed one owning context. Observe the smallest stable parent that captures relevant changes. Attach only after the document is current, run an initial read, then coalesce changes. Tear down old observers, timers and requests on retirement. Never put a second browser in an applet to imitate the runtime.

Separate extraction from display. Normalize whitespace, resolve relative links against the current document and check schemes and origins. Use immutable site keys. Project only requested fields. Bound the first batch, keep a cursor for more and report completion separately. An unrecognized layout returns a recoverable status. Preserve a valid prior result only when the [data policy](data.md) allows it.

Replay a synthetic initial page, a mutation, a missing anchor, a duplicate row and a replacement document. Check that stale results never repaint the new screen. Inspect generated page.ts for embedded adapters or src/page and src/page.ts for hosted projects, using the JavaScript extension where selected.
