# Applet entry

**APP-01** Identify the runtime from the source manifest. An applet.json project runs a web or React DOM screen in the Android manager. A moksha.json project embeds the runtime in a separate APK. Its target selects Kotlin, Java, React Native or Flutter. These installations own independent browser profiles. Signing into one does not sign into another.

Use kit.json to find your stack and task. Check [site discovery](../common/discovery.md) before changing an adapter. Consult [navigation](../common/navigation.md) before changing history, [actions](../common/actions.md) before changing a write, and [verification](../common/verification.md) before handing off. Keep site selectors and labels inside the project. The runtime provides browser access and request handling. It cannot infer what success means on the site.
