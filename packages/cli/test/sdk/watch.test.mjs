import assert from "node:assert/strict";
import { describe, test } from "node:test";
// watch.ts has only type imports, so Node runs it directly by stripping the types.
import { createWatchStore, emptyWatchValue } from "../../../web/src/client/watch.ts";
// entities.ts has no imports, and screen-phase.ts only type imports.
import { createEntityStore } from "../../../web/src/client/entities.ts";
import { screenPhase, screenWaits } from "../../../react/src/react/screen-phase.ts";
// lists.ts has only type imports.
import { assignSlots, loadMoreAfter, loadMoreAllowed, rowHeights, visibleRange } from "../../../react/src/react/lists.ts";

const URL_A = "https://example.com/a";
const URL_B = "https://example.com/b";
const view = (generation, n, url) => ({ generation, n, url });
const emit = (kind, seq, data, { generation = 1, n = 0, url = URL_A } = {}) =>
  ({ context: "primary", generation, stream: "items", kind, seq, view: view(generation, n, url), url, data });
const list = (keys, extra = {}) => ({
  status: "ready",
  order: keys,
  records: Object.fromEntries(keys.map(key => [key, { title: key }])),
  ...extra,
});
const navigated = (generation, index, url, { size = index + 1, sameDocument = false } = {}) => ({
  id: "primary", url, generation, index, size, canGoBack: index > 0, canGoForward: index < size - 1, sameDocument, reload: false,
});

function store() {
  const s = createWatchStore({ historyEntriesMax: 4 });
  s.navigated(navigated(1, 0, URL_A));
  return s;
}

describe("watch store", () => {
  test("a snapshot makes the watch ready", () => {
    const s = store();
    assert.equal(s.get().status, "loading");
    assert.equal(s.emit(emit("snapshot", 1, list(["a", "b"]))), "applied");
    const value = s.get();
    assert.equal(value.status, "ready");
    assert.deepEqual(value.order, ["a", "b"]);
    assert.deepEqual(value.records.a, { title: "a" });
  });

  test("an in-order patch applies, and unchanged records keep their object", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a", "b"])));
    const before = s.get();
    assert.equal(s.emit(emit("patch", 2, { upsert: { b: { title: "B" }, c: { title: "c" } }, order: ["a", "b", "c"] })), "applied");
    const after = s.get();
    assert.notEqual(after, before);
    assert.equal(after.records.a, before.records.a);
    assert.deepEqual(after.records.b, { title: "B" });
    assert.deepEqual(after.order, ["a", "b", "c"]);
  });

  test("a patch with a gap in seq asks for a resync and changes nothing", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    const before = s.get();
    assert.equal(s.emit(emit("patch", 3, { remove: ["a"], order: [] })), "resync");
    assert.equal(s.get(), before);
  });

  test("a patch for another view asks for a resync", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    assert.equal(s.emit(emit("patch", 2, { remove: ["a"] }, { n: 1 })), "resync");
  });

  test("split patches: records arrive before their key enters the order", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a", "b"], { complete: false })));
    assert.equal(s.emit(emit("patch", 2, { upsert: { c: { title: "c" } } })), "applied");
    assert.deepEqual(s.get().order, ["a", "b"], "c is held but not ordered yet");
    assert.deepEqual(s.get().records.c, { title: "c" });
    assert.equal(s.emit(emit("patch", 3, { upsert: { d: { title: "d" } }, remove: ["b"], order: ["a", "c", "d"], complete: true })), "applied");
    assert.deepEqual(s.get().order, ["a", "c", "d"]);
    assert.equal(s.get().records.b, undefined, "a removed key loses its record");
    assert.equal(s.get().complete, true);
  });

  test("a message the stream already passed is ignored", () => {
    const s = store();
    s.emit(emit("snapshot", 2, list(["a"])));
    const before = s.get();
    assert.equal(s.emit(emit("snapshot", 1, list(["old"]))), "ignored");
    assert.equal(s.get(), before);
  });

  test("a snapshot of a new document restarts the stream", () => {
    const s = store();
    s.emit(emit("snapshot", 5, list(["a"])));
    s.navigated(navigated(2, 0, URL_A));
    assert.equal(s.emit(emit("snapshot", 1, list(["z"]), { generation: 2 })), "applied");
    assert.deepEqual(s.get().order, ["z"]);
    assert.equal(s.emit(emit("patch", 2, { remove: ["z"], order: [] }, { generation: 2 })), "applied");
  });

  test("a snapshot with the same data keeps the same value object", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a", "b"])));
    const before = s.get();
    s.emit(emit("snapshot", 2, list(["a", "b"])));
    assert.equal(s.get(), before);
  });

  test("a single read keeps its value object while its JSON is unchanged", () => {
    const s = store();
    s.emit(emit("snapshot", 1, { status: "ready", value: { title: "x" } }));
    const before = s.get().value;
    s.emit(emit("snapshot", 2, { status: "ready", value: { title: "x" } }));
    assert.equal(s.get().value, before);
  });

  test("Back shows the entry's earlier data, stale, until the new document's snapshot", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.navigated(navigated(2, 1, URL_B));
    assert.equal(s.get().status, "loading");
    assert.equal(s.get().order.length, 0);
    s.emit(emit("snapshot", 1, list(["x"]), { generation: 2, url: URL_B }));
    s.navigated(navigated(3, 0, URL_A, { size: 2 }));
    const back = s.get();
    assert.equal(back.stale, true);
    assert.deepEqual(back.order, ["a"]);
    s.emit(emit("snapshot", 1, list(["a", "new"]), { generation: 3 }));
    assert.equal(s.get().stale, false);
    assert.deepEqual(s.get().order, ["a", "new"]);
  });

  test("a reload keeps the data, stale", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.navigated(navigated(2, 0, URL_A));
    assert.equal(s.get().stale, true);
    assert.deepEqual(s.get().order, ["a"]);
  });

  test("an entry replaced by another URL is forgotten", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.navigated(navigated(2, 1, URL_B));
    s.navigated(navigated(3, 0, URL_B, { size: 2 }));
    s.navigated(navigated(4, 0, URL_A, { size: 2 }));
    assert.equal(s.get().order.length, 0);
    assert.equal(s.get().stale, false);
  });

  test("history keeps at most historyEntriesMax entries", () => {
    const s = createWatchStore({ historyEntriesMax: 1 });
    s.navigated(navigated(1, 0, URL_A));
    s.emit(emit("snapshot", 1, list(["a"])));
    s.navigated(navigated(2, 1, URL_B));
    s.emit(emit("snapshot", 1, list(["b"]), { generation: 2, url: URL_B }));
    s.navigated(navigated(3, 0, URL_A, { size: 2 }));
    assert.equal(s.get().order.length, 0);
  });

  test("an error snapshot keeps the last data of the same URL, stale", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.emit(emit("snapshot", 2, { status: "error", error: { code: "CONFLICT", message: "dup" } }));
    const value = s.get();
    assert.equal(value.status, "error");
    assert.equal(value.stale, true);
    assert.deepEqual(value.order, ["a"]);
    assert.equal(value.error.code, "CONFLICT");
  });

  test("an idle status marks the watch idle", () => {
    const s = store();
    s.emit(emit("status", 1, { idle: true }));
    assert.equal(s.get().idle, true);
  });

  test("gone keeps the data, stale, with the error", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.gone({ code: "NOT_READY", message: "gone" });
    assert.equal(s.get().status, "error");
    assert.equal(s.get().stale, true);
  });

  test("subscribers hear changes only", () => {
    const s = store();
    let calls = 0;
    s.subscribe(() => calls++);
    s.emit(emit("snapshot", 1, list(["a"])));
    s.emit(emit("snapshot", 2, list(["a"])));
    assert.equal(calls, 1);
  });

  test("a read of the current page is bound; kept copies and values from the phone are not", () => {
    const s = store();
    assert.equal(s.get().bound, false);
    s.emit({ ...emit("snapshot", 1, list(["kept"])), cached: true });
    assert.equal(s.get().bound, false);
    s.emit(emit("snapshot", 1, list(["a"])));
    assert.equal(s.get().bound, true);
    s.navigated(navigated(2, 0, URL_A));
    assert.equal(s.get().stale, true);
    assert.equal(s.get().bound, false, "a reload keeps the data, unbound");
  });

  test("expect presents an empty value at once, and the expected page's read binds it", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.expect(URL_B);
    assert.equal(s.get().status, "loading");
    assert.equal(s.get().order.length, 0);
    assert.equal(s.get().bound, false);
    // The page being left goes on emitting: its own copy changes, the presented value does not.
    s.emit(emit("snapshot", 2, list(["a", "late"])));
    assert.equal(s.get().order.length, 0);
    s.navigated(navigated(1, 1, URL_B, { sameDocument: true }));
    assert.equal(s.get().bound, false);
    s.emit(emit("snapshot", 3, list(["b"]), { n: 1, url: URL_B }));
    assert.equal(s.get().bound, true);
    assert.deepEqual(s.get().order, ["b"]);
    // The entry left keeps the copy its page had when it went.
    assert.equal(s.keptUrl(0), URL_A);
    s.expect(URL_A, 0);
    assert.deepEqual(s.get().order, ["a", "late"]);
  });

  test("expect with an index presents that entry's kept copy, and expect(null) restores the page", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.navigated(navigated(2, 1, URL_B));
    s.emit(emit("snapshot", 1, list(["b"]), { generation: 2, url: URL_B }));
    s.expect(URL_A, 0);
    assert.deepEqual(s.get().order, ["a"]);
    assert.equal(s.get().stale, true);
    assert.equal(s.get().bound, false);
    s.expect(null);
    assert.deepEqual(s.get().order, ["b"]);
    assert.equal(s.get().bound, true);
    s.expect(URL_B);
    assert.deepEqual(s.get().order, ["b"], "the page already presented is not expected again");
  });

  test("a commit of another URL clears the expectation", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.expect(URL_B);
    s.navigated(navigated(2, 1, "https://example.com/c"));
    s.emit(emit("snapshot", 1, list(["c"]), { generation: 2, url: "https://example.com/c" }));
    assert.equal(s.get().bound, true);
    assert.deepEqual(s.get().order, ["c"]);
  });

  test("a commit that ends the expectation tells the subscribers, even when the store's own value stays", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.expect(URL_B);
    let heard = 0;
    s.subscribe(() => heard++);
    s.navigated(navigated(1, 0, URL_A, { sameDocument: true }));
    assert.deepEqual([heard, s.get().order], [1, ["a"]]);
  });

  test("forget drops the kept copy presented for the expected page", () => {
    const s = store();
    s.emit(emit("snapshot", 1, list(["a"])));
    s.navigated(navigated(2, 1, URL_B));
    s.emit(emit("snapshot", 1, list(["b"]), { generation: 2, url: URL_B }));
    s.expect(URL_A, 0);
    assert.deepEqual(s.get().order, ["a"]);
    s.forget(false);
    assert.deepEqual([s.get().status, s.get().order.length], ["loading", 0]);
  });
});

describe("screen phase", () => {
  const ready = (value, extra = {}) => ({ ...emptyWatchValue(), status: "ready", idle: false, value, updatedAt: 1, bound: true, ...extra });
  const kept = value => ready(value, { stale: true, bound: false });
  const route = (status, error = null) => ({ status, error });
  const phase = (input) => screenPhase({
    route: route("ready"), required: ["item"], select: values => values.item.value ?? undefined, seed: undefined, fresh: null, ...input,
  });

  test("bound values of the current page are fresh, and an empty page is empty only once its route is ready", () => {
    assert.deepEqual(phase({ values: { item: ready("a") } }), { phase: "fresh", data: "a", refreshing: false, error: null });
    const emptyWhen = values => values.item.value === "";
    assert.equal(phase({ values: { item: ready("") }, emptyWhen }).phase, "empty");
    assert.equal(phase({ values: { item: ready("") }, emptyWhen, route: route("loading") }).phase, "stale");
    assert.equal(phase({ values: { item: ready("a") }, route: route("auth") }).phase, "auth");
  });

  test("a screen waits for its page until a required watch has bound data or the page is proven empty", () => {
    const required = ["item"];
    assert.equal(screenWaits("loading", { item: emptyWatchValue() }, required), true);
    assert.equal(screenWaits("stale", { item: kept("old") }, required), true);
    // A bound empty read is not proof: the website may not have its rows yet.
    assert.equal(screenWaits("fresh", { item: ready(null) }, required), true);
    assert.equal(screenWaits("fresh", { item: ready("a") }, required), false);
    assert.equal(screenWaits("empty", { item: ready(null) }, required), false);
    assert.equal(screenWaits("error", { item: emptyWatchValue() }, required), false);
    assert.equal(screenWaits("fresh", { item: emptyWatchValue(), other: ready("a") }, ["other"]), false);
  });

  test("a screen whose required watches are bound still waits while waitWhen says the page owes it more", () => {
    const required = ["item"];
    const values = { item: ready("a") };
    assert.equal(screenWaits("fresh", values, required, () => true), true);
    assert.equal(screenWaits("fresh", values, required, () => false), false);
    for (const phase of ["empty", "auth", "error"]) {
      assert.equal(screenWaits(phase, values, required, () => true), false);
      assert.equal(screenWaits(phase, values, required, () => false), false);
    }
  });

  test("kept data is stale, a seed draws before the page answers, and nothing is loading", () => {
    assert.deepEqual(phase({ values: { item: kept("old") }, route: route("loading") }), { phase: "stale", data: "old", refreshing: true, error: null });
    const seeded = phase({ values: { item: emptyWatchValue() }, route: route("loading"), seed: "seed", select: (values, seed) => values.item.value ?? seed });
    assert.deepEqual(seeded, { phase: "seed", data: "seed", refreshing: true, error: null });
    assert.equal(phase({ values: { item: emptyWatchValue() }, route: route("loading") }).phase, "loading");
  });

  test("an error keeps the data it can, and a visit that was fresh stays fresh", () => {
    const error = { code: "NOT_FOUND", message: "gone" };
    const failed = phase({ values: { item: kept("old") }, route: route("error", error) });
    assert.deepEqual(failed, { phase: "error", data: "old", refreshing: false, error });
    const again = phase({ values: { item: kept("old") }, route: route("error", error), fresh: { data: "new" } });
    assert.deepEqual(again, { phase: "fresh", data: "new", refreshing: true, error: null });
  });

  test("a watch that is not required does not hold fresh back, but its stale value marks it refreshing", () => {
    const result = phase({ values: { item: ready("a"), more: kept("b") } });
    assert.equal(result.phase, "fresh");
    assert.equal(result.refreshing, true);
  });
});

describe("entity store", () => {
  test("a newer record wins, an older one is ignored, and only that entity's listeners hear of it", () => {
    const store = createEntityStore();
    const heard = [];
    store.subscribe("post", "1", () => heard.push("1"));
    store.subscribe("post", "2", () => heard.push("2"));
    store.put("post", "1", { title: "new" }, 20);
    store.put("post", "1", { title: "old" }, 10);
    assert.deepEqual(store.get("post", "1"), { title: "new" });
    assert.equal(store.get("user", "1"), undefined);
    assert.deepEqual(heard, ["1"]);
    store.clear();
    assert.equal(store.get("post", "1"), undefined);
    assert.deepEqual(heard, ["1", "1"]);
  });

  test("past its size the entries put least recently go first", () => {
    const store = createEntityStore(2);
    store.put("post", "a", 1, 1);
    store.put("post", "b", 2, 1);
    store.put("post", "a", 3, 2);
    store.put("post", "c", 4, 1);
    assert.equal(store.get("post", "b"), undefined);
    assert.equal(store.get("post", "a"), 3);
    assert.equal(store.get("post", "c"), 4);
  });
});

describe("lists", () => {
  test("grid rows are as tall as their tallest measured cell, with the gap below all but the last", () => {
    const measured = new Map([["a", 100], ["b", 140], ["d", 90]]);
    const keys = ["a", "b", "c", "d", "e"];
    assert.deepEqual(rowHeights(keys, 2, 8, key => measured.get(key), 120), [148, 98, 120]);
    assert.deepEqual(rowHeights(keys, 1, 8, key => measured.get(key), 120), [100, 140, 120, 90, 120]);
    assert.deepEqual(rowHeights(keys, 3, 0, key => measured.get(key), 120), [140, 90]);
  });

  test("a virtual list renders the rows that overlap the view, with overscan inside the list", () => {
    const rows = [100, 100, 100, 100, 100, 100, 100, 100, 100, 100];
    assert.deepEqual(visibleRange(rows, 0, 250, 0), { start: 0, end: 3 });
    assert.deepEqual(visibleRange(rows, 250, 250, 0), { start: 2, end: 5 });
    assert.deepEqual(visibleRange(rows, 250, 250, 1), { start: 1, end: 6 });
    // The view above the list (content before it) starts at the first row; below, it is past the last.
    assert.deepEqual(visibleRange(rows, -400, 500, 2), { start: 0, end: 3 });
    assert.deepEqual(visibleRange(rows, 5000, 500, 2), { start: 8, end: 10 });
    assert.deepEqual(visibleRange([], 0, 500, 8), { start: 0, end: 0 });
    // A margin in pixels widens the view on both sides before the overscan rows.
    assert.deepEqual(visibleRange(rows, 400, 200, 0, 150), { start: 2, end: 8 });
    assert.deepEqual(visibleRange(rows, 400, 200, 1, 150), { start: 1, end: 9 });
  });

  test("recycled rows keep their slots, and rows scrolled in take the slots rows scrolled out left", () => {
    const first = assignSlots(new Map(), ["a", "b", "c", "d"]);
    assert.deepEqual([...first], [["a", 0], ["b", 1], ["c", 2], ["d", 3]]);
    // Scrolled down two rows: a and b leave, e and f take their slots.
    const down = assignSlots(first, ["c", "d", "e", "f"]);
    assert.deepEqual([...down], [["c", 2], ["d", 3], ["e", 0], ["f", 1]]);
    // A longer range opens a new slot only when none is free; a shorter one keeps the rest.
    assert.deepEqual([...assignSlots(down, ["d", "e", "f", "g", "h"])], [["d", 3], ["e", 0], ["f", 1], ["g", 2], ["h", 4]]);
    assert.deepEqual([...assignSlots(down, ["e", "f"])], [["e", 0], ["f", 1]]);
    assert.deepEqual([...assignSlots(down, ["c", "c", "x"])], [["c", 2], ["x", 0]]);
  });

  test("load more waits for a list with rows, and after a retry for a new last row", () => {
    assert.equal(loadMoreAllowed("idle", undefined, undefined), true);
    assert.equal(loadMoreAllowed("loading", "7", undefined), false);
    assert.equal(loadMoreAllowed("done", "7", undefined), false);
    // An empty or unread list asks for nothing.
    assert.equal(loadMoreAllowed("idle", null, undefined), false);
    assert.equal(loadMoreAllowed("idle", "7", undefined), true);
    // A call that ran to its deadline at row 7 is not repeated until the list grows.
    assert.equal(loadMoreAllowed("idle", "7", "7"), false);
    assert.equal(loadMoreAllowed("idle", "9", "7"), true);
    assert.equal(loadMoreAllowed("failed", "7", undefined), true);
  });

  test("a load-more result moves the state", () => {
    const action = { outcome: "observed" };
    assert.equal(loadMoreAfter({ outcome: "done", value: true, action }), "idle");
    assert.equal(loadMoreAfter({ outcome: "done", value: false, action }), "done");
    assert.equal(loadMoreAfter({ outcome: "done", value: { done: true }, action }), "done");
    assert.equal(loadMoreAfter({ outcome: "done", value: 3, action }, value => value === 3), "done");
    assert.equal(loadMoreAfter({ outcome: "failed", code: "TARGET_NOT_FOUND", action }), "failed");
    assert.equal(loadMoreAfter({ outcome: "retry", code: "DEADLINE", action }), "idle");
  });
});
