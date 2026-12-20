// No imports, so the tests run this module directly.

/** Files a watch's records as entities, so another screen can draw one before its page answers. */
export interface EntitySpec {
  /** The entity kind, such as "post". */
  kind: string;
  /** The record field that holds the entity's key; default: the watch's own record key. */
  key?: string;
}

/**
 * The newest record of each entity any watch of any context delivered, in memory only. Past
 * `ENTITIES_MAX` the entries put least recently go first.
 */
export interface EntityStore {
  get<R>(kind: string, key: string): R | undefined;
  /** Runs `listener` when that entity changes. */
  subscribe(kind: string, key: string, listener: () => void): () => void;
  /** Called by watch stores for each record of a watch with `entity`. A record older than the one kept is ignored. */
  put(kind: string, key: string, record: unknown, at: number): void;
  clear(): void;
}

export const ENTITIES_MAX = 2000;

export function createEntityStore(max = ENTITIES_MAX): EntityStore {
  const entries = new Map<string, { record: unknown; at: number }>();
  const listeners = new Map<string, Set<() => void>>();
  const id = (kind: string, key: string) => `${kind}\n${key}`;
  const tell = (k: string) => {
    for (const listener of [...listeners.get(k) ?? []]) {
      try { listener(); } catch (error) { console.error("Hacklet entity listener failed", error); }
    }
  };
  return {
    get: <R>(kind: string, key: string) => entries.get(id(kind, key))?.record as R | undefined,
    subscribe(kind, key, listener) {
      const k = id(kind, key);
      let set = listeners.get(k);
      if (!set) listeners.set(k, set = new Set());
      set.add(listener);
      return () => {
        set.delete(listener);
        if (set.size === 0 && listeners.get(k) === set) listeners.delete(k);
      };
    },
    put(kind, key, record, at) {
      const k = id(kind, key);
      const current = entries.get(k);
      if (current && current.at > at) return;
      entries.delete(k);
      entries.set(k, { record, at });
      while (entries.size > max) {
        const oldest = entries.keys().next().value!;
        entries.delete(oldest);
        tell(oldest);
      }
      if (current?.record !== record) tell(k);
    },
    clear() {
      const keys = [...entries.keys()];
      entries.clear();
      for (const k of keys) tell(k);
    },
  };
}
