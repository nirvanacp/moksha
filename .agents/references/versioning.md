# Version ownership

The developer controls every version that belongs to this project. Do not raise, lower or reset one on your own, even when a change seems to call for it. This includes:

- the versions of the Moksha crates (`moksha-contracts`, `moksha-host`, `moksha-host-android`, `moksha-servelet-runtime`) and the dependency ranges that point at them;
- the Moksha workspace and SDK package versions and all their dependency ranges;
- the Android `versionCode` and `versionName`;
- format and protocol numbers such as the manifest `schemaVersion`, the bundle format, the kit version and the service envelope version;
- the compatibility table in `contracts/schema/runtime.mjs` and generated copies in each language (manifest schema, bundle format, document protocol, adapter API, session state, import envelope, credential envelope, packages index);
- the version numbers that documentation and records quote for any of these.

The app and crate versions change together, through `npm run app:version -- set <x.y.z>` (`tools/version.mjs`). Merging to `main` never publishes Android apps. See [Releases](../../docs/building.md#releases). Run `set` only for a version the user asked for. If you think one of these should change, for example because a change breaks compatibility, ask the user before editing it. Say which version and why. Keep the current value until they answer. Third-party dependency versions follow the normal task scope.

Applet owners choose their versions independently. Check the Android version code as well as its display name. A protocol revision needs a compatibility decision even when the SDK version stays the same.
