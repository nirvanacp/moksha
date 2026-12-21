import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { MokshaProvider, useRenderer, useRow, useSelection } from "@moksha/react/core";
import { projectedStore } from "@moksha/core";

async function exercise() {
  const surface = document.createElement("div");
  document.body.append(surface);
  const root = createRoot(surface);
  const until = async (condition, code) => {
    const deadline = performance.now() + 5000;
    while (!condition()) {
      if (performance.now() > deadline) throw Error(code);
      await new Promise(resolve => setTimeout(resolve, 16));
    }
  };
  let send, opened = 0, closed = 0, unsubscribed = 0, rowRenders = 0, countRenders = 0;
  let lifecycle;
  const renderer = {
    on(name, listener) {
      if (name !== "lifecycle" || lifecycle) throw Error("listener");
      lifecycle = listener;
      return () => { lifecycle = undefined; };
    },
    ready: { route: { name: "restored" } },
    async observe(_, apply) {
      send = apply;
      return { async close() { unsubscribed++; } };
    },
    async close() { closed++; },
  };
  const rows = projectedStore(Promise.resolve(renderer), {}, (value, _, old) => old?.n === value.n ? old : value);
  function Row() {
    rowRenders++;
    const item = useRow(rows, "a");
    return <span>{useRenderer().ready.route.name}:{item?.n ?? "waiting"}</span>;
  }
  function Count() {
    countRenders++;
    const count = useSelection(rows, data => ({ size: data.items.length }), (a, b) => a.size === b.size);
    return <span>/{count.size}</span>;
  }
  function render(open) {
    root.render(<StrictMode><MokshaProvider open={open} failed={() => "failed"} pending="pending">
      <Row/><Count/>
    </MokshaProvider></StrictMode>);
  }
  render(async () => { opened++; return renderer; });
  await until(() => surface.textContent === "restored:waiting/0", "mount");
  function publish(revision, a, b) {
    send({ kind: "snapshot", revision, generation: "1", turn: "0", ownerEpoch: "1",
      start: 0, total: 2, offset: 0, orderedIds: ["a", "b"], upserts: { a: { n: a }, b: { n: b } }, truncated: false });
  }
  publish("1", 1, 2);
  await until(() => surface.textContent === "restored:1/2", "first");
  const before = [rowRenders, countRenders];
  publish("2", 1, 3);
  await new Promise(resolve => setTimeout(resolve, 100));
  if (before[0] !== rowRenders || before[1] !== countRenders) throw Error("equality");
  publish("3", 4, 3);
  await until(() => surface.textContent === "restored:4/2", "update");
  if (countRenders !== before[1] || opened !== 1) throw Error("strict");
  lifecycle({ state: "closed" });
  await until(() => surface.textContent === "failed", "retired");
  let resolveLate;
  render(() => new Promise(resolve => { resolveLate = resolve; }));
  await until(() => closed === 1 && resolveLate && surface.textContent === "pending", "replace");
  if (lifecycle) throw Error("listener leak");
  root.unmount();
  resolveLate(renderer);
  await until(() => closed === 2, "late");
  await rows.close();
  if (unsubscribed !== 1) throw Error("teardown");
}

exercise().then(() => { globalThis.sdkResult = "passed"; }, error => {
  globalThis.sdkResult = String(error.message).slice(0, 80);
});