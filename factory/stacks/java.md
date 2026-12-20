# java

**STACK-02** Start in an empty parent with `moksha applet create sample --target java --mode embedded --origin https://example.com`. Enter sample. Open the Java Session with the generated configuration. Keep blocking work off the UI thread. Deliver completion with whenCompleteAsync on the main executor and ignore results for a destroyed view. Close subscriptions and shut down owned workers on teardown.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/java.java) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

Run [project checks](../common/verification.md) before installation.
