import { USER_ACTION_DEADLINE_MS } from "@moksha/contracts";
import { optionalRequest, optionalVoid, type Session } from "./session.js";

export interface OutboundInput {
  id: string; account: string; path: string; method: "GET" | "POST"; body?: string;
  contentType?: "application/json" | "text/plain";
  accept?: "application/json" | "text/plain" | "text/event-stream";
}
export type OutboundReason = "unavailable" | "not-confirmed" | "refused-destination" | "too-large" | "timeout" | "cancelled" | "network" | "http";

export function createOutbound(session: Session) {
  return {
    confirmOrigin: (input: { id: string; account: string; origin: string }) =>
      optionalRequest<{ status: "saved" | "cancelled" }>(session, "outbound.confirmOrigin", input, USER_ACTION_DEADLINE_MS),
    request: (input: OutboundInput) => optionalRequest<{ requestId: number }>(session, "outbound.request", input),
    cancel: (input: { requestId: number }) => optionalVoid(session, "outbound.cancel", input),
    onChunk: (fn: (e: { requestId: number; seq: number; data: string }) => void) => session.on("outbound.chunk", fn),
    onDone: (fn: (e: { requestId: number; status: number }) => void) => session.on("outbound.done", fn),
    onError: (fn: (e: { requestId: number; reason: OutboundReason; status?: number }) => void) => session.on("outbound.error", fn),
  };
}
