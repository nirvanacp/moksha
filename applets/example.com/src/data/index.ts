import type { Hacklet } from "hacklet/sdk";
import { createScheduler, feedStore, type FeedStore } from "hacklet/sdk/data";
import { FEEDS, type Link } from "../shared/types";

/**
 * The data layer: stores with `subscribe` and `getSnapshot`, and no UI framework, so any
 * renderer reads the same data (see `src/view/renderer.ts`).
 */
export interface AppData {
  /** The links of the page the `primary` context shows, kept while the next page loads. */
  links: FeedStore<Link>;
  close(): void;
}

export function createAppData(hacklet: Hacklet): AppData {
  // Stores sharing a scheduler change together, once per frame.
  const scheduler = createScheduler();
  const links = feedStore<Link>(hacklet.context("primary"), FEEDS.links, { scheduler });
  return {
    links,
    close() {
      links.close();
    },
  };
}

