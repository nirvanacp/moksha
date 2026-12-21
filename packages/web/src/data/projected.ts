import type { runtime } from "@moksha/contracts";
import type { Renderer, RendererWatch } from "../client/renderer.js";
import type { Store } from "./store.js";

export interface ProjectedRows<T> {
  readonly status: "loading" | "ready" | "error";
  readonly cached: boolean;
  readonly ageMs: string;
  readonly keys: readonly string[];
  readonly items: readonly T[];
  readonly start: number;
  readonly total: number;
  readonly error?: Error;
}

export interface ProjectedStore<T> extends Store<ProjectedRows<T>> {
  getRow(key: string): T | undefined;
  subscribeRow(key: string, listener: () => void): () => void;
  refresh(): Promise<runtime.Revision>;
  setVisibleRange(range: runtime.Bounds): Promise<void>;
  close(): Promise<void>;
}

/** Commit a bounded viewport atomically. A replacement always starts at offset zero. */
export function projectedStore<T>(renderer: Promise<Pick<Renderer, "observe">>, input: runtime.Observe,
  read: (value: unknown, key: string, previous?: T) => T): ProjectedStore<T> {
  const listeners = new Set<() => void>();
  const observers = new Map<string, Set<() => void>>();
  let scope: string | undefined;
  let closing: Promise<void> | undefined;
  let snapshot: ProjectedRows<T> = { status: "loading", cached: false, ageMs: "0", items: [], keys: [], start: 0, total: 0 };
  let previous = new Map<string, T>();
  let assembly: { id: string; start: number; total: number; rows: Map<string, T> } | undefined;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let closed = false;
  function reset() {
    clearTimeout(timer);
    assembly = undefined;
  }
  function publish(next: ProjectedRows<T>, rows = new Map<string, T>()) {
    const notify = new Set(listeners);
    for (const [id, callbacks] of observers) {
      if (previous.has(id) !== rows.has(id) || !Object.is(previous.get(id), rows.get(id))) {
        for (const callback of callbacks) notify.add(callback);
      }
    }
    previous = rows;
    Object.freeze(next.keys);
    Object.freeze(next.items);
    snapshot = Object.freeze(next);
    for (const listener of notify) {
      if (closed) break;
      listener();
    }
  }
  function fail(reason: unknown) {
    reset();
    if (closed) return;
    const error = reason instanceof Error ? reason : new Error("Read failed");
    const code = (reason as { fault?: runtime.Fault } | null)?.fault?.code;
    if (!snapshot.cached && input.query?.cache === "public" && (code === "deadline" || code === "unavailable")) {
      publish({ ...snapshot, status: "error", error }, previous);
      return;
    }
    scope = undefined;
    publish({ cached: false, ageMs: "0", keys: [], items: [], start: 0, total: 0, status: "error", error });
  }
  function accept(batch: runtime.Feed) {
    if (closed) return;
    const incoming = [batch.ownerEpoch, batch.generation, batch.turn].join("/");
    if (scope !== undefined && scope !== incoming) {
      reset();
      publish({ status: "loading", cached: false, ageMs: "0", items: [], keys: [], start: 0, total: 0 });
      if (closed) return;
    }
    scope = incoming;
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
    const rows = assembly.rows;
    reset();
    const keys = [...rows.keys()];
    const items = [...rows.values()];
    const cached = batch.cached === true;
    const ageMs = batch.ageMs ?? "0";
    if (snapshot.status === "ready" && snapshot.cached === cached && (!cached || ageMs === snapshot.ageMs) &&
        snapshot.start === beginning && snapshot.total === total &&
        snapshot.keys.length === keys.length && keys.every((key, i) =>
          snapshot.keys[i] === key && Object.is(snapshot.items[i], items[i]))) return;
    publish({ status: "ready", cached, ageMs, total, start: beginning, keys, items }, rows);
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
    getRow: key => previous.get(key),
    subscribeRow(key, listener) {
      if (closed) return () => {};
      const callbacks = observers.get(key) ?? new Set();
      callbacks.add(listener);
      observers.set(key, callbacks);
      return () => {
        callbacks.delete(listener);
        if (!callbacks.size && observers.get(key) === callbacks) observers.delete(key);
      };
    },
    async refresh() {
      const subscription = await watch;
      if (closed || !subscription) throw Error("No active subscription");
      return subscription.refresh();
    },
    async setVisibleRange(range) {
      const subscription = await watch;
      if (closed || !subscription) throw Error("No active subscription");
      await subscription.setVisibleRange(range);
    },
    close() {
      if (closing) return closing;
      closed = true;
      reset();
      previous.clear();
      listeners.clear();
      observers.clear();
      snapshot = { status: "loading", cached: false, ageMs: "0", items: [], keys: [], start: 0, total: 0 };
      closing = watch.then(subscription => subscription?.close());
      return closing;
    },
  };
}
