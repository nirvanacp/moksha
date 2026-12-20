import { debug, startDebug } from "../debug.js";
import type { Session } from "./session.js";

export { debug } from "../debug.js";

/** An animation frame longer than this is logged; 50 ms is the least the observer reports. */
const LONG_FRAME_MS = 50;
/** A scroll gesture ends when no scroll event came for this long. */
const SCROLL_IDLE_MS = 220;
/** A frame counts toward the gesture when a scroll event came at most this long before it began. */
const SCROLL_NEAR_MS = 100;

/**
 * Starts the UI document's debug log when the user has the applet's log on: batches go to the
 * host with `debug.log`, and the log records uncaught errors, unhandled rejections, long
 * animation frames and the frame gaps of each scroll gesture. With the log off nothing is installed.
 *
 * Long frames and scroll gestures are not logged while `covered()` says a website is shown over the UI: the shell wakes
 * the covered page for every message it gets, a woken page's first frames catch up on work, and
 * the `debug.log` reply for those frames would wake it again, so the page would never rest.
 */
export function startClientDebug(session: Session, covered: () => boolean): void {
  if (session.bound.limits.debugLog !== true) return;
  startDebug(entries => { session.request("debug.log", { entries }).catch(() => {}); });
  if (typeof addEventListener !== "function") return;
  addEventListener("error", () => debug.add("error"));
  addEventListener("unhandledrejection", () => debug.add("rejection"));
  startScrollFrames(covered);
  for (const type of ["pointerdown", "pointerup", "pointercancel"]) {
    let inputs = 0;
    addEventListener(type, event => {
      if (covered() || (type !== "pointercancel" && ++inputs % 8 !== 1)) return;
      const start = performance.now();
      const wait = Math.round(Math.max(0, start - event.timeStamp));
      requestAnimationFrame(() => {
        if (!covered()) debug.add("input.timing", { type, wait, frame: Math.round(performance.now() - start) });
      });
    }, { passive: true, capture: true });
  }
  if (typeof PerformanceObserver === "undefined" || !PerformanceObserver.supportedEntryTypes?.includes("long-animation-frame")) return;
  const take = (entries: PerformanceEntryList) => {
    for (const entry of entries) {
      if (entry.duration <= LONG_FRAME_MS) continue;
      const start = performance.timeOrigin + entry.startTime;
      recent.push({ start, end: start + entry.duration });
      if (recent.length > RECENT_MAX) recent.shift();
      if (covered()) continue;
      debug.add("frame.long", { ms: Math.round(entry.duration) });
    }
  };
  const observer = new PerformanceObserver(list => take(list.getEntries()));
  observer.observe({ type: "long-animation-frame" });
  pending = () => take(observer.takeRecords());
}

/** Long frames recorded lately, in epoch ms, for `longestFrame`. */
const RECENT_MAX = 32;
const recent: { start: number; end: number }[] = [];
let pending: (() => void) | null = null;

/**
 * The longest animation frame over `LONG_FRAME_MS` that overlaps `from` to `to` (epoch ms), or 0
 * when none did or the log is off. Frames the browser has not reported yet are read first.
 */
export function longestFrame(from: number, to: number): number {
  pending?.();
  let longest = 0;
  for (const frame of recent) {
    if (frame.end >= from && frame.start <= to) longest = Math.max(longest, frame.end - frame.start);
  }
  return longest;
}

/**
 * Logs `scroll.frames` once per scroll gesture, when no scroll event came for `SCROLL_IDLE_MS`:
 * `{ frames, over16, over33, over50, maxMs }` from the gaps between animation frames while the
 * gesture runs. A gap counts when a scroll event came at most `SCROLL_NEAR_MS` before it began, so
 * the idle wait at the end does not dilute the numbers. The listener is on the document in the
 * capture phase, so nested scrollers count too. A gesture during which `covered()` is ever true is
 * not logged. Frames only run the counters; nothing is allocated per frame.
 */
function startScrollFrames(covered: () => boolean): void {
  if (typeof document === "undefined" || typeof requestAnimationFrame !== "function") return;
  let running = false;
  let skip = false;
  let lastScroll = 0;
  let prev = 0;
  let frames = 0;
  let over16 = 0;
  let over33 = 0;
  let over50 = 0;
  let max = 0;
  const frame = (now: number) => {
    if (now - lastScroll > SCROLL_IDLE_MS) {
      running = false;
      if (!skip && !covered() && frames > 0) {
        debug.add("scroll.frames", { frames, over16, over33, over50, maxMs: Math.round(max) });
      }
      return;
    }
    if (prev > 0 && lastScroll >= prev - SCROLL_NEAR_MS) {
      const gap = now - prev;
      frames++;
      if (gap > 16.7) over16++;
      if (gap > 33.4) over33++;
      if (gap > 50) over50++;
      if (gap > max) max = gap;
    }
    prev = now;
    requestAnimationFrame(frame);
  };
  document.addEventListener("scroll", event => {
    lastScroll = event.timeStamp;
    const hidden = covered();
    if (running) {
      if (hidden) skip = true;
      return;
    }
    running = true;
    skip = hidden;
    prev = 0;
    frames = over16 = over33 = over50 = max = 0;
    requestAnimationFrame(frame);
  }, { capture: true, passive: true });
}
