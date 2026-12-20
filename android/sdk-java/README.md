# Java SDK

Use `Session.Builder` from `computer.nirvana.moksha.javasdk`. Supply the generated asset digests, declare local handlers and call `open(activity, backgroundExecutor, onFailure)`. The background executor reads packaged assets and encodes storage and service arguments. Keep it running until the session closes. Terminal errors arrive on the main thread. Each slot belongs to one Activity and one applet.

Use `thenAcceptAsync` or `whenCompleteAsync` with `activity::runOnUiThread` to update Views. A future may finish on the calling thread, on a worker or on Android's main thread. Never call `get` or `join` on the main thread. Mount the browser on the main thread. Use fast, side-effect-free codecs. The action codec runs on the caller before dispatch. Decode rows on the client worker and keep the UI observer short.

A feed delivers the latest complete visible window to its executor. Intermediate windows can be replaced while the executor is busy. Close the subscription when the screen stops consuming it. Close the session on disposal. Cancelling a pending open or observation releases any late resource. Cancelling a future stops waiting. It cannot undo a dispatched website action, local service or committed write.

A missing document is `Optional.empty()`. Pass a null expected revision only for creation. To update, supply the last revision you read. On a conflict, reload and reconcile before submitting another update. Inspect the `ClientFailure` cause for the code, recovery and any current revision.
