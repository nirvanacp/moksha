import type { runtime } from "@moksha/contracts";

export class RendererError extends Error {
  constructor(readonly fault: runtime.Fault) {
    super(fault.code);
    this.name = "RendererError";
  }
}

export interface RendererWatch {
  refresh(): Promise<runtime.Revision>;
  setVisibleRange(range: runtime.Bounds): Promise<void>;
  close(): Promise<void>;
}

type Feature = Exclude<Operation, "open" | "observe" | "unsubscribe" | "acknowledge" | "setVisibleRange" | "refresh" | "close">;
type EventFrame = Extract<runtime.Frame, { kind: "event" }>;
export type Signals = { [F in EventFrame as F["operation"]]: F["body"] };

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
export type Operation = Request["operation"];
export type Inputs = { [F in Request as F["operation"]]: F["body"] };
export type Results = { [F in Reply as F["operation"]]: F["body"] };
