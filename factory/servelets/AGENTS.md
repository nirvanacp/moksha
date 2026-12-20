# Servelet entry

**SVC-01** A servelet is a Go module compiled to Wasm for local service requests. Start from the owner's service specification, servelet.json and [service skill](../skills/build-servelet/SKILL.md). Inspect the [contract and storage guide](service.md) for implementation work. For a hosted client, add an entry with id and config path under capabilities.services. The referenced JSON needs serviceId matching the entry, runtime set to local and servelet set to the module ID. Call client.services.request with that service ID, a relative route and method. Store website data and authentication outside the service. Check ownership before any effect.

Resolve each module by ID in the applet's servelets directory, then explicit --servelets paths, MOKSHA_SERVELETS_DIR and ancestor servelets directories. Verify the directory owner before editing it. Run the service check in that module and rebuild the consuming applet.

A native LocalService handler is an Android callback. Do not assume a bundled Wasm module runs there. Keep the applet's service declaration and the service's request and response shapes aligned.
