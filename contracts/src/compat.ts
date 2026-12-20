/**
 * The version of every serialized boundary. Only the developer changes these values;
 * the Moksha runtime's `crates/contracts` holds the same constants and its `tools/check-packages.mjs`
 * compares the two.
 */
export const COMPAT = {
  manifestSchema: 7,     // applet.json shape
  bundleFormat: 4,       // bundle.json
  protocol: 4,           // document ↔ host messages (hello, bound, requests, events)
  adapterApi: 2,         // defineAdapter, regions, actions, patch stream
  sessionState: 2,       // session.save payload
  importEnvelope: 2,     // the import file around a bundle
  credentialEnvelope: 1, // service credential import file
  cookieEnvelope: 1,     // development cookie import file (debug builds)
  packagesIndex: 2,      // moksha.packages.json
} as const;

export type Compat = typeof COMPAT;
