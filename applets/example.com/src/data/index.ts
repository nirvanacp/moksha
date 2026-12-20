import type { Hacklet } from "@moksha/web";
import { projectedStore, type ProjectedStore } from "@moksha/web/data";
import { FEEDS, type Link } from "../shared/types";

export interface AppData {
  links: ProjectedStore<Link>;
  close(): void;
}

function link(value: unknown, _key: string, old?: Link): Link {
  const row = value as Partial<Link> | null;
  if (!row || typeof row.url !== "string" || typeof row.text !== "string" || typeof row.around !== "string" ||
      !/^https?:\/\//.test(row.url)) throw Error("Invalid link");
  if (old && old.url === row.url && old.text === row.text && old.around === row.around) return old;
  return { url: row.url, text: row.text, around: row.around };
}

export function createAppData(hacklet: Hacklet): AppData {
  const renderer = hacklet.openRenderer();
  const links = projectedStore(renderer, {
    query: { context: "primary", feed: FEEDS.links, arguments: {}, ownerScope: "memory",
      projection: ["url", "text", "around"], cache: "memory" },
    range: { start: 0, end: 100 },
  }, link);
  return {
    links,
    close() {
      void links.close().finally(async () => (await renderer).close()).catch(() => {});
    },
  };
}
