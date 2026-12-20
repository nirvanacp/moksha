import { useSyncExternalStore } from "react";
import type { Store } from "@moksha/web/internal/data/store.js";
import { useGated } from "./runtime.js";

/**
 * The current snapshot of a store from `@moksha/web/data`; the component renders again when it
 * changes. Like `useWatch`, a screen of a `ScreenStack` that another screen covers holds the
 * updates and renders them when it is in front again; the store itself keeps updating.
 */
export function useStore<T>(store: Store<T>): T {
  return useSyncExternalStore(useGated(store.subscribe), store.getSnapshot, store.getSnapshot);
}
