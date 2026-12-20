import {
  createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, useSyncExternalStore,
  type ReactNode,
} from "react";
import type { Renderer, ProjectedStore } from "@moksha/web";
import type { Store } from "@moksha/web/data";

const Context = createContext<Renderer | null>(null);

export function useRenderer(): Renderer {
  const value = useContext(Context);
  if (!value) throw Error("Wrap the screen in MokshaProvider");
  return value;
}

interface ProviderProps {
  /** Keep this function stable. Each successful call transfers ownership of a new session. */
  open: () => Promise<Renderer>;
  children: ReactNode;
  pending?: ReactNode;
  failed: (error: unknown) => ReactNode;
}

type Binding = { identity: object } & ({ renderer: Renderer } | { error: unknown });

/** Own one session per mounted app. A late success is closed without ever reaching a screen. */
export function MokshaProvider({ open, children, pending = null, failed }: ProviderProps) {
  const [binding, setBinding] = useState<Binding>();
  const identity = useMemo(() => ({ open }), [open]);
  const released = useRef(Promise.resolve());
  useEffect(() => {
    let active = true;
    let unsubscribe: (() => void) | undefined;
    // StrictMode can remount effects before the first microtask. If a previous
    // open is already in progress, release that session before creating another.
    const opening = released.current.then(async () => {
      if (!active) return;
      try {
        const renderer = await identity.open();
        if (active) {
          unsubscribe = renderer.on("lifecycle", event => {
            if (active && event.state === "closed") setBinding({ identity, error: Error("Session closed") });
          });
          setBinding({ identity, renderer });
        }
        return renderer;
      } catch (error) {
        if (active) setBinding({ identity, error });
      }
    });
    return () => {
      active = false;
      unsubscribe?.();
      released.current = opening.then(async renderer => {
        if (renderer) await renderer.close();
      }).catch(() => { /* A destroyed window may have retired the session. */ });
    };
  }, [identity]);
  if (!binding || binding.identity !== identity) return pending;
  if ("error" in binding) return failed(binding.error);
  return <Context.Provider value={binding.renderer}>{children}</Context.Provider>;
}

/** Select from an immutable external store without constructing a new snapshot on every read. */
export function useSelection<T, S>(store: Store<T>, select: (snapshot: T) => S,
  equal: (a: S, b: S) => boolean = Object.is): S {
  const read = useMemo(() => {
    let cached: { source: T; value: S } | undefined;
    return () => {
      const source = store.getSnapshot();
      if (cached && Object.is(cached.source, source)) return cached.value;
      const selected = select(source);
      const value = cached && equal(cached.value, selected) ? cached.value : selected;
      cached = { source, value };
      return value;
    };
  }, [store, select, equal]);
  return useSyncExternalStore(store.subscribe, read, read);
}

export function useRow<T>(store: ProjectedStore<T>, key: string): T | undefined {
  const subscribe = useCallback((notify: () => void) => store.subscribeRow(key, notify), [store, key]);
  const read = useCallback(() => store.getRow(key), [store, key]);
  return useSyncExternalStore(subscribe, read, read);
}
