/**
 * Time budgets whose clocks can pause: a budget is spent only while its key runs, and a paused
 * budget keeps what is left. The router counts a page's readiness deadline with them, so the
 * deadline runs only while the page could be seen.
 */
export interface Budget {
  /** Starts or restarts a budget of `ms`; `done` runs once when it is spent. */
  start(key: string, ms: number, done: () => void): void;
  cancel(key: string): void;
  /** The clock of `key` runs only while `running` is true. */
  setRunning(key: string, running: boolean): void;
}

interface Entry {
  left: number;
  /** When the clock last started running, or null while it is paused. */
  since: number | null;
  timer: ReturnType<typeof setTimeout> | null;
  done: () => void;
}

export function createBudget(now: () => number, timers: Pick<typeof globalThis, "setTimeout" | "clearTimeout">): Budget {
  const entries = new Map<string, Entry>();
  /** Keys whose clock is paused; every other key runs. */
  const paused = new Set<string>();

  function resume(key: string, entry: Entry) {
    entry.since = now();
    entry.timer = timers.setTimeout(() => {
      if (entries.get(key) !== entry) return;
      entries.delete(key);
      entry.done();
    }, entry.left);
  }

  function pause(entry: Entry) {
    if (entry.since === null) return;
    entry.left = Math.max(0, entry.left - (now() - entry.since));
    entry.since = null;
    if (entry.timer !== null) timers.clearTimeout(entry.timer);
    entry.timer = null;
  }

  function cancel(key: string) {
    const entry = entries.get(key);
    if (!entry) return;
    pause(entry);
    entries.delete(key);
  }

  return {
    start(key, ms, done) {
      cancel(key);
      const entry: Entry = { left: ms, since: null, timer: null, done };
      entries.set(key, entry);
      if (!paused.has(key)) resume(key, entry);
    },
    cancel,
    setRunning(key, running) {
      if (running === !paused.has(key)) return;
      if (running) paused.delete(key);
      else paused.add(key);
      const entry = entries.get(key);
      if (!entry) return;
      if (running) resume(key, entry);
      else pause(entry);
    },
  };
}
