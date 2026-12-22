import { connect } from "hacklet/sdk";
import { feedStore } from "hacklet/sdk/data";
import { createRouter } from "hacklet/sdk/router";

async function start() {
  const client = await connect();
  const router = createRouter(client, {
    routes: [{ id: "home", pattern: "/", screen: "home", context: "primary" }],
    decide: () => "custom",
  });
  const context = client.context("primary");
  const feed = feedStore<number[]>(context, "rows");
  const root = document.getElementById("root")!;
  const status = document.createElement("h2");
  status.textContent = "Waiting for feed";
  const confirmation = document.createElement("div");
  const list = document.createElement("section");
  const search = document.createElement("input");
  search.placeholder = "Search rows";
  function render() {
    const { items: pages, status: state } = feed.getSnapshot();
    const items = pages.flat();
    status.textContent = state + " " + items.length;
    const fragment = document.createDocumentFragment();
    for (const id of items) {
      if (!String(id).includes(search.value)) continue;
      const button = document.createElement("button");
      button.style.cssText = "display:block;width:100%;height:52px";
      button.textContent = "Inspect row " + id;
      button.onclick = async () => {
        confirmation.textContent = "Checking " + id;
        const result = await context.command<number>("inspect", id);
        confirmation.textContent = result.outcome === "done" && result.value === id
          ? "Confirmed row " + id : "Inspection failed";
      };
      fragment.append(button);
    }
    list.replaceChildren(fragment);
  }
  search.oninput = render;
  root.append(status, search, confirmation, list);
  const unsubscribe = feed.subscribe(render);
  render();
  requestAnimationFrame(() => requestAnimationFrame(() => client.ready()));
  client.onRetired(() => { unsubscribe(); feed.close(); router.destroy(); });
}
void start();
