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
  assert.equal(rows.getSnapshot().status, "ready");
});
