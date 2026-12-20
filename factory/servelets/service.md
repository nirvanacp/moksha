# Local service contract

**GO-01** In the generated Go project register the handler once with servelet.Serve in init after servelet.Migrate succeeds. Leave main empty. The Wasm host invokes the handler. Use the declared health path and keep it cheap. Never start a listener or depend on global memory surviving requests. A native LocalService callback does not automatically run a Wasm module.

**GO-02** Give each operation a method, path, input limits and response schema. Validate caller scope, IDs, content type, field lengths and page size before allocating. Bound response bytes, rows, execution time and database growth below host quotas. Stop on cancellation. Reject oversized input and surface resource exhaustion as a recoverable failure. Keep errors stable and omit SQL, request content and internal details.

**GO-03** Append migrations in order and test from both an empty store and the previous schema. Bind SQL parameters. Use one atomic statement or a supported transaction for dependent changes. Roll back on any failure. Scope reads and mutations to the owner. Check affected rows against the expected revision on update and delete. Repeating an identical create with the same key may return the original result. Reject a different payload with the same key. Check pagination order, missing IDs and stale revisions.

Run `moksha servelet check .` against synthetic cases in checks.json. Verify health, restart persistence, rollback and safe error handling. Map unavailable service, conflicts and invalid input to different UI recovery actions.
