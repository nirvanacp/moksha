import assert from "node:assert/strict";
import { test } from "node:test";
import { openRenderer, RendererError } from "@moksha/core";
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
  const route = { id: "root", pattern: "/", screen: "home", context: "a" };
  assert(parseManifest({ ...base, websiteRoutes: [route] }, () => true).manifest);
  for (const websiteRoutes of [[route, route], [{ ...route, screen: "unknown" }],
    [{ ...route, context: "missing" }], [{ ...route, pattern: "x" }], [{ ...route, extra: true }]]) {
    assert(parseManifest({ ...base, websiteRoutes }, () => true).errors.some(e => e.path.startsWith("/websiteRoutes")));
  }
  const valid = { context: "a" };
  assert(parseManifest({ ...base, feeds: { rows: valid } }, () => true).manifest);
  for (const feeds of [null, [], { "": valid }, { rows: { context: "unknown" } },
    { rows: { context: "a", cache: "public" } }, Object.fromEntries(Array.from({ length: 257 }, (_, i) => ["r" + i, valid]))]) {
    assert(parseManifest({ ...base, feeds }, () => true).errors.some(e => e.path === "/feeds"));
  }
  assert(parseManifest({ ...base, screens: ["home", "item"] }, () => true).manifest);
});

test("renderer feeds acknowledge only committed revisions and detach on retirement", async () => {
  const ticket = { subscriptionId: "5", lifetime: "watch" };
  const calls = [];
  const callbacks = new Map();
  const transport = session(reply => {
    calls.push(reply.operation);
    if (reply.operation === "acknowledge" && reply.body.sequence === "2")
      return { ...reply, kind: "error", body: { code: "outOfSync", recovery: "none" } };
    return { ...reply, body: reply.operation === "observe" ? ticket : reply.operation === "refresh" ? { revision: "1" } : {} };
  });
  transport.on = (name, fn) => {
    callbacks.set(name, fn);
    return () => callbacks.delete(name);
  };
  const client = await openRenderer(transport);
  const commit = Promise.withResolvers();
  const revisions = [], errors = [];
  const watch = await client.observe({
    query: { context: "a", feed: "rows", arguments: {}, ownerScope: "memory", cache: "memory", projection: ["x"] },
    range: { start: 0, end: 10 }
  }, async batch => { revisions.push(batch.revision); await commit.promise; }, e => errors.push(e.message));
  const frame = { contract: 1, id: "one", session: "one", kind: "event", stream: "5", lifetime: "watch",
    operation: "feed", body: { ...ticket, context: "a", generation: "1", turn: "0", ownerEpoch: "0",
      kind: "snapshot", sequence: "1", revision: "1", ageMs: "0", complete: true, truncated: false,
      orderedIds: ["x"], upserts: { x: { x: true } }, removals: [] } };
  const send = data => callbacks.get("runtime.event")(JSON.stringify(data));
  send({ ...frame, session: "other" });
  send({ ...frame, lifetime: "old" });
  assert.deepEqual(revisions, []);
  send(frame);
  send(frame);
  assert.deepEqual(revisions, ["1"]);
  assert.deepEqual(calls, ["observe"]);
  commit.resolve();
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(calls, ["observe", "acknowledge"]);
  const pending = watch.refresh();
  await assert.rejects(watch.refresh(), /conflict/);
  send({ ...frame, body: { ...frame.body, sequence: "2", revision: "2" } });
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(errors, []);
  assert.equal(await Promise.race([pending, Promise.resolve("waiting")]), "waiting");
  send({ ...frame, body: { ...frame.body, sequence: "3", revision: "2" } });
  assert.deepEqual(await pending, { revision: "2" });
  const interrupted = watch.refresh();
  send({ ...frame, operation: "status", body: { code: "deadline", recovery: "retry" } });
  await assert.rejects(interrupted, /deadline/);
  assert.deepEqual(errors, ["deadline"]);
  callbacks.get("retired")();
  assert.equal(callbacks.size, 0);
  await assert.rejects(watch.setVisibleRange({ start: 0, end: 1 }), /contextReplaced/);
});

test("closing a revoked watch accepts only its own host response", async () => {
  for (const mismatch of [false, true]) {
    let closes = 0;
    const transport = session(reply => {
      if (reply.operation === "observe")
        return { ...reply, body: { subscriptionId: "5", lifetime: "watch" } };
      assert.equal(reply.operation, "unsubscribe");
      closes++;
      return { ...reply, kind: "error", session: mismatch ? "other" : reply.session,
        body: { code: "contextReplaced", recovery: "none" } };
    });
    transport.on = () => () => {};
    const renderer = await openRenderer(transport);
    const watch = await renderer.observe({
      query: { context: "a", feed: "rows", arguments: {}, ownerScope: "memory", cache: "memory", projection: [] },
      range: { start: 0, end: 10 },
    }, () => {}, assert.fail);
    if (mismatch) await assert.rejects(watch.close(), /outOfSync/);
    else await watch.close();
    await watch.close();
    assert.equal(closes, 1);
  }
});

test("feature calls and lifecycle events stay within the bound renderer", async () => {
  const callbacks = new Map();
  const transport = session(reply => reply.operation === "service" ?
    { ...reply, body: { value: 42 } } : reply);
  transport.on = (name, fn) => {
    callbacks.set(name, fn);
    return () => callbacks.delete(name);
  };
  const client = await openRenderer(transport);
  assert.deepEqual(await client.invoke("service", { service: "example", operation: "echo", arguments: 42 }), { value: 42 });
  await assert.rejects(client.invoke("close", {}), /invalidInput/);
  const seen = [];
  const off = client.on("lifecycle", event => seen.push(event.state));
  const send = callbacks.get("runtime.event");
  const event = { contract: 1, id: "one", kind: "event", stream: "1", lifetime: "view",
    operation: "lifecycle", body: { state: "hidden" } };
  for (const session of ["other", "one"]) send(JSON.stringify({ ...event, session }));
  assert.deepEqual(seen, ["hidden"]);
  off();
  off();
  assert.equal(callbacks.size, 0);
  client.on("account", () => assert.fail());
  await client.close();
  assert.equal(callbacks.size, 0);
});

test("the diagnostic helper sends only a category and integer measurement", async () => {
  const client = await openRenderer(session(reply => {
    assert.equal(reply.operation, "diagnostic");
    assert.deepEqual(reply.body, { category: "render", elapsedMs: 90 });
    return { ...reply, body: {} };
  }), { features: ["diagnostics"] });
  await client.diagnostic("render", 90);
  await assert.rejects(client.diagnostic("render", -1));
});
