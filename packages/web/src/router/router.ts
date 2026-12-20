import {
  COMPAT,
  entryKey,
  matchRoute,
  unreachableRoutes,
  presentation,
  reduce,
  restore,
  serialize,
  type ContextState as CoordinatorContext,
  type CoordinatorEffect,
  type CoordinatorEvent,
  type CoordinatorState,
  type ContextNavigated,
  type ErrorBody,
  type LinkHint,
  type NavigateMode,
  type PageStatus,
  type Presentation,
  type ReadSpec,
  type RouteTable,
  type Screen,
  type TableRoute,
} from "@moksha/contracts";
import { HackletError } from "../bridge.js";
import { debug } from "../client/debug.js";
import type { ContextHandle, Watch } from "../client/context.js";
import type { Hacklet } from "../client/session.js";
import { createBudget } from "./budget.js";
import { createNeeds, type Needs } from "./needs.js";

/** A route of the router's table. The first route whose pattern and query keys match a URL on a declared origin wins. */
export interface RouterRoute {
  id: string;
  /** Literal segments, `:name` segments and an optional trailing `*`. */
  pattern: string;
  /** Required query keys; their values become params. */
  query?: string[];
  /** The screen that renders the route; the route id by default. */
  screen?: string;
  /** The context `navigate({ url })` uses for this route from a tab root or an overlay screen. */
  context?: string;
  /** Read on the page while the route is shown; the page is ready once the value is truthy. Without it, a bound page is ready. */
  ready?: ReadSpec;
  /** The page needs a signed-in account: it reports `auth` while `account.signedIn` is falsy. */
  requiresAccount?: boolean;
  /** The website is shown for this route, whatever the page reports. */
  website?: boolean;
  /**
   * What an `error` status and a `loading` status past its deadline show: `"applet"` keeps the
   * applet screen, which draws its own loading and error states; `"website"` shows the website.
   */
  onError?: "applet" | "website";
  /** Overrides `RouterOptions.navigation` for URLs that land on this route. */
  navigation?: "load" | "inPage";
}

export interface RouterOptions {
  routes: RouterRoute[];
  /** The `onError` of every route that sets none. Default `"applet"`: the applet screens stay up for errors and slow pages. */
  onError?: "applet" | "website";
  /**
   * How `navigate({ url })` reaches a same-origin page. `"inPage"` asks the website to route
   * inside its document, where `limits.inPageNavigation` is true; Moksha loads the URL when the
   * website does not answer. Default `"load"`.
   */
  navigation?: "load" | "inPage";
  /** Overlay screens: applet screens with no website page. */
  screens?: string[];
  account?: {
    /**
     * Read on every page: a value that names the account, such as the user name, while the
     * person is signed in; `false` (or another falsy value) while signed out; and `null` on a
     * page that shows no evidence either way, such as a page on another origin. A `one` read
     * without a match and an empty list read are `null` too, so an account read that can see a
     * signed-out page should return `false` there. Another value than the one known counts as
     * another account, so the value must not change for other reasons; a plain `true` cannot
     * tell two accounts apart.
     */
    signedIn: ReadSpec;
    /** The sign-in page for a URL that needs the account, relative to that URL. */
    signInUrl?: (url: string) => string | null;
  };
  /** Replaces the default presentation rules: whether a context shows the applet (`custom`) or its website. */
  decide?: (context: CoordinatorContext, route: TableRoute | null) => Presentation;
  /**
   * `true` runs each screen change inside a View Transition where the engine has them and the
   * person has not asked for reduced motion, so the screens cross-fade. Off by default, because an
   * applet with its own screen animation, such as the `ScreenStack` of `@moksha/react`,
   * would animate every change twice. The transition
   * captures the new screen one `setTimeout(0)` after the router tells its listeners, so it
   * assumes the UI library renders a state change at once or within that task, as React does
   * for store updates. A library that renders later cross-fades to the old screen.
   */
  viewTransitions?: boolean;
}

/**
 * `{ url }` loads a website URL in a context; `{ screen }` opens an overlay screen. `skipGuard`
 * navigates without asking the leave guard, which the navigation clears: for a guard that only
 * intercepts Back, such as one that clears a selection, when a tap should open the next screen.
 * `linkHint` tells Moksha whether the context's page shows a link to `url` (an applet that knows
 * a row is on the website's page passes `"present"`, one that knows it is not `"absent"`), so
 * Moksha can skip looking for the link; omit it when unknown. An older Moksha ignores it.
 */
export type NavigateTarget =
  | { url: string; context?: string; mode?: NavigateMode; sameDocument?: boolean; linkHint?: LinkHint; skipGuard?: boolean }
  | { screen: string; params?: Record<string, string>; mode?: "push" | "replace" | "root"; skipGuard?: boolean };

/** What the UI renders now: the top overlay screen, or the route screen of the active context. */
export interface CurrentScreen {
  /**
   * Unique per overlay entry, or `context:index` for a context's history entry, with a suffix
   * after the router replaced that entry with another page. Scroll memory uses it.
   */
  key: string;
  id: string;
  params: Record<string, string>;
  /** The active context. */
  context: string;
  overlay: boolean;
  /**
   * The history index of a context screen, or the position of an overlay screen in the overlay (0
   * for its root). Not enumerable, so copies and comparisons of a screen see the fields above.
   */
  readonly index: number;
}

/**
 * How the screen or the shown surface changed last. `push` and `pop` go deeper or back in a
 * context's history or in the overlay; `replace` swaps the screen in place; `select` switches tab
 * (another context, or an overlay root); `reveal` shows the website over the applet and `cover`
 * returns from it. `none` is the first record, before any change.
 */
export type TransitionKind = "none" | "push" | "pop" | "replace" | "select" | "reveal" | "cover";

/** The router's latest screen change, so a UI can animate it. A new record has a greater `seq`. */
export interface ScreenTransition {
  seq: number;
  kind: TransitionKind;
  /** The screen before the change, or null when there was none. */
  from: CurrentScreen | null;
  /** The screen after it, also for `reveal`, where it stays under the website. */
  to: CurrentScreen | null;
}

/** The page a context shows, as the router judges it. */
export interface RouteStatus {
  status: PageStatus;
  routeId: string | null;
  params: Readonly<Record<string, string>>;
  /** The ready value comes from an earlier copy of this page. */
  stale: boolean;
  error: ErrorBody | null;
  /** Whether the person is signed in; undefined until known or without `account`. */
  signedIn: boolean | undefined;
  url: string;
}

export interface Router {
  readonly state: CoordinatorState;
  /** Grows on every change the subscribers hear, so a binding can compare snapshots. */
  readonly version: number;
  /** Runs on every change of `state` and of a context's status. */
  subscribe(listener: () => void): () => void;
  /** The screen to render, or null when the active context shows a URL without a route. */
  screen(): CurrentScreen | null;
  /** The latest screen change; it changes when `screen()` or `revealed()` does. */
  readonly transition: ScreenTransition;
  status(contextId?: string): RouteStatus;
  presentation(contextId?: string): Presentation;
  /** The context whose website is shown, or null when the applet is. */
  revealed(): string | null;
  navigate(target: NavigateTarget): void;
  /** Switches to a context's tab. Reselecting the shown tab returns it to its start page, or scrolls to top there. */
  select(contextId: string): void;
  /**
   * In-app Back: the same order as Android Back, except that it never leaves the applet. On the
   * first entry of a context off its start page it returns to that start page.
   */
  back(): void;
  /** Reloads the context's page; when a navigation of it failed (`NOT_READY`), tries that navigation again. */
  reload(contextId?: string): void;
  /** Shows the website of the context, the active one by default, until `done`. */
  viewWebsite(contextId?: string): void;
  done(contextId?: string): void;
  /** Asks for confirmation before Back or a navigation leaves the current screen; `null` clears it. */
  setLeaveGuard(message: string | null): void;
  /** Replaces the default `confirm()` prompt shown when a leave guard blocks leaving. */
  onConfirmLeave(handler: (message: string, leave: () => void) => void): () => void;
  /** Runs when the shown tab is selected again on its start page. */
  onScrollToTop(listener: (contextId: string) => void): () => void;
  /** Runs when the person leaves a website with Done. */
  onDone(listener: (contextId: string) => void): () => void;
  /**
   * The visit of the shown screen: its key, when it started (`Date.now()`), and what started it:
   * `navigate`, `select` or `back` for a call of the router (or Android Back), `page` for a move
   * the website made, `start` for the first screen, counted from the router's creation.
   */
  visit(): RouterVisit;
  /** Stops the router: closes its watches and drops its handlers. */
  destroy(): void;
}

export interface RouterVisit {
  key: string;
  startedAt: number;
  from: "navigate" | "select" | "back" | "page" | "start";
}

const READY_WATCH = "router:ready:";
const ACCOUNT_WATCH = "router:account";
const NO_PARAMS: Readonly<Record<string, string>> = Object.freeze({});

interface Tracked {
  /** The route whose `ready` watch is open, or null. */
  routeId: string | null;
  ready: Watch | null;
  stopReady: (() => void) | null;
  account: Watch | null;
  /** The last `context.page` sent, as JSON, so an unchanged status is not sent again. */
  sent: string;
  status: RouteStatus | null;
  gone: boolean;
  /** Releases the hold that keeps the page awake while the user waits for it to load. */
  hold: (() => void) | null;
  /** The level `hold` asks for. */
  level: "awake" | "running" | null;
  /** The visit (`key@startedAt`) the hold was first taken for and when, so a visit is not held awake past `HOLD_AWAKE_MAX_MS`. */
  held: { key: string; since: number } | null;
}

/** How long the host keeps an "awake" hold at full speed; past it the router holds the same visit `running`. */
const HOLD_AWAKE_MAX_MS = 30_000;

/** Where a router keeps its needs; a registered symbol, so a router from another bundle of the SDK has it too. */
const NEEDS = Symbol.for("hacklet.sdk.router.needs");

/** The context handle's internal call that ends its watches' expectation; a registered symbol, as `NEEDS`. */
const EXPECT_NOTHING = Symbol.for("hacklet.sdk.context.expectNothing");

/** The router's registry of screens waiting for data; internal to the React bindings. */
export function needsOf(router: Router): Needs | undefined {
  return (router as Router & { [NEEDS]?: Needs })[NEEDS];
}

/**
 * The applet's presentation rules over the client: the coordinator of `@moksha/contracts` fed with
 * the contexts' navigations, a status per context from the matched route's `ready` watch and
 * the account watch, the shell's user events and Back. Its effects become client calls.
 */
export function createRouter(hacklet: Hacklet, options: RouterOptions): Router {
  const { manifest, limits } = hacklet;
  const table: RouteTable = {
    origins: manifest.origins,
    routes: options.routes.map(route => tableRoute(route, options.onError)),
    contexts: manifest.contexts,
    screens: options.screens ?? [],
  };
  const routes = new Map(options.routes.map(route => [route.id, route]));
  for (const id of unreachableRoutes(table)) {
    console.warn(`Hacklet router: route ${id} is unreachable, because an earlier route matches every URL it matches. Put narrower routes first.`);
  }
  const contextIds = manifest.contexts.map(context => context.id);
  const listeners = new Set<() => void>();
  const stops: (() => void)[] = [];
  let destroyed = false;
  /**
   * The readiness deadlines (`deadline:<context>`) and navigation intents (`intent:<context>`). Their
   * clocks run only while the applet is resumed and the context is the active one.
   */
  const budget = createBudget(() => Date.now(), globalThis);
  let resumed = true;

  let state = restore(savedSession(hacklet.saved?.router), table);
  /**
   * The entry each context was restored to from the saved state, by context, when that entry is
   * off the context's start page. Moksha loads it as a fresh document with no history behind it,
   * so Android Back there goes to the start page rather than leaving. A link from outside the
   * applet drops the context's entry: Back from a page the person was sent to leaves.
   */
  const restoredEntries = new Map<string, string | null>();
  for (const id of contextIds) {
    const url = state.contexts[id]?.url ?? null;
    const start = manifest.contexts.find(context => context.id === id)?.startUrl;
    if (url !== null && start !== undefined && entryKey(url) !== entryKey(start)) restoredEntries.set(id, entryKey(url));
  }
  let confirmLeave: ((message: string, leave: () => void) => void) | null = null;
  const scrollTopListeners = new Set<(contextId: string) => void>();
  const doneListeners = new Set<(contextId: string) => void>();

  /**
   * Navigations the router started that have not landed yet, by context: the target and the
   * screen and status shown meanwhile. The new screen shows at once, loading, and stays until the
   * page it waits for arrives, whatever steps the page being left takes first.
   */
  const intents = new Map<string, Intent>();
  let pendingChanged = false;
  /** The URL of each history entry the router has seen, by `context:index`, so Back knows its target. */
  const entryUrls = new Map<string, string>();
  /**
   * History entries the router replaced with another page, by `context:index`: the suffix their
   * screen key takes, so the replacing screen mounts as a new screen.
   */
  const replaced = new Map<string, number>();
  let replaces = 0;
  /**
   * The entry each context reached by an in-page navigation, by context: a page that then fails or
   * stays loading past its deadline is reloaded once, in case the website only seemed to answer.
   * `reloading` is set from that reload until the context's next navigation or the new deadline.
   */
  const fallbacks = new Map<string, { index: number; key: string | null; reloaded: boolean; reloading: boolean }>();

  let version = 0;
  /** The screen last written to the debug log. */
  let loggedScreen = "";
  /** The key of the screen the listeners last heard of. */
  let shownKey: string | null = null;
  /** A View Transition is waiting to tell the listeners. */
  let transitioning = false;
  /** The event being dispatched, which names a tab switch or a Back the screens alone cannot tell. */
  let cause: CoordinatorEvent | null = null;
  // ---- Visits -----------------------------------------------------------------------------------

  const createdAt = Date.now();
  /** The last call that may start a visit; a screen change within the readiness deadline after it is its visit. */
  let asked: { from: "navigate" | "select" | "back"; at: number } | null = null;
  let visitNow: RouterVisit = { key: "", startedAt: createdAt, from: "start" };
  let visited = false;
  function askVisit(from: "navigate" | "select" | "back") {
    asked = { from, at: Date.now() };
  }
  /** Starts a new visit when the shown screen's key changed. */
  function followVisit(key: string | null) {
    if (key === null || key === visitNow.key) return;
    const now = Date.now();
    const call = asked && now - asked.at <= limits.documentReadyMs ? asked : null;
    asked = null;
    visitNow = call ? { key, startedAt: call.at, from: call.from }
      : visited ? { key, startedAt: now, from: "page" } : { key, startedAt: createdAt, from: "start" };
    visited = true;
  }

  function notify() {
    version++;
    pendingChanged = false;
    screenCache = undefined;
    record();
    if (debug.on) logScreen();
    if (transitioning) return;
    const previous = shownKey;
    shownKey = currentScreen()?.key ?? null;
    if (previous !== null && shownKey !== null && previous !== shownKey && revealedNow() === null && canTransition()) {
      transitioning = true;
      document.startViewTransition!(() => {
        transitioning = false;
        shownKey = currentScreen()?.key ?? null;
        tell();
        // The UI renders in a microtask after the listeners, as React does; the new state is captured after it.
        return new Promise<void>(resolve => setTimeout(resolve, 0));
      });
      return;
    }
    tell();
  }

  function tell() {
    for (const listener of [...listeners]) listener();
  }

  let transition: ScreenTransition = { seq: 0, kind: "none", from: null, to: null };
  let recordedRevealed: string | null = null;
  /** Starts a new transition record when the screen or the shown surface changed. */
  function record() {
    const to = currentScreen();
    followVisit(to?.key ?? null);
    const from = transition.to;
    const shown = revealedNow();
    const wasShown = recordedRevealed;
    if (to?.key === from?.key && shown === wasShown) {
      // The same screen, with new params or state: keep the record, with the screen as it is now.
      if (to && from && (to.id !== from.id || JSON.stringify(to.params) !== JSON.stringify(from.params))) transition = { ...transition, to };
      return;
    }
    recordedRevealed = shown;
    transition = { seq: transition.seq + 1, kind: kindOf(from, to, wasShown, shown, cause), from, to };
  }

  function canTransition() {
    if (options.viewTransitions !== true || destroyed || typeof document === "undefined") return false;
    if (typeof document.startViewTransition !== "function" || document.visibilityState !== "visible") return false;
    return !(typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches);
  }

  // ---- Coordinator ------------------------------------------------------------------------------

  /** The presentation rule: the applet's `decide` when it gives one, otherwise the default. */
  function presentationFor(context: CoordinatorContext): Presentation {
    if (!options.decide) return presentation(context, table);
    const match = context.url === null ? null : matchRoute(table, context.url);
    const route = match?.kind === "route" ? table.routes.find(r => r.id === match.routeId) ?? null : null;
    return options.decide(context, route);
  }

  function presentationOf(id: string): Presentation {
    const context = state.contexts[id];
    return context ? presentationFor(context) : "website";
  }

  function revealedNow(): string | null {
    return state.overlay.length === 0 && presentationOf(state.active) === "website" ? state.active : null;
  }

  function dispatch(event: CoordinatorEvent): CoordinatorEffect[] {
    if (destroyed) return [];
    const wasShown = revealedNow();
    const result = reduce(state, event, table, presentationFor);
    const changed = result.state !== state;
    state = result.state;
    clocks();
    const rest = result.effects.filter(effect => !run(effect));
    if (changed) hacklet.save({ router: serialize(state).state });
    if (changed) holdLoading();
    if (changed) hacklet.setActiveContext(state.active);
    const tells = changed || pendingChanged;
    const outer = cause;
    cause = event;
    try {
      // Covering the website: the UI renders the screen first, so the website hides over a drawn screen.
      // Revealing it: the website shows first, and the UI that changes under it is not seen.
      if (wasShown !== null && revealedNow() === null && tells) {
        notify();
        show();
      } else {
        show();
        if (tells) notify();
      }
    } finally {
      cause = outer;
    }
    return rest;
  }

  /** Shows the website the rules reveal now, or the UI. */
  function show() {
    const shown = revealedNow();
    if (shown === hacklet.website.state.shown) return;
    if (shown === null) hacklet.website.hide();
    else hacklet.website.show(shown);
  }

  /** Runs an effect that maps to a call. Returns false for the Back effects the caller handles. */
  function run(effect: CoordinatorEffect): boolean {
    switch (effect.type) {
      case "reveal":
      case "cover":
        return true; // `show` follows the rules after each event.
      case "context.navigate": {
        const intent = startIntent(effect.id, effect.mode, effect.url);
        if (intent && effect.sameDocument) intent.inPage = true;
        hacklet.context(effect.id).navigate(effect.url, { mode: effect.mode, sameDocument: effect.sameDocument, linkHint: effect.linkHint }).catch(error => {
          if (dropIntent(effect.id, intent)) notify();
          failed("navigate")(error);
        });
        return true;
      }
      case "context.back": {
        const intent = startIntent(effect.id, "back", null, effect.steps ?? 1);
        hacklet.context(effect.id).back(effect.steps).catch(error => {
          if (dropIntent(effect.id, intent)) notify();
          failed("back")(error);
        });
        return true;
      }
      case "context.reload":
        hacklet.context(effect.id).reload().catch(failed("reload"));
        return true;
      case "schedule":
        schedule(effect.id, effect.token);
        return true;
      case "leave":
      case "confirmLeave":
        return false;
    }
  }

  function schedule(id: string, token: number) {
    budget.start(`deadline:${id}`, limits.documentReadyMs, () => {
      const fallback = fallbacks.get(id);
      if (fallback) fallback.reloading = false;
      // A page reached in-page that is still loading gets one reload, and a new deadline, before it
      // counts as late; a sign-in page is not reloaded.
      if (token === state.contexts[id]?.deadline && tracked.get(id)?.status?.status === "loading" && reloadOnce(id)) {
        schedule(id, token);
        return;
      }
      dispatch({ type: "deadline", id, token });
    });
  }

  /**
   * Reloads the context's page once when it was reached by an in-page navigation the website may
   * not really have answered and no navigation of the context is open. Returns whether it started
   * the reload.
   */
  function reloadOnce(id: string): boolean {
    const fallback = fallbacks.get(id);
    // While a navigation of the context is open, the status describes its target, not this page.
    if (!fallback || intents.has(id)) return false;
    const { index, url } = hacklet.context(id).state;
    if (fallback.reloaded || index !== fallback.index || entryKey(url) !== fallback.key) return false;
    fallback.reloaded = true;
    fallback.reloading = true;
    if (debug.on) debug.add("route.fallback", { context: id });
    hacklet.context(id).reload().catch(error => {
      fallback.reloading = false;
      failed("reload")(error);
    });
    return true;
  }

  /** Runs the clocks of the active context while the applet is resumed, and pauses every other. */
  function clocks() {
    for (const id of contextIds) {
      const running = resumed && id === state.active;
      budget.setRunning(`deadline:${id}`, running);
      budget.setRunning(`intent:${id}`, running);
    }
  }

  /**
   * Starts the context's navigation intent when its target has an applet screen, so that screen
   * shows loading at once: a push as the next history entry, a replace to another page as a new
   * screen in place of the current one, a Back as the entry it returns to. Any earlier intent of
   * the context is dropped. An intent the website never fulfils fails with `NOT_READY` after the
   * readiness deadline, counted while the context is shown.
   */
  function startIntent(id: string, kind: Intent["kind"], url: string | null, steps = 1): Intent | null {
    endIntent(id);
    const context = state.contexts[id];
    if (!context) return null;
    const index = kind === "push" ? context.index + 1 : kind === "back" ? context.index - steps : context.index;
    const target = kind === "back" ? entryUrls.get(`${id}:${index}`) ?? null : url;
    if (target === null || index < 0) return null;
    if (kind === "replace" && (!context.url || entryKey(context.url) === entryKey(target))) return null;
    const match = matchRoute(table, target);
    if (match.kind !== "route") return null;
    const route = routes.get(match.routeId);
    const current = tracked.get(id)?.status;
    if (!route || route.website || !current) return null;
    const status: RouteStatus = { ...current, status: "loading", routeId: route.id, params: match.params, stale: false, error: null, url: target };
    const suffix = kind === "replace" ? ++replaces : replaced.get(`${id}:${index}`);
    const intent: Intent = {
      context: id, kind, key: kind === "back" ? null : entryKey(target), index, from: context.index, generation: context.generation,
      screen: match.screen, params: match.params, status, suffix, failed: false,
    };
    intents.set(id, intent);
    pendingChanged = true;
    holdLoading();
    budget.start(`intent:${id}`, limits.documentReadyMs, () => {
      if (failIntent(id, intent)) notify();
    });
    return intent;
  }

  /** Ends the context's intent. Returns whether one was there. */
  function endIntent(id: string): boolean {
    if (!intents.has(id)) return false;
    budget.cancel(`intent:${id}`);
    intents.delete(id);
    pendingChanged = true;
    holdLoading();
    return true;
  }

  /**
   * Drops the context's open or failed intent without a commit, such as on Back: its screen goes,
   * the watches present the page the context is on again, and the coordinator hears of that page.
   */
  function cancelIntent(id: string) {
    if (!endIntent(id)) return;
    expectNothing(id);
    update(id);
    if (pendingChanged) notify();
  }

  /** Tells the context's watches that no navigation is coming, so they present its current page again. */
  function expectNothing(id: string) {
    (hacklet.context(id) as ContextHandle & { [EXPECT_NOTHING]?: () => void })[EXPECT_NOTHING]?.();
  }

  /** Ends `intent` when it is still the context's. */
  function dropIntent(id: string, intent: Intent | null): boolean {
    return intent !== null && intents.get(id) === intent && endIntent(id);
  }

  /**
   * Fails the context's open intent: its screen stays, with status `error` and code `NOT_READY`,
   * until the next navigation of the context. Returns whether it changed.
   */
  function failIntent(id: string, intent = intents.get(id)): boolean {
    if (!intent || intents.get(id) !== intent || intent.failed) return false;
    budget.cancel(`intent:${id}`);
    intent.failed = true;
    asked = null;
    intent.status = { ...intent.status, status: "error", error: { code: "NOT_READY", message: "The page did not arrive" } };
    // The watches stop presenting the page that did not arrive; the intent's screen shows the error.
    expectNothing(id);
    pendingChanged = true;
    holdLoading();
    return true;
  }

  /**
   * Whether `navigation` is the page `intent` waits for. A Back lands on the first commit below the
   * index it started from, even when a step of the page being left moved history first.
   */
  function lands(intent: Intent, navigation: ContextNavigated): boolean {
    if (intent.key !== null && entryKey(navigation.url) === intent.key) return true;
    if (intent.kind === "back" && navigation.index < intent.from) return true;
    if (navigation.index !== intent.index) return false;
    return intent.kind !== "replace" || navigation.generation !== intent.generation;
  }

  function prompt(message: string, leave: () => void) {
    if (confirmLeave) confirmLeave(message, leave);
    else if ((globalThis as { confirm?: (message: string) => boolean }).confirm?.(message)) leave();
  }

  /** Runs `go` now, or after the person confirms leaving a screen that set a leave guard. */
  function guarded(go: () => void) {
    const guard = state.leaveGuard;
    if (!guard) return go();
    prompt(guard.message, () => {
      dispatch({ type: "guard", guard: null });
      go();
    });
  }

  /** Pins `id` to its website. Leaving an overlay screen for it asks first when that screen set a leave guard. */
  function viewWebsite(id: string) {
    const go = () => { dispatch({ type: "user.viewWebsite", id }); };
    if (state.overlay.length > 0 || id !== state.active) guarded(go);
    else go();
  }

  function done(id: string) {
    const before = state;
    dispatch({ type: "user.done", id });
    // Declining a sign-in the first context needs at its own page leaves no applet page to return
    // to, so Done leaves the applet instead of doing nothing.
    if (state === before && revealedNow() === id && state.contexts[id]?.pin === "auth") hacklet.leave();
    for (const listener of [...doneListeners]) listener(id);
  }

  /**
   * Runs Back. Returns whether it was handled inside the applet. In-app Back on the first entry of
   * a context that is off its start page, such as a page restored or opened by a link, goes to
   * that start page, replacing the entry. Android Back does the same on a restored entry, and
   * leaves the applet on a page a link opened.
   */
  function back(fromHost: boolean): boolean {
    askVisit("back");
    // Back while a push or replace is open, or failed, takes back that navigation: its screen goes.
    const open = intents.get(state.active);
    if (state.overlay.length === 0 && open && open.kind !== "back") {
      cancelIntent(state.active);
      return true;
    }
    let handled = true;
    for (const effect of dispatch({ type: "back" })) {
      if (effect.type === "leave") handled = (!fromHost || onRestoredEntry()) && backToStart();
      else if (effect.type === "confirmLeave") {
        const leave = () => {
          dispatch({ type: "guard", guard: null });
          if (!back(fromHost) && fromHost) hacklet.leave();
        };
        // Answer the host first; the prompt may take longer than the Back answer window.
        setTimeout(() => prompt(effect.message, leave), 0);
      }
    }
    return handled;
  }

  /** Whether the active context shows the first entry of its history, restored from the saved state. */
  function onRestoredEntry(): boolean {
    const context = state.contexts[state.active];
    const restored = restoredEntries.get(state.active);
    return restored !== undefined && context?.index === 0 && context.url !== null && entryKey(context.url) === restored;
  }

  /** Navigates the active context to its start page in place. Returns false when it is already there. */
  function backToStart(): boolean {
    const id = state.active;
    const url = state.contexts[id]?.url ?? null;
    const start = startUrl(id);
    if (state.overlay.length > 0 || url === null || start === undefined || entryKey(url) === entryKey(start)) return false;
    dispatch({ type: "navigate.url", url: start, context: id, mode: "replace" });
    return true;
  }

  // ---- Screens and navigation -------------------------------------------------------------------

  let screenCache: CurrentScreen | null | undefined;
  function currentScreen(): CurrentScreen | null {
    if (screenCache !== undefined) return screenCache;
    const top = state.overlay[state.overlay.length - 1];
    const active = state.contexts[state.active];
    const next = intents.get(state.active);
    let screen: CurrentScreen | null = null;
    if (top) {
      screen = screenOf({ key: top.key, id: top.id, params: top.params, context: state.active, overlay: true }, state.overlay.length - 1);
    } else if (active && next) {
      // A push takes the next history index and a replace the entry's new suffix, so the screen keeps its key when the page arrives.
      const key = next.suffix === undefined ? `${active.id}:${next.index}` : `${active.id}:${next.index}.${next.suffix}`;
      screen = screenOf({ key, id: next.screen, params: next.params, context: active.id, overlay: false }, next.index);
    } else if (active?.url) {
      const match = matchRoute(table, active.url);
      if (match.kind === "route") {
        const suffix = replaced.get(`${active.id}:${active.index}`);
        const key = suffix === undefined ? `${active.id}:${active.index}` : `${active.id}:${active.index}.${suffix}`;
        screen = screenOf({ key, id: match.screen, params: match.params, context: active.id, overlay: false }, active.index);
      }
    }
    return (screenCache = screen);
  }

  /** Writes the screen to the debug log when it changed: its route id and context, never its params. */
  function logScreen() {
    const screen = currentScreen();
    const text = screen ? `${screen.id} ${screen.context} ${screen.overlay}` : "";
    if (text === loggedScreen) return;
    loggedScreen = text;
    debug.add("route", screen ? { screen: screen.id, context: screen.context, overlay: screen.overlay } : { screen: null });
  }

  let nextScreenKey = 1;
  const usedKeys = new Set(state.overlay.map(screen => screen.key));
  function screenKey() {
    let key: string;
    do key = `s${nextScreenKey++}`; while (usedKeys.has(key));
    usedKeys.add(key);
    return key;
  }

  function navigate(target: NavigateTarget) {
    askVisit("navigate");
    if (!("screen" in target)) {
      // A second tap on a link whose navigation is still open adds nothing.
      const base = state.contexts[state.active]?.url ?? manifest.contexts[0].startUrl;
      let url: string | null = null;
      try { url = new URL(target.url, base).href; } catch { /* reported below */ }
      const open = url === null ? undefined : intents.get(target.context ?? defaultContext(url));
      if (url !== null && open && !open.failed && open.key === entryKey(url)) return;
    }
    const ask = target.skipGuard === true ? (go: () => void) => { go(); } : guarded;
    if ("screen" in target) {
      if (!table.screens.includes(target.screen)) throw new HackletError("NOT_FOUND", `No screen ${target.screen}`);
      const screen: Screen = { key: screenKey(), id: target.screen, params: target.params ?? {} };
      ask(() => dispatch({ type: "navigate.screen", screen, mode: target.mode ?? "push" }));
      return;
    }
    const base = state.contexts[state.active]?.url ?? manifest.contexts[0].startUrl;
    let url: string;
    try { url = new URL(target.url, base).href; } catch { throw new HackletError("INVALID_ARGUMENT", `Not a URL: ${target.url}`); }
    const id = target.context ?? defaultContext(url);
    if (!state.contexts[id]) throw new HackletError("NOT_FOUND", `No context ${id}`);
    const shown = state.contexts[id].url;
    const inPage = target.sameDocument ?? (limits.inPageNavigation === true && shown !== null && sameOrigin(shown, url) && navigationOf(url) === "inPage");
    // The context shows this page already: switch to it instead of adding a history entry.
    if (shown !== null && entryKey(shown) === entryKey(url) && (target.mode ?? "push") === "push") {
      if (id !== state.active || state.overlay.length > 0) ask(() => dispatch({ type: "select", id }));
      return;
    }
    const sameDocument = inPage ? { sameDocument: true } : {};
    const linkHint = target.linkHint !== undefined ? { linkHint: target.linkHint } : {};
    ask(() => dispatch({ type: "navigate.url", url, context: id, mode: target.mode ?? "push", ...sameDocument, ...linkHint }));
  }

  /** How a URL is reached: its route's `navigation`, else the router's, else `"load"`. */
  function navigationOf(url: string): "load" | "inPage" {
    const match = matchRoute(table, url);
    const route = match.kind === "route" ? routes.get(match.routeId) : undefined;
    return route?.navigation ?? options.navigation ?? "load";
  }

  /**
   * The context for a URL without an explicit one. A route's `context` applies from a tab root
   * (the active context on its start page) and from an overlay screen; elsewhere the active
   * context keeps the navigation in its own history.
   */
  function defaultContext(url: string): string {
    const match = matchRoute(table, url);
    if (match.kind !== "route" || !match.context || !state.contexts[match.context]) return state.active;
    const active = state.contexts[state.active];
    const start = startUrl(state.active);
    const atRoot = !active.url || (start !== undefined && entryKey(active.url) === entryKey(start));
    return state.overlay.length > 0 || atRoot ? match.context : state.active;
  }

  /**
   * Switches to `id`'s tab. Selecting the shown tab while a push or replace of it is open first
   * takes that navigation back, as Back does; then the committed URL decides between scrolling its
   * start page to the top and going to the start page.
   */
  function select(id: string) {
    askVisit("select");
    guarded(() => {
      const open = intents.get(id);
      if (id === state.active && state.overlay.length === 0 && open && open.kind !== "back") cancelIntent(id);
      const reselect = id === state.active && state.overlay.length === 0;
      const url = state.contexts[id]?.url ?? null;
      const navigates = reselect && url !== null && entryKey(url) !== entryKey(startUrl(id) ?? "");
      dispatch({ type: "select", id });
      if (reselect && !navigates) for (const listener of [...scrollTopListeners]) listener(id);
    });
  }

  const startUrl = (id: string) => manifest.contexts.find(context => context.id === id)?.startUrl;

  // ---- Status -----------------------------------------------------------------------------------

  const tracked = new Map<string, Tracked>();
  /** The account the latest report named: its value as JSON, `false` when signed out, undefined until known. */
  let account: string | false | undefined;

  const needs = createNeeds();
  stops.push(needs.subscribe(() => holdLoading()));

  /**
   * Holds the active context while its route loads, a navigation of it is open, or its shown
   * screen waits for data, also past the readiness deadline: a page that rests stops reading, so
   * the screen would never fill. A visit is held awake, at full speed, for at most
   * `HOLD_AWAKE_MAX_MS` in all, and `running` after that. Every other context runs as much as
   * Moksha decides.
   */
  function holdLoading() {
    if (destroyed) return;
    const key = currentScreen()?.key ?? null;
    for (const [id, entry] of tracked) {
      const waiting = entry.status?.status === "loading" || intents.get(id)?.failed === false || needs.has(id);
      let level: "awake" | "running" | null = id === state.active && waiting ? "awake" : null;
      // The limit counts per visit: a screen returned to, such as a tab root, is a new visit.
      if (level !== null && key !== null && key === visitNow.key) {
        const visit = `${key}@${visitNow.startedAt}`;
        const now = Date.now();
        if (entry.held?.key !== visit) entry.held = { key: visit, since: now };
        else if (now - entry.held.since >= HOLD_AWAKE_MAX_MS && entry.level !== "awake") level = "running";
      }
      if (level === entry.level) continue;
      entry.hold?.();
      entry.hold = level === null ? null : hacklet.context(id).hold(level);
      entry.level = level;
    }
  }

  /** Keeps the `ready` watch of the context's current route open, and reports the context's status. */
  function update(id: string) {
    if (destroyed) return;
    const entry = tracked.get(id)!;
    const context = hacklet.context(id);
    const { url } = context.state;
    const match = matchRoute(table, url);
    const route = match.kind === "route" ? routes.get(match.routeId)! : null;
    const wanted = route?.ready && !route.website ? route : null;
    if ((wanted?.id ?? null) !== entry.routeId) {
      entry.stopReady?.();
      entry.ready?.close();
      entry.ready = null;
      entry.stopReady = null;
      entry.routeId = wanted?.id ?? null;
      if (wanted) {
        entry.ready = context.watch(READY_WATCH + wanted.id, wanted.ready!, { when: [guardOf(wanted)] });
        entry.stopReady = entry.ready.subscribe(() => update(id));
      }
    }

    let params: Readonly<Record<string, string>> = match.kind === "route" ? match.params : NO_PARAMS;
    if (entry.status && JSON.stringify(entry.status.params) === JSON.stringify(params)) params = entry.status.params;
    let status = statusOf(id, entry, route, params);
    // A page reached in-page that was ready once is answered: it is never reloaded after that.
    if (status.status === "ready") {
      const fallback = fallbacks.get(id);
      if (fallback && fallback.index === context.state.index && fallback.key === entryKey(url)) fallbacks.delete(id);
    }
    // A page reached in-page that fails is reloaded once before the error shows.
    if (status.status === "error" && (fallbacks.get(id)?.reloading === true || reloadOnce(id))) status = { ...status, status: "loading", error: null };
    if (!entry.status || !sameStatus(entry.status, status)) {
      entry.status = status;
      notify();
    }
    holdLoading();

    const gone = context.state.error !== null && !context.state.bound;
    if (gone && !entry.gone) {
      entry.gone = true;
      entry.sent = "";
      failIntent(id);
      dispatch({ type: "context.gone", id });
      return;
    }
    if (!gone) entry.gone = false;
    // While a navigation is under way, the watches present the page it goes to, not the one
    // being left: the coordinator hears of pages again once it lands or fails.
    if (intents.get(id)?.failed === false) return;
    // Report only a bound page the coordinator already moved to.
    const coordinator = state.contexts[id];
    if (!context.state.bound || !coordinator?.url || entryKey(coordinator.url) !== entryKey(url)) return;
    const view = { generation: context.state.generation, n: context.state.view?.n ?? 0, url };
    const signInUrl = status.status === "auth" ? absolute(options.account?.signInUrl?.(url) ?? null, url) : null;
    const event: CoordinatorEvent = {
      type: "context.page", id, generation: view.generation, view, status: status.status,
      pageId: status.routeId, routeId: status.routeId, stale: status.stale, signInUrl,
      ...(status.signedIn === undefined ? {} : { account: status.signedIn ? "yes" : null }),
    };
    const json = JSON.stringify(event);
    if (json === entry.sent) return;
    entry.sent = json;
    dispatch(event);
  }

  function statusOf(id: string, entry: Tracked, route: RouterRoute | null, params: Readonly<Record<string, string>>): RouteStatus {
    const context = hacklet.context(id).state;
    // A page that shows nothing about the account, such as a form, keeps the account already known.
    const known = options.account ? accountOf(entry) ?? account : undefined;
    const signedIn = known === undefined ? undefined : known !== false;
    const base = { routeId: route?.id ?? null, params, url: context.url, signedIn, stale: false, error: context.error };
    if (!route || route.website) return { ...base, status: "unsupported" };
    // A gone document (`error` set) is replaced by the next one, which binds.
    if (!context.bound) return { ...base, status: "loading" };
    if (route.requiresAccount && options.account) {
      if (signedIn === false) return { ...base, status: "auth" };
      if (signedIn === undefined) return { ...base, status: "loading" };
    }
    if (!entry.ready) return { ...base, status: "ready" };
    const value = entry.ready.get();
    if (value.idle) return { ...base, status: "loading" };
    if (value.status === "error") return { ...base, status: "error", stale: value.stale, error: value.error };
    // After an in-page commit, a late read of the view being left is not the new route's.
    const inPage = hacklet.context(id).navigation?.sameDocument === true;
    if (value.status === "ready" && !value.stale && (value.bound || !inPage) && truthy(value)) return { ...base, status: "ready" };
    return { ...base, status: "loading", stale: value.stale && truthy(value) };
  }

  /** The account the context's page shows: its value as JSON, `false` when signed out, undefined without evidence. */
  function accountOf(entry: Tracked): string | false | undefined {
    const value = entry.account?.get();
    if (!value || value.status !== "ready" || value.stale || value.idle) return undefined;
    if (value.value === null && value.order.length === 0) return undefined;
    if (!truthy(value)) return false;
    return JSON.stringify(value.order.length > 0 ? value.order : value.value);
  }

  /**
   * The account rule: when a context reports another account than the one known (signed in,
   * signed out, or another person), no copy of an earlier account's pages may show. Every
   * context forgets its kept copies. The other contexts also drop their data, settle their
   * pending inputs as `unknown` and reload, except the one whose website is shown, which keeps
   * its page and reads it again.
   */
  function accountChanged(id: string, entry: Tracked) {
    const value = accountOf(entry);
    if (value === undefined || value === account) return;
    const before = account;
    account = value;
    if (before === undefined) {
      // Contexts whose pages showed nothing about the account were waiting for it.
      for (const other of contextIds) if (other !== id && tracked.has(other)) update(other);
      return;
    }
    const shown = hacklet.website.state.shown;
    // The reporting page already shows the new account; only its older copies go.
    hacklet.context(id).forget({ keepInputs: true });
    for (const other of contextIds) {
      if (other === id) continue;
      const context = hacklet.context(other);
      if (other === shown) {
        context.forget();
        context.resync();
      } else {
        context.forget({ current: true });
        context.reload().catch(failed("reload"));
      }
    }
  }

  // ---- Wiring -----------------------------------------------------------------------------------

  clocks();
  stops.push(hacklet.onResume(() => {
    resumed = true;
    clocks();
  }));
  stops.push(hacklet.onSuspend(() => {
    resumed = false;
    clocks();
  }));
  for (const id of contextIds) {
    const context = hacklet.context(id);
    const entry: Tracked = { routeId: null, ready: null, stopReady: null, account: null, sent: "", status: null, gone: false, hold: null, level: null, held: null };
    tracked.set(id, entry);
    if (options.account) {
      entry.account = context.watch(ACCOUNT_WATCH, options.account.signedIn);
      // Only the page's account reports run the account rule.
      stops.push(entry.account.subscribe(() => {
        accountChanged(id, entry);
        update(id);
      }));
    }
    stops.push(context.subscribe(() => update(id)));
    stops.push(context.onNavigated(navigation => {
      const intent = intents.get(id);
      const key = `${id}:${navigation.index}`;
      // A failed intent waits for nothing any more: the next navigation ends it.
      const landed = intent !== undefined && (intent.failed || lands(intent, navigation));
      // A step of the page being left that moved history forward raises the index a Back starts from.
      if (intent && !landed && intent.kind === "back") intent.from = Math.max(intent.from, navigation.index);
      // The replacing page arrived: its entry keeps the intent screen's key.
      if (landed && intent.kind === "replace" && intent.index === navigation.index) replaced.set(key, intent.suffix!);
      // A new entry at an index drops the suffix of the entry it took the place of.
      else if (navigation.index === navigation.size - 1 && navigation.index > (state.contexts[id]?.index ?? -1)) replaced.delete(key);
      for (const stale of entryUrls.keys()) {
        const at = stale.lastIndexOf(":");
        if (stale.slice(0, at) === id && Number(stale.slice(at + 1)) >= navigation.size) entryUrls.delete(stale);
      }
      entryUrls.set(key, navigation.url);
      const fallback = fallbacks.get(id);
      if (landed && intent.inPage === true && !intent.failed && navigation.sameDocument) {
        fallbacks.set(id, { index: navigation.index, key: entryKey(navigation.url), reloaded: false, reloading: false });
      } else if (fallback && ((!navigation.sameDocument && !fallback.reloading) || navigation.index !== fallback.index || entryKey(navigation.url) !== fallback.key)) {
        // Another entry, or a full load of this one the router did not start, such as the shell's own fallback.
        fallbacks.delete(id);
      } else if (fallback) {
        fallback.reloading = false;
      }
      if (landed) endIntent(id);
      // Any other navigation while an intent is open is a step of the page being left: the
      // context's history position follows it, and the intent's screen stays.
      if (intent === undefined || landed) dispatch({ type: "context.navigated", ...navigation });
      else dispatch({ type: "context.navigated", ...navigation, held: true });
      // The call's navigation is over: a later screen change the page makes is its own visit.
      if (landed) asked = null;
      update(id);
    }));
    // The UI may start after the context's first navigation.
    if (context.navigation) {
      entryUrls.set(`${id}:${context.navigation.index}`, context.navigation.url);
      dispatch({ type: "context.navigated", ...context.navigation });
    }
    schedule(id, state.contexts[id].deadline);
    update(id);
  }

  // View website from the menu names no context while the UI shows: the active one is meant.
  stops.push(hacklet.website.on("viewWebsite", id => viewWebsite(id ?? state.active)));
  // The person opened a link from outside the applet; it already restarted, so no guard asks.
  stops.push(hacklet.website.on("showContext", id => {
    restoredEntries.delete(id ?? state.active);
    dispatch({ type: "user.showContext", id: id ?? state.active });
  }));
  stops.push(hacklet.website.on("done", id => done(id ?? state.active)));
  stops.push(hacklet.onBack(() => back(true)));
  show();

  transition = { seq: 0, kind: "none", from: null, to: currentScreen() };
  followVisit(transition.to?.key ?? null);
  recordedRevealed = revealedNow();
  hacklet.setActiveContext(state.active);

  const router: Router = {
    get state() { return state; },
    get version() { return version; },
    get transition() { return transition; },
    subscribe(listener) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
    screen: currentScreen,
    visit: () => visitNow,
    status: (id = state.active) => intents.get(id)?.status ?? tracked.get(id)?.status ?? missing(id),
    presentation: (id = state.active) => presentationOf(id),
    revealed: revealedNow,
    navigate,
    select,
    back: () => { back(false); },
    reload: id => {
      const target = id ?? state.active;
      const open = intents.get(target);
      // Retry on a navigation that failed tries that navigation again, not the page being left.
      if (open?.failed && open.kind !== "back") {
        dispatch({ type: "navigate.url", url: open.status.url, context: target, mode: open.kind, ...(open.inPage ? { sameDocument: true } : {}) });
        return;
      }
      hacklet.context(target).reload().catch(failed("reload"));
    },
    viewWebsite: id => { viewWebsite(id ?? state.active); },
    done: id => { done(id ?? state.active); },
    setLeaveGuard: message => { dispatch({ type: "guard", guard: message === null ? null : { message } }); },
    onConfirmLeave(handler) {
      confirmLeave = handler;
      return () => { if (confirmLeave === handler) confirmLeave = null; };
    },
    onScrollToTop(listener) {
      scrollTopListeners.add(listener);
      return () => { scrollTopListeners.delete(listener); };
    },
    onDone(listener) {
      doneListeners.add(listener);
      return () => { doneListeners.delete(listener); };
    },
    destroy() {
      if (destroyed) return;
      destroyed = true;
      for (const stop of stops.splice(0)) stop();
      for (const id of contextIds) {
        budget.cancel(`deadline:${id}`);
        budget.cancel(`intent:${id}`);
      }
      for (const entry of tracked.values()) {
        entry.stopReady?.();
        entry.ready?.close();
        entry.account?.close();
        entry.hold?.();
        entry.hold = null;
        entry.level = null;
      }
      listeners.clear();
    },
  };
  Object.defineProperty(router, NEEDS, { value: needs });
  return router;
}

/** Reports a navigation the router started and Moksha refused; a retired applet needs no report. */
const failed = (method: string) => (error: unknown) => {
  if (!(error instanceof HackletError && error.code === "RETIRED")) console.error(`Hacklet router: ${method} failed`, error);
};

interface Intent {
  context: string;
  kind: "push" | "replace" | "back";
  /** entryKey of the target; null for back. */
  key: string | null;
  /** The history index the target entry will have: start + 1, start, or start - steps. */
  index: number;
  /** The context's history index when the intent started, raised by later forward steps; a Back lands below it. */
  from: number;
  /** The context's generation when the intent started. */
  generation: number;
  /** What the router shows meanwhile: the target's screen, params and status. */
  screen: string;
  params: Readonly<Record<string, string>>;
  status: RouteStatus;
  /** The key suffix of the target entry; a replace takes a new one. */
  suffix: number | undefined;
  /** The website did not fulfil it in time, or the context's document went. */
  failed: boolean;
  /** The router asked the website to route inside its document. */
  inPage?: boolean;
}

/** A screen with its `index`, which is not enumerable. */
function screenOf(fields: Omit<CurrentScreen, "index">, index: number): CurrentScreen {
  return Object.defineProperty(fields, "index", { value: index, enumerable: false }) as CurrentScreen;
}

/** The kind of a screen change, from the screens, the shown website and the event that caused it. */
function kindOf(
  from: CurrentScreen | null, to: CurrentScreen | null,
  wasShown: string | null, shown: string | null, cause: CoordinatorEvent | null,
): TransitionKind {
  if (wasShown === null && shown !== null) return "reveal";
  if (wasShown !== null && shown === null) return "cover";
  if (cause?.type === "select" || cause?.type === "user.showContext") return "select";
  if (cause?.type === "navigate.screen" && cause.mode === "root") return "select";
  if (cause?.type === "back") return "pop";
  if (!from || !to) return "replace";
  if (!from.overlay && !to.overlay) {
    if (from.context !== to.context) return "select";
    return to.index > from.index ? "push" : to.index < from.index ? "pop" : "replace";
  }
  const depth = (screen: CurrentScreen) => screen.overlay ? screen.index + 1 : 0;
  return depth(to) > depth(from) ? "push" : depth(to) < depth(from) ? "pop" : "replace";
}

function tableRoute(route: RouterRoute, onError: "applet" | "website" | undefined): TableRoute {
  const out: TableRoute = { id: route.id, pattern: route.pattern, screen: route.screen ?? route.id };
  if (route.query) out.query = route.query;
  if (route.context !== undefined) out.context = route.context;
  if (route.website) out.website = true;
  out.onError = route.onError ?? onError ?? "applet";
  return out;
}

function guardOf(route: RouterRoute) {
  return route.query ? { pattern: route.pattern, query: route.query } : { pattern: route.pattern };
}

function sameOrigin(a: string, b: string): boolean {
  try { return new URL(a).origin === new URL(b).origin; } catch { return false; }
}

function savedSession(router: unknown) {
  return router === undefined ? null : { version: COMPAT.sessionState, state: router };
}

function missing(id: string): never {
  throw new HackletError("NOT_FOUND", `No context ${id}`);
}

function absolute(url: string | null, base: string): string | null {
  if (url === null) return null;
  try { return new URL(url, base).href; } catch { return null; }
}

/** A watch value is truthy when its single value is, or when its list has records. */
function truthy(value: { value: unknown; order: readonly string[] }) {
  return value.order.length > 0 || Boolean(value.value);
}

function sameStatus(a: RouteStatus, b: RouteStatus) {
  return a.status === b.status && a.routeId === b.routeId && a.params === b.params && a.stale === b.stale
    && a.error === b.error && a.signedIn === b.signedIn && a.url === b.url;
}
