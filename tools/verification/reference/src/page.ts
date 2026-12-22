import { definePageModule, feed } from "hacklet/sdk/page";

// Keep generated data detached. No edits, submissions or storage on the public origin.
let source: Document;
export default definePageModule({
  readers: { rows: feed({ max: 50 }) },
  start(page) {
    page.onDocument(doc => {
      if (doc.title !== "Example Domain") return;
      source = doc.implementation.createHTMLDocument();
      const list = source.createElement("ol");
      source.body.append(list);
      for (let i = 1; i <= 5000; i++) {
        const row = source.createElement("li");
        row.textContent = String(i);
        list.append(row);
      }
      setTimeout(() => {
        const rows = Array.from(list.children, row => Number(row.textContent));
        page.feed("rows").publish(Array.from({ length: 50 }, (_, i) => ({
          key: String(i), value: rows.slice(i * 100, (i + 1) * 100),
        })), { complete: true });
      }, 500);
    });
  },
  commands: {
    inspect: (_, id: number) => Number(source.querySelector("ol")?.children[id - 1]?.textContent),
  },
});
