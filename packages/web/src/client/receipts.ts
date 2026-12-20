import type { ActionLookup, ActionRecordParams, ActionReceipt as Receipt } from "@moksha/contracts";
import { debug } from "../debug.js";
import type { Session } from "./session.js";

export type Verdict = "confirm" | "reject" | "unknown";
type Decision = Omit<ActionRecordParams, "transition">;

/** Only a committed, newly granted decision may run. No automatic replay. */
export function createActions(session: Session) {
  let sequence = 0;
  const record = (decision: Decision, transition: "begin" | "consume" | Verdict) => {
    const pending = session.request<Receipt>("action.record", { ...decision, transition });
    if (!debug.on || transition === "consume") return pending;
    return pending.then(receipt => {
      if (receipt?.state) debug.add("receipt." + receipt.state);
      return receipt;
    });
  };
  return {
    async begin(scope: string, key: string, desired: boolean) {
      if (!session.bound.features?.actionJournal) throw new Error("Update Moksha to enable verified actions");
      const decision = { scope, key, desired, sequence: ++sequence, submission: crypto.randomUUID() };
      let grant: Receipt;
      try {
        grant = await record(decision, "begin");
      } catch (error) {
        // A reply may have been lost after commit. This caller has not run
        // any effects. Close only this submission, never reissue the grant.
        await record(decision, "reject").then(() => record(decision, "consume")).catch(() => {});
        throw error;
      }
      if (!grant.execute) throw new Error("Action was not granted");
      return {
        submission: decision.submission,
        async finish(verdict: Verdict) {
          const receipt = await record(decision, verdict).catch(async error => {
            // Only change a still-open grant. A terminal receipt is immutable.
            await record(decision, "unknown").catch(() => {});
            throw error;
          });
          return { state: receipt.state, consume: () => record(decision, "consume") };
        },
      };
    },
    /** One user decision. A receipt owns its exact submission even after a restart.
     * Scope and key are identifiers only. Never journal text, files or form values. */
    async perform<T>(scope: string, key: string, desired: boolean, owns: () => boolean,
      run: (submission: string) => Promise<T>, verdict: (result: T) => Verdict):
      Promise<{ value?: T; state: Verdict; checked?: () => Promise<void> }> {
      const review = (receipt: { consume(): Promise<unknown> }) => {
        let used = false;
        return async () => {
          if (used || !owns()) return;
          used = true;
          try { await receipt.consume(); } catch (error) { used = false; throw error; }
        };
      };
      if (!owns()) return { state: "reject" };
      const previous = await this.lookup(scope, key).catch(() => null);
      if (!previous || !owns()) return { state: "reject" };
      const pending = previous.find(item => item.state === "unknown" || item.state === "dispatching");
      if (pending) return { state: "unknown", checked: pending.state === "unknown" ? review(pending) : undefined };
      // An earlier terminal acknowledgement was lost. Show it before accepting
      // another one-time action, even if this tap contains different text.
      const old = previous.find(item => item.state === "confirmed" || item.state === "rejected");
      if (old) return { state: "unknown", checked: review(old) };
      const grant = await this.begin(scope, key, desired).catch(() => null);
      if (!grant) return { state: "reject" };
      let value: T | undefined;
      let state: Verdict = "reject";
      if (owns()) {
        state = "unknown";
        try {
          value = await run(grant.submission);
          if (owns()) state = verdict(value);
        } catch { /* The page may have acted. Never replay. */ }
      }
      const receipt = await grant.finish(state).catch(() => null);
      if (!receipt || !owns()) return { state: "unknown" };
      if (state === "unknown" || receipt.state === "unknown") return { state: "unknown", checked: review(receipt) };
      await receipt.consume().catch(() => {});
      return { state, value };
    },
    async lookup(scope: string, key: string) {
      const result = await session.request<ActionLookup>("action.record", { scope, key, transition: "lookup", desired: false, sequence: 1, submission: "lookup" });
      return result.receipts.map(item => ({
        ...item,
        consume: () => record({ scope, key, desired: item.desired, sequence: item.sequence, submission: item.submission }, "consume"),
      }));
    },
  };
}
