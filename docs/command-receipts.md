# Command receipts

A scroll sent through `perform` needs the same cleanup as a send. Each grant occupies one of 4,096 slots per applet, browser profile and account until you call `markReviewed`. Even confirmed results count. At the limit, review outstanding receipts to make room for new commands. Across all accounts and contexts, the host also limits each applet to 64 dispatched receipts and 256 dispatched or uncertain receipts combined. Android reports grant failures at these limits as `serviceFailure`.

Before each `perform`, persist the submission under the current owner. Save `context`, `command`, `target`, `submissionId`, `attemptId` and `beforeRevision`. Use fresh IDs for each new action. Keep the context open and the original account verified for lookup and review.

Recover outstanding receipts as soon as each context opens and the original account is verified, even if no command has failed. Process saved entries one at a time. For a missing outcome, call `lookup(key)` with the original submission.

| Result | What to do |
| --- | --- |
| No receipt | A fresh submission refused before grant leaves no receipt. Once it is no longer in flight, drop that entry and continue without calling `markReviewed`. Keep lookup errors for later. |
| `dispatched` | Wait. The host refuses review until dispatch settles. After process death, the next receipt request for the applet changes interrupted dispatches to `uncertain`. |
| `uncertain` | Check the site independently. For an unresolved write, keep the draft, explain the uncertainty and wait for the user's acknowledgement. Never resend automatically. |
| `confirmed`, `rejected` or `cancelled` | Apply the outcome once. Preserve the draft on rejection. |

After handling the result, record locally that review is complete. Call `markReviewed(key)` and remove the saved entry after success. If the reply is lost, retry that exact call. A lookup after successful review returns `conflict`.

While a receipt is `dispatched` or `uncertain`, the host refuses a new submission for the same command and target with `conflict`. Reviewing an uncertain receipt lets the user try again. It sends no input and proves nothing about the original write.

After a conflict, check the earlier result before proceeding with the new gesture. Once you review the old receipt, a harmless scroll can proceed if still needed. A message may already have arrived. Fresh IDs prevent the host from recognizing a duplicate, so explain any uncertainty and require a new decision before sending again.
