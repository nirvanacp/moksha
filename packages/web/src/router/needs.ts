// No imports, so the tests run this module directly.

/**
 * The screens of each context that still wait for data: a mounted `useScreenData` of the shown
 * screen adds a token while a required watch has no bound value. The router holds the active
 * context awake while its set is not empty.
 */
export interface Needs {
  add(context: string, token: symbol): void;
  remove(context: string, token: symbol): void;
  has(context: string): boolean;
  subscribe(listener: () => void): () => void;
}

export function createNeeds(): Needs {
  const sets = new Map<string, Set<symbol>>();
  const listeners = new Set<() => void>();
  const tell = () => {
    for (const listener of [...listeners]) {
      try { listener(); } catch (error) { console.error("Hacklet needs listener failed", error); }
    }
  };
  return {
    add(context, token) {
      let set = sets.get(context);
      if (!set) sets.set(context, set = new Set());
      if (set.has(token)) return;
      set.add(token);
      if (set.size === 1) tell();
    },
    remove(context, token) {
      const set = sets.get(context);
      if (!set?.delete(token)) return;
      if (set.size === 0) {
        sets.delete(context);
        tell();
      }
    },
    has: context => (sets.get(context)?.size ?? 0) > 0,
    subscribe(listener) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
  };
}
