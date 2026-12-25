/** How long to wait before asking again whose page this is, while it does not say. */
const ASK_MS = 250;

/** How long a page may name nobody, as while it draws itself again, before the account counts as gone. */
const LOST_MS = 5_000;

/** What the host is told: another account is in the document, or it has not named its account for a while. */
export type AccountChange = "replaced" | "lost";

/**
 * Whose document this is. A person can sign out and in as somebody else without a new document, and
 * the module's feeds, their loads and its own memory then still hold the first account's rows. So
 * nothing more is sent once the account reader names somebody else, and the host loads the page
 * again. While the reader names nobody after it had named an account, sending waits. When that
 * lasts, the host first ends what the account had proven, and then the page goes on: its public
 * feeds still work for somebody who has signed out.
 *
 * Rows that a page shows before its reader can name anybody belong to the first account it names.
 */
export interface Account {
  /** `read` runs the reader the host proves the account with. `changed` resolves once the host knows. */
  bind(read: (() => unknown) | undefined, changed: (change: AccountChange) => Promise<void>): void;
  /** Whether the document may send what it holds now. Otherwise `again` runs once that may have changed. */
  open(again?: () => void): boolean;
}

export function createAccount(): Account {
  let read: (() => unknown) | undefined;
  let changed: ((change: AccountChange) => Promise<void>) | undefined;
  let owner: string | undefined;
  let stale = false;
  let waiting: (() => void) | undefined;
  /** Since when nobody is named, and whether the host has heard of it. */
  let absent: { since: number; told: "no" | "telling" | "yes" } | undefined;

  function now(): string | null {
    try {
      const value = read!();
      return typeof value === "string" && value.trim() !== "" ? value : null;
    } catch {
      return null;
    }
  }

  function open(again?: () => void): boolean {
    if (stale) return false;
    if (!read) return true;
    const person = now();
    if (person === null && owner !== undefined) {
      const gone = absent ??= { since: Date.now(), told: "no" };
      if (gone.told === "yes") return true;
      if (gone.told === "no" && Date.now() - gone.since >= LOST_MS) {
        gone.told = "telling";
        void changed?.("lost").then(() => { gone.told = "yes"; });
      }
      if (again && !waiting) {
        waiting = again;
        setTimeout(() => {
          const run = waiting;
          waiting = undefined;
          run?.();
        }, ASK_MS);
      }
      return false;
    }
    absent = undefined;
    if (person !== null && owner !== undefined && person !== owner) {
      stale = true;
      void changed?.("replaced");
      return false;
    }
    owner ??= person ?? undefined;
    return true;
  }

  return {
    bind(reader, listener) {
      read = reader;
      changed = listener;
      absent = undefined;
      if (stale) void listener("replaced");
      else open();
    },
    open,
  };
}
