import type { Connection } from "@moksha/web/internal/bridge.js";
import { debug, flush, startDebug } from "@moksha/web/internal/debug.js";

export { debug } from "@moksha/web/internal/debug.js";

/** `page.timing` goes this long after the agent starts, once per document. */
const TIMING_MS = 20_000;
/** `page.beat` goes once a second for this many seconds after the agent starts. */
const BEATS = 30;
let timing = false;
let netting = false;
let beating = false;

/**
 * Starts this website page's debug log when the user has the applet's log on: batches go to the
 * host with `debug.log`. The connection retires on `pagehide`, so what is left goes just before.
 */
export function startPageDebug(connection: Connection): void {
  debug.on = connection.bound.limits.debugLog === true;
  if (!debug.on) return;
  startDebug(entries => { connection.request("debug.log", { entries }).catch(() => {}); });
  connection.on("pagehide", flush);
  startTiming();
  startNet();
  startBeat();
}

/**
 * Logs `page.timing` once per document, `TIMING_MS` after the agent first starts: Navigation Timing's
 * `responseEnd`, `domContentLoaded` and `load` in ms from the navigation's start (null before they
 * happen), the count of resource entries, and the summed long-task time (null where the engine does
 * not report long tasks). No URLs and no names.
 */
function startTiming(): void {
  if (timing || typeof performance === "undefined") return;
  timing = true;
  let longTaskMs = 0;
  const longTasks = typeof PerformanceObserver === "function" && PerformanceObserver.supportedEntryTypes?.includes("longtask") === true;
  if (longTasks) {
    new PerformanceObserver(list => {
      for (const entry of list.getEntries()) longTaskMs += entry.duration;
    }).observe({ type: "longtask", buffered: true });
  }
  setTimeout(() => {
    const nav = performance.getEntriesByType("navigation")[0] as PerformanceNavigationTiming | undefined;
    const ms = (value: number | undefined) => (value ? Math.round(value) : null);
    debug.add("page.timing", {
      responseEnd: ms(nav?.responseEnd),
      domContentLoaded: ms(nav?.domContentLoadedEventEnd),
      load: ms(nav?.loadEventEnd),
      resources: performance.getEntriesByType("resource").length,
      longTaskMs: longTasks ? Math.round(longTaskMs) : null,
    });
  }, TIMING_MS);
}

/**
 * The page world's `performance` on Gecko, where the agent runs in the content-script world, or
 * null. WebView has no `wrappedJSObject`, and the agent's own `performance` is the page's there.
 */
function pagePerformance(): Performance | null {
  try {
    const page = (globalThis as { wrappedJSObject?: { performance?: Performance } }).wrappedJSObject;
    return page?.performance ?? null;
  } catch {
    return null;
  }
}

/** Measure resource latency without inspecting request URLs or operation names. */
function startNet(): void {
  if (netting || typeof performance === "undefined") return;
  netting = true;
  const seen = new Set<string>();
  let open = true;
  const log = (entry: PerformanceEntry) => {
    const ms = Math.round(entry.duration);
    const key = `${entry.startTime}@${ms}`;
    if (seen.size >= 200 || seen.has(key)) return;
    seen.add(key);
    debug.add("page.net", { ms });
  };
  try {
    if (typeof PerformanceObserver === "function" && PerformanceObserver.supportedEntryTypes?.includes("resource") === true) {
      const observer = new PerformanceObserver(list => {
        if (!open) return;
        for (const entry of list.getEntries()) log(entry);
      });
      observer.observe({ type: "resource", buffered: true });
      setTimeout(() => {
        open = false;
        observer.disconnect();
      }, TIMING_MS);
    }
  } catch {
    // An engine without a usable resource observer still gets the buffer read below.
  }
  setTimeout(() => {
    for (const source of [performance, pagePerformance()]) {
      if (!source) continue;
      try {
        for (const entry of source.getEntriesByType("resource")) log(entry);
      } catch {
        // The page world's buffer may be out of reach; the observer's entries stand.
      }
    }
  }, TIMING_MS);
}

/**
 * Logs `page.beat` once a second for `BEATS` seconds after the agent starts: whether the document
 * is visible, how many animation frames ran in that second, and how late the one-second timer
 * fired. It shows whether a hidden page is throttled while it boots.
 */
function startBeat(): void {
  if (beating || typeof performance === "undefined" || typeof requestAnimationFrame !== "function") return;
  beating = true;
  let frames = 0;
  let beats = 0;
  const frame = () => {
    frames++;
    if (beats < BEATS) requestAnimationFrame(frame);
  };
  requestAnimationFrame(frame);
  let last = performance.now();
  const beat = () => {
    const now = performance.now();
    const elapsed = now - last;
    last = now;
    beats++;
    debug.add("page.beat", {
      visible: typeof document === "undefined" || document.visibilityState === "visible",
      rafPerS: Math.round((frames * 1000) / elapsed),
      timerDriftMs: Math.round(elapsed - 1000),
    });
    frames = 0;
    if (beats < BEATS) setTimeout(beat, 1000);
  };
  setTimeout(beat, 1000);
}
