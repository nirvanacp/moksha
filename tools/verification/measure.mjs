import { readFile, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

// Instrument copies only. Both builds use the same extractor, DOM, search
// control and inspect operation. Keep the extra read after confirmation.
export async function instrument(dir, current = false) {
  const page = join(dir, 'src/page.ts');
  const main = join(dir, 'src/main.ts');
  const reference = name => readFile(new URL('./reference/src/' + name + '.ts', import.meta.url), 'utf8');
  const source = (await reference('page'))
    .replace('let source: Document;', 'let source: Document; let extracted = 0, published = 0, count = 0;')
    .replace('const rows = Array.from', 'const start = performance.now(); const rows = Array.from')
    .replace('page.feed("rows").publish', `extracted = Math.round((performance.now() - start) * 1000);
        count = rows.length;
        published = Date.now();
        page.feed("rows").publish`)
    .replace('commands: {', 'commands: { metrics: () => ({ extracted, published, count }),');
  let ui = (await reference('main'))
    .replace('function render() {', 'let received = 0, drawn = 0; function render() { const begin = performance.now();')
    .replace('const items = pages.flat();', 'if (pages.length === 50) received = Date.now(); const items = pages.flat();')
    .replace('list.replaceChildren(fragment);', 'list.replaceChildren(fragment); drawn = Math.round((performance.now() - begin) * 1000);')
    .replace(' : "Inspection failed";', ` : "Inspection failed";
        const sample = await context.command<{extracted:number, published:number, count:number}>("metrics", null);
        if (sample.outcome !== "done" || !sample.value) throw Error("missing sample");
        const metrics = document.createElement("p");
        metrics.textContent = ["Work", sample.value.count, sample.value.extracted, received - sample.value.published,
          pages.length, JSON.stringify(pages).length, list.childElementCount, drawn].join(" ");
        root.insertBefore(metrics, list);`);
  if (current) {
    ui = ui.replace('import { feedStore } from "hacklet/sdk/data";', '')
      .replace('const feed = feedStore<number[]>(context, "rows");', '')
      .replace('const { items: pages, status: state } = feed.getSnapshot();', 'const state = "ready";')
      .replace('function render() {', 'let pages: number[][] = []; function render() {')
      .replace('const unsubscribe = feed.subscribe(render);', '')
      .replace('client.onRetired(() => { unsubscribe(); feed.close(); router.destroy(); });', `const renderer = await client.openRenderer();
  await renderer.observe({
    query: { context: "primary", feed: "rows", arguments: {}, ownerScope: "memory", cache: "memory", projection: [] },
    range: { start: 0, end: 50 },
  }, batch => {
    pages = batch.orderedIds.map(key => batch.upserts[key] as number[]);
    render();
  }, () => { status.textContent = "Failed"; });
  client.onRetired(() => { router.destroy(); });`);
  }
  if (!ui.includes('metrics.textContent') || !source.includes('commands: { metrics:') ||
      current && (!ui.includes('renderer.observe') || ui.includes('feed.'))) throw Error('Reference source changed');
  if (!current && process.env.MOKSHA_MEASURE_CACHE === '1') {
    const cached = source.replace('readers: { rows:', 'readers: { launch: feed({ max: 32, persist: true }), rows:')
      .replace('const start = performance.now();', `page.feed("launch").publish(Array.from({ length: 32 }, (_, i) => ({
          key: String(i), value: { title: "Item " + i },
        })), { complete: true });
        const start = performance.now();`);
    ui = ui.replace('const root =', `const beginCache = performance.now();
  const launch = feedStore<{title:string}>(context, "launch", {persist:true});
  const marker = document.createElement("p");
  document.body.prepend(marker);
  const stop = launch.subscribe(() => {
    const { status, items } = launch.getSnapshot();
    if (items.length !== 32 || !items.every((row,i) => row.title === "Item " + i)) return;
    if (status === "stale" && !marker.textContent) {
      marker.textContent = "Replay " + Math.round((performance.now() - beginCache) * 1000);
    }
  });
  client.onRetired(() => { stop(); launch.close(); });
  const root =`);
    await writeFile(page, cached);
    await writeFile(main, ui);
    return;
  }
  await writeFile(page, current ? source.replace('hacklet/sdk/page', '@moksha/page') : source);
  await writeFile(main, current ? ui.replaceAll('hacklet/sdk', '@moksha/web') : ui);
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
  const dir = resolve(process.argv[2]);
  if (!dir.startsWith(resolve('target') + '/') || !dir.split('/').at(-1).startsWith('reference.')) {
    throw Error('Use a temporary reference build under target');
  }
  await instrument(dir);
}
