import type { runtime } from "@moksha/contracts";
import type { Renderer, RendererWatch } from "../client/renderer.js";
import type { Store } from "./store.js";

export interface ProjectedRows<T> {
  readonly status: "loading" | "ready" | "error";
  readonly keys: readonly string[];
  readonly items: readonly T[];
  readonly start: number;
  readonly total: number;
  readonly error?: Error;
}

export interface ProjectedStore<T> extends Store<ProjectedRows<T>> {
  refresh(): Promise<runtime.Revision>;
  setVisibleRange(range: runtime.Bounds): Promise<void>;
  close(): Promise<void>;
}

/** Commit a bounded viewport atomically. A replacement always starts at offset zero. */
export function projectedStore<T>(renderer: Promise<Renderer>, input: runtime.Observe,
  read: (value: unknown, key: string, previous?: T) => T): ProjectedStore<T> {
  const listeners = new Set<() => void>();
  let snapshot: ProjectedRows<T> = { status: "loading", items: [], keys: [], start: 0, total: 0 };
  let previous = new Map<string, T>();
  let assembly: { id: string; start: number; total: number; rows: Map<string, T> } | undefined;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let closed = false;
  function reset() {
    clearTimeout(timer);
    assembly = undefined;
  }
  function publish(next: ProjectedRows<T>) {
    snapshot = next;
    for (const listener of listeners) listener();
  }
  function fail(reason: unknown) {
    reset();
    if (!closed) publish({ ...snapshot, status: "error", error: reason instanceof Error ? reason : new Error("Read failed") });
  }
  function accept(batch: runtime.Feed) {
    if (closed) return;
    const { start, total, offset } = batch;
    if (batch.kind !== "snapshot" || start === undefined || total === undefined || offset === undefined)
      throw Error("Expected a projected snapshot");
    const id = [batch.ownerEpoch, batch.generation, batch.turn, batch.revision].join("/");
    if (offset === 0) {
      reset();
      assembly = { id, start, total, rows: new Map() };
      timer = setTimeout(() => fail(Error("Incomplete row window")), 10000);
    }
    if (!assembly || assembly.id !== id || assembly.total !== total || assembly.rows.size !== offset ||
        assembly.start + offset !== start || start + batch.orderedIds.length > total ||
        offset + batch.orderedIds.length > 768) throw Error("Unexpected row window");
    for (const key of batch.orderedIds) {
      if (assembly.rows.has(key) || !Object.hasOwn(batch.upserts, key)) throw Error("Invalid row key");
      assembly.rows.set(key, read(batch.upserts[key], key, previous.get(key)));
    }
    if (batch.truncated) {
      if (!batch.orderedIds.length || batch.continuation !== String(assembly.rows.size)) throw Error("Invalid continuation");
      return;
    }
    const beginning = assembly.start;
    previous = assembly.rows;
    reset();
    const keys = [...previous.keys()];
    const items = [...previous.values()];
    if (snapshot.status === "ready" && snapshot.start === beginning && snapshot.total === total &&
        snapshot.keys.length === keys.length && keys.every((key, i) =>
          snapshot.keys[i] === key && Object.is(snapshot.items[i], items[i]))) return;
    publish({ status: "ready", total, start: beginning, keys, items });
  }
  const watch: Promise<RendererWatch | undefined> = renderer.then(async connection => {
    if (closed) return;
    return connection.observe(input, batch => {
      try { accept(batch); } catch (error) { reset(); throw error; }
    }, fail);
  }).catch(error => { fail(error); return undefined; });
  return {
    subscribe(listener) {
      if (!closed) listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
    getSnapshot: () => snapshot,
    async refresh() {
      const subscription = await watch;
      if (closed || !subscription) throw Error("No active subscription");
      return subscription.refresh();
    },
    async setVisibleRange(range) {
      const subscription = await watch;
      if (!closed) await subscription?.setVisibleRange(range);
    },
    async close() {
      if (closed) return;
      closed = true;
      reset();
      previous.clear();
      listeners.clear();
      await (await watch)?.close();
    },
  };
}
