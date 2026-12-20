import assert from "node:assert/strict";
import { test } from "node:test";
import { openRenderer, RendererError } from "@moksha/web";
import { decodeFrame, parseManifest, COMPAT } from "@moksha/contracts";

function session(answer) {
  return {
    bound: { appletId: "test", documentId: "ui", limits: { rpcDeadlineMs: 500 } },
    retired: false,
    async request(method, text) {
      assert.equal(method, "runtime.request");
      const { timeoutMs, ...frame } = decodeFrame(text);
      assert.equal(timeoutMs, 500);
      const reply = { ...frame, kind: "reply" };
      if (frame.operation === "open") {
        reply.body = { session: "one", contexts: ["a"], route: { name: "root", parameters: {} },
          limits: {}, capabilities: [], clockMs: "0" };
        return JSON.stringify(reply);
      }
      assert.equal(frame.session, "one");
      return JSON.stringify(await answer(reply));
    },
  };
}

test("a renderer rejects responses from another request or session", async () => {
  for (const change of [{ id: "other" }, { session: "two" }, { operation: "showWebsite" }]) {
    const renderer = await openRenderer(session(reply => ({ ...reply, body: { handled: true }, ...change })));
    await assert.rejects(renderer.back(), err => err instanceof RendererError && err.fault.code === "outOfSync");
  }
});

test("closing retires in-flight work and sends close once", async () => {
  const pending = Promise.withResolvers();
  let closeCalls = 0;
  const renderer = await openRenderer(session(async reply => {
    if (reply.operation === "close") {
      closeCalls++;
      return reply;
    }
    await pending.promise;
    return { ...reply, body: { handled: true } };
  }));
  const result = renderer.back();
  await Promise.all([renderer.close(), renderer.close()]);
  pending.resolve();
  await assert.rejects(result, /contextReplaced/);
  await assert.rejects(renderer.back(), /contextReplaced/);
  assert.equal(closeCalls, 1);
});

test("screen allowlist rejects missing names, duplicates and overflows", () => {
  const base = { schemaVersion: COMPAT.manifestSchema, id: "demo", name: "Demo", origins: ["https://example.org"],
    foreground: { kind: "web", entry: "index.html" }, contexts: [{ id: "a", startUrl: "https://example.org/" }], capabilities: {} };
  for (const screens of [[], [""], ["a", "a"], ["a".repeat(257)], [false]]) {
    assert(parseManifest({ ...base, screens }, () => true).errors.some(e => e.path.startsWith("/screens")));
  }
  const valid = { context: "a" };
  assert(parseManifest({ ...base, feeds: { rows: valid } }, () => true).manifest);
  for (const feeds of [null, [], { "": valid }, { rows: { context: "unknown" } },
    { rows: { context: "a", cache: "public" } }, Object.fromEntries(Array.from({ length: 257 }, (_, i) => ["r" + i, valid]))]) {
    assert(parseManifest({ ...base, feeds }, () => true).errors.some(e => e.path === "/feeds"));
  }
  assert(parseManifest({ ...base, screens: ["home", "item"] }, () => true).manifest);
});
