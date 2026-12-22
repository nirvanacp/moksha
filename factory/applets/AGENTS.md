# Applet entry

**APP-01** Read moksha.json for the applet ID, target and browser contexts. Kotlin, Java, React Native and Flutter applets install as Android apps. Standalone includes the renderer. Lite connects to Moksha Runtime after consent. Each installation keeps its own website sessions and applet data.

Use kit.json to find your stack and task. Check [site discovery](../common/discovery.md) before changing an adapter. Consult [navigation](../common/navigation.md) before changing history, [actions](../common/actions.md) before changing a write, and [verification](../common/verification.md) before handing off. Keep site selectors and labels inside the project. The runtime provides browser access and request handling. It cannot infer what success means on the site.
