import { connect } from "@moksha/web";
import { createRouter } from "@moksha/web/router";

async function start() {
  const client = await connect();
  const router = createRouter(client, {
    routes: [{ id: "home", pattern: "/", screen: "home", context: "primary" }],
    decide: () => "custom",
  });
  const primary = client.context("primary");
  const root = document.getElementById("root")!;
  const status = document.createElement("h2");
  const confirmation = document.createElement("div");
  const list = document.createElement("section");
  status.textContent = "Waiting for feed";
  root.append(status, confirmation, list);
  requestAnimationFrame(() => requestAnimationFrame(() => client.ready()));
  const renderer = await client.openRenderer();
  await renderer.observe({
    query: { context: "primary", feed: "rows", arguments: {}, ownerScope: "memory", cache: "memory", projection: [] },
    range: { start: 0, end: 1 },
  }, batch => {
    if (batch.total !== 50 || batch.orderedIds.length !== 2 || batch.start !== 0) throw Error("Wrong projection");
    const visible = batch.upserts["0"] as number[];
    if (visible.length !== 100 || visible[0] !== 1 || visible[99] !== 100) throw Error("Invalid rows");
    const fragment = document.createDocumentFragment();
    for (const id of visible) {
      const button = document.createElement("button");
      button.style.cssText = "display:block;width:100%;height:52px";
      button.textContent = "Inspect row " + id;
      button.onclick = async () => {
        const result = await primary.command<number>("inspect", id);
        confirmation.textContent = result.outcome === "done" && result.value === id
          ? "Confirmed row " + id : "Inspection failed";
      };
      fragment.append(button);
    }
    list.replaceChildren(fragment);
    status.textContent = "ready " + batch.total * 100;
  }, error => { status.textContent = error.message; });
  client.onRetired(() => { router.destroy(); });
}
void start();
