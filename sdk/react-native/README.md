# React Native command receipts

Get a `NativeRenderer` with `const client = await openNative()`. Save the full [submission key](../../docs/command-receipts.md) before calling `client.perform(key, args)`, even for a scroll. The call returns a handle. Await `handle.outcome` for the receipt.

After a lost reply or restart, verify the original account in the same context. Read `(await client.lookup(key)).receipt`. It can be null. Use the saved key because the client's in-memory routing keys can be evicted and do not survive restart.

Record review locally before awaiting `client.markReviewed(key)`. If the reply is lost, repeat that review with the same key. Remove the saved entry after success. Never replay an uncertain write.

For [same-document Back](../README.md#move-within-a-site), use `await client.openPath(context, path, { back: true })` with the expected previous path and query. This call runs outside `perform` and creates no receipt.
