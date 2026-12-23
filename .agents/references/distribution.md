# Distribution and identity

Choose the distribution at build time. Use one screen implementation and client API. [How it works](../../README.md#how-it-works) explains where the renderer runs.

- **Names and icons.** Every Dev build adds "(Dev)" to its app name, as in Moksha (Dev). Production builds use the plain name. The Moksha icon and the Lite badge are a white wheel on maroon in production and a maroon wheel on beige in Dev, drawn from the [chakra logo](../../brand/README.md). Keep this for every new applet and never add "Lite" or "Standalone" to a name.

Users can hide the Lite badge per applet in Settings, Runtime. Check the launcher mask, both color schemes and the toggle. Compare package ID, signer and version code before proposing an upgrade. Installing another variant creates separate sessions, files and drafts. See [builds](../../docs/building.md) and the [device checklist](../skills/moksha-verify-platform/device-checklist.md).
