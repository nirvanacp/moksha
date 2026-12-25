/** How often to look whose page this is, and how often while it names nobody. */
const LOOK_MS = 1_000;
const ASK_MS = 250;

/** How long a page may name nobody, as while it draws itself again, before the account counts as gone. */
export const LOST_MS = 3_000;

/** What the host is told: another account is in the document, or it no longer names its account. */
export type AccountChange = "replaced" | "lost";

/** Who a press would act for: the document's account, nobody it names right now, or somebody else. */
export type Holder = "owner" | "away" | "other";

/**
 * Whose document this is. A person can sign out and in as somebody else without a new document, and
 * the module's feeds, their loads and its own memory then still hold the first account's rows. So
 * nothing more is sent once the account reader names somebody else, and the host loads the page
 * again. While the reader names nobody after it had named an account, sending waits. When that
 * lasts, or the reader says `false`, which means signed out, the host first ends what the account
 * had proven, and then the page goes on: its public feeds still work for somebody signed out.
 *
 * The account is looked at on a clock too, as a page can sign out without publishing anything.
 *
 * Rows that a page shows before its reader can name anybody belong to the first account it names.
 */
export interface Account {
  /** `read` runs the reader the host proves the account with. `changed` resolves once the host knows. */
  bind(read: (() => unknown) | undefined, changed: (change: AccountChange) => Promise<void>): void;
  /** Stops looking. The document may be bound again. */
  release(): void;
  /** Whether the document may send what it holds now. Otherwise `again` runs once that may have changed. */
  open(again?: () => void): boolean;
  holder(): Holder;
}

export function createAccount(): Account {
  let read: (() => unknown) | undefined;
  let changed: ((change: AccountChange) => Promise<void>) | undefined;
  let owner: string | undefined;
  let stale = false;
  let waiting: (() => void) | undefined;
  let clock: ReturnType<typeof setTimeout> | undefined;
  /** Since when nobody is named, and whether the host has heard of it. */
  let absent: { since: number; told: "no" | "telling" | "yes" } | undefined;

  /** The account's name, `false` when the page says that nobody is signed in, or null when it does not say. */
  function now(): string | false | null {
    try {
      const value = read!();
      return value === false ? false : typeof value === "string" && value.trim() !== "" ? value : null;
    } catch {
      return null;
    }
  }

  function look(ms: number) {
    clearTimeout(clock);
    clock = setTimeout(() => {
      const run = waiting;
      waiting = undefined;
      observe();
      look(absent && absent.told !== "yes" ? ASK_MS : LOOK_MS);
      run?.();
    }, ms);
  }

  /** Reads the account once and acts on what it says, so that nobody sees a sign-out that the host does not hear of. */
  function observe(): Holder {
    if (stale) return "other";
    if (!read) return "owner";
    const person = now();
    // A sign-out that was seen has to reach the host first, also when the same account is back sooner:
    // until then a grant given before it may still arrive, and a new proof would be ended with the old one.
    const telling = absent?.told === "telling" && person === owner;
    if (telling || typeof person !== "string" && owner !== undefined) {
      if (!absent) {
        absent = { since: Date.now(), told: "no" };
        look(ASK_MS);
      }
      const gone = absent;
      if (gone.told === "no" && (person === false || Date.now() - gone.since >= LOST_MS)) {
        gone.told = "telling";
        void changed?.("lost").then(() => { gone.told = "yes"; });
      }
      return "away";
    }
    absent = undefined;
    if (typeof person === "string" && owner !== undefined && person !== owner) {
      stale = true;
      void changed?.("replaced");
      return "other";
    }
    if (typeof person !== "string") return "away";
    owner = person;
    return "owner";
  }

  return {
    bind(reader, listener) {
      read = reader;
      changed = listener;
      absent = undefined;
      if (stale) void listener("replaced");
      else observe();
      if (reader && !stale) look(LOOK_MS);
    },
    release() {
      clearTimeout(clock);
      // It belongs to a feed that stops too, and would keep a feed of the next binding from waiting.
      waiting = undefined;
    },
    open(again) {
      observe();
      if (stale) return false;
      if (!absent || absent.told === "yes") return true;
      if (again) waiting ??= again;
      return false;
    },
    holder: observe,
  };
}
