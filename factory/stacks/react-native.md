# react-native

**STACK-04** Start in an empty parent with `moksha applet create sample --target react-native --mode embedded --origin https://example.com`. Enter sample. Use the generated native project and its pinned dependencies. Start openNative on attachment, provide the client through MokshaProvider and use useRenderer inside it. Dispose subscriptions on detach. Keep Pressable feedback local and use projectedStore with keyed selection for long lists.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/react-native.js) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

Run [project checks](../common/verification.md) before installation.

Subscribe with client.on('account', callback) and check ownerEpoch and verified. Invoke the returned unsubscribe function when the component unmounts. On proof loss or epoch change, clear private UI and invalidate pending reads. Also track document replacement independently. Check both generations after verifyAccount returns, before applying the result. See [DATA-03](../common/data.md).

Use loadPath(context, path) for a validated root-relative GET on the configured origin. A true result means navigation started. Wait for the matching feed before showing data. Recheck account proof on return from the website, even when no row changed.
