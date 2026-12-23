# Applet entry

**APP-01** Read moksha.json for the applet ID, target and browser contexts. Kotlin, Java, React Native and Flutter applets install as Android apps. Standalone includes the renderer. Lite connects to the Moksha app after consent. Each installation keeps its own website sessions and applet data.

**APP-02** Before the first screen, choose the shared [controls and states](../common/design.md). Build one complete journey through a list or starting screen, a detail and Back. Follow [navigation](../common/navigation.md) for page changes, return visits and websites. Keep [input responsive](../common/performance.md) while data arrives. Review the result [on the emulator](../common/verification.md) before repeating the layout.

Check [site discovery](../common/discovery.md) before changing an adapter and [actions](../common/actions.md) before changing a write. Keep site selectors and labels inside the project. The runtime provides browser access and request handling. It cannot infer what success means on the site.
