import { useLayoutEffect, useEffect, useRef, type MouseEvent, type PointerEvent } from "react";
import { pullDistance } from "@moksha/web/internal/gestures/index.js";
import type { TouchEvent } from "react";

const HOLD_MS = 450;
const SLOP_PX = 10;
/** When a long press last fired: a lift after it, still within the tap limit, opens nothing. */
let heldAt = -Infinity;

/** Scrolls seen anywhere in the document, counted by one listener that every press shares. */
let scrolls = 0;
let listening = false;

/** The scroll count now, to compare with `scrolledSince` when the finger lifts. */
export function scrollMark(): number {
  if (!listening) {
    document.addEventListener("visibilitychange", () => { scrolls++; press = null; showPressed(null); });
    listening = true;
    document.addEventListener("scroll", () => { scrolls++; }, { capture: true, passive: true });
  }
  return scrolls;
}

/** Whether anything scrolled since `mark`. */
export function scrolledSince(mark: number): boolean {
  return scrolls !== mark;
}

/**
 * A long press on a control: `onLongPress` runs after 450 ms of a still finger. Moving 10 px, a
 * scroll, or lifting the finger first cancels it. It is handed the pressed element. The click that follows a long press is
 * swallowed, so the control's tap action does not run as well. Spread the handlers on the element.
 * A row of a list that recycles passes its key as `of`: when the row's component goes to another
 * key, a press under way and a swallowed click are dropped rather than acting on the new key.
 */
export function useLongPress(onLongPress: (target: HTMLElement) => void, enabled = true, of?: unknown) {
  const start = useRef<{ x: number; y: number; timer: number } | null>(null);
  const fired = useRef(false);
  const latest = useRef(onLongPress);
  latest.current = onLongPress;

  const cancel = () => {
    if (start.current) window.clearTimeout(start.current.timer);
    start.current = null;
  };

  useLayoutEffect(() => () => { cancel(); fired.current = false; }, [of, enabled]);

  return {
    onPointerDown(event: PointerEvent<HTMLElement>) {
      if (!event.isPrimary || !enabled || (event.pointerType === "mouse" && event.button !== 0)) return;
      cancel();
      fired.current = false;
      guardStrayClick();
      const target = event.currentTarget;
      const mark = scrollMark();
      const timer = window.setTimeout(() => {
        start.current = null;
        // Any scroll while the finger is down means the person is moving the list, not holding.
        if (!target.isConnected || document.hidden || scrolledSince(mark)) return;
        fired.current = true;
        heldAt = performance.now();
        latest.current(target);
      }, HOLD_MS);
      start.current = { x: event.clientX, y: event.clientY, timer };
    },
    onPointerMove(event: PointerEvent<HTMLElement>) {
      const origin = start.current;
      if (origin && Math.hypot(event.clientX - origin.x, event.clientY - origin.y) > SLOP_PX) cancel();
    },
    onPointerUp: cancel,
    onPointerCancel: cancel,
    onPointerLeave: cancel,
    onClickCapture(event: MouseEvent<HTMLElement>) {
      if (!fired.current) return;
      fired.current = false;
      event.preventDefault();
      event.stopPropagation();
    },
    // Android's own long-press menu would otherwise open over the control.
    onContextMenu(event: MouseEvent<HTMLElement>) {
      if (enabled) event.preventDefault();
    },
  };
}

/** A tap moves at most this far, in CSS pixels, between finger down and up. */
const TAP_SLOP_PX = 8;
/** A tap is shorter than this; a longer press is a hold, not an open. */
const TAP_MS = 500;
/** How long after a handled tap its click is still swallowed. */
const CLICK_MS = 700;

/** The press under way: one finger at a time opens things. */
let press: { pointer: number; x: number; y: number; at: number; mark: number; target: Element } | null = null;
/** The element whose next click the tap already handled, and whether that tap opened something. */
let handled: { target: Element; at: number; opened: boolean } | null = null;

let guarding = false;

/**
 * The element drawn pressed. The class goes on at `pointerdown`, so the pressed look shows in the
 * next frame; `:active` waits for the browser to rule out a scroll first, and the look's own
 * transition faded it in. It comes off when the finger lifts, the press is cancelled (as when a pan
 * starts) or another press begins.
 */
let shownPressed: Element | null = null;
function showPressed(target: Element | null) {
  if (shownPressed === target) return;
  shownPressed?.classList.remove("pressed");
  shownPressed = target;
  target?.classList.add("pressed");
}

/**
 * Swallows the click that follows a tap that opened something when it lands outside the tapped
 * element: the tap may already have drawn the next screen, and that click would hit whatever now
 * lies under the finger. A tap that opened nothing, such as the lift that ends a scroll, leaves
 * other elements' clicks alone, and a new press outside the element ends the guard, so a quick tap
 * elsewhere always gets its click. Capture listeners on the document, installed on the first tap.
 * A click inside the element is left to the element's own `onClick`.
 */
function guardStrayClick() {
  if (guarding) return;
  guarding = true;
  document.addEventListener("pointerdown", event => {
    if (event.isPrimary) handled = null;
    else {
      if (press) handled = { target: press.target, at: performance.now(), opened: false };
      scrolls++;
      press = null;
      showPressed(null);
    }
  }, { capture: true });
  document.addEventListener("click", event => {
    const done = handled;
    if (!event.detail || !done || !done.opened || performance.now() - done.at >= CLICK_MS) return;
    if (event.target instanceof Node && done.target.contains(event.target)) return;
    handled = null;
    event.preventDefault();
    event.stopPropagation();
  }, { capture: true });
}

/** Whether the press started on a link or control inside `row` that handles its own click. */
function onInner(event: PointerEvent<HTMLElement> | MouseEvent<HTMLElement>): boolean {
  const inner = (event.target as Element).closest("a, button, input, textarea, select, [role=button]");
  return inner !== null && inner !== event.currentTarget && event.currentTarget.contains(inner);
}

/** Prepare on contact and activate through a single semantic click.
 * Pointer movement, scrolling, long press and selection cancel physical activation.
 * Keyboard and accessibility clicks do not require a pointer.
 */
export function tap(open: () => void, prepare?: () => void, wakeOnPress?: () => void, endWake?: () => void) {
  return {
    onPointerDown(event: PointerEvent<HTMLElement>) {
      // An inner control's press is its own; it may already be the press under way.
      if (onInner(event)) return;
      if (!event.isPrimary || (event.pointerType === "mouse" && event.button !== 0)) { press = null; showPressed(null); return; }
      guardStrayClick();
      showPressed(event.currentTarget);
      press = { pointer: event.pointerId, x: event.clientX, y: event.clientY, at: performance.now(), mark: scrollMark(), target: event.currentTarget };
      wakeOnPress?.();
      prepare?.();
    },
    onPointerMove(event: PointerEvent<HTMLElement>) {
      // A finger that moves past the slop is scrolling, not opening: the page need not wake.
      const start = press;
      if (start && start.mark !== -1 && start.pointer === event.pointerId && Math.hypot(event.clientX - start.x, event.clientY - start.y) > TAP_SLOP_PX) { showPressed(null); start.mark = -1; endWake?.(); }
    },
    onPointerUp(event: PointerEvent<HTMLElement>) {
      const start = press;
      // The up bubbles from an inner control's press to the row: that press stays the inner one's.
      if (!start || start.target !== event.currentTarget || start.pointer !== event.pointerId) return;
      press = null;
      showPressed(null);
      guardStrayClick();
      const still = Math.hypot(event.clientX - start.x, event.clientY - start.y) <= TAP_SLOP_PX;
      const opened = still && start.target.isConnected && window.getSelection()?.type !== "Range" && !scrolledSince(start.mark) && performance.now() - start.at < TAP_MS && heldAt < start.at;
      handled = { target: event.currentTarget, at: performance.now(), opened };
      endWake?.();
      // The native click follows the lift, including for keyboard controls.
    },
    // The browser cancels the press when a pan starts.
    onPointerCancel(event: PointerEvent<HTMLElement>) {
      if (press?.pointer === event.pointerId) {
        handled = { target: press.target, at: performance.now(), opened: false };
        press = null;
        showPressed(null);
        endWake?.();
      }
    },
    onClick(event: MouseEvent<HTMLElement>) {
      // A click on a control inside the element is that control's, as its press was.
      if (onInner(event)) return;
      const done = handled;
      if (event.detail && done && done.target === event.currentTarget && (!done.opened || performance.now() - done.at < CLICK_MS)) {
        handled = null;
        event.preventDefault();
        if (done.opened) open();
        return;
      }
      // A link opens here, not as the WebView's own navigation.
      if (event.currentTarget instanceof HTMLAnchorElement) event.preventDefault();
      open();
    },
  };
}

/** The applet owns the artwork and the completion signal. Movement never renders React. */
export function usePullGesture(busy: boolean, draw: (px: number) => void, refresh: () => void) {
  const start = useRef<{ x: number; y: number; distance: number } | null>(null);
  const cancel = () => {
    const previous = start.current;
    start.current = null;
    if (previous?.distance) draw(0);
  };
  useEffect(() => {
    const reset = () => { if (start.current) cancel(); };
    document.addEventListener("visibilitychange", reset);
    return () => document.removeEventListener("visibilitychange", reset);
  }, []);
  return {
    onTouchStart(event: TouchEvent<HTMLElement>) {
      const touch = event.touches[0];
      if (!touch || busy || event.touches.length !== 1 || event.currentTarget.scrollTop > 0) return cancel();
      start.current = { x: touch.clientX, y: touch.clientY, distance: 0 };
    },
    onTouchMove(event: TouchEvent<HTMLElement>) {
      const origin = start.current;
      if (!origin) return;
      const touch = event.touches[0];
      if (!touch || busy || event.touches.length !== 1 || event.currentTarget.scrollTop > 0) return cancel();
      const distance = pullDistance(origin.x, origin.y, touch.clientX, touch.clientY);
      if (distance === null) return cancel();
      if (distance !== origin.distance) draw(origin.distance = distance);
    },
    onTouchEnd() {
      const armed = (start.current?.distance ?? 0) >= 72;
      cancel();
      if (armed && !busy) refresh();
    },
    onTouchCancel: cancel,
  };
}
