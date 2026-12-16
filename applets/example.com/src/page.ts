import { definePageModule, feed } from "hacklet/sdk/page";
import { readLinks } from "./page/links";
import { FEEDS } from "./shared/types";

/**
 * The page module runs inside every website page the applet opens. It does not read lists from
 * the DOM on request: `start` publishes feeds, and the UI watches them through the data layer.
 * Read the site's own document. For changing lists, batch mutations and
 * publish only recognized rows. Never send your own site requests.
 */
export default definePageModule({
  readers: {
    // Keep rows in memory until a feed is proven safe to replay across accounts.
    [FEEDS.links]: feed({ max: 100 }),
  },
  start(page) {
    page.onDocument(doc => page.feed(FEEDS.links).publish(readLinks(doc), { complete: true }));
  },
});
