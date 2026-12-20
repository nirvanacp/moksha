import { createContext, useContext, useMemo, useRef, useSyncExternalStore } from "react";
import type { ContextHandle, Watch } from "@moksha/web/internal/client/context.js";
import type { EntityStore } from "@moksha/web/internal/client/entities.js";
import type { Needs } from "@moksha/web/internal/router/needs.js";
import type { Hacklet } from "@moksha/web/internal/client/session.js";
import type { CurrentScreen, Router, RouterVisit } from "@moksha/web/internal/router/router.js";
import type { ScreenPhase } from "./screen-phase.js";
import { debug } from "@moksha/web/internal/client/debug.js";

/** What every hook of `@moksha/react` reads from the surrounding `HackletProvider`. */
export interface Runtime {
  hacklet: Hacklet;
  router: Router | null;
  /** Watches opened by `useWatch`, by context and id, so `useRecord` can read them. */
  watches: Registry;
  /** Scroll positions by screen key, with the URL of the entry they were recorded on. */
  scroll: Map<string, { url: string; top: number }>;
  /** The client's entities: `hacklet.entities`. */
  entities: EntityStore;
  /** Screens waiting for a required watch, by context; the router holds the active page awake for them. */
  needs: Needs;
  /** For the debug log: what each recent visit showed, by `visitId`. */
  visits: Map<string, VisitLog>;
}

/** What one visit of a screen showed, for `screen.shown` and `screen.fresh`. */
export interface VisitLog {
  /** The phase its `useScreenData` shows now, or null without one. */
  phase: ScreenPhase | null;
  /** The phase `screen.shown` reported, or undefined before it. */
  shownAs: ScreenPhase | null | undefined;
  /** When the visit first reached `fresh` or `empty`, or null. */
  freshAt: number | null;
  /** `screen.fresh` was written. */
  freshLogged: boolean;
}

/** Visits kept in `Runtime.visits`; the oldest goes first. */
const VISITS_MAX = 16;

export const visitId = (visit: RouterVisit) => `${visit.key}@${visit.startedAt}`;

/** The visit's log entry, created when missing. */
export function visitLog(runtime: Runtime, visit: RouterVisit): VisitLog {
  const id = visitId(visit);
  let log = runtime.visits.get(id);
  if (!log) {
    log = { phase: null, shownAs: undefined, freshAt: null, freshLogged: false };
    runtime.visits.set(id, log);
    if (runtime.visits.size > VISITS_MAX) runtime.visits.delete(runtime.visits.keys().next().value!);
  }
  return log;
}

/** The ids a visit's events carry: the screen, its context and its route, never params or URLs. */
export function visitFields(router: Router, screen: CurrentScreen, visit: RouterVisit, at: number) {
  const route = screen.overlay ? null : router.status(screen.context).routeId;
  return { screen: screen.id, context: screen.context, route, from: visit.from, ms: at - visit.startedAt };
}

/** Writes `screen.fresh` once per visit, once `screen.shown` was written, or at once outside a `ScreenStack`. */
export function logFresh(router: Router, screen: CurrentScreen, visit: RouterVisit, log: VisitLog, inStack: boolean) {
  if (log.freshLogged || log.freshAt === null || (inStack && log.shownAs === undefined)) return;
  log.freshLogged = true;
  debug.add("screen.fresh", { ...visitFields(router, screen, visit, log.freshAt), shownAs: log.shownAs ?? null });
}

export interface Registry {
  get(context: string, id: string): Watch | undefined;
  add(context: string, watch: Watch): () => void;
  subscribe(listener: () => void): () => void;
}

export const RuntimeContext = createContext<Runtime | null>(null);

export function useRuntime(): Runtime {
  const runtime = useContext(RuntimeContext);
  if (!runtime) throw new Error("Hacklet hooks need mount or HackletProvider");
  return runtime;
}

export const noSubscribe = () => () => {};

/** The router's version, so a hook re-renders on its changes; 0 without a router. */
export function useRouterVersion(router: Router | null): number {
  return useSyncExternalStore(useGated(router ? router.subscribe : noSubscribe), () => router?.version ?? 0);
}

/**
 * The context a hook reads: the given one, else the router's active context, else the first. It
 * re-renders only when the active context changes, not on every router change.
 */
export function useContextHandle(contextId?: string): ContextHandle {
  const { hacklet, router } = useRuntime();
  const follows = contextId === undefined && router !== null;
  const active = useSyncExternalStore(useGated(follows ? router.subscribe : noSubscribe), () => router?.state.active);
  return hacklet.context(contextId ?? active);
}

/** The context handle a call uses: the given one, else the active one at call time. */
export function handleAt(runtime: Runtime, contextId?: string): ContextHandle {
  return runtime.hacklet.context(contextId ?? runtime.router?.state.active);
}

export function requireRouter(router: Router | null, hook: string): Router {
  if (!router) throw new Error(`${hook} needs a router: pass \`router\` to mount or HackletProvider`);
  return router;
}

// ---- Screen gates -------------------------------------------------------------------------------

/**
 * Whether the screen a component belongs to is the one in front. A `ScreenStack` gives each
 * screen its own gate and opens only the front one; outside a stack the gate is always open.
 * While a gate is closed the SDK hooks under it hold their updates, so a covered screen does not
 * re-render, and they deliver them when it opens again.
 */
export interface Gate {
  active: boolean;
  /** Hook listeners that heard an update while the gate was closed. */
  readonly held: Set<() => void>;
  /** Listeners of the gate itself, for `useScreenActive`. */
  readonly listeners: Set<() => void>;
  /**
   * Whether the screen is still the router's front screen. A `ScreenStack` sets it, so an update
   * that moves the router to another screen is held for the screen it leaves at once, before the
   * stack closes its gate: the outgoing screen never renders with the next screen's route.
   */
  front?: () => boolean;
}

export const OPEN_GATE: Gate = { active: true, held: new Set(), listeners: new Set() };

export function createGate(active: boolean, front?: () => boolean): Gate {
  return { active, held: new Set(), listeners: new Set(), front };
}

/** Opens or closes a gate. Opening it, or setting an open one open again, delivers the updates it held. */
export function setGate(gate: Gate, active: boolean) {
  if (gate === OPEN_GATE) return;
  if (gate.active === active) {
    if (active && gate.held.size > 0) deliver(gate);
    return;
  }
  gate.active = active;
  if (active) deliver(gate);
  for (const listener of [...gate.listeners]) listener();
}

function deliver(gate: Gate) {
  const held = [...gate.held];
  gate.held.clear();
  for (const listener of held) listener();
}

export const GateContext = createContext<Gate>(OPEN_GATE);

/** The screen a component of a `ScreenStack` belongs to, or null outside a stack. */
export const StackScreenContext = createContext<CurrentScreen | null>(null);

/** `subscribe`, holding its updates while the surrounding screen's gate is closed. */
export function useGated(subscribe: (listener: () => void) => () => void): (listener: () => void) => () => void {
  const gate = useContext(GateContext);
  return useMemo(() => {
    if (gate === OPEN_GATE) return subscribe;
    return (listener: () => void) => {
      const stop = subscribe(() => {
        if (gate.active && (!gate.front || gate.front())) listener();
        else gate.held.add(listener);
      });
      return () => {
        stop();
        gate.held.delete(listener);
      };
    };
  }, [gate, subscribe]);
}

/**
 * Whether the screen this component belongs to is in front: false while another screen of a
 * `ScreenStack` covers it, or while it leaves. Always true outside a stack.
 */
export function useScreenActive(): boolean {
  const gate = useContext(GateContext);
  const subscribe = useMemo(() => (listener: () => void) => {
    gate.listeners.add(listener);
    return () => { gate.listeners.delete(listener); };
  }, [gate]);
  return useSyncExternalStore(subscribe, () => gate.active);
}

/**
 * A value derived from the router, re-rendering only when `same` says it changed. The value
 * returned stays the same object while it is unchanged.
 */
export function useRouterValue<T>(router: Router, select: (router: Router) => T, same: (a: T, b: T) => boolean = Object.is): T {
  const last = useRef<{ value: T } | null>(null);
  const snapshot = () => {
    const value = select(router);
    if (last.current && same(last.current.value, value)) return last.current.value;
    last.current = { value };
    return value;
  };
  return useSyncExternalStore(useGated(router.subscribe), snapshot);
}
