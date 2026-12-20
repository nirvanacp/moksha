# kotlin

**STACK-01** Start in an empty parent with `moksha applet create sample --target kotlin --mode embedded --origin https://example.com`. Enter sample. Use Session.open with generated Bindings and mount once per activity. Collect bounded observations in a lifecycle scope, close the observation when leaving and close the session on destruction. Keep Compose state local and use stable keys in LazyColumn. Use suspending calls and propagate cancellation.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/kotlin.kt) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

Run [project checks](../common/verification.md) before installation.
