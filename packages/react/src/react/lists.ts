// Only type imports, so the tests run this module directly.
import type { CommandResult } from "@moksha/web/internal/client/context.js";

export type LoadMoreState = "idle" | "loading" | "failed" | "done";

/** The end of a collection by default: the command returned `false` or `{ done: true }`. */
export function loadMoreDone(value: unknown): boolean {
  return value === false || (typeof value === "object" && value !== null && (value as { done?: unknown }).done === true);
}

/** The state a load-more command's result leaves: `done` → idle, or done at the end; `failed` → failed; `retry` → idle. */
export function loadMoreAfter(result: CommandResult, isDone: (value: unknown) => boolean = loadMoreDone): LoadMoreState {
  if (result.outcome === "done") return isDone(result.value) ? "done" : "idle";
  return result.outcome === "failed" ? "failed" : "idle";
}

/**
 * Whether `load()` may run a load-more command now: not while one runs or after the end, and,
 * when the list says where it ends (`after`), not while it is empty (`null`) or still ends where
 * the last call ended `retry` (`stuckAt`).
 */
export function loadMoreAllowed(state: LoadMoreState, after: string | null | undefined, stuckAt: string | null | undefined): boolean {
  if (state === "loading" || state === "done") return false;
  if (after === undefined) return true;
  return after !== null && after !== stuckAt;
}

/**
 * The height of each row of a virtual list: a list row's measured height, or in grid mode the
 * tallest measured cell of the row plus the gap below it (none below the last row). A row with no
 * measured cell counts `estimate`.
 */
export function rowHeights(keys: readonly string[], columns: number, gap: number, measured: (key: string) => number | undefined, estimate: number): number[] {
  const rows = Math.ceil(keys.length / columns);
  const out: number[] = new Array(rows);
  for (let row = 0; row < rows; row++) {
    let height = 0;
    let any = false;
    for (let i = row * columns; i < Math.min(keys.length, (row + 1) * columns); i++) {
      const value = measured(keys[i]!);
      if (value === undefined) continue;
      any = true;
      if (value > height) height = value;
    }
    out[row] = (any ? height : estimate) + (columns > 1 && row < rows - 1 ? gap : 0);
  }
  return out;
}

/**
 * The rows a virtual list renders: those that overlap the view, which starts `top` pixels below
 * the list's top and is `height` pixels tall, widened by `margin` pixels above and below, plus
 * `overscan` rows beyond each edge.
 */
export function visibleRange(rows: readonly number[], top: number, height: number, overscan: number, margin = 0): { start: number; end: number } {
  const from = top - margin;
  const to = top + height + margin;
  let start = 0;
  let offset = 0;
  while (start < rows.length && offset + rows[start]! < from) offset += rows[start++]!;
  let end = start;
  while (end < rows.length && offset < to) offset += rows[end++]!;
  return { start: Math.max(0, start - overscan), end: Math.min(rows.length, end + overscan) };
}

/**
 * The slot of each shown row of a recycling virtual list: a row still shown keeps its slot, and a
 * newly shown row takes the lowest slot no shown row holds, so a slot that a row left is reused
 * rather than a new one. A repeated id keeps its first slot.
 */
export function assignSlots(previous: ReadonlyMap<string, number>, ids: readonly string[]): Map<string, number> {
  const next = new Map<string, number>();
  const taken = new Set<number>();
  for (const id of ids) {
    const slot = previous.get(id);
    if (slot === undefined || next.has(id) || taken.has(slot)) continue;
    next.set(id, slot);
    taken.add(slot);
  }
  let free = 0;
  for (const id of ids) {
    if (next.has(id)) continue;
    while (taken.has(free)) free++;
    next.set(id, free);
    taken.add(free);
  }
  return next;
}
