# Applet identity

The default Standalone applet includes its renderer and runs independently on WebView. Lite needs Moksha for its renderer. Both can load GeckoView from a [matching Moksha installation](../../docs/building.md#browser-support). Use the default build. Keep one screen implementation and client API. See [how it works](../../README.md#how-it-works).

Keep the product name. Dev builds append "(Dev)" and production builds use the plain name. Check the launcher mask in both color schemes. The Moksha app uses a maroon wheel on beige in Dev and a white wheel on maroon in production. Follow the [logo reference](../../brand/README.md).

Match the exact application ID printed by the default build, signer and version code before upgrading. A label or suffix alone cannot identify the package. Switching IDs creates separate sessions, files and drafts. Never install a second copy to work around an upgrade problem. See the [device checklist](../skills/moksha-verify/device-checklist.md).
