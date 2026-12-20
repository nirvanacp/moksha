# Servelet entry

**SVC-01** A servelet is a Go module compiled to Wasm for local service requests. Start from the owner's service specification, servelet.json and [service skill](../skills/build-servelet/SKILL.md). Inspect the [contract and storage guide](service.md) for implementation work. A native LocalService handler is an Android callback. Do not assume a bundled Wasm module runs there. Keep the applet's service declaration and the service's request and response shapes aligned.
