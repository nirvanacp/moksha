# Command receipts

Every `perform` needs receipt tracking, even when the command only scrolls or opens a page. Direct calls such as `openPath` and playback controls do not create command receipts.

Before each `perform`, persist the submission under the current owner. Save `context`, `command`, `target`, `submissionId`, `attemptId` and `beforeRevision`. Use fresh IDs for each new action. Keep the context open and the original account verified for lookup and review.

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

While a receipt is `dispatched` or `uncertain`, the host refuses a new submission for the same owner, command and target with `conflict`. Reviewing an uncertain receipt lets the user try again. It sends no input and proves nothing about the original write.

After a conflict, check the earlier result before proceeding with the new gesture. Once you review the old receipt, a harmless scroll can proceed if still needed. Fresh IDs can duplicate a send or undo a toggle. Explain any uncertainty and require a new decision before trying again.

## Review limits

Each grant occupies one of 4,096 slots per applet, browser profile and account until review, even after confirmation. Across all profiles, accounts and contexts, an applet can have at most 64 dispatched receipts and 256 dispatched or uncertain receipts combined. Android reports grant failures at these limits as `serviceFailure`. Review remains available. Never mark a receipt reviewed just to free space.
