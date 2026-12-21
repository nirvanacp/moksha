# java

**STACK-02** Start in an empty parent with `moksha applet create sample --target java --mode embedded --origin https://example.com`. Enter sample. Open the Java Session with the generated configuration. Keep blocking work off the UI thread. Deliver completion with whenCompleteAsync on the main executor and ignore results for a destroyed view. Close subscriptions and shut down owned workers on teardown.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/java.java) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

Run [project checks](../common/verification.md) before installation.

Keep the Closeable returned by session.onSignal. For SessionSignal.Account inspect getContext(), getEpoch() and getVerified() on the main thread. Close it on teardown. On proof loss or epoch change, clear private UI and invalidate pending reads. Also track document replacement independently. Check both generations after verifyAccount returns, before applying the result. See [DATA-03](../common/data.md).

Use Session.loadPath(context, path) for a safe GET such as /items?page=2 on the mounted context's start origin. Validate the route and parameters first. Never pass a site action link. Absolute URLs, fragments, backslashes and network paths are rejected. True means the request started. Wait for a matching page observation before showing results. Session.navigate changes the applet route independently.

Handle SessionSignal.Website in the session listener. Clear private UI when visible is true. On return, verify the account again before resuming private reads, even if the session feed has not changed. Treat a changed route or account as a new generation.
