import assert from "node:assert/strict";
import { describe, test } from "node:test";
// The router imports values from other SDK modules, so this test runs the built entries.
import { COMPAT } from "@moksha/contracts";
import { connect } from "@moksha/web";
import { createRouter } from "@moksha/web/router";
// budget.ts has no imports, so Node runs it directly by stripping the types.
import { createBudget } from "../../../web/src/router/budget.ts";

const ORIGIN = "https://news.example";
const START = `${ORIGIN}/`;
const DOCUMENT = "ui-1";
const READY_MS = 30;

const routes = [
  { id: "feed", pattern: "/", ready: { reader: "feedReady" } },
  { id: "item", pattern: "/item", query: ["id"], ready: { reader: "itemReady" } },
  { id: "hidden", pattern: "/hidden", requiresAccount: true },
  { id: "reply", pattern: "/reply", website: true },
];

/**
 * A host that records every request and answers it with an empty result, or with what
 * `respond(message)` returns: `{ result }`, `{ error }`, or `null` for no answer.
 */
function fakeHost({ limits = {}, respond = () => ({ result: {} }), session = null } = {}) {
  const listeners = new Set();
  const requests = [];
  const hellos = [];
  const deliver = message => { for (const listener of [...listeners]) listener(JSON.stringify(message)); };
  const transport = {
    send(text) {
      const message = JSON.parse(text);
      if (message.type === "hello") {
        hellos.push(message);
        queueMicrotask(() => deliver({
          type: "bound", protocol: COMPAT.protocol, compat: COMPAT, documentId: DOCUMENT, appletId: "test", revision: 1,
          contextId: null, role: "foreground", generation: 0,
          manifest: { origins: [ORIGIN], contexts: [{ id: "primary", startUrl: START }] },
          limits: { rpcDeadlineMs: 1000, actionTimeoutMs: 1000, documentReadyMs: READY_MS, historyEntriesMax: 8, backAnswerMs: 500, ...limits },
          session,
        }));
        return;
      }
      requests.push(message);
      const answer = respond(message);
      if (answer) queueMicrotask(() => deliver({ type: "response", documentId: DOCUMENT, requestId: message.requestId, ...answer }));
    },
    onMessage(listener) { listeners.add(listener); return () => listeners.delete(listener); },
    close() {},
  };
  return {
    transport,
    requests,
    hellos,
    event: (name, data) => deliver({ type: "event", documentId: DOCUMENT, name, data }),
    methods: () => requests.map(r => r.method === "page.call" ? `${r.method}:${r.params.op}` : r.method),
  };
}

let generation = 0;
function load(host, url, { index = 0, size = index + 1 } = {}) {
  generation++;
  host.event("context.navigated", {
    id: "primary", url, generation, index, size, canGoBack: index > 0, canGoForward: index < size - 1, sameDocument: false, reload: false,
  });
  host.event("context.bound", { id: "primary", generation, url });
}

function snapshot(host, stream, url, value, seq = 1) {
  host.event("page.emit", {
    context: "primary", generation, stream, kind: "snapshot", seq, view: { generation, n: 0, url }, url,
    data: { status: "ready", value },
  });
}

const tick = (ms = 0) => new Promise(resolve => setTimeout(resolve, ms));

async function start(options = {}, hostOptions = {}) {
  const host = fakeHost(hostOptions);
  const hacklet = await connect({ transport: host.transport, url: "https://applet.local/" });
  const router = createRouter(hacklet, { routes, screens: ["saved"], ...options });
  return { host, hacklet, router };
}

describe("router", () => {
  test("a routed page whose ready value is truthy shows the applet", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    const subscribe = host.requests.find(r => r.method === "watch.subscribe" && r.params.id === "router:ready:feed");
    assert.equal(subscribe.params.context, "primary");
    assert.equal(router.status().status, "loading");
    snapshot(host, "router:ready:feed", START, true);
    await tick(READY_MS + 20);
    assert.equal(router.status().status, "ready");
    assert.equal(router.presentation(), "custom");
    assert.deepEqual(router.screen(), { key: "primary:0", id: "feed", params: {}, context: "primary", overlay: false });
    assert.ok(!host.methods().includes("context.reveal"));
    router.destroy();
  });

  test("a page that stays loading past the deadline keeps the applet screen by default", async () => {
    const { host, router } = await start();
    load(host, `${ORIGIN}/item?id=7`);
    await tick();
    assert.equal(router.presentation(), "custom");
    await tick(READY_MS + 20);
    assert.equal(router.presentation(), "custom");
    assert.equal(router.status().status, "loading");
    assert.ok(!host.methods().includes("context.reveal"));
    router.destroy();
  });

  test("with onError: \"website\" a page that stays loading past the deadline shows the website", async () => {
    const { host, router } = await start({ onError: "website" });
    load(host, `${ORIGIN}/item?id=7`);
    await tick();
    assert.equal(router.presentation(), "custom");
    await tick(READY_MS + 20);
    assert.equal(router.presentation(), "website");
    assert.ok(host.methods().includes("context.reveal"));
    router.destroy();
  });

  test("the deadline does not run while the applet is suspended", async () => {
    const { host, router } = await start({ onError: "website" });
    load(host, `${ORIGIN}/item?id=7`);
    await tick();
    host.event("suspended", {});
    await tick(READY_MS + 20);
    assert.equal(router.state.contexts.primary.page.expired, false);
    assert.equal(router.presentation(), "custom");
    host.event("resumed", {});
    await tick(READY_MS + 20);
    assert.equal(router.state.contexts.primary.page.expired, true);
    assert.equal(router.presentation(), "website");
    router.destroy();
  });

  test("the active page is held awake while it loads and while its screen waits for a required watch", async () => {
    const { host, router } = await start({}, { limits: { activity: true } });
    const holds = () => host.requests.filter(r => r.method === "context.hold").map(r => r.params.level);
    const needs = router[Symbol.for("hacklet.sdk.router.needs")];
    load(host, START);
    await tick();
    assert.deepEqual(holds(), ["awake"]);
    const token = Symbol("screen");
    needs.add("primary", token);
    snapshot(host, "router:ready:feed", START, true);
    await tick(5);
    assert.equal(router.status().status, "ready");
    assert.deepEqual(holds(), ["awake"]);
    needs.remove("primary", token);
    await tick();
    assert.deepEqual(holds(), ["awake", null]);
    router.destroy();
  });

  test("a page still loading past its deadline stays held, so it does not rest before it fills", async () => {
    const { host, router } = await start({}, { limits: { activity: true } });
    const holds = () => host.requests.filter(r => r.method === "context.hold").map(r => r.params.level);
    load(host, START);
    await tick(READY_MS + 20);
    assert.equal(router.state.contexts.primary.page.expired, true);
    assert.deepEqual(holds(), ["awake"]);
    snapshot(host, "router:ready:feed", START, true);
    await tick(5);
    assert.deepEqual(holds(), ["awake", null]);
    router.destroy();
  });

  test("the awake limit counts per visit, so a screen returned to is held awake again", async () => {
    const realNow = Date.now;
    let offset = 0;
    Date.now = () => realNow() + offset;
    try {
      const { host, router } = await start({}, { limits: { activity: true } });
      const holds = () => host.requests.filter(r => r.method === "context.hold").map(r => r.params.level);
      const needs = router[Symbol.for("hacklet.sdk.router.needs")];
      load(host, START);
      await tick();
      snapshot(host, "router:ready:feed", START, true);
      await tick(5);
      assert.deepEqual(holds(), ["awake", null]);
      // Long after the first visit of the feed, the person leaves it and comes back.
      offset += 31_000;
      router.navigate({ screen: "saved" });
      router.back();
      assert.equal(router.screen().key, "primary:0");
      needs.add("primary", Symbol("screen"));
      await tick();
      assert.deepEqual(holds(), ["awake", null, "awake"]);
      router.destroy();
    } finally {
      Date.now = realNow;
    }
  });

  test("a visit starts with each screen and names what started it", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    const first = router.visit();
    assert.deepEqual([first.key, first.from], ["primary:0", "start"]);
    snapshot(host, "router:ready:feed", START, true);
    await tick();
    assert.equal(router.visit(), first);
    const before = Date.now();
    router.navigate({ url: "/item?id=9" });
    const pushed = router.visit();
    assert.deepEqual([pushed.key, pushed.from], ["primary:1", "navigate"]);
    assert.ok(pushed.startedAt >= before);
    load(host, `${ORIGIN}/item?id=9`, { index: 1, size: 2 });
    await tick();
    assert.equal(router.visit(), pushed);
    router.back();
    await tick();
    assert.deepEqual([router.visit().key, router.visit().from], ["primary:0", "back"]);
    // A page the website moved to on its own, long after the last call.
    await tick(READY_MS + 10);
    load(host, `${ORIGIN}/item?id=3`, { index: 1, size: 2 });
    await tick();
    assert.equal(router.visit().from, "page");
    router.destroy();
  });

  test("a navigation holds its screen through the steps of the page being left", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    snapshot(host, "router:ready:feed", START, true);
    await tick();
    router.navigate({ url: "/item?id=9" });
    await tick();
    assert.deepEqual(router.screen(), { key: "primary:1", id: "item", params: { id: "9" }, context: "primary", overlay: false });
    assert.equal(router.status().status, "loading");

    // The feed page changes its own URL before the item page starts: the item screen stays.
    host.event("context.navigated", {
      id: "primary", url: `${ORIGIN}/?p=2`, generation, index: 0, size: 1, canGoBack: false, canGoForward: false, sameDocument: true, reload: false,
    });
    await tick();
    assert.equal(router.screen().id, "item");
    assert.equal(router.state.contexts.primary.url, START);

    load(host, `${ORIGIN}/item?id=9`, { index: 1, size: 2 });
    await tick();
    assert.equal(router.state.contexts.primary.url, `${ORIGIN}/item?id=9`);
    assert.deepEqual(router.screen(), { key: "primary:1", id: "item", params: { id: "9" }, context: "primary", overlay: false });
    assert.equal(router.state.contexts.primary.canGoBack, true);

    // Back shows the entry it returns to at once.
    router.back();
    await tick();
    assert.ok(host.methods().includes("context.back"));
    assert.equal(router.screen().id, "feed");
    assert.equal(router.screen().key, "primary:0");
    assert.equal(router.status().status, "loading");
    router.destroy();
  });

  test("a navigation that never lands fails with NOT_READY and keeps its screen", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    router.navigate({ url: "/item?id=4" });
    await tick(READY_MS + 20);
    assert.equal(router.screen().id, "item");
    assert.equal(router.status().status, "error");
    assert.equal(router.status().error.code, "NOT_READY");
    // The next navigation ends the failed intent.
    load(host, `${ORIGIN}/item?id=5`, { index: 1, size: 2 });
    await tick();
    assert.equal(router.status().status, "loading");
    assert.equal(router.status().params.id, "5");
    router.destroy();
  });

  test("Back lands on the first commit below where it started, even after a late step forward", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    router.navigate({ url: "/item?id=9" });
    load(host, `${ORIGIN}/item?id=9`, { index: 1, size: 2 });
    await tick();
    router.back();
    assert.equal(router.screen().key, "primary:0");
    // A push the page committed before Back reaches the SDK first; Back then returns to index 1.
    load(host, `${ORIGIN}/item?id=10`, { index: 2, size: 3 });
    load(host, `${ORIGIN}/item?id=9`, { index: 1, size: 3 });
    await tick(READY_MS + 20);
    assert.deepEqual(router.screen(), { key: "primary:1", id: "item", params: { id: "9" }, context: "primary", overlay: false });
    assert.notEqual(router.status().error?.code, "NOT_READY");
    router.destroy();
  });

  test("Back during an open or failed navigation takes it back, and Retry tries the navigation again", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    const answers = () => host.requests.filter(r => r.method === "back.handled").map(r => r.params.handled);
    router.navigate({ url: "/item?id=4" });
    assert.equal(router.screen().id, "item");
    host.event("back", {});
    await tick();
    assert.deepEqual(answers(), [true]);
    assert.equal(router.screen().id, "feed");
    assert.ok(!host.methods().includes("context.back"));

    router.navigate({ url: "/item?id=4" });
    await tick(READY_MS + 20);
    assert.equal(router.status().error.code, "NOT_READY");
    router.reload();
    const navigates = host.requests.filter(r => r.method === "context.navigate").map(r => r.params.url);
    assert.deepEqual(navigates, [`${ORIGIN}/item?id=4`, `${ORIGIN}/item?id=4`, `${ORIGIN}/item?id=4`]);
    assert.ok(!host.methods().includes("context.reload"));
    host.event("back", {});
    await tick();
    assert.deepEqual(answers(), [true, true]);
    assert.equal(router.screen().id, "feed");
    router.destroy();
  });

  test("selecting the shown tab during an open navigation of it takes the navigation back", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    const tops = [];
    router.onScrollToTop(id => tops.push(id));
    // No navigation open: a reselect on the start page scrolls to the top, as before.
    router.select("primary");
    assert.deepEqual(tops, ["primary"]);
    router.navigate({ url: "/item?id=4" });
    assert.equal(router.screen().id, "item");
    router.select("primary");
    await tick();
    assert.equal(router.screen().id, "feed");
    assert.equal(router.status("primary").url, START);
    assert.deepEqual(tops, ["primary", "primary"]);
    const navigates = host.requests.filter(r => r.method === "context.navigate").map(r => r.params.url);
    assert.deepEqual(navigates, [`${ORIGIN}/item?id=4`]);
    router.destroy();
  });

  test("a second tap on a link whose navigation is open sends nothing", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    router.navigate({ url: "/item?id=4" });
    router.navigate({ url: "/item?id=4" });
    await tick();
    assert.equal(host.requests.filter(r => r.method === "context.navigate").length, 1);
    router.destroy();
  });

  test("a replace intent keeps its new screen key when the page arrives", async () => {
    const { host, router } = await start();
    load(host, `${ORIGIN}/item?id=1`);
    await tick();
    assert.equal(router.screen().key, "primary:0");
    router.navigate({ url: "/item?id=2", mode: "replace" });
    const key = router.screen().key;
    assert.match(key, /^primary:0\.\d+$/);
    load(host, `${ORIGIN}/item?id=2`);
    await tick();
    assert.deepEqual([router.screen().key, router.screen().params.id], [key, "2"]);
    router.destroy();
  });

  test("an unrouted URL and a website route show the website at once", async () => {
    const { host, router } = await start();
    load(host, `${ORIGIN}/reply?id=1`);
    await tick();
    assert.equal(router.revealed(), "primary");
    load(host, `${ORIGIN}/newsguidelines.html`);
    await tick();
    assert.equal(router.revealed(), "primary");
    assert.equal(router.screen(), null);
    router.destroy();
  });

  test("a page that needs the account sends a signed-out person to sign in", async () => {
    const { host, router } = await start({
      account: { signedIn: { reader: "account" }, signInUrl: url => `/login?goto=${encodeURIComponent(new URL(url).pathname)}` },
    });
    load(host, `${ORIGIN}/hidden`);
    await tick();
    snapshot(host, "router:account", `${ORIGIN}/hidden`, false);
    await tick();
    assert.equal(router.status().status, "auth");
    const navigate = host.requests.find(r => r.method === "context.navigate");
    assert.equal(navigate.params.url, `${ORIGIN}/login?goto=%2Fhidden`);
    router.destroy();
  });

  test("a page that needs the account but shows nothing about it uses the account already known", async () => {
    const { host, router } = await start({ account: { signedIn: { reader: "account" } } });
    load(host, START);
    await tick();
    snapshot(host, "router:account", START, "alice");
    await tick();
    load(host, `${ORIGIN}/hidden`);
    await tick();
    snapshot(host, "router:account", `${ORIGIN}/hidden`, null);
    await tick(READY_MS + 20);
    assert.equal(router.status().status, "ready");
    assert.equal(router.presentation(), "custom");
    router.destroy();
  });

  test("Back pops an overlay, then goes back in history, then leaves", async () => {
    const { host, router } = await start();
    load(host, `${ORIGIN}/item?id=1`, { index: 1, size: 2 });
    await tick();
    router.navigate({ screen: "saved" });
    assert.equal(router.screen().id, "saved");

    const answers = () => host.requests.filter(r => r.method === "back.handled").map(r => r.params.handled);
    host.event("back", {});
    await tick();
    assert.equal(router.screen().id, "item");
    host.event("back", {});
    await tick();
    assert.ok(host.methods().includes("context.back"));

    load(host, START, { index: 0, size: 2 });
    await tick();
    host.event("back", {});
    await tick();
    assert.deepEqual(answers(), [true, true, false]);
    router.destroy();
  });

  test("Android Back on a restored entry with no history goes to the start page, then leaves", async () => {
    const item = `${ORIGIN}/item?id=3`;
    const session = { version: COMPAT.sessionState, state: { router: { active: "primary", overlay: [], contexts: { primary: { url: item } } } } };
    const { host, router } = await start({}, { session });
    load(host, item);
    await tick();
    const answers = () => host.requests.filter(r => r.method === "back.handled").map(r => r.params.handled);
    host.event("back", {});
    await tick();
    const navigate = host.requests.findLast(r => r.method === "context.navigate");
    assert.equal(navigate.params.url, START);
    load(host, START);
    await tick();
    host.event("back", {});
    await tick();
    assert.deepEqual(answers(), [true, false]);
    router.destroy();
  });

  test("Android Back on a page a link opened leaves, though the saved state names it", async () => {
    const item = `${ORIGIN}/item?id=3`;
    const session = { version: COMPAT.sessionState, state: { router: { active: "primary", overlay: [], contexts: { primary: { url: item } } } } };
    const { host, router } = await start({}, { session });
    host.event("user.showContext", { id: "primary" });
    load(host, item);
    await tick();
    host.event("back", {});
    await tick();
    assert.deepEqual(host.requests.filter(r => r.method === "back.handled").map(r => r.params.handled), [false]);
    assert.ok(!host.methods().includes("context.navigate"));
    router.destroy();
  });

  test("a ready watch the host refuses is an error, and stays one after the next navigation", async () => {
    const refuse = message => message.method === "watch.subscribe"
      ? { error: { code: "QUOTA_EXCEEDED", message: "At most 32 watches can be open" } }
      : { result: {} };
    const warn = console.warn;
    console.warn = () => {};
    try {
      const { host, router } = await start({}, { respond: refuse });
      load(host, `${ORIGIN}/item?id=7`);
      await tick();
      assert.equal(router.status().status, "error");
      assert.equal(router.status().error.code, "QUOTA_EXCEEDED");
      const subscribes = () => host.requests.filter(r => r.method === "watch.subscribe" && r.params.id === "router:ready:item").length;
      const before = subscribes();
      load(host, `${ORIGIN}/item?id=8`, { index: 1 });
      await tick();
      assert.equal(subscribes(), before + 1);
      assert.equal(router.status().status, "error");
      router.destroy();
    } finally {
      console.warn = warn;
    }
  });

  test("a leave guard asks before Back leaves the screen", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    router.navigate({ screen: "saved" });
    router.setLeaveGuard("Discard the draft?");
    const asked = [];
    router.onConfirmLeave((message, leave) => { asked.push(message); leave(); });
    host.event("back", {});
    await tick(5);
    assert.deepEqual(asked, ["Discard the draft?"]);
    assert.equal(router.screen().id, "feed");
    router.destroy();
  });

  test("the router saves its state for a recreated UI", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    router.navigate({ screen: "saved", params: { tab: "all" } });
    await tick(600);
    const save = host.requests.findLast(r => r.method === "session.save");
    assert.equal(save.params.version, COMPAT.sessionState);
    assert.equal(save.params.state.router.overlay[0].id, "saved");
    assert.deepEqual(save.params.state.router.overlay[0].params, { tab: "all" });
    router.destroy();
  });
});

describe("entities", () => {
  test("a watch with entity files its records by key or by field, and forget clears them", async () => {
    const host = fakeHost();
    const hacklet = await connect({ transport: host.transport, url: "https://applet.local/" });
    const context = hacklet.context();
    load(host, START);
    const posts = context.watch("posts", { reader: "posts" }, { entity: { kind: "post" } });
    const author = context.watch("author", { reader: "author" }, { entity: { kind: "user", key: "name" } });
    await tick();
    host.event("page.emit", {
      context: "primary", generation, stream: "posts", kind: "snapshot", seq: 1, view: { generation, n: 0, url: START }, url: START, at: 5,
      data: { status: "ready", order: ["7"], records: { 7: { title: "Seven" } } },
    });
    snapshot(host, "author", START, { name: "ada", karma: 3 });
    await tick(150);
    assert.deepEqual(hacklet.entities.get("post", "7"), { title: "Seven" });
    assert.deepEqual(hacklet.entities.get("user", "ada"), { name: "ada", karma: 3 });
    context.forget({ keepInputs: true });
    assert.equal(hacklet.entities.get("post", "7"), undefined);
    posts.close();
    author.close();
  });
});

describe("commands", () => {
  const invokes = host => host.requests.filter(r => r.method === "page.call" && r.params.op === "invoke");
  async function bound(respond, limits) {
    const { host, hacklet } = await start({}, { respond, limits });
    load(host, START);
    await tick();
    return { host, context: hacklet.context("primary") };
  }

  test("a command the page runs is done, with its value", async () => {
    const { context } = await bound(message => ({ result: message.params?.op === "invoke" ? 7 : {} }));
    const result = await context.command("count");
    assert.equal(result.outcome, "done");
    assert.equal(result.value, 7);
    assert.equal(result.action.outcome, "observed");
  });

  test("a refusal is failed and a cancel is failed with CANCELLED", async () => {
    let answer = { outcome: "failed", code: "TARGET_NOT_FOUND" };
    const { context } = await bound(message => ({ result: message.params?.op === "invoke" ? answer : {} }));
    assert.deepEqual([(await context.command("vote")).outcome, (await context.command("vote")).code], ["failed", "TARGET_NOT_FOUND"]);
    answer = { outcome: "cancelled" };
    const cancelled = await context.command("vote");
    assert.deepEqual([cancelled.outcome, cancelled.code], ["failed", "CANCELLED"]);
  });

  test("an input that may have run is retry with UNKNOWN and is never sent twice", async () => {
    const { host, context } = await bound(message => message.params?.op === "invoke"
      ? { error: { code: "CONTEXT_REPLACED", message: "replaced", details: { dispatched: true } } }
      : { result: {} });
    const result = await context.command("vote", undefined, { onNavigate: "retry" });
    assert.deepEqual([result.outcome, result.code], ["retry", "UNKNOWN"]);
    assert.equal(invokes(host).length, 1);
  });

  test("a page that is not ready is retry at once under cancel", async () => {
    const { host, hacklet } = await start();
    const result = await hacklet.context("primary").command("vote");
    assert.deepEqual([result.outcome, result.code], ["retry", "NOT_READY"]);
    assert.equal(host.methods().includes("page.call:invoke"), false);
  });

  test("under retry a command waits for the bound page and runs there", async () => {
    const { host, hacklet } = await start({}, { respond: message => ({ result: message.params?.op === "invoke" ? "ok" : {} }) });
    const pending = hacklet.context("primary").command("vote", undefined, { onNavigate: "retry" });
    await tick(5);
    load(host, START);
    const result = await pending;
    assert.deepEqual([result.outcome, result.value], ["done", "ok"]);
  });

  test("under retry a replaced document runs the command once more on the next one", async () => {
    let first = true;
    const { host, context } = await bound(message => {
      if (message.params?.op !== "invoke") return { result: {} };
      if (first) {
        first = false;
        return { error: { code: "CONTEXT_REPLACED", message: "replaced", details: { dispatched: false } } };
      }
      return { result: "ok" };
    });
    const pending = context.command("vote", undefined, { onNavigate: "retry" });
    await tick(5);
    load(host, START);
    const result = await pending;
    assert.deepEqual([result.outcome, result.value], ["done", "ok"]);
    assert.equal(invokes(host).length, 2);
  });

  test("the deadline settles a command the page never answers, and the late answer is ignored", async () => {
    const { context } = await bound(message => message.params?.op === "invoke" ? null : { result: {} });
    const started = Date.now();
    const result = await context.command("vote", undefined, { deadlineMs: 40 });
    assert.deepEqual([result.outcome, result.code], ["retry", "DEADLINE"]);
    assert.ok(Date.now() - started < 500);
  });

  test("under retry a page that never binds settles as DEADLINE", async () => {
    const { hacklet } = await start();
    const result = await hacklet.context("primary").command("vote", undefined, { onNavigate: "retry", deadlineMs: 30 });
    assert.deepEqual([result.outcome, result.code], ["retry", "DEADLINE"]);
  });

  test("invoke keeps its ActionResult and is bounded by the deadline", async () => {
    const { context } = await bound(message => message.params?.op === "invoke" ? null : { result: {} });
    const result = await context.invoke("vote", undefined, { deadlineMs: 30 });
    assert.deepEqual([result.outcome, result.code], ["unknown", "DEADLINE"]);
  });
});

describe("bound values", () => {
  test("a watch opened after a navigation started never presents the page being left", async () => {
    const host = fakeHost();
    const hacklet = await connect({ transport: host.transport, url: "https://applet.local/" });
    const context = hacklet.context();
    load(host, START);
    await tick();
    const ITEM = `${ORIGIN}/item?id=1`;
    await context.navigate(ITEM, { sameDocument: true });
    const thread = context.watch("thread", { reader: "thread" });
    await tick();
    // The page being left answers first.
    snapshot(host, "thread", START, "home");
    await tick(20);
    assert.deepEqual([thread.get().bound, thread.get().value], [false, null]);
    host.event("context.navigated", {
      id: "primary", url: ITEM, generation, index: 1, size: 2, canGoBack: true, canGoForward: false, sameDocument: true, reload: false,
    });
    host.event("page.emit", {
      context: "primary", generation, stream: "thread", kind: "snapshot", seq: 2, view: { generation, n: 1, url: ITEM }, url: ITEM,
      data: { status: "ready", value: "post" },
    });
    await tick(20);
    assert.deepEqual([thread.get().bound, thread.get().value], [true, "post"]);
    thread.close();
  });

  test("a watch a state listener opens during a navigation is placed at the new entry, and the new page's value binds", async () => {
    const host = fakeHost();
    const hacklet = await connect({ transport: host.transport, url: "https://applet.local/" });
    const context = hacklet.context();
    load(host, START);
    await tick();
    const ITEM = `${ORIGIN}/item?id=1`;
    let thread = null;
    const off = context.subscribe(() => {
      if (!thread && context.state.url === ITEM) thread = context.watch("thread", { reader: "thread" });
    });
    host.event("context.navigated", {
      id: "primary", url: ITEM, generation, index: 1, size: 2, canGoBack: true, canGoForward: false, sameDocument: true, reload: false,
    });
    await tick();
    assert.ok(thread);
    snapshot(host, "thread", ITEM, "post");
    await tick(20);
    assert.deepEqual([thread.get().bound, thread.get().value], [true, "post"]);
    off();
    thread.close();
  });
});

describe("navigations that never commit", () => {
  const ITEM = `${ORIGIN}/item?id=1`;
  async function watching(hostOptions) {
    const host = fakeHost(hostOptions);
    const hacklet = await connect({ transport: host.transport, url: "https://applet.local/" });
    const context = hacklet.context();
    load(host, START);
    const posts = context.watch("posts", { reader: "posts" });
    await tick();
    snapshot(host, "posts", START, [1, 2]);
    await tick(20);
    return { host, hacklet, context, posts };
  }

  test("a started load that never commits presents the current page again", async () => {
    const { host, context, posts } = await watching({ limits: { actionTimeoutMs: 40 } });
    await context.navigate(ITEM);
    assert.equal(posts.get().value, null);
    host.event("context.started", { id: "primary", url: ITEM });
    await tick(80);
    assert.deepEqual(posts.get().value, [1, 2]);
    posts.close();
  });

  test("a gone document presents its own value, with the error", async () => {
    const { host, context, posts } = await watching();
    await context.navigate(ITEM);
    host.event("context.gone", { id: "primary", code: "NOT_READY", message: "gone" });
    await tick();
    assert.deepEqual([posts.get().status, posts.get().value], ["error", [1, 2]]);
    posts.close();
  });

  test("a navigation the router fails presents the current page again", async () => {
    const { host, hacklet, posts } = await watching();
    const router = createRouter(hacklet, { routes });
    snapshot(host, "router:ready:feed", START, true);
    await tick();
    router.navigate({ url: ITEM });
    assert.equal(posts.get().value, null);
    await tick(READY_MS + 20);
    assert.equal(router.status().error.code, "NOT_READY");
    assert.deepEqual(posts.get().value, [1, 2]);
    posts.close();
    router.destroy();
  });
});

describe("in-page navigation", () => {
  const ITEM = `${ORIGIN}/item?id=1`;
  const navigates = host => host.requests.filter(r => r.method === "context.navigate").map(r => r.params.sameDocument === true);

  test("navigate asks for in-page routing by the route's or the router's mode, where Hacklet has it", async () => {
    const off = await start({ navigation: "inPage" });
    load(off.host, START);
    await tick();
    off.router.navigate({ url: ITEM });
    assert.deepEqual(navigates(off.host), [false]);
    off.router.destroy();

    const on = await start({ navigation: "inPage" }, { limits: { inPageNavigation: true } });
    load(on.host, START);
    await tick();
    on.router.navigate({ url: ITEM });
    on.router.navigate({ url: `${ORIGIN}/item?id=2`, sameDocument: false });
    assert.deepEqual(navigates(on.host), [true, false]);
    on.router.destroy();

    const byRoute = await start({ routes: routes.map(r => r.id === "item" ? { ...r, navigation: "inPage" } : r) }, { limits: { inPageNavigation: true } });
    load(byRoute.host, START);
    await tick();
    byRoute.router.navigate({ url: ITEM });
    byRoute.router.navigate({ url: START, mode: "replace" });
    assert.deepEqual(navigates(byRoute.host), [true, false]);
    byRoute.router.destroy();
  });

  test("navigate passes the link hint as linkHint on context.navigate, and omits it when not given", async () => {
    const { host, router } = await start();
    load(host, START);
    await tick();
    router.navigate({ url: ITEM, linkHint: "absent" });
    router.navigate({ url: `${ORIGIN}/item?id=2`, linkHint: "present" });
    router.navigate({ url: `${ORIGIN}/item?id=3` });
    const params = host.requests.filter(r => r.method === "context.navigate").map(r => r.params);
    assert.deepEqual(params.map(p => p.linkHint), ["absent", "present", undefined]);
    assert.equal("linkHint" in params[2], false);
    router.destroy();

    const hacklet = await connect({ transport: fakeHost().transport, url: "https://applet.local/" });
    await assert.rejects(hacklet.context().navigate(ITEM, { linkHint: "maybe" }), { code: "INVALID_ARGUMENT", message: /linkHint/ });
  });

  test("a page reached in-page that stays loading past its deadline is reloaded once, then expires", async () => {
    const { host, router } = await start({ navigation: "inPage" }, { limits: { inPageNavigation: true } });
    load(host, START);
    await tick();
    snapshot(host, "router:ready:feed", START, true);
    await tick(READY_MS + 20);
    router.navigate({ url: ITEM });
    host.event("context.navigated", {
      id: "primary", url: ITEM, generation, index: 1, size: 2, canGoBack: true, canGoForward: false, sameDocument: true, reload: false,
    });
    await tick();
    assert.equal(router.screen().id, "item");
    const reloads = () => host.methods().filter(m => m === "context.reload").length;
    assert.equal(reloads(), 0);
    await tick(READY_MS + 20);
    assert.equal(reloads(), 1);
    assert.equal(router.state.contexts.primary.page.expired, false);
    await tick(READY_MS + 20);
    assert.equal(reloads(), 1);
    assert.equal(router.state.contexts.primary.page.expired, true);
    router.destroy();
  });

  test("an in-page page that was ready is not reloaded when it loads again", async () => {
    const { host, router } = await start({ navigation: "inPage" }, { limits: { inPageNavigation: true } });
    load(host, START);
    await tick();
    snapshot(host, "router:ready:feed", START, true);
    await tick(READY_MS + 20);
    router.navigate({ url: ITEM });
    host.event("context.navigated", {
      id: "primary", url: ITEM, generation, index: 1, size: 2, canGoBack: true, canGoForward: false, sameDocument: true, reload: false,
    });
    await tick();
    snapshot(host, "router:ready:item", ITEM, true);
    await tick();
    assert.equal(router.status().status, "ready");
    // The website takes the page's content out of the DOM: the page reports loading again.
    snapshot(host, "router:ready:item", ITEM, false, 2);
    await tick();
    assert.equal(router.status().status, "loading");
    await tick(READY_MS + 20);
    assert.equal(host.methods().filter(m => m === "context.reload").length, 0);
    router.destroy();
  });

  for (const ready of [true, false]) {
    test(`Back shortly before the deadline of an in-page visit ${ready ? "" : "that was never ready "}does not reload the page being left`, async () => {
      const { host, router } = await start({ navigation: "inPage" }, { limits: { inPageNavigation: true } });
      load(host, START);
      await tick();
      snapshot(host, "router:ready:feed", START, true);
      await tick(READY_MS + 20);
      router.navigate({ url: ITEM });
      host.event("context.navigated", {
        id: "primary", url: ITEM, generation, index: 1, size: 2, canGoBack: true, canGoForward: false, sameDocument: true, reload: false,
      });
      await tick();
      if (ready) snapshot(host, "router:ready:item", ITEM, true);
      await tick(READY_MS - 10);
      router.back();
      await tick(READY_MS);
      assert.equal(host.methods().filter(m => m === "context.reload").length, 0);
      host.event("context.navigated", {
        id: "primary", url: START, generation, index: 0, size: 2, canGoBack: false, canGoForward: true, sameDocument: true, reload: false,
      });
      await tick();
      assert.equal(router.screen().key, "primary:0");
      assert.equal(router.screen().id, "feed");
      assert.equal(host.methods().filter(m => m === "context.reload").length, 0);
      router.destroy();
    });
  }

  test("the first in-page visit to a route becomes ready without a second navigation", async () => {
    const { host, router } = await start({ navigation: "inPage" }, { limits: { inPageNavigation: true } });
    load(host, START);
    await tick();
    snapshot(host, "router:ready:feed", START, true);
    await tick(READY_MS + 20);
    router.navigate({ url: ITEM });
    host.event("context.navigated", {
      id: "primary", url: ITEM, generation, index: 1, size: 2, canGoBack: true, canGoForward: false, sameDocument: true, reload: false,
    });
    await tick();
    snapshot(host, "router:ready:item", ITEM, true);
    await tick(READY_MS + 20);
    assert.equal(router.screen().id, "item");
    assert.equal(router.status().status, "ready");
    assert.equal(host.methods().filter(m => m === "context.reload" || m === "context.navigate").length, 1);
    router.destroy();
  });

  test("a page the shell already loaded in full after an in-page navigation is not reloaded again", async () => {
    const { host, router } = await start({ navigation: "inPage" }, { limits: { inPageNavigation: true } });
    load(host, START);
    await tick();
    snapshot(host, "router:ready:feed", START, true);
    await tick(READY_MS + 20);
    router.navigate({ url: ITEM });
    host.event("context.navigated", {
      id: "primary", url: ITEM, generation, index: 1, size: 2, canGoBack: true, canGoForward: false, sameDocument: true, reload: false,
    });
    await tick();
    // The website did not route: the shell loads the same entry as a new document.
    load(host, ITEM, { index: 1, size: 2 });
    await tick(READY_MS + 20);
    assert.equal(host.methods().filter(m => m === "context.reload").length, 0);
    router.destroy();
  });
});

describe("discard", () => {
  test("the hello offers discard, and context.active is sent only where the host follows it", async () => {
    const plain = await start();
    assert.deepEqual(plain.host.hellos[0].client, { discard: true });
    assert.ok(!plain.host.methods().includes("context.active"));
    plain.router.destroy();

    const { host, router } = await start({}, { limits: { discard: true } });
    const sent = host.requests.filter(r => r.method === "context.active");
    assert.deepEqual(sent.map(r => r.params), [{ id: "primary" }]);
    load(host, START);
    await tick();
    assert.equal(host.requests.filter(r => r.method === "context.active").length, 1);
    router.destroy();
  });

  test("a discarded context loads again and its watches keep their data, stale", async () => {
    const { host, hacklet, router } = await start({}, { limits: { discard: true } });
    const context = hacklet.context("primary");
    load(host, START);
    const posts = context.watch("posts", { reader: "posts" });
    await tick();
    snapshot(host, "posts", START, [1, 2]);
    await tick(20);
    assert.equal(posts.get().bound, true);
    host.event("context.discarded", { id: "primary" });
    assert.deepEqual([context.state.bound, context.state.loading, context.state.error], [false, true, null]);
    const value = posts.get();
    assert.deepEqual([value.status, value.bound, value.stale, value.error], ["loading", false, true, null]);
    assert.deepEqual(value.value, [1, 2]);
    posts.close();
    router.destroy();
  });
});

describe("budget", () => {
  /** A clock and timers that move only when the test says so. */
  function fakeTime() {
    let time = 0;
    let next = 1;
    const due = new Map();
    return {
      now: () => time,
      timers: {
        setTimeout: (fn, ms) => { const id = next++; due.set(id, { at: time + ms, fn }); return id; },
        clearTimeout: id => { due.delete(id); },
      },
      advance(ms) {
        time += ms;
        for (const [id, timer] of [...due].sort((a, b) => a[1].at - b[1].at)) {
          if (timer.at > time || !due.has(id)) continue;
          due.delete(id);
          timer.fn();
        }
      },
    };
  }

  test("a paused budget keeps what is left", () => {
    const clock = fakeTime();
    const budget = createBudget(clock.now, clock.timers);
    let spent = 0;
    budget.start("a", 100, () => spent++);
    clock.advance(60);
    budget.setRunning("a", false);
    clock.advance(500);
    assert.equal(spent, 0);
    budget.setRunning("a", true);
    clock.advance(39);
    assert.equal(spent, 0);
    clock.advance(1);
    assert.equal(spent, 1);
    clock.advance(1000);
    assert.equal(spent, 1, "done runs once");
  });

  test("a key paused before its start waits, and a restart or cancel drops the old budget", () => {
    const clock = fakeTime();
    const budget = createBudget(clock.now, clock.timers);
    const spent = [];
    budget.setRunning("a", false);
    budget.start("a", 50, () => spent.push("first"));
    clock.advance(100);
    assert.deepEqual(spent, []);
    budget.start("a", 50, () => spent.push("second"));
    budget.setRunning("a", true);
    clock.advance(50);
    assert.deepEqual(spent, ["second"]);
    budget.start("b", 10, () => spent.push("b"));
    budget.cancel("b");
    clock.advance(100);
    assert.deepEqual(spent, ["second"]);
  });
});
