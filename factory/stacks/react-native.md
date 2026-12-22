# react-native

**STACK-04** Start in an empty parent with `moksha applet create sample --target react-native --mode embedded --origin https://example.com`. Enter sample. Use the generated native project and its pinned dependencies. Start openNative on attachment, provide the client through MokshaProvider and use useRenderer inside it. Dispose subscriptions on detach. Keep Pressable feedback local and use projectedStore with keyed selection for long lists.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/react-native.js) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

Run [project checks](../common/verification.md) before installation.

Subscribe with client.on('account', callback) and check ownerEpoch and verified. Invoke the returned unsubscribe function when the component unmounts. Follow [DATA-03](../common/data.md) for proof loss and delayed results.

Use the `NativeRenderer` returned by `openNative` for [website handoff](../common/navigation.md). Call `client.showWebsite(context, { sheet })` for the site and `client.openLink(context, url, sheet)` for an outside link. Await `client.showWebsite(context, { visible: false })` to hide. Subscribe with `client.onWebsite(callback)` and unsubscribe on unmount. Dropping the Promise does not cancel the open.
