// No imports, so this module runs as it is in any renderer, or in Node.

/**
 * A value a renderer reads: `getSnapshot()` returns the same object until the data it holds
 * changes, and `subscribe` tells the renderer when to read again. React reads one with `useStore`
 * from `@moksha/react`; any other renderer calls the two functions itself.
 */
export interface Store<T> {
  subscribe(listener: () => void): () => void;
  getSnapshot(): T;
}

/**
 * Collects changes and tells listeners once per animation frame, or after 100 ms when frames stop
 * (a hidden document). Stores that share a scheduler change together, once per flush.
 */
export interface Scheduler {
  /** Bumped at every flush: a derived snapshot recomputes at most once per version. */
  readonly version: number;
  /** Asks for a flush; any number of calls before it make one. */
  schedule(): void;
  /** Calls `listener` after each flush. Returns an unsubscribe. */
  listen(listener: () => void): () => void;
}

/** The longest a scheduled flush waits when no animation frame comes. */
const FLUSH_MAX_MS = 100;

export function createScheduler(): Scheduler {
  const listeners = new Set<() => void>();
  let pending = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let frame: number | undefined;
  let version = 1;
  const flush = () => {
    if (!pending) return;
    pending = false;
    clearTimeout(timer);
    if (frame !== undefined && typeof cancelAnimationFrame === "function") cancelAnimationFrame(frame);
    frame = undefined;
    version++;
    for (const listener of [...listeners]) {
      try {
        listener();
      } catch (error) {
        console.error("Hacklet: a store listener failed", error);
      }
    }
  };
  return {
    get version() { return version; },
    schedule() {
      if (pending) return;
      pending = true;
      if (typeof requestAnimationFrame === "function") frame = requestAnimationFrame(flush);
      timer = setTimeout(flush, FLUSH_MAX_MS);
    },
    listen(listener) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
  };
}

/**
 * A store computed from other data once per flush of `scheduler`. `compute` gets the previous
 * snapshot; while `equal` (default `Object.is`) holds between it and the new one, the previous
 * snapshot is kept, so a renderer that compares by reference skips.
 */
export function derived<T>(scheduler: Scheduler, compute: (previous: T | undefined) => T, equal: (a: T, b: T) => boolean = Object.is): Store<T> {
  let snapshot: T | undefined;
  let computed = false;
  let at = 0;
  return {
    subscribe: listener => scheduler.listen(listener),
    getSnapshot() {
      if (!computed || at !== scheduler.version) {
        at = scheduler.version;
        const next = compute(snapshot);
        if (!computed || !equal(snapshot as T, next)) snapshot = next;
        computed = true;
      }
      return snapshot as T;
    },
  };
}

/** Two arrays hold the same items, compared by reference. */
export function sameItems<T>(a: readonly T[], b: readonly T[]): boolean {
  return a === b || (a.length === b.length && a.every((item, index) => item === b[index]));
}
