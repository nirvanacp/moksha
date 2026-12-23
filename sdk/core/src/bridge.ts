import { COMPAT, type Bound, type CallDetails, type ErrorCode, type Hello, type Method } from "@moksha/contracts";

export type { Bound, Limits } from "@moksha/contracts";

/** The object `addWebMessageListener` installs as `window.__hackletBridge`. */
export interface BridgeObject {
  /** Text for the host; an `ArrayBuffer` only for the shell's `hacklet.*` transfers. */
  postMessage(message: string | ArrayBuffer): void;
  addEventListener(type: "message", listener: (event: { data: unknown }) => void): void;
}

/** An error the host or the SDK reports, with one of the shared error codes. */
export class MokshaError extends Error {
  readonly code: ErrorCode;
  /** For a page call: how far the call got before it failed. */
  readonly details?: CallDetails;
  constructor(code: ErrorCode, message: string, details?: CallDetails) {
    super(message);
    this.name = "MokshaError";
    this.code = code;
    if (details) this.details = details;
  }
}

/** @deprecated The former name of `MokshaError`, kept so existing imports still work. */
export const HackletError = MokshaError;
/** @deprecated Use `MokshaError`. */
export type HackletError = MokshaError;

export interface Connection {
  readonly bound: Bound;
  readonly retired: boolean;
  request<T = unknown>(method: Method, params?: unknown): Promise<T>;
  /**
   * Subscribes to a host event. The connection also emits `pagehide` itself, right before the
   * document retires, while requests can still be sent. Returns the unsubscribe function.
   */
  on(name: string, handler: (data: any) => void): () => void;
}

/** The start of a shell transfer message: picked files (`page/files.ts`) or downloads (`page/downloads.ts`). */
const SHELL_MESSAGE_PREFIX = '{"type":"hacklet.';

/** Time the SDK waits past the host deadline before it gives up on a response itself. */
const DEADLINE_GRACE_MS = 2000;

interface Pending {
  resolve(value: unknown): void;
  reject(error: MokshaError): void;
  timer: ReturnType<typeof setTimeout>;
}

/**
 * Says hello to the host and resolves once the document is bound, or rejects with
 * `PROTOCOL_MISMATCH` when the host refuses the hello. The connection owns the
 * pending-request table: each request settles on its response, on the deadline, or with
 * `RETIRED` when the host retires the document. After `retired` every later event is ignored.
 */
export function connect(bridge: BridgeObject, url: string): Promise<Connection> {
  return new Promise((resolveBound, rejectBound) => {
    let bound: Bound | null = null;
    let retired = false;
    let nextRequestId = 1;
    const pending = new Map<number, Pending>();
    const handlers = new Map<string, Set<(data: unknown) => void>>();

    const connection: Connection = {
      get bound() { return bound!; },
      get retired() { return retired; },
      request<T>(method: Method, params: unknown = {}) {
        if (retired) return Promise.reject(new MokshaError("RETIRED", "This page was closed"));
        const requestId = nextRequestId++;
        return new Promise<T>((resolve, reject) => {
          const timer = setTimeout(() => {
            pending.delete(requestId);
            reject(new MokshaError("DEADLINE", `${method} did not answer in time`));
          }, bound!.limits.rpcDeadlineMs + DEADLINE_GRACE_MS);
          pending.set(requestId, { resolve: resolve as (value: unknown) => void, reject, timer });
          bridge.postMessage(JSON.stringify({ type: "request", documentId: bound!.documentId, requestId, method, params }));
        });
      },
      on(name, handler) {
        let set = handlers.get(name);
        if (!set) handlers.set(name, (set = new Set()));
        set.add(handler);
        return () => { set!.delete(handler); };
      },
    };

    function retire() {
      retired = true;
      for (const entry of pending.values()) {
        clearTimeout(entry.timer);
        entry.reject(new MokshaError("RETIRED", "This page was closed"));
      }
      pending.clear();
    }

    function emit(name: string, data: unknown) {
      for (const handler of [...(handlers.get(name) ?? [])]) {
        try { handler(data); } catch (error) { console.error(`Moksha ${name} handler failed`, error); }
      }
    }

    bridge.addEventListener("message", event => {
      // Shell transfers go to the page agent's own listeners; they never parse here.
      if (retired || typeof event.data !== "string" || event.data.startsWith(SHELL_MESSAGE_PREFIX)) return;
      let message: any;
      try { message = JSON.parse(event.data); } catch { return; }
      if (message?.type === "refused" && !bound) {
        retired = true;
        rejectBound(new MokshaError(message.error?.code ?? "PROTOCOL_MISMATCH", message.error?.message ?? "The host refused this page"));
        return;
      }
      if (message?.type === "bound") {
        if (bound) return;
        bound = message as Bound;
        resolveBound(connection);
        return;
      }
      if (!bound || message?.documentId !== bound.documentId) return;
      if (message.type === "response") {
        const entry = pending.get(message.requestId);
        if (!entry) return;
        pending.delete(message.requestId);
        clearTimeout(entry.timer);
        if (message.error) entry.reject(new MokshaError(message.error.code, message.error.message, message.error.details));
        else entry.resolve(message.result ?? null);
      } else if (message.type === "event") {
        if (message.name === "retired") {
          retire();
          emit("retired", {});
        } else {
          emit(message.name, message.data);
        }
      }
    });
    addEventListener("pagehide", () => {
      if (retired) return;
      emit("pagehide", {});
      retire();
    });
    const hello: Hello = { type: "hello", protocol: COMPAT.protocol, url };
    bridge.postMessage(JSON.stringify(hello));
  });
}
