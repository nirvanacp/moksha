// Type-only imports: this module carries no code from the client, and no renderer.
import type { ErrorBody } from "@moksha/contracts";
import type { ContextHandle, Watch } from "../client/context.js";
import type { WatchValue } from "../client/watch.js";
import { sameItems, type Scheduler, type Store } from "./store.js";

/**
 * What a screen shows from a feed. `ready`: the page the context is on published it. `stale`: an
 * earlier copy (a navigation, a reload, a kept value) or the page failed after data came; the last
 * data stays. `loading`: nothing yet. `error`: the read failed and there is nothing to show.
 */
export type FeedStatus = "loading" | "stale" | "ready" | "error";

export interface FeedSnapshot<R = unknown, V = unknown> {
  /** Full lightweight order for a virtual list. items and keys describe only loaded rows. */
  window?: { keys: readonly string[]; range(start: number, end: number): void };
  status: FeedStatus;
  /** A list feed's keys in page order. */
  keys: readonly string[];
  /** A list feed's records in page order. */
  items: readonly R[];
  /** A value feed's value; null for a list feed or before any value. */
  value: V | null;
  /** False while the page offers more items. */
  complete: boolean;
  /** The page kept fewer items than it has. */
  truncated: boolean;
  /** Epoch milliseconds when the data last changed, or null without data. */
  updatedAt: number | null;
  error: ErrorBody | null;
}

export interface FeedStoreOptions {
  /** Opt in only when the view uses window.keys and window.range. */
  windowed?: boolean;
  /** The entity of a keyed feed, such as a thread id. */
  key?: string;
  /** Moksha keeps the last value on the phone and shows it, marked `stale`, at the next start. */
  persist?: boolean;
  /** Stores sharing a scheduler change together, once per flush. Without one, each change shows. */
  scheduler?: Scheduler;
  /** The watch id; default `name`, or `name:key` for a keyed feed. */
  id?: string;
}

export interface FeedStore<R = unknown, V = unknown> extends Store<FeedSnapshot<R, V>> {
  readonly subscribers?: number;
  readonly watch: Watch<V, R>;
  /** Closes the watch. */
  close(): void;
}

const WATCH_ID = /^[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}$/;

/**
 * A store over a page feed that the context's page module publishes with `page.feed(name, key)`.
 * The last items and value stay while the watch has none from the current page, so a list never
 * empties under the reader during a navigation; arrays keep their identity while their items do.
 */
export function feedStore<R = unknown, V = unknown>(context: ContextHandle, name: string, options: FeedStoreOptions = {}): FeedStore<R, V> {
  const { key, persist, scheduler } = options;
  const id = options.id ?? (key === undefined ? name : `${name}:${key}`);
  if (!WATCH_ID.test(id)) throw new TypeError(`Hacklet: "${id}" is not a valid watch id; pass options.id`);
  const watch = context.watch(id, key === undefined ? { reader: name } : { reader: name, key }, persist ? { persist: true } : options.windowed ? { windowed: true } : {}) as Watch<V, R>;

  let snapshot: FeedSnapshot<R, V> = {
    status: "loading", keys: [], items: [], value: null, complete: false, truncated: false, updatedAt: null, error: null,
  };
  let source: WatchValue<V, R> | null = null;
  let at = -1;
  let revision = watch.resetRevision;

  function compute(current: WatchValue<V, R>): FeedSnapshot<R, V> {
    const live = current.status === "ready" && !current.stale;
    const keep = revision === watch.resetRevision && !(live && current.bound);
    revision = watch.resetRevision;
    let keys: readonly string[] = current.order;
    if (watch.range) keys = keys.filter(key => Object.hasOwn(current.records, key));
    let items: readonly R[] = keys.map(k => current.records[k]);
    let value: V | null = current.value ?? null;
    if (keep && items.length === 0 && snapshot.items.length > 0) {
      keys = snapshot.keys;
      items = snapshot.items;
    }
    if (keep && value === null) value = snapshot.value;
    const has = items.length > 0 || value !== null;
    const status: FeedStatus = has
      ? (current.status === "error" ? "stale" : live ? "ready" : "stale")
      : (current.status === "error" ? "error" : live ? "ready" : "loading");
    const next: FeedSnapshot<R, V> = {
      status,
      window: watch.range ? { keys: keep && !current.order.length ? snapshot.window?.keys ?? keys : current.order, range: watch.range } : undefined,
      keys: sameItems(keys, snapshot.keys) ? snapshot.keys : keys,
      items: sameItems(items, snapshot.items) ? snapshot.items : items,
      value,
      complete: current.complete === true,
      truncated: current.truncated,
      updatedAt: current.updatedAt,
      error: current.error,
    };
    const same = next.window?.keys === snapshot.window?.keys && next.status === snapshot.status && next.keys === snapshot.keys && next.items === snapshot.items
      && next.value === snapshot.value && next.complete === snapshot.complete && next.truncated === snapshot.truncated
      && next.updatedAt === snapshot.updatedAt && next.error === snapshot.error;
    return same ? snapshot : next;
  }

  let subscribers = 0;
  let unwatch: (() => void) | null = null;
  if (scheduler) unwatch = watch.subscribe(() => scheduler.schedule());

  return {
    watch,
    get subscribers() { return subscribers; },
    subscribe(listener) {
      const off = scheduler ? scheduler.listen(listener) : watch.subscribe(listener);
      subscribers++;
      let active = true;
      return () => {
        if (!active) return;
        active = false;
        subscribers--;
        off();
      };
    },
    getSnapshot() {
      if (scheduler) {
        if (at === scheduler.version && revision === watch.resetRevision) return snapshot;
        at = scheduler.version;
      }
      const current = watch.get();
      if (current === source && revision === watch.resetRevision) return snapshot;
      source = current;
      snapshot = compute(current);
      return snapshot;
    },
    close() {
      unwatch?.();
      unwatch = null;
      watch.close();
    },
  };
}
