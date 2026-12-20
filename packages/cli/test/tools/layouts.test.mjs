import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { after, describe, test } from "node:test";
import { listApplets } from "../../tools/applet/repo.mjs";

const { cases } = JSON.parse(await readFile(new URL("./layouts.json", import.meta.url), "utf8"));
const temporary = [];
after(() => Promise.all(temporary.map(directory => rm(directory, { recursive: true, force: true }))));

/** A repository directory with an applet.json, and a package.json, in each named folder. */
async function repository(applets) {
  const root = await mkdtemp(path.join(os.tmpdir(), "hacklet-layouts-"));
  temporary.push(root);
  for (const folder of applets) {
    const directory = path.join(root, ...folder.split("/"));
    await mkdir(directory, { recursive: true });
    await writeFile(path.join(directory, "applet.json"), JSON.stringify({ id: path.basename(folder === "." ? "root" : folder) }));
    await writeFile(path.join(directory, "package.json"), JSON.stringify({ version: "1.0.0" }));
  }
  return root;
}

describe("repository layouts", () => {
  for (const { name, applets, found, error } of cases) {
    test(name, async () => {
      const root = await repository(applets);
      if (error) return assert.rejects(listApplets(root), { message: new RegExp(error) });
      const listed = await listApplets(root);
      assert.deepEqual(listed.applets.map(applet => applet.path), found);
      assert.equal(listed.layout, found[0] === "." ? "single" : "multi");
    });
  }
});
