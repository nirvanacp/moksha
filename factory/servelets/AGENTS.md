# Servelet entry

**SVC-01** A servelet is a Go module compiled to Wasm for local service requests. Start from the owner's service specification, servelet.json and [service skill](../skills/build-servelet/SKILL.md). Inspect the [contract and storage guide](service.md) for implementation work. Declare each service ID in moksha.json services. Bind it to a LocalService callback or package the checked Wasm and digest using the Android asset contract. Check the methods and response shapes against the client. Store website data and authentication outside the service. Check ownership before any effect.

Locate the module by ID and verify its repository owner. Run the service check in that module and rebuild the consuming applet.
