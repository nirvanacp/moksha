import {
  COMPAT,
  validateGuards,
  validateLocator,
  validateReadSpec,
  type ActionResult,
  type InspectResult,
  type PageCallEvent,
  type PageFileDetails,
  type PageInfo,
  type PageResultParams,
  type Step,
  type ReadSpec,
} from "@moksha/contracts";
import { connect, MokshaError, type BridgeObject, type Connection } from "@moksha/core/bridge";
import { takeLegacyBridge } from "@moksha/core/legacy";
import { createAccount, type Account } from "./account.js";
import { waitUntil } from "./actionable.js";
import { errorBody, messageOf, PageError } from "./errors.js";
import { createBlobSender } from "./downloads.js";
import { debounce } from "./engine/debounce.js";
import { createFeeds, createNet, type Feeds } from "./feed.js";
import { createFileReceiver, type FileReceiver } from "./files.js";
import { scroll, scrollPosition } from "./input.js";
import { installShare } from "./share.js";
import { locate, locateAll, type RecordLookup } from "./locate.js";
import type { CommandSteps, PageModule, PageRuntime } from "./module.js";
import { checkedOf, collapse, compile, isVisible, readOnce, rectOf, textOf, type Compiled } from "./read.js";
import { holds, runSequence, validateDeadline, validateEvidence, validateInput, validateSteps, type SequenceContext } from "./sequence.js";
import { trackView, type ViewTracker } from "./view.js";
import { createWatches } from "./watch.js";
import { debug, startPageDebug } from "./debug.js";

const READS = new Set(["info", "read", "inspect", "watch.open", "watch.close", "watch.resync", "wait", "control"]);
const INPUTS = new Set(["click", "longPress", "hover", "unhover", "focus", "blur", "fill", "type", "press", "select", "check", "scroll", "submit", "attachFiles"]);
/** History moves arrive in a later task, but never take long when the entry belongs to this document. */
const VISIT_MS = 1000;
/** How many history entries keep the address they were made for. */
const ENTRIES_MAX = 64;
const WATCH_ID = /^[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}$/;

let running = false;

/**
 * Runs the page agent in this document. The generated page script calls it at document start,
 * before any website script: it captures the bridge and removes it from the page, starts the
 * view tracker, runs the module's `start`, says hello, and once bound serves the client's calls.
 * Does nothing in a frame, outside a context, or when imported in Node.
 */
export function startAgent(module?: PageModule): void {
  if (typeof window === "undefined" || window.top !== window || running) return;
  running = true;
  const scope = window as unknown as { __mokshaBridge?: BridgeObject; __mokshaNet?: Parameters<typeof createNet>[0] };
  const legacy = takeLegacyBridge<Parameters<typeof createNet>[0]>(scope);
  const bridge = scope.__mokshaBridge ?? legacy.bridge;
  const native = scope.__mokshaNet ?? legacy.net;
  try { delete scope.__mokshaBridge; } catch { scope.__mokshaBridge = undefined; }
  try { delete scope.__mokshaNet; } catch { scope.__mokshaNet = undefined; }
  if (!bridge) return;

  const view = trackView();
  // The module's start goes next, before the host binds: a network tap it opens catches the
  // website's first requests. Its feeds outlive every binding of this document.
  const feeds = createFeeds(module);
  const account = createAccount();
  if (module?.start) {
    try {
      module.start({
        net: createNet(native),
        feed: (name, key) => feeds.handle(name, key),
        document,
        location,
        onDocument: documentListener(view),
      });
    } catch (error) {
      console.error("Moksha: the page module's start failed", error);
      // Feeds it never published report the error instead of loading forever.
      feeds.fail(error);
    }
  }

  // Picked files come from the shell on the same bridge, beside the host's messages.
  const files = createFileReceiver();
  bridge.addEventListener("message", files.handle);
  // The website's own blob: downloads, which only this document can read.
  bridge.addEventListener("message", createBlobSender(bridge));
  let current: Session | null = null;
  let connected: Connection | null = null;
  // The website's own Share button, which the WebView does not support.
  installShare(() => connected);
  view.onChange(() => current?.viewChanged());
  const bind = () => connect(bridge, location.href).then(
    connection => { connected = connection; current = serve(connection, module, view, files, feeds, account); },
    error => console.error("Moksha could not bind this page", error),
  );
  void bind();
  // A page restored from the back-forward cache was retired when it was hidden; bind it again.
  addEventListener("pageshow", event => {
    if (!event.persisted) return;
    current?.stop();
    current = null;
    void bind();
  });
}

/** Quiet time after a same-document navigation before `onDocument` handlers run, and the longest wait. */
const DOCUMENT_QUIET_MS = 100;
const DOCUMENT_WAIT_MS = 1000;

/**
 * `PageRuntime.onDocument`: handlers run with the document once it is parsed, and after each
 * same-document navigation once the DOM has been quiet for `DOCUMENT_QUIET_MS` (at most
 * `DOCUMENT_WAIT_MS`), so a single-page site has rendered the new route.
 */
function documentListener(view: ViewTracker): PageRuntime["onDocument"] {
  const handlers = new Set<(doc: Document) => void>();
  const run = (handler: (doc: Document) => void) => {
    try {
      handler(document);
    } catch (error) {
      console.error("Moksha: an onDocument handler failed", error);
    }
  };
  const runAll = () => { for (const handler of [...handlers]) run(handler); };
  const parsed = () => document.readyState !== "loading";
  if (!parsed()) document.addEventListener("DOMContentLoaded", runAll, { once: true });
  let observer: MutationObserver | null = null;
  const settled = debounce(() => {
    observer?.disconnect();
    observer = null;
    runAll();
  }, DOCUMENT_QUIET_MS, DOCUMENT_WAIT_MS);
  view.onChange(() => {
    // Before DOMContentLoaded the handlers run then anyway.
    if (!parsed() || handlers.size === 0) return;
    if (!observer) {
      observer = new MutationObserver(() => settled.schedule());
      observer.observe(document.documentElement, { childList: true, subtree: true, characterData: true });
    }
    settled.schedule();
  });
  return handler => {
    if (typeof handler !== "function") throw new Error("onDocument takes a handler function");
    handlers.add(handler);
    if (parsed()) queueMicrotask(() => { if (handlers.has(handler)) run(handler); });
    return () => { handlers.delete(handler); };
  };
}

interface Session {
  viewChanged(): void;
  stop(): void;
}

interface Call {
  event: PageCallEvent;
  arrived: number;
  /** The view's `n` when the call arrived; an input queued behind a navigation is refused. */
  view: number;
  cancelled: boolean;
  /** The document is retiring; stop without answering. */
  stopped: boolean;
}

function serve(connection: Connection, module: PageModule | undefined, view: ViewTracker, received: FileReceiver, feeds: Feeds, account: Account): Session {
  const { limits, generation, compat } = connection.bound;
  view.bind(generation, connection.bound.url);
  startPageDebug(connection);
  if (debug.on) {
    debug.add("agent.start");
  }
  const calls = new Map<string, Call>();
  let queue: Promise<void> = Promise.resolve();
  let stopped = false;

  const answer = (callId: string, result: Omit<PageResultParams, "callId">) => {
    const call = calls.get(callId);
    if (!call) return;
    calls.delete(callId);
    if (debug.on) logResult(call, result);
    // Checked here, so a value the host would refuse answers an error now instead of the host's DEADLINE.
    const size = jsonBytes(result);
    const params: PageResultParams = size === null
      ? { callId, ok: false, error: { code: "INVALID_ARGUMENT", message: "The result is not JSON data" } }
      : size > limits.pageMaxBytes
        ? { callId, ok: false, error: { code: "PAGE_TOO_LARGE", message: `The result is larger than ${limits.pageMaxBytes} bytes` } }
        : { callId, ...result };
    connection.request("page.result", params).catch((error: unknown) => {
      // A refused value still gets an answer: the refusal itself. A refused error answer, or a retired page, gets none.
      if (!params.ok || (error instanceof MokshaError && error.code === "RETIRED")) return;
      connection.request("page.result", { callId, ok: false, error: errorBody(error) }).catch(() => {});
    });
  };

  if (compat.adapterApi !== COMPAT.adapterApi) {
    const message = `This applet's page script uses adapter API ${COMPAT.adapterApi}; this version of Moksha uses ${compat.adapterApi}`;
    console.error(`Moksha: ${message}`);
    connection.on("call", (event: PageCallEvent) => {
      calls.set(event.callId, { event, arrived: Date.now(), view: view.current().n, cancelled: false, stopped: false });
      answer(event.callId, { ok: false, error: { code: "PROTOCOL_MISMATCH", message } });
    });
    return { viewChanged() {}, stop() {} };
  }

  const records: RecordLookup = (watch, key) => watches.record(watch, key);
  const compileSpec = (spec: ReadSpec): Compiled => compile(spec, { module, records, listMax: limits.patchRecordsMax * 5, feeds });
  const watches = createWatches({
    limits,
    view: () => view.current(),
    compile: compileSpec,
    emit: params => connection.request("page.emit", params),
    feeds,
    open: again => account.open(again),
  });
  const accountReader = limits.accountReader;
  account.bind(accountReader === undefined ? undefined : () => readOnce(compileSpec({ reader: accountReader })), async (state, wanted) => {
    if (debug.on) debug.add(`account.${state}`);
    // The host drops requests while it is busy, and this one must arrive.
    while (!stopped && wanted()) {
      try {
        await connection.request("page.account", { state });
        return;
      } catch {
        await new Promise(resolve => setTimeout(resolve, 1_000));
      }
    }
  });

  function sequenceContext(call: Call): SequenceContext {
    const { callId } = call.event;
    const requiresGrant = isObject(call.event.args.args) && typeof call.event.args.args.receipt === "string";
    return {
      requiresGrant,
      records,
      holder: () => account.holder(),
      compile: compileSpec,
      origins: connection.bound.manifest.origins,
      stop: () => call.stopped || stopped,
      cancelled: () => call.cancelled,
      // A progress report the host refuses as RETIRED stops the call before its next step.
      progress: (state, completedSteps) => connection.request("page.progress", { callId, state, completedSteps }).then(() => {}, (error: unknown) => {
        if (requiresGrant) throw error;
        if (error instanceof MokshaError && error.code === "RETIRED") call.stopped = true;
      }),
      onPagehide: listener => connection.on("pagehide", listener),
      flush: () => watches.flush(),
      view: () => view.current().n,
      trusted: limits.trustedInput ? events => connection.request("page.input", { callId, events }).then(() => {}) : undefined,
      files: limits.userActions || limits.pageFiles ? ids => connection.request<{ count: number }>("page.files", { callId, ids }).then(
        ({ count }) => received.take(count),
        error => { received.clear(); throw error; }) : undefined,
      describeFiles: limits.pageFiles ? ids => connection.request<PageFileDetails>("page.files", { callId, ids, describe: true }).then(({ files }) => files) : undefined,
    };
  }

  // ---- Operations -------------------------------------------------------------------------------

  /** Waits while the page names nobody for a moment. The account itself decides when that has lasted too long. */
  const settled = (call: Call) => account.holder() === "other" ? false
    : waitUntil(() => account.open(), call.event.deadlineMs, () => call.cancelled || call.stopped || stopped || account.holder() === "other");

  async function read(call: Call): Promise<unknown> {
    const { op, args } = call.event;
    switch (op as string) {
      case "info": return info();
      case "read":
        validateReadSpec(args.spec, "spec");
        // A document that has changed hands proves nothing and answers for nobody. One that is only
        // drawing its account again gets a moment: an empty answer would end what was proven.
        if (!account.open() && !await settled(call)) return null;
        return readOnce(compileSpec(args.spec));
      case "inspect":
        validateLocator(args.target, "target");
        return inspect(args.target);
      case "watch.open": {
        const id = args.id;
        if (typeof id !== "string" || !WATCH_ID.test(id)) throw new PageError("INVALID_ARGUMENT", "id must be a watch name of letters, digits, _ . : or -");
        validateReadSpec(args.spec, "spec");
        if (args.when !== undefined) validateGuards(args.when, "when");
        watches.open(id, args.spec, args.when, typeof args.incarnation === "number" ? args.incarnation : undefined);
        if (debug.on) debug.add("watch.open", { watch: id });
        return {};
      }
      case "control": {
        const name = args.name;
        const controls = module?.controls;
        if (typeof name !== "string" || !controls || !Object.hasOwn(controls, name)) {
          throw new PageError("NOT_FOUND", "The page module has no such control");
        }
        return controls[name]!(args.args, document);
      }
      case "watch.close":
        if (typeof args.id !== "string") throw new PageError("INVALID_ARGUMENT", "id must be a string");
        watches.close(args.id);
        return {};
      case "watch.resync":
        if (args.id !== undefined && typeof args.id !== "string") throw new PageError("INVALID_ARGUMENT", "id must be a string");
        if (args.kept !== undefined && !(typeof args.id === "string" && isRecords(args.kept))) throw new PageError("INVALID_ARGUMENT", "kept must be the { key, data } records of the watch named by id");
        watches.resync(args.id as string | undefined, args.kept as { key: string; data: unknown }[] | undefined);
        return {};
      case "wait": {
        const condition = args.for as Parameters<typeof holds>[0];
        validateSteps([{ op: "wait", for: condition, timeoutMs: args.timeoutMs }], "wait");
        const timeoutMs = Math.min(args.timeoutMs as number, call.event.deadlineMs);
        const ok = await waitUntil(() => holds(condition, { records, compile: compileSpec }), timeoutMs, () => call.cancelled || call.stopped || stopped);
        if (!ok) throw new PageError("DEADLINE", "The page did not reach the awaited state in time");
        return {};
      }
    }
    throw new PageError("UNKNOWN_OPERATION", `Unknown operation ${op}`);
  }

  async function input(call: Call): Promise<unknown> {
    const { op, args } = call.event;
    // `before` is when the host itself gives up, however late the call or a grant arrives here.
    const deadline = Math.min(call.arrived + call.event.deadlineMs, op === "invoke" && typeof args.before === "number" ? args.before : Infinity);
    if (op === "scroll") {
      validateInput(op, args);
      const element = args.target ? locate(args.target, records) : undefined;
      return scroll(element, args.to as Parameters<typeof scroll>[1]);
    }
    if (INPUTS.has(op)) {
      try {
        validateInput(op, args);
      } catch (error) {
        return failed(error);
      }
      const { until, navigates, ...rest } = args;
      return runSequence({ steps: [{ ...rest, op } as Step], until: until as never, navigates: navigates === true, deadline }, sequenceContext(call));
    }
    if (op === "run") {
      try {
        validateSteps(args.steps);
        if (args.until !== undefined) validateEvidence(args.until);
        validateDeadline(args.deadlineMs);
      } catch (error) {
        return failed(error);
      }
      const own = args.deadlineMs !== undefined ? call.arrived + args.deadlineMs : deadline;
      return runSequence({ steps: args.steps, until: args.until, navigates: args.navigates === true, deadline: Math.min(deadline, own) }, sequenceContext(call));
    }
    if (op === "invoke") return invoke(call, deadline);
    if (op === "visit") return visit(args, () => call.cancelled || call.stopped || stopped);
    throw new PageError("UNKNOWN_OPERATION", `Unknown operation ${op}`);
  }

  const address = () => location.pathname + location.search;
  /** Names the history entry in front. An address rewritten in place keeps it and a new entry has another. */
  const entry = (): string | undefined => (window as { navigation?: { currentEntry?: { key: string } | null } }).navigation?.currentEntry?.key;
  /** The address each entry was made for. The site may have rewritten it since, such as /reels/ to /reels/abc/. */
  const askedFor = new Map<string | undefined, string>([[entry(), address()]]);
  const remember = (path: string) => {
    askedFor.set(entry(), path);
    // The history of a long session keeps growing, and only its latest entries are gone back to.
    if (askedFor.size > ENTRIES_MAX) askedFor.delete(askedFor.keys().next().value);
  };

  /**
   * Moves a single-page site to another of its addresses without loading a document, and answers
   * with the view it reached. `back` returns to the entry before this one, which must be `path`,
   * or the longer address below it that the site had put in its place. `check` moves nothing and
   * only answers whether the site is still there. A cancelled visit, or one that starts after
   * `before`, moves nothing either.
   */
  async function visit(args: PageCallEvent["args"], stop: () => boolean): Promise<{ url: string; n: number } | ActionResult> {
    const { path, back, check, before } = args;
    if (typeof path !== "string" || !path.startsWith("/")) throw new PageError("INVALID_ARGUMENT", "path must start with /");
    const target = new URL(path, location.origin);
    if (target.origin !== location.origin) throw new PageError("INVALID_ARGUMENT", "path must stay on this site");
    const wanted = target.pathname + target.search;
    const rewritten = () => wanted.length > 1 && wanted.endsWith("/") && address().startsWith(wanted) &&
      entry() !== undefined && askedFor.get(entry()) === wanted;
    const there = () => address() === wanted || rewritten();
    // Nobody waits for a late visit any more, and the person may have moved on.
    if (stop() || (typeof before === "number" && Date.now() >= before)) return { outcome: "cancelled" };
    if (check === true) {
      if (!there()) throw new PageError("PRECONDITION_FAILED", "The site went on to another address");
    } else if (back === true ? !there() : address() !== wanted) {
      if (back === true) history.back();
      else {
        history.pushState({}, "", target.href);
        remember(wanted);
        dispatchEvent(new PopStateEvent("popstate", { state: history.state }));
      }
      const arrived = await waitUntil(there, VISIT_MS, stop);
      if (stop()) return { outcome: "cancelled" };
      // The site may have sent the person on since that check, so look again before answering.
      if (!arrived || !there()) throw new PageError("DEADLINE", "The site did not move to this address");
    }
    return { url: location.href, n: view.current().n };
  }

  /** Runs a command: its JSON value, `{ satisfied: true }` as a noop, or its steps as an `ActionResult`. */
  async function invoke(call: Call, deadline: number): Promise<unknown> {
    const { args } = call.event;
    const name = args.command;
    if (typeof name !== "string") throw new PageError("INVALID_ARGUMENT", "command must be a string");
    const command = module?.commands?.[name];
    if (!command) throw new PageError("NOT_FOUND", `The page module has no command ${name}`);
    if (!account.open() && !await settled(call)) return { outcome: "failed", code: "PRECONDITION_FAILED", message: "The page does not say whose it is" } satisfies ActionResult;
    let element: Element | null = null;
    if (args.target !== undefined) {
      validateLocator(args.target, "target");
      element = locate(args.target, records);
    }
    let value: unknown;
    try {
      if (module?.allowCommand && module.allowCommand(document, name, args.args) !== true) {
        throw new PageError("PRECONDITION_FAILED", "The page cannot verify this command");
      }
      value = command({ document, url: location.href, element, args: args.args }, args.args);
    } catch (error) {
      if (error instanceof PageError && error.code === "PRECONDITION_FAILED") throw error;
      throw new PageError("INVALID_STEPS", messageOf(error));
    }
    if (typeof (value as { then?: unknown } | null)?.then === "function") throw new PageError("INVALID_STEPS", "A command must return synchronously");
    if (isObject(value) && value.satisfied === true) return { outcome: "observed", noop: true } satisfies ActionResult;
    if (!isObject(value) || !("steps" in value)) return value === undefined ? null : value;
    const spec = value as unknown as CommandSteps;
    try {
      validateSteps(spec.steps);
      if (spec.until !== undefined && typeof spec.until !== "function") validateEvidence(spec.until);
      validateDeadline(spec.deadlineMs);
    } catch (error) {
      throw new PageError("INVALID_STEPS", `${name}: ${messageOf(error)}`);
    }
    const own = spec.deadlineMs !== undefined ? call.arrived + spec.deadlineMs : deadline;
    return runSequence({ guard: spec.guard, steps: spec.steps, until: spec.until, navigates: spec.navigates === true || args.navigates === true, deadline: Math.min(deadline, own) }, sequenceContext(call));
  }

  function inspect(target: Parameters<typeof locateAll>[0]): InspectResult {
    let all: Element[];
    try {
      all = locateAll(target, records);
    } catch (error) {
      if (error instanceof PageError && (error.code === "NOT_FOUND" || error.code === "TARGET_NOT_FOUND") && !error.details) return { count: 0 };
      throw error;
    }
    const first = all[0];
    if (!first) return { count: 0 };
    const checked = checkedOf(first);
    return {
      count: all.length,
      first: {
        tag: first.localName,
        text: collapse(textOf(first)).slice(0, 200),
        visible: isVisible(first),
        enabled: (first as HTMLButtonElement).disabled !== true && first.getAttribute("aria-disabled") !== "true",
        ...(checked === null ? {} : { checked }),
        focused: document.activeElement === first,
        rect: rectOf(first),
      },
    };
  }

  function info(): PageInfo {
    const { x, y, maxX, maxY } = scrollPosition();
    return {
      url: location.href,
      title: document.title,
      readyState: document.readyState,
      view: view.current(),
      scroll: { x, y, maxX, maxY },
      viewport: { width: innerWidth, height: innerHeight },
    };
  }

  // ---- Calls ------------------------------------------------------------------------------------

  function handle(event: PageCallEvent) {
    const call: Call = { event, arrived: Date.now(), view: view.current().n, cancelled: false, stopped: false };
    calls.set(event.callId, call);
    const settle = (run: () => Promise<unknown>) => run().then(
      value => { if (!call.stopped) answer(event.callId, { ok: true, value: value === undefined ? null : value }); },
      error => { if (!call.stopped) answer(event.callId, { ok: false, error: errorBody(error) }); },
    );
    if (typeof event.op !== "string" || !isObject(event.args)) {
      return answer(event.callId, { ok: false, error: { code: "INVALID_ARGUMENT", message: "A call needs op and args" } });
    }
    if (READS.has(event.op)) return void settle(() => read(call));
    if (INPUTS.has(event.op) || event.op === "run" || event.op === "invoke" || event.op === "visit") {
      // Inputs run one at a time, in arrival order.
      queue = queue.then(() => {
        if (call.stopped) return;
        if (call.cancelled) return answer(event.callId, { ok: true, value: { outcome: "cancelled" } satisfies ActionResult });
        // The client chose this input for the view it saw. An earlier input that changed the view
        // (a same-document navigation) leaves it aimed at the wrong screen, so nothing is dispatched.
        if (event.op !== "scroll" && event.op !== "visit" && view.current().n !== call.view) {
          const outcome: ActionResult = { outcome: "failed", code: "PRECONDITION_FAILED", message: "The page changed view before this input ran" };
          return answer(event.callId, { ok: true, value: outcome });
        }
        return settle(() => input(call));
      });
      return;
    }
    answer(event.callId, { ok: false, error: { code: "UNKNOWN_OPERATION", message: `Unknown operation ${event.op}` } });
  }

  function stop() {
    if (stopped) return;
    stopped = true;
    account.release();
    watches.stop();
    for (const call of calls.values()) call.stopped = true;
  }

  connection.on("call", handle);
  connection.on("cancel", ({ callId }: { callId?: string } = {}) => {
    for (const call of calls.values()) if (callId === undefined || call.event.callId === callId) call.cancelled = true;
  });
  connection.on("suspended", () => {
    for (const call of calls.values()) {
      const args = call.event.args?.args;
      if (isObject(args) && typeof args.receipt === "string") call.cancelled = true;
    }
  });
  connection.on("reset", () => {
    if (debug.on) debug.add("reset", { calls: calls.size });
    watches.closeAll();
    for (const call of calls.values()) call.cancelled = true;
  });
  connection.on("retired", stop);
  // Watches end with the document; a running input still reports that it is navigating.
  connection.on("pagehide", () => watches.stop());

  return { viewChanged: () => watches.viewChanged(), stop };
}

/** One answered call in the debug log: its operation, duration and error code or outcome. */
function logResult(call: Call, result: Omit<PageResultParams, "callId">) {
  const value = result.ok ? result.value : undefined;
  const outcome = isObject(value) && typeof value.outcome === "string" ? value.outcome : undefined;
  debug.add("op", {
    op: call.event.op,
    ...(call.event.op === "invoke" && typeof call.event.args?.command === "string" ? { command: call.event.args.command } : {}),
    ms: Date.now() - call.arrived,
    ok: result.ok,
    ...(result.ok ? (outcome ? { outcome, code: (value as { code?: unknown }).code } : {}) : { code: result.error?.code }),
  });
}

/** An input's arguments were invalid: the `failed` outcome, since input promises never reject. */
function failed(error: unknown): ActionResult {
  const body = errorBody(error);
  return { outcome: "failed", code: body.code, message: body.message };
}

const encoder = new TextEncoder();

/** The UTF-8 size of the value as JSON; null when it is not JSON data (a BigInt, a cycle). */
function jsonBytes(value: unknown): number | null {
  try {
    return encoder.encode(JSON.stringify(value)).length;
  } catch {
    return null;
  }
}

/** List records as a watch keeps them: `{ key, data }` with a string key. */
function isRecords(value: unknown): boolean {
  return Array.isArray(value) && value.every(record => isObject(record) && typeof record.key === "string" && "data" in record);
}

function isObject(value: unknown): value is { [key: string]: any } {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
