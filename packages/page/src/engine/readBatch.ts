/**
 * Coalesce mutations in the same task. During a burst keep the first deadline,
 * spacing reads by their measured cost. A quiet page pays no debounce delay.
 */
export function readBatch(read: () => void, intervalMs: number | (() => number) = 100, maxDelayMs = 120) {
  let timer: ReturnType<typeof setTimeout> | undefined;
  let earliest = 0;
  function run() {
    timer = undefined;
    const start = performance.now();
    try {
      read();
    } finally {
      const end = performance.now();
      const interval = typeof intervalMs === "function" ? intervalMs() : intervalMs;
      earliest = end + Math.min(maxDelayMs, Math.max(interval, (end - start) * 3));
    }
  }
  function cancel() {
    clearTimeout(timer);
    timer = undefined;
    earliest = 0;
  }
  return {
    schedule() {
      if (timer === undefined) timer = setTimeout(run, Math.max(0, earliest - performance.now()));
    },
    now() {
      if (timer === undefined) return;
      cancel();
      run();
    },
    cancel,
  };
}
