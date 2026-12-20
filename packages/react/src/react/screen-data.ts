import { useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { debug } from "@moksha/web/internal/client/debug.js";
import type { ReadSpec, UrlGuard } from "@moksha/contracts";
import type { Watch } from "@moksha/web/internal/client/context.js";
import type { EntitySpec } from "@moksha/web/internal/client/entities.js";
import { emptyWatchValue, type WatchValue } from "@moksha/web/internal/client/watch.js";
import { screenPhase, screenWaits, type ScreenData } from "./screen-phase.js";
import { logFresh, noSubscribe, StackScreenContext, useContextHandle, useGated, useRuntime, useScreenActive, visitLog } from "./runtime.js";

export type { ScreenData, ScreenPhase } from "./screen-phase.js";

/** One watch of a screen. */
export interface ScreenWatch {
  id: string;
  spec: ReadSpec;
  when?: UrlGuard[];
  persist?: boolean;
  /** Files this watch's records as entities, for `useEntity`. */
  entity?: EntitySpec;
  /** The screen is not `fresh` without a bound value of this watch. Default true. */
  required?: boolean;
}

export interface ScreenDataOptions<W extends Record<string, ScreenWatch>, D, S = undefined> {
  watches: W;
  /** Builds what the screen draws. `undefined` means nothing to draw yet. Must be pure. */
  select(values: { [K in keyof W]: WatchValue }, seed: S | undefined): D | undefined;
  /** True when bound values of a ready page mean "this page has nothing". Called only with every required watch bound. */
  emptyWhen?(values: { [K in keyof W]: WatchValue }): boolean;
  /**
   * True while the page still owes this screen something although every required watch is bound;
   * the router holds the page as it does for a required watch. Not called in `empty`, `auth` or
   * `error`.
   */
  waitWhen?(values: { [K in keyof W]: WatchValue }): boolean;
  /** Data known before the page answers, such as an entity. Read once per visit. */
  seed?(): S | undefined;
  /** The context the watches read; the router's active context by default. */
  context?: string;
}

/** A watch as the effect opens it: name, id, spec, when, persist, entity, required. */
type Parsed = [string, string, ReadSpec, UrlGuard[] | null, boolean, EntitySpec | null, boolean];

interface Visit {
  key: string;
  seeded: boolean;
  seed: unknown;
  fresh: { data: unknown } | null;
}

const EMPTY = emptyWatchValue();

/**
 * The watches of one screen and the one phase it shows for them, per visit of the screen (one
 * `CurrentScreen.key`): `auth`, `fresh`, `empty`, then, until the visit was `fresh`, `error`,
 * `stale` (data kept from earlier), `seed` (data known before the page answers) or `loading`. A
 * visit that reached `fresh` stays `fresh`, with its last data and `refreshing`, while the page
 * reads again.
 */
export function useScreenData<W extends Record<string, ScreenWatch>, D, S = undefined>(options: ScreenDataOptions<W, D, S>): ScreenData<D> {
  const runtime = useRuntime();
  const { router, watches: registry, needs } = runtime;
  const handle = useContextHandle(options.context);
  const own = useContext(StackScreenContext);
  const select = useRef(options.select);
  select.current = options.select;
  const emptyWhen = useRef(options.emptyWhen);
  emptyWhen.current = options.emptyWhen;
  const waitWhen = useRef(options.waitWhen);
  waitWhen.current = options.waitWhen;

  const json = JSON.stringify(Object.entries(options.watches).map(([name, w]): Parsed =>
    [name, w.id, w.spec, w.when ?? null, w.persist === true, w.entity ?? null, w.required !== false]));
  const parsed = useMemo(() => JSON.parse(json) as Parsed[], [json]);
  const [opened, setOpened] = useState<{ json: string; context: string; watches: Watch[] } | null>(null);
  useEffect(() => {
    const list = parsed.map(([, id, spec, when, persist, entity]) =>
      handle.watch(id, spec, { ...(when ? { when } : {}), ...(persist ? { persist } : {}), ...(entity ? { entity } : {}) }));
    const removes = list.map(watch => registry.add(handle.id, watch));
    const current = { json, context: handle.id, watches: list };
    setOpened(current);
    return () => {
      for (const remove of removes) remove();
      for (const watch of list) watch.close();
      setOpened(value => (value === current ? null : value));
    };
  }, [handle, json, parsed, registry]);
  const live = opened && opened.json === json && opened.context === handle.id ? opened.watches : null;

  // The values by name, the same object while every watch's value is.
  const last = useRef<{ gets: WatchValue[]; values: Record<string, WatchValue> } | null>(null);
  const subscribe = useCallback((listener: () => void) => {
    const stops = (live ?? []).map(watch => watch.subscribe(listener));
    return () => { for (const stop of stops) stop(); };
  }, [live]);
  const values = useSyncExternalStore(useGated(subscribe), () => {
    const gets = parsed.map((_, i) => live?.[i]?.get() ?? EMPTY);
    const previous = last.current;
    if (previous && previous.gets.length === gets.length && previous.gets.every((value, i) => value === gets[i])) return previous.values;
    const next = Object.fromEntries(parsed.map(([name], i) => [name, gets[i]!]));
    last.current = { gets, values: next };
    return next;
  });

  const route = useSyncExternalStore(useGated(router ? router.subscribe : noSubscribe), () => router ? router.status(handle.id) : null);
  const screenKey = useSyncExternalStore(useGated(router ? router.subscribe : noSubscribe), () => router?.screen()?.key ?? null);
  const key = own?.key ?? screenKey ?? handle.id;

  const visit = useRef<Visit | null>(null);
  if (!visit.current || visit.current.key !== key) visit.current = { key, seeded: false, seed: undefined, fresh: null };
  const v = visit.current;
  if (!v.seeded) {
    v.seeded = true;
    v.seed = options.seed?.();
  }

  const required = useMemo(() => parsed.filter(([, , , , , , needed]) => needed).map(([name]) => name), [parsed]);

  const result = useMemo(() => {
    const out = screenPhase<D, S>({
      route: route ? { status: route.status, error: route.error } : null,
      values,
      required,
      select: (all, seed) => select.current(all as { [K in keyof W]: WatchValue }, seed),
      emptyWhen: emptyWhen.current ? all => emptyWhen.current!(all as { [K in keyof W]: WatchValue }) : undefined,
      seed: v.seed as S | undefined,
      fresh: v.fresh as { data: D | undefined } | null,
    });
    if (out.phase === "fresh") v.fresh = { data: out.data };
    return out;
  }, [route, values, required, v]);

  // While the screen is in front and a required watch has no bound data, or `waitWhen` says the page
  // still owes the screen something, the router holds its page: an empty read is not proof the page
  // has nothing until `emptyWhen` says so.
  const active = useScreenActive();
  const waits = screenWaits(result.phase, values, required, waitWhen.current ? all => waitWhen.current!(all as { [K in keyof W]: WatchValue }) : undefined);
  const lacking = active && waits;
  const context = handle.id;
  useEffect(() => {
    if (!lacking) return;
    const token = Symbol("need");
    needs.add(context, token);
    return () => needs.remove(context, token);
  }, [needs, context, lacking]);

  // The debug log: the phase this visit shows, for `screen.shown`, and `screen.fresh` once, only
  // from a read of the page itself: not the data a visit kept from an earlier `fresh`, nor an
  // empty read that no `emptyWhen` proved empty.
  const phase = result.phase;
  const read = phase === "empty" || (phase === "fresh" && !waits);
  useLayoutEffect(() => {
    if (!debug.on || !router) return;
    const visit = router.visit();
    const screen = own ?? router.screen();
    if (!screen || visit.key !== key || screen.key !== key) return;
    const log = visitLog(runtime, visit);
    log.phase = phase;
    if (log.freshAt === null && read) log.freshAt = Date.now();
    logFresh(router, screen, visit, log, own !== null);
  }, [runtime, router, own, key, phase, read]);
  return result;
}
