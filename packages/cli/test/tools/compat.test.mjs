import assert from "node:assert/strict";
import { mkdir, mkdtemp, rm, symlink, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { after, describe, test } from "node:test";
import { COMPAT } from "@moksha/contracts";
import { requireCompatible, TOOLS_VERSION } from "../../tools/applet/compat.mjs";

const OWN = fileURLToPath(new URL("../../../web/", import.meta.url));
const temporary = [];
after(() => Promise.all(temporary.map(directory => rm(directory, { recursive: true, force: true }))));

/** An applet directory that resolves `Moksha` from `node_modules/Moksha`, made by `install`. */
async function applet(install) {
  const base = await mkdtemp(path.join(os.tmpdir(), "Moksha-compat-"));
  temporary.push(base);
  await writeFile(path.join(base, "applet.json"), JSON.stringify({ schemaVersion: COMPAT.manifestSchema, id: "demo" }));
  await writeFile(path.join(base, "package.json"), JSON.stringify({ name: "demo", private: true, dependencies: { "@moksha/web": "*" } }));
  await mkdir(path.join(base, "node_modules", "@moksha"), { recursive: true });
  await install(path.join(base, "node_modules", "@moksha", "web"));
  return base;
}

/** A separate copy of `Moksha` with version `version` and contract numbers `compat`. */
const copy = (version, compat) => async target => {
  await mkdir(path.join(target, "dist", "contracts"), { recursive: true });
  await writeFile(path.join(target, "package.json"), JSON.stringify({
    name: "@moksha/web", version, type: "module",
    exports: { "./contracts": "./dist/contracts/index.js", "./package.json": "./package.json" },
  }));
  await writeFile(path.join(target, "dist", "contracts", "index.js"), `export const COMPAT = ${JSON.stringify(compat)};\n`);
};

describe("requireCompatible", () => {
  test("accepts the tools' own copy of Moksha", async () => {
    const base = await applet(target => symlink(OWN, target, "dir"));
    const result = await requireCompatible(base);
    assert.equal(result.applet.installedSdk, TOOLS_VERSION);
    assert.deepEqual(result.mismatches, []);
  });

  test("accepts another Moksha version with the same contract numbers", async () => {
    const base = await applet(copy("99.0.0", COMPAT));
    const result = await requireCompatible(base);
    assert.equal(result.applet.installedSdk, "99.0.0");
    assert.deepEqual(result.mismatches, []);
  });

  test("refuses another Moksha copy with an older protocol and names both versions", async () => {
    const base = await applet(copy("0.0.0-old", { ...COMPAT, protocol: COMPAT.protocol - 1 }));
    await assert.rejects(requireCompatible(base), error => {
      assert.equal(error.code, "APPLET_INCOMPATIBLE");
      assert.match(error.message, /Moksha 0\.0\.0-old/);
      assert.match(error.message, new RegExp(`Moksha ${TOOLS_VERSION.replaceAll(".", "\\.")}`));
      assert.match(error.message, new RegExp(`protocol ${COMPAT.protocol - 1}`));
      assert.match(error.message, /Update the applet/);
      return true;
    });
  });

  test("refuses another Moksha copy with a newer bundle format and says to update the tools", async () => {
    const base = await applet(copy("99.0.0", { ...COMPAT, bundleFormat: COMPAT.bundleFormat + 1 }));
    await assert.rejects(requireCompatible(base), error => {
      assert.equal(error.code, "APPLET_INCOMPATIBLE");
      assert.match(error.message, /bundleFormat/);
      assert.match(error.message, /Update the tools to Moksha 99\.0\.0/);
      return true;
    });
  });
});
