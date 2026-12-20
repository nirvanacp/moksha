import { USER_ACTION_DEADLINE_MS } from "@moksha/contracts";
import { optionalRequest, type Session } from "./session.js";

export interface Binding { name: string; account: string; outbound: string }
export type Secrets = ReturnType<typeof createSecrets>;

export function createSecrets(session: Session) {
  return {
    set: (input: Binding & { origin?: string }) =>
      optionalRequest<{ status: "saved" | "cancelled" }>(session, "secrets.set", input, USER_ACTION_DEADLINE_MS),
    has: (input: Binding) => optionalRequest<{ present: boolean }>(session, "secrets.has", input),
    delete: (input: Binding) => optionalRequest<{ deleted: boolean }>(session, "secrets.delete", input),
  };
}
