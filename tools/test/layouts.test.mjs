import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { after, describe, test } from "node:test";
import { findApplets } from "../workspace.mjs";
import { realpath } from "node:fs/promises";

const { cases } = JSON.parse(await readFile(new URL("../../tests/fixtures/layouts.json", import.meta.url), "utf8"));
const temporary = [];
after(() => Promise.all(temporary.map(directory => rm(directory, { recursive: true, force: true }))));

/** A repository directory with a moksha.json, and a package.json, in each named folder. */
async function repository(applets) {
  const root = await mkdtemp(path.join(os.tmpdir(), "hacklet-layouts-"));
  temporary.push(root);
  for (const folder of applets) {
    const directory = path.join(root, ...folder.split("/"));
    await mkdir(directory, { recursive: true });
    await writeFile(path.join(directory, "moksha.json"), JSON.stringify({ appletId: path.basename(folder === "." ? "root" : folder) }));
    await writeFile(path.join(directory, "package.json"), JSON.stringify({ version: "1.0.0" }));
  }
  return root;
}

describe("repository layouts", () => {
  for (const { name, applets, found, error } of cases) {
    test(name, async () => {
      const root = await realpath(await repository(applets));
      if (error?.includes("used by both")) return assert.throws(() => findApplets(root), /Two applets/);
      const paths = [...findApplets(root).values()].map(dir => path.relative(root, dir) || ".");
      assert.deepEqual(paths.sort(), found ?? []);
    });
  }
});
