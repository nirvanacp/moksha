import {
  memo,
  useCallback,
  useContext,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
  type HTMLAttributes,
  type ReactNode,
} from "react";
export { tap, scrollMark, scrolledSince, useLongPress, usePullGesture } from "./react/gestures.js";
import { createRoot } from "react-dom/client";
import type { ActionResult, ActivityLevel, FilesPick, GrantKind, GrantResult, Locator, ReadSpec } from "@moksha/contracts";
import type { PickedFile } from "@moksha/web/internal/client/actions.js";
import type { CommandOptions, CommandResult, ContextHandle, ContextState, Expect, PendingInput, Watch, WatchOptions } from "@moksha/web/internal/client/context.js";
import { connect, type ConnectOptions, type Hacklet } from "@moksha/web/internal/client/session.js";
import { emptyWatchValue, watchStatus, type DataStatus, type WatchValue } from "@moksha/web/internal/client/watch.js";
import { createNeeds } from "@moksha/web/internal/router/needs.js";
import { assignSlots, rowHeights, visibleRange } from "./react/lists.js";
import { createRouter, needsOf, type CurrentScreen, type NavigateTarget, type Router, type RouterOptions, type RouteStatus, type ScreenTransition } from "@moksha/web/internal/router/router.js";
import type { Storage, StorageBatch, StoredDocument } from "@moksha/web/internal/types.js";
import { handleAt, noSubscribe, requireRouter, RuntimeContext, StackScreenContext, useContextHandle, useGated, useRouterValue, useRouterVersion, useRuntime, type Registry, type Runtime } from "./react/runtime.js";

/**
 * `@moksha/react`: React bindings over the client. Every hook reads the client of the
 * surrounding `HackletProvider`; `mount` connects and renders in one call.
 */


export function HackletProvider({ hacklet, router, children }: { hacklet: Hacklet; router?: Router | null; children?: ReactNode }) {
  const runtime = useMemo<Runtime>(() => ({ hacklet, router: router ?? null, watches: createRegistry(), scroll: new Map(), entities: hacklet.entities, needs: (router && needsOf(router)) ?? createNeeds(), visits: new Map() }), [hacklet, router]);
  return <RuntimeContext.Provider value={runtime}>{children}</RuntimeContext.Provider>;
}

/** The connected client of the surrounding `HackletProvider`. */
export function useHacklet(): Hacklet {
  return useRuntime().hacklet;
}

/** Reports `ui.ready` after the first committed layout has been painted. */
function Ready({ hacklet, children }: { hacklet: Hacklet; children?: ReactNode }) {
  useLayoutEffect(() => {
    requestAnimationFrame(() => requestAnimationFrame(() => hacklet.ready()));
  }, [hacklet]);
  return children;
}

export interface MountOptions extends ConnectOptions {
  /** `#root` by default. */
  container?: HTMLElement;
  /** Creates the router helper with these options; `useRouter` then returns it. */
  router?: RouterOptions;
}

/**
 * Connects to Moksha, renders `element` into `#root` (or `container`), reports the first layout,
 * and unmounts when Moksha retires the document.
 */
export async function mount(element: ReactNode, options: MountOptions = {}): Promise<{ hacklet: Hacklet; router: Router | null }> {
  const { container, router: routerOptions, ...connectOptions } = options;
  const target = container ?? document.getElementById("root") ?? document.body.appendChild(document.createElement("div"));
  const hacklet = await connect(connectOptions);
  const router = routerOptions ? createRouter(hacklet, routerOptions) : null;
  const root = createRoot(target);
  hacklet.onRetired(() => {
    router?.destroy();
    root.unmount();
  });
  root.render(
    <HackletProvider hacklet={hacklet} router={router}>
      <Ready hacklet={hacklet}>{element}</Ready>
    </HackletProvider>,
  );
  return { hacklet, router };
}

// ---- Contexts -----------------------------------------------------------------------------------

function sameScreen(a: CurrentScreen | null, b: CurrentScreen | null): boolean {
  if (a === b) return true;
  if (!a || !b) return false;
  if (a.key !== b.key || a.id !== b.id || a.context !== b.context || a.overlay !== b.overlay || a.index !== b.index) return false;
  const keys = Object.keys(a.params);
  return keys.length === Object.keys(b.params).length && keys.every(key => a.params[key] === b.params[key]);
}

/** A context's state, the active context by default. */
export function useContextState(contextId?: string): ContextState {
  const handle = useContextHandle(contextId);
  return useSyncExternalStore(useGated(handle.subscribe), () => handle.state);
}

// ---- Watches ------------------------------------------------------------------------------------

function createRegistry(): Registry {
  const watches = new Map<string, { watch: Watch; refs: number }>();
  const listeners = new Set<() => void>();
  const changed = () => { for (const listener of [...listeners]) listener(); };
  const key = (context: string, id: string) => `${context}\n${id}`;
  return {
    get: (context, id) => watches.get(key(context, id))?.watch,
    add(context, watch) {
      const k = key(context, watch.id);
      const entry = watches.get(k);
      if (entry) entry.refs++;
      else {
        watches.set(k, { watch, refs: 1 });
        changed();
      }
      return () => {
        const current = watches.get(k);
        if (!current || --current.refs > 0) return;
        watches.delete(k);
        changed();
      };
    },
    subscribe(listener) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
  };
}

const EMPTY = emptyWatchValue();

/**
 * Opens a watch while the component is mounted and returns its value: an empty `loading` value
 * until it opens. The same `id` with the same specification shares one watch.
 */
export function useWatch<V = unknown, R = unknown>(id: string, spec: ReadSpec, options: WatchOptions & { context?: string } = {}): WatchValue<V, R> {
  const { watches } = useRuntime();
  const handle = useContextHandle(options.context);
  const json = JSON.stringify([spec, options.when ?? null, options.persist === true, options.entity ?? null]);
  const [watch, setWatch] = useState<Watch | null>(null);
  useEffect(() => {
    const [parsedSpec, when, persist, entity] = JSON.parse(json) as [ReadSpec, WatchOptions["when"] | null, boolean, WatchOptions["entity"] | null];
    const opened = handle.watch(id, parsedSpec, { ...(when ? { when } : {}), ...(persist ? { persist } : {}), ...(entity ? { entity } : {}) });
    const remove = watches.add(handle.id, opened);
    setWatch(opened);
    return () => {
      remove();
      opened.close();
      setWatch(current => (current === opened ? null : current));
    };
  }, [handle, id, json, watches]);
  const value = useSyncExternalStore(useGated(watch ? watch.subscribe : noSubscribe), () => watch?.get() ?? EMPTY);
  return value as WatchValue<V, R>;
}

/**
 * The status of a watch, to pick what a screen shows: a skeleton for `loading`, the empty state
 * for `empty`, the data for `fresh` and `stale` (with a quiet refreshing mark for `stale`), and the
 * error view for `failed`. It opens the watch as `useWatch` does and shares it with a `useWatch`
 * of the same id and specification; `watchStatus(value)` gives the same for a value in hand.
 */
export function useWatchStatus(id: string, spec: ReadSpec, options: WatchOptions & { context?: string } = {}): DataStatus {
  return watchStatus(useWatch(id, spec, options));
}

/**
 * One record of a list watch that a `useWatch` in this provider has open, or undefined. It
 * re-renders only when that record changes.
 */
export function useRecord<R = unknown>(watchId: string, key: string, contextId?: string): R | undefined {
  const { watches } = useRuntime();
  const handle = useContextHandle(contextId);
  const subscribe = useCallback((listener: () => void) => {
    let stopWatch = () => {};
    const follow = () => {
      stopWatch();
      stopWatch = watches.get(handle.id, watchId)?.subscribe(listener) ?? (() => {});
    };
    const stopRegistry = watches.subscribe(() => { follow(); listener(); });
    follow();
    return () => { stopRegistry(); stopWatch(); };
  }, [watches, handle, watchId]);
  return useSyncExternalStore(useGated(subscribe), () => watches.get(handle.id, watchId)?.get().records[key] as R | undefined);
}

/**
 * Runs a page module command in a context, the active one at call time by default. The promise
 * never rejects and settles within the command's deadline. Prefer `useBoundedCommand`.
 */
export function useCommand<A = unknown, T = unknown>(name: string, contextId?: string) {
  const runtime = useRuntime();
  return useCallback((args?: A, options?: CommandOptions): Promise<ActionResult & { value?: T }> =>
    handleAt(runtime, contextId).invoke<T>(name, args, options), [runtime, name, contextId]);
}

/**
 * Runs a page module command in a context, the active one at call time by default, and answers
 * `done`, `failed` or `retry` within its deadline. The promise never rejects.
 */
export function useBoundedCommand<A = unknown, T = unknown>(name: string, contextId?: string) {
  const runtime = useRuntime();
  return useCallback((args?: A, options?: CommandOptions): Promise<CommandResult<T>> =>
    handleAt(runtime, contextId).command<T>(name, args, options), [runtime, name, contextId]);
}

/** The inputs that have not settled in a context, only those on `target` when given; for optimistic display. */
export function usePending(target?: Locator, contextId?: string): readonly PendingInput[] {
  const handle = useContextHandle(contextId);
  return useSyncExternalStore(useGated(handle.subscribePending), () => handle.pending(target));
}

// ---- Router -------------------------------------------------------------------------------------

export interface RouterView {
  /** The active context. */
  active: string;
  /** The screen to render, or null when the active context shows a URL without a route. */
  screen: CurrentScreen | null;
  /** The context whose website is shown, or null. */
  revealed: string | null;
  status(contextId?: string): RouteStatus;
  presentation(contextId?: string): ReturnType<Router["presentation"]>;
  state: Router["state"];
  navigate(target: NavigateTarget): void;
  back(): void;
  select(contextId: string): void;
  reload(contextId?: string): void;
  viewWebsite(contextId?: string): void;
  done(contextId?: string): void;
  setLeaveGuard(message: string | null): void;
  onConfirmLeave: Router["onConfirmLeave"];
}

/** The router helper given to `mount` or `HackletProvider`, re-rendering on its changes. */
export function useRouter(): RouterView {
  const { router } = useRuntime();
  if (!router) throw new Error("useRouter needs a router: pass `router` to mount or HackletProvider");
  const version = useRouterVersion(router);
  return useMemo(() => ({
    active: router.state.active,
    screen: router.screen(),
    revealed: router.revealed(),
    status: router.status,
    presentation: router.presentation,
    state: router.state,
    navigate: router.navigate,
    back: router.back,
    select: router.select,
    reload: router.reload,
    viewWebsite: router.viewWebsite,
    done: router.done,
    setLeaveGuard: router.setLeaveGuard,
    onConfirmLeave: router.onConfirmLeave,
  }), [router, version]);
}

/** The router's actions, without its state: a component that only navigates never re-renders for the router. */
export interface RouterActions {
  navigate(target: NavigateTarget): void;
  back(): void;
  select(contextId: string): void;
  reload(contextId?: string): void;
  viewWebsite(contextId?: string): void;
  done(contextId?: string): void;
  setLeaveGuard(message: string | null): void;
  onConfirmLeave: Router["onConfirmLeave"];
  /** Reads a context's status at call time; it does not subscribe. */
  status(contextId?: string): RouteStatus;
  /** Reads a context's presentation at call time; it does not subscribe. */
  presentation(contextId?: string): ReturnType<Router["presentation"]>;
}

/** The router's actions, the same object on every render. */
export function useRouterActions(): RouterActions {
  const router = requireRouter(useRuntime().router, "useRouterActions");
  return useMemo(() => ({
    navigate: router.navigate,
    back: router.back,
    select: router.select,
    reload: router.reload,
    viewWebsite: router.viewWebsite,
    done: router.done,
    setLeaveGuard: router.setLeaveGuard,
    onConfirmLeave: router.onConfirmLeave,
    status: router.status,
    presentation: router.presentation,
  }), [router]);
}

/**
 * The screen to render, re-rendering only when it changes: another screen, or new params. Inside
 * a `ScreenStack` it is the screen the component belongs to, also while another covers it.
 */
export function useScreen(): CurrentScreen | null {
  const own = useContext(StackScreenContext);
  const router = requireRouter(useRuntime().router, "useScreen");
  const current = useRouterValue(router, r => r.screen(), sameScreen);
  return own ?? current;
}

/** The router's latest screen change, re-rendering when a new one starts. */
export function useTransition(): ScreenTransition {
  const router = requireRouter(useRuntime().router, "useTransition");
  return useRouterValue(router, r => r.transition);
}

/** The context whose website is shown, or null while the applet is; re-renders only when that changes. */
export function useRevealed(): string | null {
  const router = requireRouter(useRuntime().router, "useRevealed");
  return useRouterValue(router, r => r.revealed());
}

// ---- Storage, services, scroll, resume ----------------------------------------------------------

/**
 * Every document in `collection`, reloaded after each change to it. `storage` defaults to the
 * host's storage; pass an applet's own implementation, such as one over its backend, to use that.
 *
 * Every write is checked against a revision, so it fails with `CONFLICT` when the document
 * changed since it was read. `put(key, value)` and `remove(key)` check against the revision the
 * hook last loaded (absent for a key it has not loaded), or, with the host's storage, against the
 * one the hook's own last write to that key left until a reload shows it; writes to one key run
 * one after another. `put(key, value, expectedRevision)` checks against the one given, `null`
 * meaning the document must not exist yet. `commit` sends the batch as it is, so it must carry a
 * check for each document it changes.
 */
export function useRecords<T>(collection: string, options: { storage?: Storage } = {}) {
  const hacklet = useHacklet();
  const storage = options.storage ?? hacklet.storage;
  const [state, setState] = useState<{ records: StoredDocument<T>[]; loading: boolean; error: unknown }>(
    { records: [], loading: true, error: null });
  // The records last loaded and the lowest namespace revision their pages were read at.
  const loaded = useRef<{ records: StoredDocument<T>[]; namespaceRevision: number }>({ records: [], namespaceRevision: 0 });
  // The revision each key's last write left (null once removed) and the namespace revision it was written at.
  const written = useRef(new Map<string, { revision: number | null; at: number }>());
  // The last write of each key, which the next one waits for.
  const queue = useRef(new Map<string, Promise<unknown>>());

  useEffect(() => {
    let active = true;
    let serial = 0;
    loaded.current = { records: [], namespaceRevision: 0 };
    written.current.clear();
    async function load() {
      const current = ++serial;
      try {
        const records: StoredDocument<T>[] = [];
        let namespaceRevision = Number.MAX_SAFE_INTEGER;
        let afterKey: string | undefined;
        do {
          const page = await storage.list<T>(collection, afterKey === undefined ? {} : { afterKey });
          records.push(...page.entries);
          namespaceRevision = Math.min(namespaceRevision, page.namespaceRevision);
          afterKey = page.nextAfterKey ?? undefined;
        } while (afterKey !== undefined);
        if (active && current === serial) {
          loaded.current = { records, namespaceRevision };
          setState({ records, loading: false, error: null });
        }
      } catch (error) {
        if (active && current === serial) setState(previous => ({ ...previous, loading: false, error }));
      }
    }
    void load();
    const stop = storage.onChanged(change => {
      if (change.changes.some(entry => entry.collection === collection)) void load();
    });
    return () => { active = false; stop(); };
  }, [storage, collection]);

  // Read when a write runs rather than when it was created.
  const revisionOf = useCallback((key: string) => {
    const own = written.current.get(key);
    if (own && loaded.current.namespaceRevision < own.at) return own.revision;
    written.current.delete(key);
    return loaded.current.records.find(record => record.key === key)?.revision ?? null;
  }, []);

  /** Runs `write` after the previous write of `key`; with the host's storage, keeps the revision it leaves. */
  const enqueue = useCallback((key: string, removes: boolean, write: () => Promise<{ namespaceRevision: number }>) => {
    const run = async () => {
      const result = await write();
      // The host gives a written document the namespace revision of its commit.
      if (storage === hacklet.storage) written.current.set(key, { revision: removes ? null : result.namespaceRevision, at: result.namespaceRevision });
      return result;
    };
    const next = (queue.current.get(key) ?? Promise.resolve()).then(run, run);
    queue.current.set(key, next);
    const settle = () => { if (queue.current.get(key) === next) queue.current.delete(key); };
    next.then(settle, settle);
    return next;
  }, [storage, hacklet]);

  const commit = useCallback((batch: StorageBatch) => storage.commit(batch), [storage]);
  const put = useCallback((key: string, value: T, expectedRevision?: number | null) =>
    enqueue(key, false, () => storage.commit({
      checks: [{ collection, key, expectedRevision: expectedRevision === undefined ? revisionOf(key) : expectedRevision }],
      puts: [{ collection, key, value }],
    })), [storage, collection, revisionOf, enqueue]);
  const remove = useCallback((key: string) =>
    enqueue(key, true, () => storage.commit({ checks: [{ collection, key, expectedRevision: revisionOf(key) }], deletes: [{ collection, key }] })),
  [storage, collection, revisionOf, enqueue]);
  return { ...state, put, remove, commit };
}

/** `request(path, options)` for a declared service. Shell failures throw `ServiceError`. */
export function useService(serviceId: string) {
  const hacklet = useHacklet();
  return useCallback(<T = unknown>(path: string, options: { method?: string; body?: unknown } = {}) =>
    hacklet.services.request<T>(serviceId, path, options), [hacklet, serviceId]);
}

/**
 * One-time grants of a context (see `ContextHandle.allow`): `allow(kind)` asks for one from the
 * user's tap, and `grant` is the kind the hidden page may use now, or null once it ended.
 */
export function useGrant(contextId?: string): { grant: GrantKind | null; allow(kind: GrantKind): Promise<GrantResult> } {
  const handle = useContextHandle(contextId);
  const [grant, setGrant] = useState<GrantKind | null>(null);
  useEffect(() => {
    setGrant(null);
    return handle.onGrantEnded(ended => setGrant(current => (current === ended.grant ? null : current)));
  }, [handle]);
  const allow = useCallback(async (kind: GrantKind) => {
    const result = await handle.allow(kind);
    if (result.expiresInMs > 0) setGrant(kind);
    return result;
  }, [handle]);
  return { grant, allow };
}

/**
 * Keeps a covered website running while `active` is true (see `ContextHandle.hold`), for work the
 * page does on its own, such as playing music. The level is "running" unless `options.level` says "awake".
 */
export function useHold(active: boolean, options: { context?: string; level?: ActivityLevel } = {}): void {
  const handle = useContextHandle(options.context);
  const level = options.level ?? "running";
  useEffect(() => (active ? handle.hold(level) : undefined), [handle, active, level]);
}

/** `post(input)` notifies the user; see `Hacklet["notifications"]`. */
export function useNotifications() {
  return useHacklet().notifications;
}

/**
 * Files the user picks, held until removed or until the component unmounts, which releases them.
 * `pick` is a user action: call it straight from a tap's handler. Each file has a `previewUrl` for
 * an `<img>` or `<video>`, and its `id` goes to `attachFiles`. Never store the ids.
 */
export function useFilePicker() {
  const hacklet = useHacklet();
  const [files, setFiles] = useState<readonly PickedFile[]>([]);
  const held = useRef<readonly PickedFile[]>([]);
  held.current = files;
  const release = useCallback((ids: string[]) => {
    hacklet.files.release(ids).catch(error => console.error("Hacklet files.release failed", error));
  }, [hacklet]);

  useEffect(() => () => release(held.current.map(file => file.id)), [release]);

  const pick = useCallback(async (options?: FilesPick) => {
    const picked = await hacklet.files.pick(options);
    if (!picked.length) return picked;
    const replaced = options?.multiple ? [] : held.current.map(file => file.id);
    const next = options?.multiple ? [...held.current, ...picked] : picked;
    held.current = next;
    setFiles(next);
    if (replaced.length) release(replaced);
    return picked;
  }, [hacklet, release]);
  const remove = useCallback((id: string) => {
    if (!held.current.some(file => file.id === id)) return;
    const next = held.current.filter(file => file.id !== id);
    held.current = next;
    setFiles(next);
    release([id]);
  }, [release]);
  const clear = useCallback(() => {
    const ids = held.current.map(file => file.id);
    held.current = [];
    setFiles([]);
    if (ids.length) release(ids);
  }, [release]);
  return { files, pick, remove, clear };
}

/**
 * Restoring waits this long for the content to grow tall enough, since a screen's data can
 * arrive seconds after it shows; it stops earlier once the position is reached or as soon as the
 * person scrolls.
 */
const RESTORE_MS = 10_000;
const SCROLL_ENTRIES_MAX = 64;

/**
 * A ref callback for the current screen's scroll container. Positions are kept per screen: per
 * context history entry and per overlay screen with the router, per history entry of the context
 * without it. Back returns to where the person was; with the router, selecting the shown tab
 * again on its start page scrolls to top.
 */
export function useScrollMemory() {
  const { router, scroll } = useRuntime();
  useRouterVersion(router);
  const state = useContextState();
  // In a `ScreenStack` a screen keeps its own key while another covers it.
  const own = useContext(StackScreenContext);
  const screen = own ?? router?.screen() ?? null;
  const key = router ? screen?.key ?? `${router.state.active}:none` : `${state.id}:${state.index}`;
  const context = router ? (screen && !screen.overlay ? screen.context : null) : state.id;
  // A history index is reused by the next page pushed or replaced there: a position recorded on
  // another URL under the same key belongs to that earlier page.
  // A screen another covers keeps the URL it had in front: the context's URL is then the covering
  // page's, and taking it would run the callback again on cover and on Back, setting `scrollTop`
  // (a forced layout of the whole screen) on every Back.
  const lastUrl = useRef<{ key: string; url: string } | null>(null);
  const covered = !!own && !!router && router.screen()?.key !== own.key && lastUrl.current?.key === key;
  const url = !router ? state.url : covered ? lastUrl.current!.url : entryUrl(router, screen);
  lastUrl.current = { key, url };
  // The element and key the callback last ran with: a new URL on the same key and element is the
  // same entry whose URL changed (`replaceState`, a redirect), which keeps its position.
  const shown = useRef<{ element: HTMLElement; key: string } | null>(null);
  return useCallback((element: HTMLElement | null) => {
    if (!element) return;
    const sameEntry = shown.current?.element === element && shown.current.key === key;
    shown.current = { element, key };
    const stored = scroll.get(key);
    if (sameEntry && stored && stored.url !== url) scroll.set(key, { url, top: stored.top });
    const target = stored && (stored.url === url || sameEntry) ? stored.top : 0;
    let restoring = target > 0;
    // The element may be reused from the previous screen, which leaves its offset.
    if (!restoring && !sameEntry) element.scrollTop = 0;
    const started = performance.now();
    let frame = 0;
    const restore = () => {
      if (!restoring) return;
      element.scrollTop = target;
      if (Math.abs(element.scrollTop - target) < 2 || performance.now() - started > RESTORE_MS) restoring = false;
      else frame = requestAnimationFrame(restore);
    };
    const stopRestoring = () => { restoring = false; };
    const record = () => {
      if (restoring) return;
      scroll.delete(key);
      scroll.set(key, { url, top: element.scrollTop });
      while (scroll.size > SCROLL_ENTRIES_MAX) scroll.delete(scroll.keys().next().value!);
    };
    const stopTop = router?.onScrollToTop(id => {
      if (id !== context) return;
      restoring = false;
      element.scrollTo({ top: 0, behavior: "smooth" });
    });
    restore();
    element.addEventListener("scroll", record, { passive: true });
    element.addEventListener("touchstart", stopRestoring, { passive: true });
    element.addEventListener("wheel", stopRestoring, { passive: true });
    return () => {
      cancelAnimationFrame(frame);
      stopTop?.();
      element.removeEventListener("scroll", record);
      element.removeEventListener("touchstart", stopRestoring);
      element.removeEventListener("wheel", stopRestoring);
    };
  }, [scroll, router, key, context, url]);
}

/**
 * The URL of a route screen's history entry: the context's URL, or the target of the push the
 * router started (the screen keyed by the next index). Empty for an overlay screen, whose key is unique.
 */
function entryUrl(router: Router, screen: CurrentScreen | null): string {
  if (!screen || screen.overlay) return "";
  const context = router.state.contexts[screen.context];
  if (context && screen.key === `${context.id}:${context.index}`) return context.url ?? "";
  return router.status(screen.context).url;
}

// ---- Virtual list -------------------------------------------------------------------------------

export interface VirtualListProps {
  onRange?: (start: number, end: number) => void;
  /** The rows' keys in order, such as a list watch's `order`; in grid mode, the cells' keys, filling rows left to right. */
  keys: readonly string[];
  /** A row's expected height in pixels, used until the row has been measured; in grid mode, of one row of cells. */
  estimateHeight: number;
  /**
   * Renders one row. Keep it stable (`useCallback`) and let the row read its own record with
   * `useRecord`, so scrolling and other rows' changes do not render it again.
   */
  renderItem(key: string): ReactNode;
  /**
   * Rows rendered beyond each edge of the visible area, past the view heights every list renders
   * there (`OVERSCAN_VIEWS`); 2 by default.
   */
  overscan?: number;
  className?: string;
  /** Grid mode: this many cells per row, equal widths. Default 1 (a list). */
  columns?: number;
  /** Grid mode: the gap between cells and between rows, in CSS pixels. Default 0. */
  gap?: number;
  /**
   * Names the list, such as `"saved"` or `"feed:" + tab`. A named list keeps its measured row
   * heights when it unmounts, so going Back to it restores the same scroll position even when
   * rows differ in height. Without an id, heights are measured again on every mount.
   */
  id?: string;
  /**
   * Recycles row elements: the rendered rows sit in a pool of slots, and a row scrolled out gives
   * its slot, with its DOM and its component instances, to the row scrolled in, instead of one
   * being unmounted and the other mounted. Rows keep their `data-key`. Off by default.
   *
   * Only for rows without state of their own: a recycled row's components, and their hooks'
   * state and effects, carry over to the next key shown in the slot, and its elements may move
   * within the list. Rows that hold internal state, such as playing media, an open menu, a text
   * field or a `useState`, should not use it; neither should rows whose `renderItem` result
   * changes type between keys, which mounts afresh anyway.
   */
  recycle?: boolean;
}

/**
 * View heights rendered above and below the visible area, whatever the rows' height: a fling
 * moves several screens before the main thread draws again, and a row count alone covers too
 * little of a list of short rows and more than needed of tall ones.
 */
const OVERSCAN_VIEWS = 1.5;
/**
 * View heights more on the side the list last scrolled towards: a fling outruns the main thread
 * at its fastest, and the rows ahead are the ones it reaches. The other side keeps its margin for
 * a fling the other way.
 */
const OVERSCAN_AHEAD_VIEWS = 1;

/** Measured row heights of named lists, kept across mounts. The oldest list is dropped first. */
const listHeights = new Map<string, Map<string, number>>();
const LIST_HEIGHTS_MAX = 16;
const LIST_ROWS_MAX = 2000;
/** Without `scrollend`, a scroll has ended once no scroll event came for this long. */
const SCROLL_IDLE_MS = 150;

function keptHeights(id: string | undefined): Map<string, number> {
  if (id === undefined) return new Map();
  let heights = listHeights.get(id);
  if (heights) listHeights.delete(id);
  else heights = new Map();
  listHeights.set(id, heights);
  if (listHeights.size > LIST_HEIGHTS_MAX) listHeights.delete(listHeights.keys().next().value!);
  return heights;
}

/**
 * A long list that renders only the rows near the visible area, with spacers for the rest. It
 * scrolls with its nearest scrolling ancestor, such as a `ScrollMemory` container, or the page.
 * Rows are measured once rendered. Rendered rows paint in full, with no `content-visibility`: a
 * row that skipped its painting waits for the main thread when a fling brings it in, and shows
 * blank until then. With `columns` above 1 it is a grid: keys fill rows of equal-width
 * cells left to right, and a row is as tall as its tallest cell.
 */
export function VirtualList({ onRange, keys, estimateHeight, renderItem, overscan = 2, className, id, columns = 1, gap = 0, recycle = false }: VirtualListProps) {
  // Preserve a physical press through the compatibility click. Never route a
  // lift to a newly mounted child of a recycled slot (including nested buttons).
  useLayoutEffect(() => {
    const root = list.current;
    if (!root) return;
    let contact: { pointer: number; row: HTMLElement; target: Element; key: string; cancelled: boolean } | null = null;
    const down = (event: PointerEvent) => {
      if (!event.isPrimary) {
        if (contact) contact.cancelled = true;
        return;
      }
      contact = null;
      if (!(event.target instanceof Element) || !root.contains(event.target)) return;
      const row = event.target.closest<HTMLElement>("[data-key]");
      if (!row || !root.contains(row)) return;
      contact = { pointer: event.pointerId, row, target: event.target, key: row.dataset.key!, cancelled: false };
    };
    const cancel = (event: PointerEvent) => {
      if (contact?.pointer === event.pointerId) contact.cancelled = true;
    };
    const check = (event: MouseEvent) => {
      const held = contact;
      if (!held || (event.type === "click" && event.detail === 0)) return;
      if (event.type === "click") contact = null;
      if (!held.cancelled && held.target.isConnected && held.row.dataset.key === held.key &&
          event.target instanceof Node && held.row.contains(event.target)) return;
      event.preventDefault();
      event.stopPropagation();
    };
    const blur = () => { if (contact) contact.cancelled = true; };
    document.addEventListener("pointerdown", down, true);
    document.addEventListener("pointercancel", cancel, true);
    document.addEventListener("pointerup", check, true);
    document.addEventListener("click", check, true);
    window.addEventListener("blur", blur);
    return () => {
      document.removeEventListener("pointerdown", down, true);
      document.removeEventListener("pointercancel", cancel, true);
      document.removeEventListener("pointerup", check, true);
      document.removeEventListener("click", check, true);
      window.removeEventListener("blur", blur);
    };
  }, [id]);
  const list = useRef<HTMLDivElement>(null);
  // With `recycle`, the slot each shown row (a key, or a grid row's index) holds.
  const slots = useRef<ReadonlyMap<string, number>>(new Map());
  // The heights of the list `id` names now: a mounted list given another id reads that list's.
  const heights = useMemo(() => keptHeights(id), [id]);
  const cols = Math.max(1, Math.floor(columns));
  const space = cols > 1 ? Math.max(0, gap) : 0;
  const [range, setRange] = useState(() => ({ start: 0, end: Math.min(Math.ceil(keys.length / cols), overscan * 2 + 16) }));
  const [measured, setMeasured] = useState(0);
  // The height of each row, again whenever a measured height changes (`measured`).
  const rows = useMemo(() => measured >= 0 ? rowHeights(keys, cols, space, key => heights.get(key), estimateHeight) : [],
    [keys, cols, space, heights, estimateHeight, measured]);

  // Where the list sits in its scroll container, measured on mount and when a size changes, so a
  // scroll frame reads only the scroll position: no style or layout reads on the scroll path.
  const view = useRef<ListView>({ scroller: null, offset: 0, height: 0, ready: false, top: 0, ahead: 0 });

  const update = useCallback(() => {
    const at = view.current;
    if (!at.ready) return;
    const top = (at.scroller ? at.scroller.scrollTop : scrollY) - at.offset;
    if (top !== at.top) at.ahead = top > at.top ? 1 : -1;
    at.top = top;
    const more = at.height * OVERSCAN_AHEAD_VIEWS;
    const next = visibleRange(rows, at.ahead < 0 ? top - more : top, at.height + (at.ahead === 0 ? 0 : more), overscan, at.height * OVERSCAN_VIEWS);
    setRange(current => (current.start === next.start && current.end === next.end ? current : next));
  }, [rows, overscan]);
  const latest = useRef(update);

  // Declared before the effect that runs `update`, so a mounting list is measured first. The
  // list's element and its scroll container are found once per mount.
  useLayoutEffect(() => {
    const element = list.current;
    if (!element) return;
    const scroller = scrollParent(element);
    const at = view.current;
    const measure = () => {
      const viewTop = scroller ? scroller.getBoundingClientRect().top : 0;
      at.offset = element.getBoundingClientRect().top - viewTop + (scroller ? scroller.scrollTop : scrollY);
      at.height = scroller ? scroller.clientHeight : innerHeight;
    };
    at.scroller = scroller;
    measure();
    at.ready = true;
    let frame = 0;
    // A scroll that ended measures again, for content above the list that moved it unobserved.
    // Without `scrollend` (older WebViews) the scroll ends once no scroll event came for a while;
    // the scroll frames themselves read no layout.
    const scrollEnd = "onscrollend" in window;
    let idle: ReturnType<typeof setTimeout> | undefined;
    const onScroll = () => {
      if (!scrollEnd) {
        clearTimeout(idle);
        idle = setTimeout(onResize, SCROLL_IDLE_MS);
      }
      if (frame) return;
      frame = requestAnimationFrame(() => { frame = 0; latest.current(); });
    };
    const onResize = () => { measure(); onScroll(); };
    const target: EventTarget = scroller ?? window;
    target.addEventListener("scroll", onScroll, { passive: true });
    if (scrollEnd) target.addEventListener("scrollend", onResize, { passive: true });
    window.addEventListener("resize", onResize);
    // The list's offset moves when content above it changes height: an element before the list or
    // before one of its ancestors, or an ancestor between the list and its scroll container. The
    // view's height follows the container. The observer runs after layout, so measuring there
    // forces none.
    const sizes = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(onResize);
    // An element inserted later before the list or before one of its ancestors moves the list
    // too: each ancestor's parent is watched for its own children only, and a new element before
    // the ancestor is observed for size, which reports it once laid out and measures then. A
    // removed one is an observed element, which the size observer reports as it leaves.
    const ancestors = new Map<Node, HTMLElement>();
    const inserted = typeof MutationObserver === "undefined" || !sizes ? null : new MutationObserver(records => {
      for (const record of records) {
        const ancestor = ancestors.get(record.target);
        if (!ancestor) continue;
        for (const node of record.addedNodes) {
          if (node instanceof Element && node.compareDocumentPosition(ancestor) & Node.DOCUMENT_POSITION_FOLLOWING) sizes!.observe(node);
        }
      }
    });
    if (sizes) {
      const stop = scroller ?? document.body;
      for (let node: HTMLElement | null = element; node && node !== stop; node = node.parentElement) {
        sizes.observe(node);
        for (let before = node.previousElementSibling; before; before = before.previousElementSibling) sizes.observe(before);
        if (inserted && node.parentElement) {
          ancestors.set(node.parentElement, node);
          inserted.observe(node.parentElement, { childList: true });
        }
      }
      if (scroller) sizes.observe(scroller);
    }
    return () => {
      cancelAnimationFrame(frame);
      clearTimeout(idle);
      inserted?.disconnect();
      sizes?.disconnect();
      target.removeEventListener("scroll", onScroll);
      if (scrollEnd) target.removeEventListener("scrollend", onResize);
      window.removeEventListener("resize", onResize);
      at.ready = false;
    };
  }, []);

  useLayoutEffect(() => {
    latest.current = update;
    update();
  }, [update]);

  // Rows report their real heights, so the spacers and the range follow them. Another list's
  // heights get their own observer, which measures the rendered rows again. The heights of one
  // frame render once: the next animation frame.
  const measuredFrame = useRef(0);
  const observer = useMemo(() => typeof ResizeObserver === "undefined" ? null : new ResizeObserver(entries => {
    let changed = false;
    for (const entry of entries) {
      const key = (entry.target as HTMLElement).dataset.key;
      const height = entry.borderBoxSize?.[0]?.blockSize ?? (entry.target as HTMLElement).offsetHeight;
      if (key === undefined || height === 0 || heights.get(key) === height) continue;
      if (heights.size >= LIST_ROWS_MAX && !heights.has(key)) heights.delete(heights.keys().next().value!);
      heights.set(key, height);
      changed = true;
    }
    if (changed && !measuredFrame.current) {
      measuredFrame.current = requestAnimationFrame(() => {
        measuredFrame.current = 0;
        setMeasured(count => count + 1);
      });
    }
  }), [heights]);
  useEffect(() => () => {
    observer?.disconnect();
    cancelAnimationFrame(measuredFrame.current);
    measuredFrame.current = 0;
  }, [observer]);

  const end = Math.min(range.end, rows.length);
  useLayoutEffect(() => {
    if (onRange && end > range.start) onRange(range.start * cols, Math.min(keys.length, end * cols));
  }, [onRange, range.start, end, keys, cols]);
  let before = 0;
  for (let i = 0; i < range.start && i < rows.length; i++) before += rows[i]!;
  let after = 0;
  for (let i = end; i < rows.length; i++) after += rows[i]!;
  const shown: ReactNode[] = [];
  if (recycle) {
    const ids = cols === 1 ? keys.slice(range.start, end) : Array.from({ length: Math.max(0, end - range.start) }, (_, i) => String(range.start + i));
    const held = assignSlots(slots.current, ids);
    slots.current = held;
    if (cols === 1) {
      for (const key of ids) {
        shown.push(<VirtualRow key={`slot:${held.get(key)}`} rowKey={key} render={renderItem} observer={observer} />);
      }
    } else {
      for (let row = range.start; row < end; row++) {
        shown.push(
          <div key={`slot:${held.get(String(row))}`} style={{
            display: "grid", gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))`, columnGap: space,
            alignItems: "start", paddingBottom: row < rows.length - 1 ? space : 0,
          }}>
            {keys.slice(row * cols, (row + 1) * cols).map((key, cell) =>
              <VirtualRow key={`cell:${cell}`} rowKey={key} render={renderItem} observer={observer} />)}
          </div>,
        );
      }
    }
  } else if (cols === 1) {
    for (const key of keys.slice(range.start, end)) {
      shown.push(<VirtualRow key={key} rowKey={key} render={renderItem} observer={observer} />);
    }
  } else {
    for (let row = range.start; row < end; row++) {
      shown.push(
        <div key={`row:${row}`} style={{
          display: "grid", gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))`, columnGap: space,
          alignItems: "start", paddingBottom: row < rows.length - 1 ? space : 0,
        }}>
          {keys.slice(row * cols, (row + 1) * cols).map(key =>
            <VirtualRow key={key} rowKey={key} render={renderItem} observer={observer} />)}
        </div>,
      );
    }
  }
  return (
    <div ref={list} className={className}>
      <div style={{ height: before }} aria-hidden="true" />
      {shown}
      <div style={{ height: after }} aria-hidden="true" />
    </div>
  );
}

const VirtualRow = memo(function VirtualRow({ rowKey, render, observer }: {
  rowKey: string;
  render(key: string): ReactNode;
  observer: ResizeObserver | null;
}) {
  const ref = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const element = ref.current;
    if (!element || !observer) return;
    // A recycled row shows another key in the same element: observing it again measures that key
    // even when its height is the last key's. Without recycling a row keeps its key.
    observer.observe(element);
    return () => observer.unobserve(element);
  }, [observer, rowKey]);
  return (
    <div key={rowKey} ref={ref} data-key={rowKey}>
      {render(rowKey)}
    </div>
  );
});

/** A virtual list's place in its scroll container (`null` for the page), from its last measure. */
interface ListView {
  scroller: HTMLElement | null;
  /** The list's top below the top of the container's scrolled content, in CSS pixels. */
  offset: number;
  /** The visible height of the container. */
  height: number;
  /** Measured and listening: false before mount and after unmount. */
  ready: boolean;
  /** The view's top below the list's top when the range was last worked out. */
  top: number;
  /** The way the view last moved: 1 down the list, -1 up, 0 before any move. */
  ahead: number;
}

/** The nearest ancestor that scrolls vertically, or null for the page. */
function scrollParent(element: HTMLElement): HTMLElement | null {
  for (let node = element.parentElement; node && node !== document.body && node !== document.documentElement; node = node.parentElement) {
    const overflow = getComputedStyle(node).overflowY;
    if (overflow === "auto" || overflow === "scroll" || overflow === "overlay") return node;
  }
  return null;
}

/** A scroll container that keeps its position per screen. */
export function ScrollMemory(props: HTMLAttributes<HTMLDivElement>) {
  return <div {...props} ref={useScrollMemory()} />;
}

/** Runs `callback` when the applet returns from the background and, with the router, when the person leaves the website with Done. */
export function useAppResume(callback: () => void) {
  const { hacklet, router } = useRuntime();
  const latest = useRef(callback);
  latest.current = callback;
  useEffect(() => {
    const stopResume = hacklet.onResume(() => latest.current());
    const stopDone = router?.onDone(() => latest.current());
    return () => { stopResume(); stopDone?.(); };
  }, [hacklet, router]);
}

export { createRouter } from "@moksha/web/internal/router/router.js";
export type { CurrentScreen, NavigateTarget, Router, RouterOptions, RouterRoute, RouterVisit, RouteStatus, ScreenTransition, TransitionKind } from "@moksha/web/internal/router/router.js";
export type { CommandOptions, CommandOutcome, CommandResult, ContextHandle, ContextState, Expect, PendingInput, Watch, WatchOptions } from "@moksha/web/internal/client/context.js";
export type { Hacklet } from "@moksha/web/internal/client/session.js";
export { watchStatus } from "@moksha/web/internal/client/watch.js";
export { useScreenActive } from "./react/runtime.js";
export { ScreenStack, SheetHost } from "./react/stack.js";
export { useScreenData } from "./react/screen-data.js";
export { useEntity } from "./react/entities.js";
export { useLoadMore } from "./react/load-more.js";
export type { LoadMore, LoadMoreState } from "./react/load-more.js";
export { useStore } from "./react/store.js";
export type { EntitySpec } from "@moksha/web/internal/client/entities.js";
export type { ScreenData, ScreenDataOptions, ScreenPhase, ScreenWatch } from "./react/screen-data.js";
export type { ScreenPresentation, ScreenStackProps, SheetHostProps, StackChange, StackMotion } from "./react/stack.js";
export type { DataStatus, WatchValue } from "@moksha/web/internal/client/watch.js";

export { MokshaProvider, useRenderer, useRow, useSelection } from "./core.js";
