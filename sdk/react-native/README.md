# React Native command receipts

Save the full key before `client.perform(key, args)` and await the handle's `outcome`. Follow [receipt recovery](../../docs/command-receipts.md) for every command, including navigation.

Use the `NativeRenderer` client with the saved key after restart. Read `(await client.lookup(key)).receipt`, which can be null. After handling a receipt, await `client.markReviewed(key)` before removing the saved entry. The client's in-memory routing keys do not survive restart.
