import { useCallback, useSyncExternalStore } from "react";
import { noSubscribe, useGated, useRuntime } from "./runtime.js";

/**
 * The newest record of `kind` and `key` any watch with `entity` of any context has delivered, or
 * undefined. It re-renders only when that entity changes. A screen opened from a list can draw
 * the record it was opened from at once, as the `seed` of `useScreenData`.
 */
export function useEntity<R = unknown>(kind: string, key: string | undefined): R | undefined {
  const { entities } = useRuntime();
  const subscribe = useCallback((listener: () => void) =>
    key === undefined ? noSubscribe() : entities.subscribe(kind, key, listener), [entities, kind, key]);
  return useSyncExternalStore(useGated(subscribe), () => key === undefined ? undefined : entities.get<R>(kind, key));
}
