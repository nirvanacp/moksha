# kotlin

**STACK-01** Start in an empty parent with `moksha applet create sample --target kotlin --mode embedded --origin https://example.com`. Enter sample. Use Session.open with generated Bindings and mount once per activity. Collect bounded observations in a lifecycle scope, close the observation when leaving and close the session on destruction. Keep Compose state local and use stable keys in LazyColumn. Use suspending calls and propagate cancellation.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/kotlin.kt) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

For the example's selectOnce use the scaffold's Empty codec and a new Submission for a new gesture. Save its identity before dispatch. On an interrupted attempt use lookup and the [evidence rules](../common/actions.md). Never call selectOnce again as an automatic retry. Mark a receipt reviewed only after applying the result or explicit acknowledgement.

Run [project checks](../common/verification.md) before installation.

Register session.onSignal and handle SessionSignal.Account on the main thread. Track its context, epoch and verified flag. Close the registration at disposal. On proof loss or epoch change, clear private UI and invalidate pending reads. Also track document replacement independently. Check both generations after verifyAccount returns, before applying the result. See [DATA-03](../common/data.md).

Use Session.loadPath(context, path) for a safe GET such as /items?page=2 on the mounted context's start origin. Validate the route and parameters first. Never pass a site action link. Absolute URLs, fragments, backslashes and network paths are rejected. True means the request started. Wait for a matching page observation before showing results. Session.navigate changes the applet route independently.

Handle SessionSignal.Website in the session listener. Clear private UI when visible is true. On return, verify the account again before resuming private reads, even if the session feed has not changed. Treat a changed route or account as a new generation.
