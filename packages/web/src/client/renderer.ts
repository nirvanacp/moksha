import { decodeFrame, runtime } from "@moksha/contracts";
import type { Session } from "./session.js";

export class RendererError extends Error {
  constructor(readonly fault: runtime.Fault) {
    super(fault.code);
    this.name = "RendererError";
  }
}

// Only a correlated rejection can retire an old delivery without failing the watch.
class SupersededDelivery extends RendererError {}

export interface RendererWatch {
  refresh(): Promise<runtime.Revision>;
  setVisibleRange(range: runtime.Bounds): Promise<void>;
  close(): Promise<void>;
}

type Feature = Exclude<Operation, "open" | "observe" | "unsubscribe" | "acknowledge" | "setVisibleRange" | "refresh" | "close">;
type EventFrame = Extract<runtime.Frame, { kind: "event" }>;
type Signals = { [F in EventFrame as F["operation"]]: F["body"] };

export interface Renderer {
  /** Feature requests use generated payload types. Hosts reject unsupported capabilities explicitly. */
  invoke<K extends Feature>(operation: K, body: Inputs[K]): Promise<Results[K]>;
  on<K extends keyof Signals>(name: K, callback: (body: Signals[K]) => void): () => void;
  /** Delivery credit returns only after the application commits this batch. */
  observe(input: runtime.Observe, apply: (feed: runtime.Feed) => void | Promise<void>,
    onError: (error: RendererError) => void): Promise<RendererWatch>;
  readonly ready: runtime.Ready;
  navigate(input: runtime.Navigate): Promise<runtime.Route>;
  back(): Promise<boolean>;
  /** Requires the diagnostics capability. A measurement never enables recording. */
  diagnostic(category: "render" | "ready" | "input" | "retry" | "cache" | "resync", elapsedMs: number): Promise<void>;
  close(): Promise<void>;
}

type Request = Extract<runtime.Frame, { kind: "request" }>;
type Reply = Extract<runtime.Frame, { kind: "reply" }>;
type Operation = Request["operation"];
type Inputs = { [F in Request as F["operation"]]: F["body"] };
type Results = { [F in Reply as F["operation"]]: F["body"] };

function failure(code: runtime.Fault["code"]): RendererError {
  return new RendererError({ code, recovery: "none" });
}

export async function openRenderer(session: Session, options: Partial<Pick<runtime.Open, "features" | "route">> = {}): Promise<Renderer> {
  let serial = 0;
  let token: string | undefined;
  let closed = false;
  async function call<K extends Operation>(
    operation: K, body: Inputs[K],
  ): Promise<Results[K]> {
    if (closed || session.retired) throw failure("contextReplaced");
    const id = String(++serial);
    const timeoutMs = Math.min(120000, session.bound.limits.rpcDeadlineMs);
    const raw = JSON.stringify({ kind: "request", operation, id, session: token, body, timeoutMs, contract: runtime.CONTRACT });
    decodeFrame(raw);
    const response = await session.request<string>("runtime.request", raw, { timeoutMs });
    if (session.retired || (closed && operation !== "close")) throw failure("contextReplaced");
    let reply: runtime.Frame;
    try {
      reply = decodeFrame(response);
    } catch {
      if (typeof response === "string" && response.length < 128) {
        let error: unknown;
        try { error = JSON.parse(response)?.transportError; } catch { /* Malformed response. */ }
        if (typeof error === "string" && runtime.definitions.Fault.properties.code.enum.some(code => code === error)) {
          throw failure(error as runtime.Fault["code"]);
        }
      }
      throw failure("invalidInput");
    }
    if ((reply.kind !== "reply" && reply.kind !== "error") || reply.id !== id || reply.operation !== operation ||
      ("session" in reply && reply.session !== token)) throw failure("outOfSync");
    if (reply.kind === "error") {
      if (operation === "acknowledge" && reply.body.code === "outOfSync" &&
          "session" in reply && reply.session === token) throw new SupersededDelivery(reply.body);
      // A revoked ticket has already been removed. Only a matching host
      // response can confirm that cleanup is complete.
      if (operation === "unsubscribe" && reply.body.code === "contextReplaced" &&
          "session" in reply && reply.session === token) return {} as Results[K];
      throw new RendererError(reply.body);
    }
    return reply.body as Results[K];
  }

  const ready = await call("open", {
    contracts: [runtime.CONTRACT], appletId: session.bound.appletId, lifetime: session.bound.documentId,
    features: options.features ?? [], ...(options.route ? { route: options.route } : {}),
  });
  token = ready.session;
  const active = new Set<() => void>();
  async function observe(input: runtime.Observe, apply: (feed: runtime.Feed) => void | Promise<void>,
    onError: (error: RendererError) => void): Promise<RendererWatch> {
    const ticket = await call("observe", input);
    let alive = true;
    let latest = "0";
    let busy = false;
    let pending: runtime.Feed | undefined;
    let committed: runtime.Feed | undefined;
    let refresh: { scope: string; base?: string; timer: ReturnType<typeof setTimeout>;
      resolve: (revision: runtime.Revision) => void; reject: (error: unknown) => void } | undefined;
    const scope = (batch: runtime.Feed) => [batch.generation, batch.turn, batch.ownerEpoch].join("/");
    function stopRefresh(error: unknown) {
      if (!refresh) return;
      clearTimeout(refresh.timer);
      refresh.reject(error);
      refresh = undefined;
    }
    function checkRefresh() {
      if (!committed || !refresh) return;
      if (refresh.scope !== scope(committed)) return stopRefresh(failure("contextReplaced"));
      const { revision } = committed;
      const { base } = refresh;
      if (base !== undefined && (revision.length > base.length ||
          (revision.length === base.length && revision > base))) {
        clearTimeout(refresh.timer);
        refresh.resolve({ revision });
        refresh = undefined;
      }
    }
    const matches = (candidate?: runtime.Subscription) => alive && candidate?.subscriptionId === ticket.subscriptionId &&
      candidate.lifetime === ticket.lifetime;
    async function drain() {
      if (busy) return;
      busy = true;
      try {
        while (alive && pending) {
          const batch = pending;
          pending = undefined;
          const { sequence, revision } = batch;
          await apply(batch);
          if (alive && latest === sequence) {
            try {
              await call("acknowledge", { ...ticket, sequence, revision });
            } catch (error) {
              if (error instanceof SupersededDelivery) continue;
              throw error;
            }
            if (alive && !batch.truncated) {
              committed = batch;
              checkRefresh();
            }
          }
        }
      } catch (error) {
        stopRefresh(error);
        if (alive) onError(error instanceof RendererError ? error : failure("outOfSync"));
      } finally {
        busy = false;
        if (alive && pending) void drain();
      }
    }
    const off = session.on("runtime.event", raw => {
      if (!alive || typeof raw !== "string") return;
      let event: runtime.Frame;
      try { event = decodeFrame(raw); } catch { return; }
      if (event.kind !== "event" || event.session !== token ||
          event.stream !== ticket.subscriptionId || event.lifetime !== ticket.lifetime) return;
      if (event.operation === "status") {
        const error = new RendererError(event.body);
        stopRefresh(error);
        return onError(error);
      }
      if (event.operation !== "feed" || !matches(event.body) || event.body.context !== input.query.context) return;
      const seq = event.body.sequence;
      if (seq.length < latest.length || (seq.length === latest.length && seq <= latest)) return;
      latest = seq;
      pending = event.body;
      void drain();
    });
    const retire = session.on("retired", () => {
      if (!alive) return;
      dispose();
      onError(failure("contextReplaced"));
    });
    function dispose() {
      alive = false;
      stopRefresh(failure("contextReplaced"));
      pending = undefined;
      off();
      retire();
      active.delete(dispose);
    }
    active.add(dispose);
    return {
      async refresh() {
        if (!alive) throw failure("contextReplaced");
        if (refresh) throw failure("conflict");
        if (!committed) throw failure("outOfSync");
        const current = scope(committed);
        return new Promise<runtime.Revision>((resolve, reject) => {
          const timer = setTimeout(() => stopRefresh(failure("deadline")), session.bound.limits.rpcDeadlineMs);
          const request = { scope: current, resolve, reject, timer };
          refresh = request;
          void call("refresh", ticket).then(result => {
            if (refresh !== request) return;
            refresh.base = result.revision;
            checkRefresh();
          }, error => { if (refresh === request) stopRefresh(error); });
        });
      },
      async setVisibleRange(range) {
        if (!alive) throw failure("contextReplaced");
        await call("setVisibleRange", { ...ticket, range });
      },
      async close() {
        if (!alive) return;
        dispose();
        await call("unsubscribe", ticket);
      },
    };
  }
  return {
    ready,
    observe,
    async invoke(operation, body) {
      if (["open", "close", "observe", "unsubscribe", "acknowledge", "setVisibleRange", "refresh"].includes(operation))
        throw failure("invalidInput");
      return call(operation, body);
    },
    on(name, callback) {
      if (closed || session.retired) throw failure("contextReplaced");
      const off = session.on("runtime.event", raw => {
        if (!active.has(dispose) || closed || session.retired || typeof raw !== "string") return;
        let frame: runtime.Frame;
        try { frame = decodeFrame(raw); } catch { return; }
        if (frame.kind === "event" && frame.session === token && frame.operation === name)
          callback(frame.body as Signals[typeof name]);
      });
      const retire = session.on("retired", () => {
        if (!active.has(dispose)) return;
        dispose();
        if (name === "lifecycle") callback({ state: "closed" } as Signals[typeof name]);
      });
      function dispose() {
        if (!active.delete(dispose)) return;
        off();
        retire();
      }
      active.add(dispose);
      return dispose;
    },
    navigate: input => call("navigate", input),
    back: async () => (await call("back", {})).handled,
    async diagnostic(category, elapsedMs) { await call("diagnostic", { category, elapsedMs }); },
    async close() {
      if (closed || session.retired) return;
      for (const dispose of active) dispose();
      const closing = call("close", {});
      closed = true;
      await closing;
    },
  };
}
