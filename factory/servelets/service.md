# Local service contract

Create a new project with `moksha servelet create sample` from the parent directory. Enter sample and run checks there. Go 1.24 or later must be on PATH. The generated workspace resolves the local library.

**GO-01** In the generated Go project register the handler once with servelet.Serve in init after servelet.Migrate succeeds. Leave main empty. The Wasm host invokes the handler. Use the declared health path and keep it cheap. Never start a listener or depend on global memory surviving requests.

**GO-04** The default runtime caps requests and replies at 256 KiB each. A request has five seconds and a fuel budget. The first exhausted limit ends it. Default Wasm memory is bounded at 4096 pages. A SQL reply has limits of 10,000 rows and 4 MiB. These are ceilings. Choose smaller product limits and paginate early. After a deadline read the current revision before considering a retry.

**GO-02** Give each operation a method, path, input limits and response schema. Validate caller scope, IDs, content type, field lengths and page size before allocating. Bound response bytes, rows, execution time and database growth below host quotas. Stop on cancellation. Reject oversized input and surface resource exhaustion as a recoverable failure. Keep errors stable and omit SQL, request content and internal details.

**GO-03** Append migrations in order and test from both an empty store and the previous schema. Bind SQL parameters. Use one atomic statement or a supported transaction for dependent changes. Roll back on any failure. Scope reads and mutations to the owner. Check affected rows against the expected revision on update and delete. Repeating an identical create with the same key may return the original result. Reject a different payload with the same key. Check pagination order, missing IDs and stale revisions.

Run `moksha servelet check .` against synthetic cases in checks.json. Verify health, restart persistence, rollback and safe error handling. Map unavailable service, conflicts and invalid input to different UI recovery actions.

## Embedded Android

**GO-05** Run `moksha servelet check <directory>` and package its dist/servelet.wasm in the Android app's main assets as `moksha-services/notes.wasm` for a service named notes. Also package its lowercase SHA-256 hex digest as `moksha-services/notes.wasm.sha256` (64 ASCII bytes without a newline). Generate the digest from the checked build before copying and verify both APK entries. The runtime checks it on each interpreter load. Up to four serial workers run in parallel per window. Additional modules share workers. Debug reports count guest error events and omit guest text. Declare notes in moksha.json services and services in capabilities. Use an ID of 1 to 64 ASCII letters, digits, hyphens or underscores starting with a letter. Include the asset in the APK build inputs and check the packaged file. Do not download executable modules at runtime. An explicit Android callback for the same name takes precedence.

Use the SDK service operation named request. Pass an object such as `{"method":"GET","path":"/health"}` or include body for JSON writes. The reply contains status and body. Check both. The runtime supplies the caller from the APK. A module may be up to 32 MiB. Keep each complete embedded message under 64 KiB including the envelope. Use smaller pages than the Go service maximum. Treat a lost reply as uncertain and reread stored state.

The first call opens the interpreter off the UI thread. The worker releases it after 30 idle seconds or when the window closes. SQLite survives session changes in this installation under the applet and service IDs. Website sign-out does not erase local data. Explicitly scope account-dependent records and enforce the account checks before displaying them.
