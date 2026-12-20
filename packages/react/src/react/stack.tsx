import {
  memo,
  useCallback,
  useContext,
  useEffect,
  useLayoutEffect,
  useReducer,
  useRef,
  type ComponentType,
  type PointerEvent as ReactPointerEvent,
  type ReactNode,
} from "react";
import type { CoordinatorState } from "@moksha/contracts";
import type { CurrentScreen, Router, ScreenTransition, TransitionKind } from "@moksha/web/internal/router/router.js";
import { debug, longestFrame } from "@moksha/web/internal/client/debug.js";
import { createGate, GateContext, logFresh, requireRouter, setGate, StackScreenContext, useRouterValue, useRuntime, visitFields, visitId, visitLog, type Gate } from "./runtime.js";

/**
 * How a screen of a `ScreenStack` shows. `page` fills the stack and covers the screen under it.
 * `sheet` rises from the bottom edge, `drawer` slides from the start edge and `modal` scales in at
 * the center, each in a `SheetHost` over a backdrop, with the screen under it kept in view and
 * inert. `viewer` fills the stack over the screen under it and grows from the element the person
 * tapped, when that element carries `data-viewer-source`.
 */
export type ScreenPresentation = "page" | "sheet" | "drawer" | "modal" | "viewer";

/** A change between two screens, as a `ScreenStack`'s `motion` sees it. */
export interface StackChange {
  /** The router's kind of change. */
  kind: TransitionKind;
  /** The screen in front before the change, or null for the first one. */
  from: CurrentScreen | null;
  to: CurrentScreen;
}

/**
 * How a change between two pages moves: `push` slides the new page in from the end edge, `pop`
 * slides the old one out towards it, `fade` fades through, `none` swaps at once.
 */
export type StackMotion = "push" | "pop" | "fade" | "none";

export interface ScreenStackProps {
  /** The component of each screen id. A screen id without one renders `fallback`. */
  screens: Record<string, ComponentType>;
  /**
   * How each screen id shows; `page` by default. A function decides per screen, from its params
   * too, such as a screen that is a page on its own route and a sheet on another. It is read once,
   * when the screen first shows.
   */
  presentations?: Record<string, ScreenPresentation> | ((screen: CurrentScreen) => ScreenPresentation | undefined);
  /**
   * The motion of a change between two pages, overriding the one the router's kind gives: an
   * applet whose tabs are pages of one context makes a tab change `fade` instead of `push`.
   * Returning undefined keeps the default. Sheets, drawers, modals and viewers keep their own.
   */
  motion?: (change: StackChange) => StackMotion | undefined;
  /** Rendered for a screen whose id has no component. */
  fallback?: ReactNode;
  /** Classes of the stack element, beside `nv-stack`. */
  className?: string;
  /** Classes of every screen element, beside `nv-screen`. */
  screenClassName?: string;
}

/** Screens kept mounted per context (the overlay counts as one), and in all. */
const PER_GROUP = 3;
const TOTAL = 6;
/** Changes closer than this to the change before them animate as one. */
const SETTLE_MS = 90;
const REDUCED_MS = 120;
const EASE_OUT = "cubic-bezier(.2, 0, 0, 1)";
const EASE_IN = "cubic-bezier(.3, 0, .8, .15)";
const SHIFT = 32;
/** How recent a tap on a `data-viewer-source` element must be for a viewer to grow from it. */
const SOURCE_MS = 2000;

interface Entry {
  key: string;
  screen: CurrentScreen;
  presentation: ScreenPresentation;
  gate: Gate;
  /** Set while the entry plays its exit; it is removed once that ends. */
  leaving: boolean;
  /** The element a viewer grew from, to shrink back into. */
  source: Element | null;
}

interface Change {
  kind: TransitionKind;
  from: Entry | null;
  to: Entry;
  /** The keys in view before the change. */
  shown: Set<string>;
}

interface Model {
  entries: Entry[];
  seq: number;
  transition: ScreenTransition | null;
  /** The change the next layout effect plays. */
  change: Change | null;
  /** The change playing now, when it started, and its animations. */
  playing: { change: Change; at: number; animations: Animation[]; timer: ReturnType<typeof setTimeout> | null } | null;
}

const OVERLAID = new Set<ScreenPresentation>(["sheet", "drawer", "modal", "viewer"]);

/**
 * The screens of the router, each in its own element: the front screen and the few under it stay
 * mounted, so Back returns to a screen as it was, with its state and scroll position. A covered
 * screen is frozen: the SDK hooks under it hold their updates until it shows again, and it is
 * hidden with `visibility: hidden` and `content-visibility: hidden`. Changes animate the real
 * screens with the Web Animations API, chosen from `router.transition`: push and pop slide, a tab
 * switch or a replace fades through, and sheets, drawers, modals and viewers open and close by
 * their presentation. It fills its nearest positioned ancestor.
 */
export function ScreenStack({ screens, presentations, motion, fallback, className, screenClassName }: ScreenStackProps) {
  const runtime = useRuntime();
  const router = requireRouter(runtime.router, "ScreenStack");
  injectStyle();
  const transition = useRouterValue(router, r => r.transition);
  const revealed = useRouterValue(router, r => r.revealed());
  const [, rerender] = useReducer((n: number) => n + 1, 0);
  const root = useRef<HTMLDivElement>(null);
  const elements = useRef(new Map<string, HTMLElement>()).current;
  const fallbackRef = useRef(fallback);
  fallbackRef.current = fallback;
  const lastSource = useRef<{ element: Element; at: number } | null>(null);
  const presentationOf = (screen: CurrentScreen): ScreenPresentation =>
    (typeof presentations === "function" ? presentations(screen) : presentations?.[screen.id]) ?? "page";
  const motionRef = useRef(motion);
  motionRef.current = motion;

  const model = useRef<Model | null>(null);
  if (!model.current) {
    const first = router.screen();
    model.current = {
      entries: first ? [entry(router, first, presentationOf(first), true)] : [],
      seq: transition.seq,
      transition,
      change: null,
      playing: null,
    };
  }
  const m = model.current;

  // Follow the router's record during render, once per record, so the screens render with it.
  if (m.transition !== transition) {
    m.transition = transition;
    if (m.seq !== transition.seq) {
      m.seq = transition.seq;
      const change = follow(m, router, transition, presentationOf);
      if (change) m.change = change;
    } else if (transition.to) {
      refresh(m, transition.to);
    }
  }

  const register = useCallback((key: string, element: HTMLElement | null) => {
    if (element) elements.set(key, element);
    else elements.delete(key);
  }, [elements]);

  /** Ends the playing change: leaving screens go, covered screens hide, and the stack trims. */
  const settle = useCallback(() => {
    const playing = m.playing;
    m.playing = null;
    if (playing?.timer) clearTimeout(playing.timer);
    const before = m.entries.length;
    // Leaving screens hide now, before their exit is dropped, so none shows again until React removes it.
    for (const e of m.entries) if (e.leaving) elements.get(e.key)?.setAttribute("data-covered", "");
    m.entries = m.entries.filter(e => !e.leaving);
    trim(m.entries);
    arrange(m.entries, elements, visibleKeys(m.entries));
    // An exit holds its last frame only while it plays: a covered screen shows as it was when it returns.
    for (const animation of playing?.animations ?? []) animation.cancel();
    if (m.entries.length !== before) rerender();
  }, [m, elements]);

  const finishAll = useCallback(() => {
    const playing = m.playing;
    if (!playing) return;
    for (const animation of playing.animations) {
      try { animation.finish(); } catch { animation.cancel(); }
    }
    settle();
  }, [m, settle]);

  useLayoutEffect(() => {
    const change = m.change;
    m.change = null;
    if (!change) return;
    for (const e of m.entries) setGate(e.gate, e === change.to);
    const now = performance.now();
    // A change right after another plays as one: from where the first started, with its kind.
    let from = change.from;
    let kind = change.kind;
    if (m.playing && now - m.playing.at < SETTLE_MS) {
      const first = m.playing.change;
      if (first.from && first.from !== change.to && m.entries.includes(first.from)) from = first.from;
      kind = first.kind;
      for (const animation of m.playing.animations) animation.cancel();
      if (m.playing.timer) clearTimeout(m.playing.timer);
      m.playing = null;
    } else if (m.playing) {
      finishAll();
    }
    const visible = visibleKeys(m.entries);
    const shownNow = new Set(visible);
    if (from && from.leaving) shownNow.add(from.key);
    arrange(m.entries, elements, shownNow);
    const toElement = elements.get(change.to.key);
    focusFront(toElement, change.to);
    const still = !from || from === change.to || kind === "none" || kind === "reveal" || kind === "cover"
      || router.revealed() !== null || document.hidden || !toElement;
    if (still) {
      settle();
      return;
    }
    const chosen = from && from.presentation === "page" && change.to.presentation === "page"
      ? motionRef.current?.({ kind, from: from.screen, to: change.to.screen }) : undefined;
    if (chosen === "none") {
      settle();
      return;
    }
    const animations = play({
      kind: chosen === "fade" ? "select" : chosen ?? kind, from, to: change.to, shown: change.shown,
      fromElement: elements.get(from!.key) ?? null, toElement: toElement!,
      root: root.current, source: lastSource.current,
    });
    if (animations.length === 0) {
      settle();
      return;
    }
    const playing = { change: { ...change, from, kind }, at: m.playing?.at ?? now, animations, timer: null as ReturnType<typeof setTimeout> | null };
    m.playing = playing;
    const done = () => { if (m.playing === playing) settle(); };
    Promise.all(animations.map(animation => animation.finished)).then(done, () => {});
    // An animation that never ends, such as one in a page that stopped drawing, still settles.
    playing.timer = setTimeout(() => {
      if (m.playing !== playing) return;
      for (const animation of animations) {
        try { animation.finish(); } catch { animation.cancel(); }
      }
      settle();
    }, Math.max(...animations.map(durationOf)) + 250);
  });

  // The website shown over the applet, or a hidden document, draws no frames: end the motion at once.
  useEffect(() => { if (revealed !== null) finishAll(); }, [revealed, finishAll]);
  useEffect(() => {
    const onVisibility = () => { if (document.hidden) finishAll(); };
    document.addEventListener("visibilitychange", onVisibility);
    return () => {
      document.removeEventListener("visibilitychange", onVisibility);
      finishAll();
    };
  }, [finishAll]);

  // The element a viewer grows from: the last tapped one marked `data-viewer-source`.
  const onClickCapture = useCallback((event: { target: EventTarget }) => {
    const element = (event.target as Element | null)?.closest?.("[data-viewer-source]");
    if (element) lastSource.current = { element, at: performance.now() };
  }, []);

  // Arrange the screens after each commit too, so an element mounted by this render gets its state.
  useLayoutEffect(() => {
    if (!m.playing && !m.change) arrange(m.entries, elements, visibleKeys(m.entries));
  });

  // The debug log: `screen.shown` at the second animation frame after a visit's screen first committed.
  const shownVisit = useRef<string | null>(null);
  useLayoutEffect(() => {
    if (!debug.on) return;
    const visit = router.visit();
    const id = visitId(visit);
    if (shownVisit.current === id) return;
    const e = m.entries.find(entry => entry.key === visit.key && !entry.leaving);
    if (!e) return;
    shownVisit.current = id;
    const screen = e.screen;
    // The longest frame of the visit: the gaps from the commit to each of the two frames, and any
    // long animation frame the browser reported between the visit's start and the shown frame.
    const committed = Date.now();
    requestAnimationFrame(() => {
      const first = Date.now();
      requestAnimationFrame(() => {
        const now = Date.now();
        const log = visitLog(runtime, visit);
        log.shownAs = log.phase;
        const gaps = Math.max(first - committed, now - first);
        const longMs = Math.round(Math.max(gaps, longestFrame(visit.startedAt, now)));
        debug.add("screen.shown", { ...visitFields(router, screen, visit, now), longMs, phase: log.phase });
        logFresh(router, screen, visit, log, true);
      });
    });
  });

  return <div ref={root} className={className ? `nv-stack ${className}` : "nv-stack"} onClickCapture={onClickCapture}>
    {m.entries.map(e => <Slot key={e.key} entry={e} Component={screens[e.screen.id]} fallback={fallbackRef}
      className={screenClassName ? `nv-screen ${screenClassName}` : "nv-screen"} register={register} />)}
  </div>;
}

interface SlotProps {
  entry: Entry;
  Component: ComponentType | undefined;
  fallback: { current: ReactNode };
  className: string;
  register(key: string, element: HTMLElement | null): void;
}

/** One screen. It renders again only for a new entry or component, never because the stack did. */
const Slot = memo(function Slot({ entry: e, Component, fallback, className, register }: SlotProps) {
  const ref = useCallback((element: HTMLDivElement | null) => register(e.key, element), [register, e.key]);
  const content = Component ? <Component /> : fallback.current;
  const variant = e.presentation === "sheet" || e.presentation === "drawer" || e.presentation === "modal" ? e.presentation : null;
  return <div ref={ref} className={className} data-presentation={e.presentation} data-screen={e.screen.id}>
    <GateContext.Provider value={e.gate}>
      <StackScreenContext.Provider value={e.screen}>
        {variant ? <SheetHost variant={variant}>{content}</SheetHost> : content}
      </StackScreenContext.Provider>
    </GateContext.Provider>
  </div>;
});

function entry(router: Router, screen: CurrentScreen, presentation: ScreenPresentation, active: boolean): Entry {
  const key = screen.key;
  return { key, screen, presentation, gate: createGate(active, () => router.screen()?.key === key), leaving: false, source: null };
}

/** The keys in view: the front screen and, under an overlaid one, the screens down to a page. */
function visibleKeys(entries: Entry[]): Set<string> {
  const keys = new Set<string>();
  for (let i = entries.length - 1; i >= 0; i--) {
    const e = entries[i];
    if (e.leaving) continue;
    keys.add(e.key);
    if (!OVERLAID.has(e.presentation)) break;
  }
  return keys;
}

function front(entries: Entry[]): Entry | null {
  for (let i = entries.length - 1; i >= 0; i--) if (!entries[i].leaving) return entries[i];
  return null;
}

/** Updates the front entry for a new record of the same screen, such as new params. */
function refresh(m: Model, screen: CurrentScreen) {
  const index = m.entries.findIndex(e => e.key === screen.key && !e.leaving);
  if (index < 0) return;
  const current = m.entries[index];
  if (current.screen === screen) return;
  m.entries = m.entries.slice();
  m.entries[index] = { ...current, screen };
}

/**
 * Moves the stack to the record's screen and returns the change to play. The screen before it
 * stays under the new one after a push or a tab switch, and leaves after a pop or a replace; a
 * screen the router no longer has (an overlay screen closed, a context entry gone back from or
 * replaced) leaves too.
 */
function follow(m: Model, router: Router, transition: ScreenTransition, presentationOf: (screen: CurrentScreen) => ScreenPresentation): Change | null {
  const state: CoordinatorState = router.state;
  const to = transition.to;
  if (!to) return null;
  const from = front(m.entries);
  const shown = visibleKeys(m.entries);
  if (from?.key === to.key) {
    refresh(m, to);
    return null;
  }
  let entries = m.entries.slice();
  let target = entries.find(e => e.key === to.key) ?? null;
  if (target) {
    entries.splice(entries.indexOf(target), 1);
    target = { ...target, screen: to, leaving: false };
  } else {
    target = entry(router, to, presentationOf(to), false);
  }
  const overlay = new Set(state.overlay.map(screen => screen.key));
  const gone = (e: Entry) => {
    if (e.screen.overlay) return !overlay.has(e.key);
    if (to.overlay || e.screen.context !== to.context) return false;
    return e.screen.index >= to.index;
  };
  const kind = transition.kind;
  const leaves = !!from && (gone(from) || kind === "pop" || kind === "replace");
  // Screens out of view that the router no longer has go at once; the one in front leaves with motion.
  entries = entries.filter(e => e === from || !gone(e));
  if (from && leaves) {
    const left = { ...from, leaving: true };
    const at = entries.indexOf(from);
    // A pop plays the leaving screen above the one returned to; anything else plays it below.
    if (kind === "pop") {
      entries.splice(at, 1);
      entries.push(target, left);
    } else {
      entries[at] = left;
      entries.push(target);
    }
    m.entries = entries;
    return { kind, from: left, to: target, shown };
  }
  entries.push(target);
  m.entries = entries;
  return { kind, from, to: target, shown };
}

/** Drops the oldest screens out of view beyond the limits per context and in all. */
function trim(entries: Entry[]) {
  const visible = visibleKeys(entries);
  const group = (e: Entry) => e.screen.overlay ? "\n" : e.screen.context;
  for (let i = 0; i < entries.length && entries.length > 0;) {
    const e = entries[i];
    const count = entries.filter(other => group(other) === group(e)).length;
    if (!visible.has(e.key) && (count > PER_GROUP || entries.length > TOTAL)) entries.splice(i, 1);
    else i++;
  }
}

/** Shows, stacks and freezes the screens: those not in `shown` hide, all but the front one are inert. */
function arrange(entries: Entry[], elements: Map<string, HTMLElement>, shown: Set<string>) {
  const top = front(entries);
  entries.forEach((e, index) => {
    const element = elements.get(e.key);
    if (element) {
      element.style.zIndex = String(index + 1);
      element.toggleAttribute("data-covered", !shown.has(e.key));
      // `inert` alone takes a screen out of the accessibility tree and focus; `aria-hidden` on a
      // screen that still holds the focus is blocked by the WebView with a console warning.
      element.inert = e !== top;
      element.removeAttribute("aria-hidden");
    }
    setGate(e.gate, e === top);
  });
}

/** Moves focus into a newly opened sheet, drawer, modal or viewer; a page keeps the focus where it is. */
function focusFront(element: HTMLElement | undefined, e: Entry) {
  if (!element || e.presentation === "page") return;
  if (element.contains(document.activeElement)) return;
  const panel = element.querySelector<HTMLElement>("[data-sheet-panel]") ?? element;
  if (!panel.hasAttribute("tabindex")) panel.tabIndex = -1;
  panel.focus({ preventScroll: true });
}

// ---- Motion --------------------------------------------------------------------------------------

interface Play {
  kind: TransitionKind;
  from: Entry | null;
  to: Entry;
  shown: Set<string>;
  fromElement: HTMLElement | null;
  toElement: HTMLElement;
  root: HTMLElement | null;
  source: { element: Element; at: number } | null;
}

/** Read per change, so a settings change applies without a restart. */
function reducedMotion(): boolean {
  try { return matchMedia("(prefers-reduced-motion: reduce)").matches; } catch { return false; }
}

function animate(element: Element | null | undefined, frames: Keyframe[], ms: number, easing: string, out: Animation[]) {
  if (!element || typeof (element as HTMLElement).animate !== "function") return;
  out.push((element as HTMLElement).animate(frames, { duration: ms, easing, fill: "backwards" }));
}

/** An exit holds its last frame until the screen leaves or hides. */
function animateOut(element: Element | null | undefined, frames: Keyframe[], ms: number, easing: string, out: Animation[]) {
  if (!element || typeof (element as HTMLElement).animate !== "function") return;
  out.push((element as HTMLElement).animate(frames, { duration: ms, easing, fill: "forwards" }));
}

function durationOf(animation: Animation): number {
  const timing = animation.effect?.getTiming();
  return typeof timing?.duration === "number" ? timing.duration : 0;
}

function play(p: Play): Animation[] {
  const out: Animation[] = [];
  const { from, to, fromElement, toElement } = p;
  if (!from || !fromElement) return out;
  const appears = !p.shown.has(to.key);
  const goes = from.leaving || !visibleAfter(from, to);
  if (reducedMotion()) {
    if (appears) animate(toElement, [{ opacity: 0 }, { opacity: 1 }], REDUCED_MS, "linear", out);
    if (goes) animateOut(fromElement, [{ opacity: 1 }, { opacity: 0 }], REDUCED_MS, "linear", out);
    return out;
  }
  const rtl = p.root ? getComputedStyle(p.root).direction === "rtl" : false;
  const x = (px: number) => `translateX(${rtl ? -px : px}px)`;
  const opening = to.presentation !== "page" && appears && !from.leaving
    ? to.presentation : to.presentation !== "page" && from.leaving && from.presentation !== "page" ? "swap" : null;
  const closing = from.leaving && from.presentation !== "page" && (to.presentation === "page" || !appears) ? from.presentation : null;

  if (opening === "swap" && (to.presentation === "sheet" || to.presentation === "modal") && (from.presentation === to.presentation)) {
    // One sheet replaces another: the panels swap, and the backdrop stays.
    animateOut(panelOf(fromElement), [{ opacity: 1, transform: "none" }, { opacity: 0, transform: "translateY(24px)" }], 160, EASE_IN, out);
    animateOut(backdropOf(fromElement), [{ opacity: 0 }, { opacity: 0 }], 160, "linear", out);
    animate(panelOf(toElement), [{ opacity: 0, transform: "translateY(24px)" }, { opacity: 1, transform: "none" }], 260, EASE_OUT, out);
    return out;
  }
  if (opening && opening !== "swap") {
    enterOverlay(opening, toElement, x, p, out);
    // A page that is covered by the opening screen keeps still; one replaced by it fades.
    if (goes) animateOut(fromElement, [{ opacity: 1 }, { opacity: 0 }], 160, EASE_IN, out);
    return out;
  }
  if (closing) {
    exitOverlay(closing, from, fromElement, toElement, x, out);
    if (appears) animate(toElement, [{ opacity: 0 }, { opacity: 1 }], 200, EASE_OUT, out);
    return out;
  }
  // Page to page, or an overlaid screen covered by a page.
  switch (p.kind) {
    case "push":
      animate(toElement, [{ opacity: 0, transform: x(SHIFT) }, { opacity: 1, transform: "none" }], 300, EASE_OUT, out);
      if (goes) animateOut(fromElement, [{ opacity: 1, transform: "none" }, { opacity: 0, transform: x(-SHIFT) }], 200, EASE_IN, out);
      break;
    case "pop":
      if (appears || p.shown.has(to.key)) animate(toElement, [{ opacity: 0, transform: x(-SHIFT) }, { opacity: 1, transform: "none" }], 300, EASE_OUT, out);
      animateOut(fromElement, [{ opacity: 1, transform: "none" }, { opacity: 0, transform: x(SHIFT) }], 200, EASE_IN, out);
      break;
    default:
      // A tab switch or a replace fades through.
      animate(toElement, [{ opacity: 0, transform: "scale(.98)" }, { opacity: 1, transform: "none" }], 220, EASE_OUT, out);
      if (goes) animateOut(fromElement, [{ opacity: 1 }, { opacity: 0 }], 120, EASE_IN, out);
  }
  return out;
}

/** Whether `from` stays in view under `to`: `to` is overlaid and `from` is the next screen down. */
function visibleAfter(from: Entry, to: Entry): boolean {
  return OVERLAID.has(to.presentation) && !from.leaving;
}

const panelOf = (element: HTMLElement) => element.querySelector<HTMLElement>("[data-sheet-panel]");
const backdropOf = (element: HTMLElement) => element.querySelector<HTMLElement>("[data-sheet-backdrop]");

function enterOverlay(presentation: ScreenPresentation, element: HTMLElement, x: (px: number) => string, p: Play, out: Animation[]) {
  const panel = panelOf(element);
  const backdrop = backdropOf(element);
  switch (presentation) {
    case "sheet":
      animate(panel, [{ transform: "translateY(100%)" }, { transform: "none" }], 350, EASE_OUT, out);
      animate(backdrop, [{ opacity: 0 }, { opacity: 1 }], 350, EASE_OUT, out);
      break;
    case "drawer":
      animate(panel, [{ transform: x(-100).replace("px", "%") }, { transform: "none" }], 280, EASE_OUT, out);
      animate(backdrop, [{ opacity: 0 }, { opacity: 1 }], 280, EASE_OUT, out);
      break;
    case "modal":
      animate(panel, [{ opacity: 0, transform: "scale(.94)" }, { opacity: 1, transform: "none" }], 200, EASE_OUT, out);
      animate(backdrop, [{ opacity: 0 }, { opacity: 1 }], 200, EASE_OUT, out);
      break;
    case "viewer": {
      const target = element.querySelector<HTMLElement>("[data-viewer-target]") ?? element;
      const source = viewerSource(p, target);
      p.to.source = source;
      const frames = source ? flip(source, target) : null;
      if (frames) animate(target, frames, 300, EASE_OUT, out);
      animate(element, [{ opacity: 0 }, { opacity: 1 }], frames ? 200 : 220, EASE_OUT, out);
      break;
    }
  }
}

function exitOverlay(presentation: ScreenPresentation, from: Entry, element: HTMLElement, under: HTMLElement, x: (px: number) => string, out: Animation[]) {
  const panel = panelOf(element);
  const backdrop = backdropOf(element);
  // A single keyframe starts from where the panel is now, such as where a drag left it.
  switch (presentation) {
    case "sheet":
      animateOut(panel, [{ transform: "translateY(100%)" }], 220, EASE_IN, out);
      animateOut(backdrop, [{ opacity: 0 }], 220, "linear", out);
      break;
    case "drawer":
      animateOut(panel, [{ transform: x(-100).replace("px", "%") }], 240, EASE_IN, out);
      animateOut(backdrop, [{ opacity: 0 }], 240, "linear", out);
      break;
    case "modal":
      animateOut(panel, [{ opacity: 0, transform: "scale(.94)" }], 150, EASE_IN, out);
      animateOut(backdrop, [{ opacity: 0 }], 150, "linear", out);
      break;
    case "viewer": {
      const target = element.querySelector<HTMLElement>("[data-viewer-target]") ?? element;
      const name = target.getAttribute("data-viewer-target");
      const source = from.source?.isConnected && under.contains(from.source) ? from.source
        : name ? under.querySelector(`[data-viewer-source="${cssEscape(name)}"]`) : null;
      const frames = source ? flip(source, target) : null;
      if (frames) animateOut(target, [frames[1], frames[0]], 250, EASE_IN, out);
      animateOut(element, [{ opacity: 1 }, { opacity: 0 }], 250, EASE_IN, out);
      break;
    }
  }
}

/** The source a viewer grows from: the one its target names, else the last one tapped. */
function viewerSource(p: Play, target: HTMLElement): Element | null {
  const under = p.fromElement;
  const name = target.getAttribute("data-viewer-target");
  if (name && under) {
    const named = under.querySelector(`[data-viewer-source="${cssEscape(name)}"]`);
    if (named) return named;
  }
  const tapped = p.source;
  if (tapped && tapped.element.isConnected && performance.now() - tapped.at < SOURCE_MS && under?.contains(tapped.element)) return tapped.element;
  return null;
}

/** Keyframes that grow `target` from where `source` is, scaled evenly to fit inside it. */
function flip(source: Element, target: HTMLElement): Keyframe[] | null {
  const s = source.getBoundingClientRect();
  const t = target.getBoundingClientRect();
  if (s.width === 0 || s.height === 0 || t.width === 0 || t.height === 0) return null;
  const scale = Math.min(s.width / t.width, s.height / t.height);
  const dx = s.left + (s.width - t.width * scale) / 2 - t.left;
  const dy = s.top + (s.height - t.height * scale) / 2 - t.top;
  return [
    { transformOrigin: "0 0", transform: `translate(${dx}px, ${dy}px) scale(${scale})` },
    { transformOrigin: "0 0", transform: "none" },
  ];
}

function cssEscape(value: string): string {
  return typeof CSS !== "undefined" && typeof CSS.escape === "function" ? CSS.escape(value) : value.replace(/["\\]/g, "\\$&");
}

// ---- Sheet host ----------------------------------------------------------------------------------

export interface SheetHostProps {
  children?: ReactNode;
  /** `sheet` sits on the bottom edge, `drawer` on the start edge, `modal` at the center. */
  variant?: "sheet" | "drawer" | "modal";
  /** Closes it: from the backdrop, a drag past the threshold and Escape. The router's `back()` by default. */
  onClose?: () => void;
  /** The dialog's accessible name. */
  label?: string;
  /** Classes of the panel, beside `nv-sheet`. */
  className?: string;
}

/** The share of the panel a drag must pass to close it, and the speed (px/ms) of a flick that closes it. */
const CLOSE_SHARE = 0.25;
const FLICK = 0.6;
const SLOP = 10;

/**
 * A panel over a backdrop: a sheet on the bottom edge with a grip, a drawer on the start edge, or
 * a modal at the center. A sheet follows a drag on its grip and a drawer one across it, closing
 * past a quarter of the panel or on a flick and springing back otherwise; past that quarter the
 * panel carries `data-armed`, and while dragged the class `nv-dragging`. Focus moves into the
 * panel when it mounts and returns to the element that had it when it unmounts. A `ScreenStack`
 * puts the screens it presents as `sheet`, `drawer` or `modal` in one and plays its motion;
 * rendered elsewhere it rises by itself, and its owner unmounts it to close it.
 */
export function SheetHost({ children, variant = "sheet", onClose, label, className }: SheetHostProps) {
  const runtime = useRuntime();
  const stacked = useContext(StackScreenContext) !== null;
  const panel = useRef<HTMLDivElement>(null);
  const backdrop = useRef<HTMLDivElement>(null);
  const close = useCallback(() => {
    if (onClose) onClose();
    else runtime.router?.back();
  }, [onClose, runtime]);

  // Focus goes into the panel and back to the opener.
  useLayoutEffect(() => {
    const opener = document.activeElement as HTMLElement | null;
    const element = panel.current;
    if (element && !element.contains(document.activeElement)) element.focus({ preventScroll: true });
    if (!stacked && element && !reducedMotion()) {
      const frames: Keyframe[] = variant === "sheet" ? [{ transform: "translateY(100%)" }, { transform: "none" }]
        : variant === "drawer" ? [{ transform: getComputedStyle(element).direction === "rtl" ? "translateX(100%)" : "translateX(-100%)" }, { transform: "none" }]
          : [{ opacity: 0, transform: "scale(.94)" }, { opacity: 1, transform: "none" }];
      const rise = element.animate(frames, { duration: variant === "modal" ? 200 : 300, easing: EASE_OUT });
      backdrop.current?.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 300, easing: EASE_OUT });
      if (document.hidden) rise.finish();
    }
    return () => {
      if (opener && opener.isConnected && opener !== document.body) opener.focus({ preventScroll: true });
    };
  }, [stacked, variant]);

  const drag = useRef<{ id: number; x: number; y: number; t: number; size: number; moved: boolean; last: number; lastT: number; speed: number } | null>(null);
  const axis = variant === "sheet" ? "y" : variant === "drawer" ? "x" : null;
  const offset = (event: { clientX: number; clientY: number }, start: { x: number; y: number }) => {
    if (axis === "y") return Math.max(0, event.clientY - start.y);
    const rtl = panel.current ? getComputedStyle(panel.current).direction === "rtl" : false;
    return Math.max(0, rtl ? event.clientX - start.x : start.x - event.clientX);
  };
  const place = (distance: number) => {
    const element = panel.current;
    if (!element) return;
    const rtl = getComputedStyle(element).direction === "rtl";
    element.style.transform = distance === 0 ? "" : axis === "y" ? `translateY(${distance}px)` : `translateX(${rtl ? distance : -distance}px)`;
    if (backdrop.current) backdrop.current.style.opacity = distance === 0 ? "" : String(Math.max(0, 1 - distance / (drag.current?.size || 1)));
    // Past the closing share the panel says so, for an applet that styles the moment of no return.
    element.toggleAttribute("data-armed", distance > 0 && distance > (drag.current?.size ?? Infinity) * CLOSE_SHARE);
  };
  const onPointerDown = (event: ReactPointerEvent<HTMLElement>) => {
    if (!event.isPrimary) {
      drag.current = null;
      panel.current?.classList.remove("nv-dragging");
      place(0);
      return;
    }
    if (!axis || !panel.current || (event.pointerType === "mouse" && event.button !== 0)) return;
    const rect = panel.current.getBoundingClientRect();
    drag.current = { id: event.pointerId, x: event.clientX, y: event.clientY, t: event.timeStamp, size: axis === "y" ? rect.height : rect.width, moved: false, last: 0, lastT: event.timeStamp, speed: 0 };
  };
  const onPointerMove = (event: ReactPointerEvent<HTMLElement>) => {
    const d = drag.current;
    if (!d || d.id !== event.pointerId) return;
    if (!d.moved) {
      const dx = Math.abs(event.clientX - d.x);
      const dy = Math.abs(event.clientY - d.y);
      if (Math.max(dx, dy) < SLOP) return;
      // A move across the closing axis is a scroll, not a drag.
      if ((axis === "y" && dx > dy) || (axis === "x" && dy > dx)) { drag.current = null; return; }
      d.moved = true;
      (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
      panel.current?.classList.add("nv-dragging");
    }
    const distance = offset(event, d);
    const dt = event.timeStamp - d.lastT;
    if (dt > 0) d.speed = (distance - d.last) / dt;
    d.last = distance;
    d.lastT = event.timeStamp;
    place(distance);
  };
  const onPointerEnd = (event: ReactPointerEvent<HTMLElement>) => {
    const d = drag.current;
    if (!d || d.id !== event.pointerId) return;
    drag.current = null;
    if (!d.moved) return;
    panel.current?.classList.remove("nv-dragging");
    panel.current?.removeAttribute("data-armed");
    if (event.type === "pointerup" && (d.last > d.size * CLOSE_SHARE || d.speed > FLICK)) {
      // The closing motion starts from where the drag left the panel.
      close();
      return;
    }
    const element = panel.current;
    const from = element?.style.transform;
    place(0);
    if (element && from && !reducedMotion()) element.animate([{ transform: from }, { transform: "none" }], { duration: 200, easing: EASE_OUT });
  };
  const gestures = { onPointerDown, onPointerMove, onPointerUp: onPointerEnd, onPointerCancel: onPointerEnd, onLostPointerCapture: onPointerEnd };

  return <div className="nv-sheet-host" data-variant={variant}
    onKeyDown={event => {
      if (event.nativeEvent.isComposing) return;
      if (event.key === "Escape") { event.stopPropagation(); close(); return; }
      if (event.key !== "Tab" || !panel.current) return;
      const targets = [...panel.current.querySelectorAll<HTMLElement>("a[href],button,input,select,textarea,[tabindex]")]
        .filter(el => el.tabIndex >= 0 && !el.matches(":disabled") && el.getClientRects().length);
      const edge = event.shiftKey ? targets[0] : targets.at(-1);
      if (!targets.length || document.activeElement === edge || document.activeElement === panel.current) {
        event.preventDefault();
        ((event.shiftKey ? targets.at(-1) : targets[0]) ?? panel.current).focus();
      }
    }}>
    <div ref={backdrop} className="nv-sheet-backdrop" data-sheet-backdrop="" aria-hidden="true" onClick={close} />
    <div ref={panel} className={className ? `nv-sheet ${className}` : "nv-sheet"} data-sheet-panel="" role="dialog" aria-modal="true"
      aria-label={label} tabIndex={-1} {...(variant === "drawer" ? gestures : {})}>
      {variant === "sheet" && <div className="nv-sheet-grip" aria-hidden="true" {...gestures}><span /></div>}
      {children}
    </div>
  </div>;
}

// ---- Styles --------------------------------------------------------------------------------------

/**
 * The stack's layout, added once as the first style of the document. Every rule is wrapped in
 * `:where()`, so it has no specificity and any rule of the applet overrides it.
 */
const STYLE = `
:where(.nv-stack){position:absolute;inset:0;overflow:hidden;isolation:isolate}
:where(.nv-screen){position:absolute;inset:0;display:flex;flex-direction:column;min-height:0;background:var(--canvas,Canvas)}
:where(.nv-screen[data-presentation="sheet"],.nv-screen[data-presentation="drawer"],.nv-screen[data-presentation="modal"]){background:none}
:where(.nv-screen[data-presentation="viewer"]){background:#000}
:where(.nv-screen[data-covered]){visibility:hidden;content-visibility:hidden}
:where(.nv-sheet-host){position:absolute;inset:0;display:flex;flex-direction:column;justify-content:flex-end}
:where(.nv-sheet-backdrop){position:absolute;inset:0;background:var(--scrim,rgb(0 0 0 / .4))}
:where(.nv-sheet){position:relative;display:flex;flex-direction:column;min-height:0;max-height:calc(100% - 48px);padding-bottom:env(safe-area-inset-bottom);border-radius:28px 28px 0 0;background:var(--surface,Canvas);outline:none;transition:transform .2s cubic-bezier(.2,0,0,1)}
:where(.nv-sheet.nv-dragging){transition:none}
:where(.nv-sheet-host[data-variant="drawer"]){flex-direction:row;justify-content:flex-start}
:where(.nv-sheet-host[data-variant="drawer"] .nv-sheet){height:100%;max-height:none;width:min(85%,360px);border-radius:0;border-start-end-radius:28px;border-end-end-radius:28px;touch-action:pan-y}
:where(.nv-sheet-host[data-variant="modal"]){justify-content:center;align-items:center;padding:24px}
:where(.nv-sheet-host[data-variant="modal"] .nv-sheet){width:min(100%,560px);max-height:100%;border-radius:28px}
:where(.nv-sheet-grip){display:grid;place-items:center;flex:none;height:28px;touch-action:none;cursor:grab}
:where(.nv-sheet-grip>span){width:40px;height:5px;border-radius:3px;background:currentColor;opacity:.25}
`;

let styled = false;
function injectStyle() {
  if (styled || typeof document === "undefined") return;
  styled = true;
  if (document.getElementById("nv-stack-style")) return;
  const style = document.createElement("style");
  style.id = "nv-stack-style";
  style.textContent = STYLE;
  document.head.prepend(style);
}
