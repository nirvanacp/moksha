import { decodeFrame, runtime } from "@moksha/contracts";
import type { Session } from "./session.js";

export class RendererError extends Error {
  constructor(readonly fault: runtime.Fault) {
    super(fault.code);
    this.name = "RendererError";
  }
}

export interface Renderer {
  readonly ready: runtime.Ready;
  navigate(input: runtime.Navigate): Promise<runtime.Route>;
  back(): Promise<boolean>;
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
    if (reply.kind === "error") throw new RendererError(reply.body);
    return reply.body as Results[K];
  }

  const ready = await call("open", {
    contracts: [runtime.CONTRACT], appletId: session.bound.appletId, lifetime: session.bound.documentId,
    features: options.features ?? [], ...(options.route ? { route: options.route } : {}),
  });
  token = ready.session;
  return {
    ready,
    navigate: input => call("navigate", input),
    back: async () => (await call("back", {})).handled,
    async close() {
      if (closed || session.retired) return;
      const closing = call("close", {});
      closed = true;
      await closing;
    },
  };
}
