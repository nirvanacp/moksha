import type { LogEntry } from "@moksha/contracts";

/** Entries wait this long for more before they go to the host together. */
const SEND_MS = 1000;
/** A batch this large goes at once. */
const SEND_AT = 200;
const registered = new Set([
  "agent.start", "emit.apply", "emit.timing", "error", "feed.parts", "feed.publish", "feed.trim",
  "frame.long", "input", "input.timing", "net.drop", "op", "page.beat", "page.net", "page.timing",
  "publish", "rejection", "reset", "route", "scroll.frames", "watch.continue", "watch.first",
  "watch.open", "watch.subscribe", "input.failed", "input.cancelled", "input.unknown",
  "receipt.dispatching", "receipt.confirmed", "receipt.rejected", "receipt.unknown", "receipt.superseded",
]);
const metrics = ["ms", "duration", "frame", "count", "records", "bytes", "route"] as const;

/**
 * The document's debug log, on while the user has the applet's log on (`limits.debugLog`).
 * Call sites check `debug.on` before they build an event, so a log that is off costs one
 * property read. Events carry names, counts, durations and error codes, never page text, stored
 * data, typed text, cookies or query strings.
 */
export interface DebugLog {
  on: boolean;
  add(ev: string, d?: Record<string, unknown>): void;
}

let queue: LogEntry[] = [];
let timer: ReturnType<typeof setTimeout> | undefined;
let sender: ((entries: LogEntry[]) => void) | null = null;
let listening = false;

export const debug: DebugLog = {
  on: false,
  add(ev, d) {
    if (!debug.on || !registered.has(ev) || !sender) return;
    const safe: Record<string, number> = {};
    for (const key of metrics) {
      const value = d?.[key];
      const max = key === "bytes" ? 1073741824 : key === "route" ? 65535 : 1800000;
      if (typeof value === "number" && Number.isSafeInteger(value) && value >= 0 && value <= max) safe[key] = value;
    }
    queue.push({ t: Date.now(), ev, d: safe });
    if (queue.length >= SEND_AT) flush();
    else timer ??= setTimeout(flush, SEND_MS);
  },
};

/** Sends what is waiting. */
export function flush(): void {
  if (timer !== undefined) clearTimeout(timer);
  timer = undefined;
  if (queue.length === 0 || !sender) return;
  const entries = queue;
  queue = [];
  sender(entries);
}

/** Turns the log on for this document. `send` delivers each batch; a document leaving sends what is left. */
export function startDebug(send: (entries: LogEntry[]) => void): void {
  sender = send;
  debug.on = true;
  if (listening || typeof addEventListener !== "function") return;
  listening = true;
  addEventListener("pagehide", flush);
}
