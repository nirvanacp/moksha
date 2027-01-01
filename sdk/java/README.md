# Java SDK

Use `Session.Builder` from `computer.nirvana.moksha.javasdk`. Supply the generated asset digests, declare local handlers and call `open(activity, backgroundExecutor, onFailure)`. The background executor reads packaged assets and encodes storage and service arguments. Keep it running until the session closes. Terminal errors arrive on the main thread. Each slot belongs to one Activity and one applet.

Use `thenAcceptAsync` or `whenCompleteAsync` with `activity::runOnUiThread` to update Views. A future may finish on the calling thread, on a worker or on Android's main thread. Never call `get` or `join` on the main thread. Mount the browser on the main thread. Use fast, side-effect-free codecs. The action codec runs on the caller before dispatch. Decode rows on the client worker and keep the UI observer short.

A feed delivers the latest complete visible window to its executor. Intermediate windows can be replaced while the executor is busy. Close the subscription when the screen stops consuming it. Close the session on disposal. Cancelling a pending open or observation releases any late resource. Cancelling a future stops waiting. It cannot undo a dispatched website action, local service or committed write.

## Replace obsolete reads

Keep one `LatestRead<T>` per independent stream of disposable reads. Call its methods on the main thread. For example, a tab switch can replace a queued destination before the browser starts it.

```java
private final LatestRead<Boolean> pages = new LatestRead<>();

void openTab(String path, long visit) {
    pages.submit(0, () -> current(visit),
        () -> session.loadPath("main", path),
        (accepted, error) -> {
            if (error != null || !Boolean.TRUE.equals(accepted)) offerRetry(visit);
            else verifyDestinationAndAccount(path, visit);
        });
}
```

Give each visit a new identity, even when returning to the same path. Include the current screen and account in the eligibility check. Supply the original future so cancellation reaches the client. Both the start and completion run on later main-loop turns. A positive delay in milliseconds waits for a pause in input. The helper drops obsolete errors as well as results. A load can already have reached the browser, so verify the resulting page before showing data.

Call `pages.withdraw()` on Back or a local transition that needs no read. It remains reusable. Call `pages.close()` on disposal and create a new reader for a new owner. Keep actions and any read with a lasting side effect out of this helper.

A missing document is `Optional.empty()`. Pass a null expected revision only for creation. To update, supply the last revision you read. On a conflict, reload and reconcile before submitting another update. Inspect the `ClientFailure` cause for the code, recovery and any current revision.

## Command receipts

Save the full `Submission` before `session.perform`. Follow [receipt recovery](../../docs/command-receipts.md) even for commands that only navigate. Chain the futures from `session.lookup(key)` and `session.markReviewed(key)`. A successful lookup returns an `Optional<Receipt>`. If it is empty, check that the action is no longer in flight before dropping the saved entry.

## Temporary pages and files

Use `new SiteOptions(false, null, true)` only for a player that needs a protected media identifier. The default is off. A covered request waits until the site is visible in a resumed window. Both origins must match the [HTTPS start origin](../../runtime/README.md#protected-media).

For a [desktop layout](../README.md#mount-a-desktop-page), pass `new SiteOptions(false, new DesktopPage())` between the color and error callback in `mount`. Both types are in `computer.nirvana.moksha.runtime`. Only a lazy context accepts `session.unmount(context)`. If the future resolves to false, dismiss any site, link or failure notice. Wait for the visit to close, cover the page and let any running action finish before trying again. Verify the account after remounting.

Use `session.openPath(context, path, true)` for [same-document Back](../README.md#move-within-a-site). Supply the expected previous path and query. A false result can mean the page moved without proof.

With the `files` capability, `session.getFiles().pick(types, multiple)` and `session.getFiles().offer(context, files)` return futures of grants. Follow the [file limits and attachment steps](../README.md#attach-files). Keep offered files unchanged and retain each grant through its last attachment step. `session.getFiles().release(grant)` stops a transfer still in progress and leaves the local file in place.

## Playback

Use [page placement](../README.md#show-a-page-inside-the-applet) to display a player. `session.place(context, PagePlace.PICTURE)` returns a `CompletableFuture<Boolean>`. Use `PagePlace.COVERED` before unmounting.

For playback only, call `session.control(context, name, arguments, codec, decoder)`. Encode the arguments as a JSON object. The future returns the decoded result. Controls skip account checks and command receipts.
