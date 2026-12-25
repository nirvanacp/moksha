import {
  InvalidSpecError,
  matchesGuard,
  TEXT_MAX,
  validateGuards,
  validateLocator,
  validateReadSpec,
  type ActionResult,
  type ErrorCode,
  type Evidence,
  type Step,
  type ReadSpec,
  type WaitFor,
} from "@moksha/contracts";
import type { Holder } from "./account.js";
import { waitUntil } from "./actionable.js";
import { errorBody, PageError } from "./errors.js";
import { prepare, type InputContext } from "./input.js";
import { locate } from "./locate.js";
import { isVisible, readOnce, type Compiled } from "./read.js";
import { prepareTrusted, TRUSTED_OPS, type SendInput } from "./trusted.js";

/** A picker gives up to 16 files. An app may lend up to 20 of its own. */
const ATTACH_MAX = 20;

/** How long a step waits for the page to name its account. */
const ACCOUNT_MS = 1_000;

export interface SequenceContext extends InputContext {
  compile(spec: ReadSpec): Compiled;
  requiresGrant?: boolean;
  progress(state: "dispatched" | "navigating", completedSteps: number): Promise<void>;
  /** Subscribes to the document's `pagehide`. */
  onPagehide(listener: () => void): () => void;
  /** Sends pending watch changes, so records reach the client before the result. */
  flush(): void;
  cancelled(): boolean;
  /** Who a granted step would act for now. */
  holder(): Holder;
  /** The current view's `n`. */
  view(): number;
  /** Sends trusted input for this call; absent when the shell cannot. */
  trusted?: SendInput;
}

/** Steps to run with the same rules as `run`. `until` may be a function of the document in a page module. */
export interface Sequence {
  /** Recheck account and target after asynchronous preparation, before each effect. */
  guard?: (element: Element | null, completed: number) => boolean;
  steps: Step[];
  until?: Evidence | ((doc: Document) => boolean);
  navigates?: boolean;
  /** Absolute time in milliseconds. */
  deadline: number;
}

/**
 * Runs the steps in order inside the page, with a host check before each journaled effect.
 *
 * - Before the first step with an effect it reports `dispatched` (or, in a navigating sequence,
 *   awaits `navigating`). Once a step has begun its effect a failure is `unknown`. `failed` means
 *   that no step began its effect, though its target may have been scrolled into view.
 * - A `pagehide` during an effect reports `navigating`, so the client judges the destination.
 * - Without a navigation, it waits for `until` until the deadline: `observed` or `unknown`.
 */
export async function runSequence(sequence: Sequence, context: SequenceContext): Promise<ActionResult> {
  const { steps, deadline } = sequence;
  const navigates = sequence.navigates === true || leaves(steps.at(-1));
  const send = context.trusted;
  if (!send && steps.some(isTrusted)) {
    return { outcome: "failed", code: "INPUT_UNAVAILABLE", message: "Trusted input is not available in this version of Moksha" };
  }
  const prepareStep = (step: Step) => isTrusted(step) && send ? prepareTrusted(step, inner, send) : prepare(step, inner);
  let completed = 0;
  let dispatched = false;
  let navigating = false;
  let effects = 0;
  // A site can redraw its target after the grant, and then nothing was pressed yet.
  let touched = false;
  // The shell is asked once for a trusted step, and refuses it before doing any of it.
  let asked = false;
  // The view when the first effect went out; a same-document navigation during the steps changes it.
  let dispatchedView = 0;
  const stop = () => context.stop() || ((!dispatched || !!context.requiresGrant) && context.cancelled());
  const result = (outcome: ActionResult["outcome"], code?: ErrorCode, message?: string, reason?: string): ActionResult => {
    const value: ActionResult = { outcome };
    if (code) value.code = code;
    if (message) value.message = message;
    if (reason) value.reason = reason;
    if (completed || code) Object.assign(value, { completedSteps: completed, partial: completed > 0 && outcome !== "observed" });
    return value;
  };
  const failure = (error: unknown) => {
    const body = errorBody(error);
    // Elsewhere an error code cannot tell whether a step that had begun did something.
    const refused = asked && effects === 0 && body.code === "INPUT_UNAVAILABLE";
    return result(touched && !refused ? "unknown" : "failed", body.code, body.message, body.details?.reason);
  };
  const off = context.onPagehide(() => {
    if (dispatched && !navigating) {
      navigating = true;
      void context.progress("navigating", completed).catch(() => {});
    }
  });
  // A granted step is prepared twice, and its files must be read and sent once. The next step asks
  // again, because the files may have been released since.
  let answers = new Map<unknown, Promise<unknown>>();
  const once = <T>(ask: ((ids: string[]) => Promise<T>) | undefined) => ask && ((ids: string[]) => {
    let answer = answers.get(ask) as Promise<T> | undefined;
    if (!answer) answers.set(ask, answer = ask(ids));
    return answer;
  });
  const inner: InputContext = {
    records: context.records, stop, origins: context.origins,
    files: once(context.files), describeFiles: once(context.describeFiles),
  };
  // The document is retiring: stop where we are. The agent drops the answer; the host answers the call.
  const retired = () => result(touched ? "unknown" : "failed", "RETIRED", "The page was retired");

  try {
    for (const step of steps) {
      answers = new Map();
      if (context.stop()) return retired();
      if (!dispatched && context.cancelled()) return result("cancelled");
      if (Date.now() >= deadline) return result(touched ? "unknown" : "failed", "DEADLINE", "The steps did not finish in time");
      if (step.op === "wait") {
        const ok = await waitUntil(() => holds(step.for, context), Math.min(step.timeoutMs, deadline - Date.now()), stop);
        if (!dispatched && context.cancelled()) return result("cancelled");
        if (!ok) return result(touched ? "unknown" : "failed", "DEADLINE", "The page did not reach the awaited state in time");
        completed++;
        continue;
      }
      // The site may be drawing its account again after an earlier step.
      if (context.requiresGrant && context.holder() === "away")
        await waitUntil(() => context.holder() !== "away", Math.min(ACCOUNT_MS, deadline - Date.now()), stop);
      let prepared = await prepareStep(withDeadline(step, deadline));
      if (context.stop()) return retired();
      if (prepared.noop) {
        completed++;
        continue;
      }
      if (!dispatched && context.cancelled()) return result("cancelled");
      const first = !dispatched;
      if (first) {
        dispatched = true;
        dispatchedView = context.view();
        navigating = navigates;
      }
      const expired = () => stop() || context.view() !== dispatchedView || Date.now() >= deadline;
      if (context.requiresGrant) {
        if (expired()) return retired();
        await context.progress(navigating ? "navigating" : "dispatched", completed);
        if (expired()) return retired();
        // After the grant the target has to exist now, even if the first lookup allowed polling: a
        // press that waits could come after the action was withdrawn. When the site is just drawing
        // the target again the step fails untouched, and the host starts the command over.
        prepared = await prepareStep(withDeadline(step, 0));
        if (expired()) return retired();
        if (prepared.noop) { completed++; continue; }
      } else if (first && navigates) {
        await context.progress("navigating", completed);
        if (context.stop()) return retired();
        if (prepared.element && !prepared.element.isConnected) prepared = await prepareStep(withDeadline(step, deadline));
      } else if (first) {
        void context.progress("dispatched", completed);
      }
      const changed = () => {
        const outcome = touched ? "unknown" : "failed";
        const holder = context.requiresGrant ? context.holder() : "owner";
        if (holder === "other") return result(outcome, "PRECONDITION_FAILED", "The page belongs to another account");
        // The host asks again, as it does for a control that the site is drawing again.
        if (holder === "away") return result(outcome, "NOT_ACTIONABLE", "The page does not say whose it is");
        return sequence.guard && !sequence.guard(prepared.element ?? null, completed)
          ? result(outcome, "PRECONDITION_FAILED", "The action target changed") : null;
      };
      let refused = changed();
      if (refused) return refused;
      if (prepared.load) {
        await prepared.load();
        // The transfer takes a while, and the account or the target may be another one by now.
        if (expired()) return retired();
        if (prepared.element && !prepared.element.isConnected) {
          return result(touched ? "unknown" : "failed", "CONTEXT_REPLACED", "The action target is gone");
        }
        refused = changed();
        if (refused) return refused;
      }
      // The checks above run the applet's own code, which can take a while too.
      if (context.requiresGrant && expired()) return retired();
      touched = true;
      asked = isTrusted(step);
      await prepared.run(deadline);
      effects++;
      completed++;
    }
  } catch (error) {
    return failure(error);
  } finally {
    off();
  }

  if (context.stop()) return retired();
  if (!dispatched && context.cancelled()) return result("cancelled");
  if (effects === 0) return { ...result("observed"), noop: true };
  // These waits hold up every later input, so an action that was withdrawn does not sit them out.
  const until = sequence.until;
  if (navigates) {
    // A cross-document navigation ends the document and the host answers the call. Here the
    // document lives on: a same-document navigation, or none yet. Evidence decides; without
    // it the client judges the destination. The view is compared with the one at dispatch, since
    // a fast same-document navigation can finish while the steps are still running.
    if (until !== undefined) {
      const ok = await waitUntil(() => holds(until, context), deadline - Date.now(), stop);
      return ok ? result("observed") : result("unknown", "DEADLINE", "The page did not show the effect in time");
    }
    await waitUntil(() => context.view() !== dispatchedView, deadline - Date.now(), stop);
    return result("unknown");
  }
  if (until !== undefined) {
    const ok = await waitUntil(() => holds(until, context), deadline - Date.now(), stop);
    if (!ok) return result("unknown", "DEADLINE", "The page did not show the effect in time");
  }
  context.flush();
  return result("observed");
}

/** A step's own `timeoutMs` never runs past the sequence's deadline. */
function withDeadline(step: Step, deadline: number): Step {
  if (!("timeoutMs" in step) || step.timeoutMs === undefined) return step;
  return { ...step, timeoutMs: Math.min(step.timeoutMs, Math.max(0, deadline - Date.now())) } as Step;
}

const leaves = (step: Step | undefined) => step?.op === "navigate" || step?.op === "submit";

const isTrusted = (step: Step) => (step as { input?: string }).input === "trusted";

/** True when a wait condition or evidence holds now. A read holds when its value is truthy; a list, when it has records. */
export function holds(condition: WaitFor | Evidence | ((doc: Document) => boolean), context: { records: InputContext["records"]; compile(spec: ReadSpec): Compiled }): boolean {
  if (typeof condition === "function") return condition(document) === true;
  if ("url" in condition) return matchesGuard(location.href, [condition.url]);
  if ("read" in condition) {
    const value = readOnce(context.compile(condition.read));
    if (value && typeof value === "object" && Array.isArray((value as { order?: unknown }).order)) return (value as { order: unknown[] }).order.length > 0;
    return Boolean(value);
  }
  let element: Element | null = null;
  try {
    element = locate(condition.target, context.records);
  } catch (error) {
    if (!(error instanceof PageError) || (error.code !== "NOT_FOUND" && error.code !== "TARGET_NOT_FOUND")) throw error;
  }
  switch (condition.state) {
    case "attached": return element !== null;
    case "detached": return element === null;
    case "visible": return element !== null && isVisible(element);
    case "hidden": return element === null || !isVisible(element);
  }
}

// ---- Validation --------------------------------------------------------------------------------

const INPUT_OPS = new Set(["click", "longPress", "hover", "unhover", "focus", "blur", "fill", "type", "press", "select", "check", "scroll", "submit", "attachFiles"]);
const STATES = new Set(["attached", "visible", "hidden", "detached"]);

/** Checks a `run` step list; `navigate` and `submit` may only be last. Throws `InvalidSpecError`. */
export function validateSteps(value: unknown, path = "steps"): asserts value is Step[] {
  if (!Array.isArray(value) || value.length === 0) throw new InvalidSpecError(path, "must be a non-empty array of steps");
  value.forEach((step, i) => {
    validateStep(step, `${path}[${i}]`);
    if (leaves(step) && i !== value.length - 1) throw new InvalidSpecError(`${path}[${i}]`, `${step.op} may only be the last step`);
  });
}

/** Checks one input operation written as `{ op, ...args }`, or a wait or navigate step. */
export function validateStep(value: unknown, path: string): asserts value is Step {
  if (!isObject(value) || typeof value.op !== "string") throw new InvalidSpecError(path, "must be an object with op");
  const { op } = value;
  if (op === "navigate") {
    if (typeof value.url !== "string" || value.url === "") throw new InvalidSpecError(`${path}.url`, "must be a URL");
    return;
  }
  if (op === "wait") {
    validateWaitFor(value.for, `${path}.for`);
    if (!isDuration(value.timeoutMs)) throw new InvalidSpecError(`${path}.timeoutMs`, "must be a finite number of 0 or more");
    return;
  }
  validateInput(op, value, path);
}

const GESTURES = new Set(["click", "tap", "mouse"]);
const MODIFIERS = new Set(["Alt", "Control", "Meta", "Shift"]);
/** The longest `longPress`; a longer hold would block the input queue. */
export const LONG_PRESS_MS_MAX = 5000;

/** Checks the arguments of an input operation. */
export function validateInput(op: string, value: Record<string, unknown>, path = "args"): void {
  if (!INPUT_OPS.has(op)) throw new InvalidSpecError(`${path}.op`, `unknown operation ${op}`);
  const needsTarget = !["unhover", "press", "scroll"].includes(op);
  if (needsTarget || value.target !== undefined) validateLocator(value.target, `${path}.target`);
  const string = (key: string) => {
    if (typeof value[key] !== "string") throw new InvalidSpecError(`${path}.${key}`, "must be a string");
  };
  if (op === "fill") string("value");
  if (op === "type") string("text");
  if (op === "press") string("key");
  if (op === "attachFiles") {
    if (!isStringArray(value.files) || value.files.length === 0 || value.files.length > ATTACH_MAX) {
      throw new InvalidSpecError(`${path}.files`, `must be 1 to ${ATTACH_MAX} file ids`);
    }
    if (value.via !== undefined && !["input", "drop", "paste"].includes(value.via as string)) throw new InvalidSpecError(`${path}.via`, "must be input, drop or paste");
  }
  if (op === "check" && typeof value.checked !== "boolean") throw new InvalidSpecError(`${path}.checked`, "must be a boolean");
  if (op === "select") {
    if (value.values === undefined && value.labels === undefined) throw new InvalidSpecError(path, "select needs values or labels");
    for (const key of ["values", "labels"]) {
      if (value[key] !== undefined && !isStringArray(value[key])) throw new InvalidSpecError(`${path}.${key}`, "must be an array of strings");
    }
  }
  if (op === "click") {
    if (value.gesture !== undefined && !GESTURES.has(value.gesture as string)) throw new InvalidSpecError(`${path}.gesture`, "must be click, tap or mouse");
    if (value.count !== undefined && value.count !== 1 && value.count !== 2) throw new InvalidSpecError(`${path}.count`, "must be 1 or 2");
  }
  if (value.at !== undefined) {
    if (op !== "click" && op !== "longPress") throw new InvalidSpecError(`${path}.at`, `${op} does not take a point`);
    validateTargetPoint(value.at, `${path}.at`);
    // The element's own `click()`, `gesture: "click"`, carries no point.
    if (op === "click" && value.input !== "trusted" && value.gesture !== "tap" && value.gesture !== "mouse") {
      throw new InvalidSpecError(`${path}.at`, "needs gesture tap or mouse, or input trusted");
    }
  }
  if (op === "longPress" && value.ms !== undefined && !(isDuration(value.ms) && value.ms <= LONG_PRESS_MS_MAX)) {
    throw new InvalidSpecError(`${path}.ms`, `must be a number from 0 to ${LONG_PRESS_MS_MAX}`);
  }
  // Checked here, before any key event is dispatched.
  if (op === "press" && value.modifiers !== undefined && !(isStringArray(value.modifiers) && value.modifiers.every(name => MODIFIERS.has(name)))) {
    throw new InvalidSpecError(`${path}.modifiers`, "must be an array of Alt, Control, Meta or Shift");
  }
  if (value.force !== undefined && typeof value.force !== "boolean") throw new InvalidSpecError(`${path}.force`, "must be a boolean");
  if (op === "scroll" && value.to === undefined) throw new InvalidSpecError(`${path}.to`, "is required");
  if (op === "scroll" && value.to === "intoView" && value.target === undefined) throw new InvalidSpecError(`${path}.target`, "is required to scroll into view");
  if (value.timeoutMs !== undefined && !isDuration(value.timeoutMs)) throw new InvalidSpecError(`${path}.timeoutMs`, "must be a finite number of 0 or more");
  if (value.input !== undefined && value.input !== "synthetic" && value.input !== "trusted") throw new InvalidSpecError(`${path}.input`, "must be synthetic or trusted");
  if (value.input === "trusted") {
    if (!TRUSTED_OPS.has(op)) throw new InvalidSpecError(`${path}.input`, `${op} does not take trusted input`);
    if (op === "click" && ((value.gesture !== undefined && value.gesture !== "tap") || (value.count !== undefined && value.count !== 1))) {
      throw new InvalidSpecError(`${path}.input`, "a trusted click is one touch tap");
    }
    // The shell refuses longer trusted text with the same limit.
    if (op === "type" && (value.text as string).length > TEXT_MAX) throw new InvalidSpecError(`${path}.text`, `trusted input types at most ${TEXT_MAX} characters`);
  }
  if (value.until !== undefined) validateEvidence(value.until, `${path}.until`);
}

/** Checks a point inside a target: an object whose `x` and `y`, when present, are fractions from 0 to 1. */
function validateTargetPoint(value: unknown, path: string): void {
  if (!isObject(value)) throw new InvalidSpecError(path, "must be { x?, y? }");
  for (const key of Object.keys(value)) {
    if (key !== "x" && key !== "y") throw new InvalidSpecError(`${path}.${key}`, "is not a point field; use x and y");
    const fraction = value[key];
    if (!(typeof fraction === "number" && Number.isFinite(fraction) && fraction >= 0 && fraction <= 1)) {
      throw new InvalidSpecError(`${path}.${key}`, "must be a number from 0 to 1");
    }
  }
}

/** Checks a `deadlineMs` of `run` or of a command's steps: absent, or a finite number above 0. */
export function validateDeadline(value: unknown, path = "deadlineMs"): asserts value is number | undefined {
  if (value !== undefined && !(isDuration(value) && value > 0)) throw new InvalidSpecError(path, "must be a finite number above 0");
}

export function validateEvidence(value: unknown, path = "until"): asserts value is Evidence {
  if (!isObject(value)) throw new InvalidSpecError(path, "must be { target, state } or { read }");
  if ("read" in value) return validateReadSpec(value.read, `${path}.read`);
  validateLocator(value.target, `${path}.target`);
  if (!STATES.has(value.state as string)) throw new InvalidSpecError(`${path}.state`, "must be attached, visible, hidden or detached");
}

function validateWaitFor(value: unknown, path: string): asserts value is WaitFor {
  if (isObject(value) && "url" in value) return validateGuards([value.url], `${path}.url`);
  validateEvidence(value, path);
}

/** A finite number of milliseconds, 0 or more; NaN and Infinity are not. */
function isDuration(value: unknown): value is number {
  return typeof value === "number" && Number.isFinite(value) && value >= 0;
}

function isStringArray(value: unknown): value is string[] {
  return Array.isArray(value) && value.every(item => typeof item === "string");
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
