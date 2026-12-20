// Only type imports, so the tests run this module directly.
import type { ErrorBody, PageStatus } from "@moksha/contracts";
import type { WatchValue } from "@moksha/web/internal/client/watch.js";

/**
 * What a screen shows for its data. `auth`: the page needs a signed-in account. `fresh`: data the
 * page just read (kept for the rest of the visit once reached). `empty`: the page read and has
 * nothing. `stale`: data kept from earlier, while the page reads. `seed`: data known before the
 * page answers. `error`: the page or a required watch failed. `loading`: nothing to draw yet.
 */
export type ScreenPhase = "auth" | "seed" | "loading" | "stale" | "fresh" | "empty" | "error";

export interface ScreenData<D> {
  phase: ScreenPhase;
  data: D | undefined;
  /** The page is still working on newer data than `data`. */
  refreshing: boolean;
  error: { code: string; message: string } | null;
}

export interface PhaseInput<D, S> {
  /** The route status of the screen's context, or null without a router. */
  route: { status: PageStatus; error: ErrorBody | null } | null;
  values: Readonly<Record<string, WatchValue>>;
  /** The names of the watches the screen is not `fresh` without. */
  required: readonly string[];
  select(values: Readonly<Record<string, WatchValue>>, seed: S | undefined): D | undefined;
  emptyWhen?: (values: Readonly<Record<string, WatchValue>>) => boolean;
  /** What the visit's `seed()` returned. */
  seed: S | undefined;
  /** The data of the visit's last `fresh` phase, or null when it has not been `fresh`. */
  fresh: { data: D | undefined } | null;
}

const NOT_READY = { code: "NOT_READY", message: "The page did not load" };

/** A screen's phase; the first rule that matches wins. */
export function screenPhase<D, S>(input: PhaseInput<D, S>): ScreenData<D> {
  const { route, values, required } = input;
  if (route?.status === "auth") return { phase: "auth", data: undefined, refreshing: false, error: null };
  const filled = required.every(name => {
    const value = values[name];
    return value !== undefined && value.bound && value.status === "ready" && !value.stale;
  });
  if (filled) {
    const empty = input.emptyWhen !== undefined && input.emptyWhen(values) === true;
    if (!empty) {
      const refreshing = route?.status === "loading" || Object.values(values).some(value => value.stale);
      return { phase: "fresh", data: input.select(values, input.seed), refreshing, error: null };
    }
    if (route === null || route.status === "ready") return { phase: "empty", data: undefined, refreshing: false, error: null };
  }
  // A visit that reached `fresh` keeps it, with its last data, while the page reads again.
  if (input.fresh) return { phase: "fresh", data: input.fresh.data, refreshing: true, error: null };
  const withSeed = input.select(values, input.seed);
  const fromValues = input.seed === undefined ? withSeed : input.select(values, undefined);
  const kept = fromValues !== undefined ? withSeed ?? fromValues : input.seed !== undefined ? withSeed : undefined;
  const failed = required.map(name => values[name]).find(value => value?.status === "error");
  if (route?.status === "error" || failed) {
    const error = route?.status === "error" ? route.error ?? NOT_READY : failed?.error ?? NOT_READY;
    return { phase: "error", data: kept, refreshing: false, error: { code: error.code, message: error.message } };
  }
  if (fromValues !== undefined) return { phase: "stale", data: kept, refreshing: true, error: null };
  if (kept !== undefined) return { phase: "seed", data: kept, refreshing: true, error: null };
  return { phase: "loading", data: undefined, refreshing: false, error: null };
}

/**
 * Whether a screen in `phase` still waits for its page: a required watch has no bound, current
 * read with data, or `more` returns true, and the phase is not `empty`, `auth` or `error`. An
 * empty read is not proof the page has nothing until `emptyWhen` says so. `more` is the screen's
 * `waitWhen`: true while the page still owes the screen something although every required watch
 * is bound.
 */
export function screenWaits(
  phase: ScreenPhase,
  values: Readonly<Record<string, WatchValue>>,
  required: readonly string[],
  more?: (values: Readonly<Record<string, WatchValue>>) => boolean,
): boolean {
  if (phase === "empty" || phase === "auth" || phase === "error") return false;
  const lacking = required.some(name => {
    const value = values[name];
    if (!value || !value.bound || value.status !== "ready" || value.stale) return true;
    return value.order.length === 0 && (value.value === null || value.value === undefined);
  });
  if (lacking) return true;
  return more?.(values) === true;
}
