import { test } from "node:test";
import assert from "node:assert/strict";
import path from "node:path";
import { build } from "esbuild";
import { SDK_OPTIONS } from "../build.mjs";

// The SDK runs in the app's WebView and in website pages, never in Node. One package holds the SDK
// and the Node tools, so this builds the SDK entries the way build.mjs does and checks that nothing
// from the Node side reaches them.
test("the SDK bundles only browser code", async () => {
  const { metafile } = await build({ ...SDK_OPTIONS, write: false, outdir: "out", metafile: true, logLevel: "silent" });
  const inputs = new Set(Object.keys(metafile.inputs));
  for (const output of Object.values(metafile.outputs)) {
    for (const item of output.imports) inputs.add(item.path);
  }
  const offending = [...inputs].filter(input => {
    const file = input.split(path.sep).join("/");
    return file.startsWith("node:") || /(^|\/)node_modules\/(esbuild|typescript)\//.test(file)
      || /^(esbuild|typescript)$/.test(file) || /(^|\/)tools\//.test(file);
  });
  assert.deepEqual(offending, [], `The SDK bundle reaches Node-only code: ${offending.join(", ")}`);
  const externals = [...new Set(Object.values(metafile.outputs).flatMap(output => output.imports.filter(item => item.external).map(item => item.path)))].sort();
  assert.ok(externals.every(name => name.startsWith("react")), `Unexpected external imports: ${externals.join(", ")}`);
});
