import assert from "node:assert/strict";
import { test } from "node:test";
import { projectedStore } from "@moksha/web/data";

test("projected rows commit atomically and discard superseded chunks", async () => {
  let send;
  let unsubscribed = false;
  const renderer = Promise.resolve({
    async observe(_, accept) {
      send = accept;
      return { close: async () => { unsubscribed = true; } };
    },
  });
  const rows = projectedStore(renderer, {}, (item, key, old) => old?.n === item.n ? old : item);
  await renderer;
  const batch = { kind: "snapshot", revision: "1", generation: "1", turn: "0", ownerEpoch: "0",
    start: 0, total: 2, offset: 0, orderedIds: ["a"], upserts: { a: { n: 1 } }, truncated: true, continuation: "1" };
  send(batch);
  assert.equal(rows.getSnapshot().status, "loading");
  send({ ...batch, revision: "2", upserts: { a: { n: 2 } } });
  send({ ...batch, revision: "2", start: 1, offset: 1, orderedIds: ["b"], upserts: { b: { n: 3 } }, truncated: false });
  const visible = rows.getSnapshot();
  assert.deepEqual(visible.items, [{ n: 2 }, { n: 3 }]);
  assert.throws(() => send({ ...batch, offset: 1 }), /Unexpected row window/);
  assert.equal(rows.getSnapshot(), visible);
  send({ ...batch, revision: "3", total: 1, upserts: { a: { n: 2 } }, truncated: false });
  assert.equal(rows.getSnapshot().items[0], visible.items[0]);
  const same = rows.getSnapshot();
  send({ ...batch, revision: "4", total: 1, upserts: { a: { n: 2 } }, truncated: false });
  assert.equal(rows.getSnapshot(), same);
  await rows.close();
  assert(unsubscribed);
  send(batch);
  assert.deepEqual(rows.getSnapshot().items, []);
});

test("row subscriptions isolate changes and never reuse rows across accounts", async () => {
  let send, fail;
  const renderer = Promise.resolve({ async observe(_, apply, error) {
    send = apply;
    fail = error;
    return { close: async () => {} };
  } });
  const rows = projectedStore(renderer, {}, (raw, _, previous) => previous?.n === raw.n ? previous : raw);
  await renderer;
  const batch = { kind: "snapshot", revision: "1", generation: "1", turn: "0", ownerEpoch: "1",
    start: 0, total: 2, offset: 0, orderedIds: ["a", "b"], upserts: { a: { n: 1 }, b: { n: 2 } }, truncated: false };
  send(batch);
  const old = rows.getRow("a");
  const notified = [];
  const off = rows.subscribeRow("a", () => notified.push(rows.getRow("a")));
  send({ ...batch, revision: "2", upserts: { a: { n: 1 }, b: { n: 3 } } });
  assert.equal(rows.getRow("a"), old);
  assert.deepEqual(notified, []);
  send({ ...structuredClone(batch), ownerEpoch: "2", orderedIds: ["a"], truncated: true, continuation: "1" });
  assert.deepEqual(notified, [undefined]);
  assert.equal(rows.getRow("b"), undefined);
  assert.equal(rows.getSnapshot().status, "loading");
  send({ ...batch, ownerEpoch: "2", start: 1, offset: 1, orderedIds: ["b"] });
  assert.notEqual(rows.getRow("a"), old);
  assert.equal(notified.length, 2);
  off();
  fail(Error("ownerChanged"));
  assert.equal(rows.getSnapshot().status, "error");
  assert.equal(rows.getRow("a"), undefined);
  assert.deepEqual(rows.getSnapshot().items, []);
  assert.equal(notified.length, 2);
  await rows.close();
});

test("close joins pending registration, drops late batches and releases the watch once", async () => {
  const pending = Promise.withResolvers();
  let calls = 0, closes = 0, send;
  const renderer = Promise.resolve({ observe(_, apply) { send = apply; return pending.promise; } });
  const rows = projectedStore(renderer, {}, value => value);
  rows.subscribe(() => calls++);
  await renderer;
  const first = rows.close();
  assert.equal(rows.close(), first);
  send({});
  pending.resolve({ close: async () => { closes++; } });
  await first;
  assert.equal(closes, 1);
  assert.equal(calls, 0);
  await assert.rejects(rows.setVisibleRange({ start: 0, end: 2 }));
});

test("only public feeds keep rows during a transient error", async () => {
  for (const cache of ["memory", "public", "private"]) {
    let send, fail;
    const renderer = Promise.resolve({ async observe(_, apply, error) {
      send = apply;
      fail = error;
      return { close: async () => {} };
    } });
    const rows = projectedStore(renderer, { query: { cache } }, value => value);
    await renderer;
    send({ kind: "snapshot", revision: "1", generation: "1", turn: "0", ownerEpoch: "1",
      start: 0, total: 1, offset: 0, orderedIds: ["a"], upserts: { a: "visible" }, truncated: false });
    fail(Object.assign(Error("timeout"), { fault: { code: "deadline" } }));
    assert.equal(rows.getSnapshot().status, "error");
    assert.deepEqual(rows.getSnapshot().items, cache === "public" ? ["visible"] : []);
    fail(Object.assign(Error("changed"), { fault: { code: "ownerChanged" } }));
    assert.deepEqual(rows.getSnapshot().items, []);
    await rows.close();
  }
});

test("a public preview reports its age and disappears on expiry", async () => {
  let send, fail;
  const renderer = Promise.resolve({ async observe(_, apply, error) {
    send = apply;
    fail = error;
    return { close: async () => {} };
  } });
  const rows = projectedStore(renderer, { query: { cache: "public" } }, value => value);
  await renderer;
  send({ kind: "snapshot", revision: "8", generation: "0", turn: "0", ownerEpoch: "0",
    cached: true, ageMs: "4000", start: 0, total: 1, offset: 0, orderedIds: ["a"],
    upserts: { a: "saved" }, truncated: false });
  assert.equal(rows.getSnapshot().cached, true);
  assert.equal(rows.getSnapshot().ageMs, "4000");
  fail(Object.assign(Error("expired"), { fault: { code: "unavailable" } }));
  assert.deepEqual(rows.getSnapshot().items, []);
  assert.equal(rows.getRow("a"), undefined);
  await rows.close();
});
