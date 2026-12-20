import { openRenderer, type Renderer } from "./renderer.js";
import { createSecrets } from "./secrets.js";
import { createOutbound } from "./outbound.js";
import { createActions } from "./receipts.js";
import {
  COMPAT,
  USER_ACTION_DEADLINE_MS,
  type Bound,
  type Compat,
  type ContextBound,
  type ContextNavigated,
  type GrantEnded,
  type Hello,
  type Limits,
  type Manifest,
  type Method,
  type PageEmitEvent,
  type ShareInput,
} from "@moksha/contracts";
import { HackletError } from "../bridge.js";
import type { Storage } from "../types.js";
import { createContext, type ContextHandle, type ContextControl } from "./context.js";
import { createEntityStore, type EntityStore } from "./entities.js";
import { createPresentation, type Website } from "./presentation.js";
import { createServices, type Services } from "./services.js";
import { createNotifications, type Notifications } from "./notifications.js";
import { createUserActions, type Downloads, type Files, type Links } from "./actions.js";
import { createSavedState, type SavedState } from "./state.js";
import { createStorage } from "./storage.js";
import { debug as debugLog, startClientDebug } from "./debug.js";
import { webViewTransport, type Transport } from "./transport.js";

/** Time the client waits past a request's own deadline before it gives up on the answer itself. */
const DEADLINE_GRACE_MS = 2000;
/** How late a timer may fire before the client counts its page as having been frozen. */
const STALL_MS = 1000;

/** The client stopped waiting for an answer; the host may still have acted on the request. */
export class AnswerTimeout extends HackletError {
  constructor(method: string) {
    super("DEADLINE", `${method} did not answer in time`);
  }
}

/** The protocol connection of one bound document: requests matched to responses, and events. */
export interface Session {
  readonly bound: Bound;
  readonly retired: boolean;
  /** `timeoutMs` is the host's own deadline for the request; the client waits a little longer. */
  request<T = unknown>(method: Method, params?: unknown, options?: { timeoutMs?: number }): Promise<T>;
  /** Subscribes to a host event. Returns the unsubscribe function. */
  on(name: string, handler: (data: any) => void): () => void;
}

export type Unavailable = { ok: false; reason: "unavailable" };

/** A host can lack an optional method even after accepting the manifest. */
export async function optionalRequest<T>(
  session: Session, method: Method, params: unknown, timeoutMs?: number,
): Promise<T | Unavailable> {
  try {
    return await session.request<T>(method, params, { timeoutMs });
  } catch (error) {
    if (error instanceof HackletError && error.code === "UNKNOWN_METHOD") {
      return { ok: false, reason: "unavailable" };
    }
    throw error;
  }
}

// The wire acknowledgement is an empty object. Expose only the unavailable sentinel.
export async function optionalVoid(session: Session, method: Method, params: unknown): Promise<void | Unavailable> {
  const result = await optionalRequest<Record<string, never>>(session, method, params);
  if (result?.ok === false) return { ok: false, reason: "unavailable" };
}

interface Pending {
  resolve(value: unknown): void;
  reject(error: HackletError): void;
  timer: ReturnType<typeof setTimeout>;
}

/**
 * Says hello and resolves once the document is bound, or rejects with the host's error when it
 * refuses. Each request settles on its response, on its deadline, or with `RETIRED` when the
 * host retires the document; after `retired` every later message is ignored.
 */
export function openSession(transport: Transport, url: string): Promise<Session> {
  return new Promise((resolveBound, rejectBound) => {
    let bound: Bound | null = null;
    let receivedAt = 0;
    let retired = false;
    let nextRequestId = 1;
    const pending = new Map<number, Pending>();
    const handlers = new Map<string, Set<(data: unknown) => void>>();

    const session: Session = {
      get bound() { return bound!; },
      get retired() { return retired; },
      request<T>(method: Method, params: unknown = {}, options: { timeoutMs?: number } = {}) {
        if (retired) return Promise.reject(new HackletError("RETIRED", "This page was closed"));
        if (method === "runtime.request" && bound?.clockMs !== undefined) {
          // Conservative host time. Queueing after this point consumes the request budget.
          const startedAt = bound.clockMs + Math.floor(performance.now() - receivedAt);
          params = { frame: params, startedAt };
        }
        const requestId = nextRequestId++;
        const timeoutMs = (options.timeoutMs ?? bound!.limits.rpcDeadlineMs) + DEADLINE_GRACE_MS;
        return new Promise<T>((resolve, reject) => {
          const entry: Pending = { resolve: resolve as (value: unknown) => void, reject, timer: undefined! };
          const wait = (ms: number) => {
            const due = Date.now() + ms;
            entry.timer = setTimeout(() => {
              // A timer that fires late means this page was frozen, for example while a hidden
              // page's dialog was open, and the host paused the call's deadline meanwhile. Wait
              // the grace time again, awake, for the answer already on its way.
              if (Date.now() - due > STALL_MS) { wait(DEADLINE_GRACE_MS); return; }
              pending.delete(requestId);
              reject(new AnswerTimeout(method));
            }, ms);
          };
          wait(timeoutMs);
          pending.set(requestId, entry);
          transport.send(JSON.stringify({ type: "request", documentId: bound!.documentId, requestId, method, params }));
        });
      },
      on(name, handler) {
        let set = handlers.get(name);
        if (!set) handlers.set(name, (set = new Set()));
        set.add(handler);
        return () => { set!.delete(handler); };
      },
    };

    function emit(name: string, data: unknown) {
      for (const handler of [...(handlers.get(name) ?? [])]) {
        try { handler(data); } catch (error) { console.error(`Hacklet ${name} handler failed`, error); }
      }
    }

    function retire() {
      retired = true;
      for (const entry of pending.values()) {
        clearTimeout(entry.timer);
        entry.reject(new HackletError("RETIRED", "This page was closed"));
      }
      pending.clear();
      emit("retired", {});
      transport.close();
    }

    transport.onMessage(text => {
      if (retired) return;
      let message: any;
      try { message = JSON.parse(text); } catch { return; }
      if (message?.type === "refused" && !bound) {
        retired = true;
        transport.close();
        rejectBound(new HackletError(message.error?.code ?? "PROTOCOL_MISMATCH", message.error?.message ?? "The host refused this page"));
        return;
      }
      if (message?.type === "bound") {
        if (bound) return;
        receivedAt = performance.now();
        bound = message as Bound;
        bound.limits = {
          secrets: false,
          outbound: false,
          mediaSave: false,
          fileTransfer: false,
          clipboard: false,
          contextRestart: false,
          haptics: false,
          bars: false,
          browser: false,
          ...bound.limits,
        };
        resolveBound(session);
        return;
      }
      if (!bound || message?.documentId !== bound.documentId) return;
      if (message.type === "response") {
        const entry = pending.get(message.requestId);
        if (!entry) return;
        pending.delete(message.requestId);
        clearTimeout(entry.timer);
        if (message.error) entry.reject(new HackletError(message.error.code, message.error.message, message.error.details));
        else entry.resolve(message.result ?? null);
      } else if (message.type === "event") {
        if (message.name === "retired") retire();
        else emit(message.name, message.data);
      }
    });
    // The client follows `context.discarded`, so the host may discard its idle contexts' pages.
    const hello: Hello = { type: "hello", protocol: COMPAT.protocol, url, client: { discard: true } };
    transport.send(JSON.stringify(hello));
  });
}

/** The connected client: the applet's contexts, the website's presentation, Back, saved state, storage, services, notifications and user actions. */
export interface Hacklet {
  openRenderer(options?: Parameters<typeof openRenderer>[1]): Promise<Renderer>;
  readonly appletId: string;
  readonly revision: number;
  readonly manifest: Manifest;
  readonly outbound: ReturnType<typeof createOutbound>;
  readonly media: {
    save(input: { url: string; kind: "image" | "video"; name: string }): Promise<{ saveId: number } | Unavailable>;
    cancel(input: { saveId: number }): Promise<void | Unavailable>;
    onProgress(fn: (event: { saveId: number; received: number; total?: number }) => void): () => void;
    onSaved(fn: (event: { saveId: number }) => void): () => void;
    onFailed(fn: (event: { saveId: number; reason: "network" | "timeout" | "cancelled" | "type" | "too-large" | "storage" | "http" }) => void): () => void;
  };
  readonly haptics: { tick(input: { kind: "light" | "medium" | "selection" }): void };
  readonly shell: { setBars(input: { status: string; navigation: string; darkIcons: boolean }): Promise<void | Unavailable> };
  readonly browser: { open(input: { url: string }): Promise<{ opened: true } | Unavailable> };
  readonly secrets: import("./secrets.js").Secrets;
  readonly limits: Limits;
  readonly compat: Compat;
  readonly contextIds: readonly string[];
  /** A context by id; the first context by default. */
  context(id?: string): ContextHandle;
  /**
   * Forgets the page values Moksha kept to show before a page reads, in memory and on the
   * phone: those of one context, or of every context. Watches keep the data they show now.
   */
  forgetCached(contextId?: string): Promise<void>;
  /** The records watches with `entity` filed, from every context. `ContextHandle.forget` clears it. */
  readonly entities: EntityStore;
  /**
   * Tells Moksha which context the applet shows now, so it never discards that one's page; the
   * router calls it. Sent only where `limits.discard` is true, and only when it changed.
   */
  setActiveContext(contextId: string | null): void;
  readonly website: Website;
  /**
   * Handles Android Back. The latest handler runs first; the first that returns true consumes
   * Back. When none does, Moksha leaves the applet. Handlers must answer at once.
   */
  onBack(handler: () => boolean): () => void;
  /** Leaves the applet, after a Back that was consumed to ask the user first. */
  leave(): void;
  /** The state saved before Moksha recreated this UI, or undefined. */
  readonly saved: SavedState | undefined;
  /** Saves `router` and `app` state, each key replacing its earlier value. Debounced. */
  save(value: SavedState): void;
  readonly storage: Storage;
  readonly actions: ReturnType<typeof createActions>;
  readonly services: Services;
  readonly notifications: Notifications;
  /**
   * Picked files. Opening the picker is a user action: it runs only within 3 seconds of a tap on
   * the applet UI, so call it straight from the tap's handler, or it rejects with `USER_ACTION_REQUIRED`.
   */
  readonly files: Files;
  /** Saves to Downloads; a user action. */
  readonly downloads: Downloads;
  /** Opens Android's share sheet; a user action. */
  share(input: ShareInput): Promise<void>;
  /** Opens links in other apps; a user action. */
  readonly links: Links;
  /** Reports the first layout; the shell then shows the UI. */
  ready(): void;
  /** The applet came back to the foreground. */
  onResume(listener: () => void): () => void;
  /** The applet is going to the background; save anything pending now. */
  onSuspend(listener: () => void): () => void;
  onRetired(listener: () => void): () => void;
  readonly retired: boolean;
  /**
   * Records an applet event, as `app.<ev>`, in the debug log when the user turned the applet's
   * log on; otherwise does nothing. `d` holds names, counts, durations and codes: never page
   * text, stored data, typed text or anything else the user would not share.
   */
  debug(ev: string, d?: Record<string, unknown>): void;
}

export interface ConnectOptions {
  /** The WebView bridge by default. */
  transport?: Transport;
  /** The document URL sent in `hello`; `location.href` by default. */
  url?: string;
}

/** Connects the UI document to Moksha. Rejects when the host refuses it or speaks another protocol. */
export async function connect(options: ConnectOptions = {}): Promise<Hacklet> {
  const transport = options.transport ?? webViewTransport();
  const url = options.url ?? (globalThis as { location?: { href: string } }).location?.href ?? "";
  const session = await openSession(transport, url);
  const { compat } = session.bound;
  if (compat.protocol !== COMPAT.protocol || compat.sessionState !== COMPAT.sessionState) {
    throw new HackletError("PROTOCOL_MISMATCH", "This applet was built for another version of Moksha");
  }
  return createHacklet(session);
}

function createHacklet(session: Session): Hacklet {
  const { manifest, appletId, revision, limits, compat } = session.bound;
  const { website, onBack, leave } = createPresentation(session);
  startClientDebug(session, () => website.state.shown !== null);
  if (debugLog.on) debugLog.add("bound", { revision, protocol: compat.protocol, contexts: manifest.contexts.length });
  const contexts = new Map<string, ContextControl>();
  const entities = createEntityStore();
  for (const context of manifest.contexts) contexts.set(context.id, createContext(context.id, context.startUrl, session, entities));
  const of = (id: string) => contexts.get(id);

  session.on("context.bound", (data: ContextBound) => of(data.id)?.bound(data));
  session.on("context.navigated", (data: ContextNavigated) => of(data.id)?.navigated(data));
  session.on("context.started", (data: { id: string; url: string }) => of(data.id)?.started(data.url));
  session.on("context.gone", (data: { id: string; code?: string; message?: string }) => of(data.id)?.gone(data));
  session.on("context.discarded", (data: { id: string }) => of(data.id)?.discarded());
  session.on("page.emit", (data: PageEmitEvent) => of(data.context)?.emit(data));
  session.on("context.grantEnded", (data: GrantEnded) => of(data.id)?.grantEnded(data));

  const listeners = { resume: new Set<() => void>(), suspend: new Set<() => void>(), retired: new Set<() => void>() };
  const call = (set: Set<() => void>) => { for (const listener of [...set]) listener(); };
  const subscribe = (set: Set<() => void>) => (listener: () => void) => {
    set.add(listener);
    return () => { set.delete(listener); };
  };

  const saved = createSavedState(session);
  session.on("resumed", () => {
    for (const context of contexts.values()) context.resumed();
    call(listeners.resume);
  });
  // A change made in the last half second before the document goes is saved while it can still be sent.
  if (typeof addEventListener === "function") addEventListener("pagehide", () => saved.flush());
  session.on("suspended", () => {
    saved.flush();
    call(listeners.suspend);
  });
  session.on("retired", () => {
    for (const context of contexts.values()) context.retired();
    call(listeners.retired);
  });

  let readySent = false;
  const first = manifest.contexts[0].id;
  /** The context last sent with `context.active`; undefined before the first. */
  let activeSent: string | null | undefined;
  return {
    openRenderer: options => openRenderer(session, options),
    outbound: createOutbound(session),
    media: {
      save: input => optionalRequest<{ saveId: number }>(session, "media.save", input, USER_ACTION_DEADLINE_MS),
      cancel: input => optionalVoid(session, "media.cancel", input),
      onProgress: fn => session.on("media.progress", fn),
      onSaved: fn => session.on("media.saved", fn),
      onFailed: fn => session.on("media.failed", fn),
    },
    haptics: {
      tick(input) {
        void optionalVoid(session, "haptics.tick", input).catch(() => {});
      },
    },
    shell: { setBars: input => optionalVoid(session, "shell.setBars", input) },
    browser: { open: input => optionalRequest<{ opened: true }>(session, "browser.open", input, USER_ACTION_DEADLINE_MS) },
    secrets: createSecrets(session),
    appletId,
    revision,
    manifest,
    limits,
    compat,
    contextIds: manifest.contexts.map(context => context.id),
    context(id = first) {
      const context = contexts.get(id);
      if (!context) throw new HackletError("NOT_FOUND", `No context ${id}`);
      return context.handle;
    },
    async forgetCached(contextId) {
      if (contextId !== undefined && !contexts.has(contextId)) throw new HackletError("NOT_FOUND", `No context ${contextId}`);
      await session.request("store.forget", contextId === undefined ? {} : { context: contextId });
    },
    entities,
    setActiveContext(contextId) {
      if (limits.discard !== true || contextId === activeSent) return;
      activeSent = contextId;
      session.request("context.active", { id: contextId }).catch(() => { activeSent = undefined; });
    },
    website,
    onBack,
    leave,
    get saved() { return saved.saved; },
    save: value => saved.save(value),
    storage: createStorage(session),
    actions: createActions(session),
    services: createServices(session),
    notifications: createNotifications(session),
    ...createUserActions(session),
    ready() {
      if (readySent) return;
      readySent = true;
      session.request("ui.ready").catch(error => console.error("Hacklet ui.ready failed", error));
    },
    onResume: subscribe(listeners.resume),
    onSuspend: subscribe(listeners.suspend),
    onRetired: subscribe(listeners.retired),
    get retired() { return session.retired; },
    debug(ev, d) {
      if (debugLog.on) debugLog.add(`app.${ev}`, d);
    },
  };
}
