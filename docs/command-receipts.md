# Command receipts

Every `perform` needs receipt tracking, even when the command only scrolls or opens a page. Direct calls such as `openPath` and playback controls do not create command receipts.

Before each `perform`, persist `context`, `command`, `target`, `submissionId`, `attemptId` and `beforeRevision` under the verified owner. Use fresh IDs for each new gesture. Keep the original context open and its owner verified for lookup and review.

Keep the page reader named by `accountReader` fast and free of side effects. It runs every second, every 250 ms while a known owner is missing and before each press. Return a nonblank account name, or `false` only for confirmed sign-out. That ends proof immediately. If the reader returns `null` or `undefined` or throws, Moksha waits up to three seconds for the name to return. Public feeds can continue after proof ends. A different name triggers a reload.

Each granted step needs the current owner's name at the moment of input. Use `timeoutMs` to wait for a control before the grant, within the command deadline. Let the locator report a missing control during redraw. Reserve a false `guard` result for a wrong target. A guard refusal or wrong account gives `PRECONDITION_FAILED` and stops the command.

If the first granted step fails before any input, Moksha can restart the command under the same submission and deadline. Only `NOT_FOUND`, `TARGET_NOT_FOUND`, `NOT_ACTIONABLE`, `DEADLINE` and `INVALID_STEPS` qualify. Keep command planning free of side effects. Never add a retry around `perform`.

Recover outstanding receipts as soon as each context opens and the original account is verified, even if no command has failed. Process saved entries one at a time. If you already recorded review locally, retry `markReviewed(key)` directly. Otherwise call `lookup(key)` with the original submission.

Kotlin and Flutter return a nullable receipt. Java returns an `Optional<Receipt>` and [React Native](../sdk/react-native/README.md) exposes a nullable `receipt` field.

| Result | What to do |
| --- | --- |
| Lookup failed | Keep the entry for later. If storage is unavailable, keep the draft unconfirmed. |
| No receipt | A fresh submission refused before grant leaves no receipt. Once the action is no longer in flight, drop that entry and continue without calling `markReviewed`. |
| `dispatched` | Wait. The host refuses review until dispatch settles. After process death, the next receipt request for the applet changes interrupted dispatches to `uncertain`. |
| `uncertain` | The site may have accepted input before a page move interrupted confirmation. Check fresh evidence under the same owner, by submission ID when possible. Lookup alone cannot reconstruct missing evidence. For an unresolved write, keep the draft, explain the uncertainty and wait for the user's acknowledgement. Never resend automatically. |
| `confirmed`, `rejected` or `cancelled` | Apply the outcome once. On rejection or cancellation, revert optimistic state and preserve the draft. |

After handling the result, record locally that review is complete. Call `markReviewed(key)` and remove the saved entry after success. If the reply is lost, retry that exact call. A lookup after successful review returns `conflict`.

A `dispatched` or `uncertain` receipt blocks another submission for the same owner, command and target with `conflict`. Check the earlier result. Review releases the target without sending input or proving the outcome.

Never resubmit a `cancelled` or `uncertain` command. Fresh IDs can duplicate a send or undo a toggle. Explain any uncertainty and require a new gesture after review.

## Review limits

Each grant occupies one of 4,096 slots per applet, browser profile and account until review, even after confirmation. Across all profiles, accounts and contexts, an applet can have at most 64 dispatched receipts and 256 dispatched or uncertain receipts combined. Android reports grant failures at these limits as `serviceFailure`. Review remains available. Never mark a receipt reviewed just to free space.
