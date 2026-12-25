import type { PageModule } from "./module.js";

/** How long to wait before asking again whose page this is, while it does not say. */
const ASK_MS = 250;

/**
 * Whose document this is. A person can sign out and in as somebody else without a new document, and
 * the module's feeds, their loads and its own memory then still hold the first account's rows. So
 * nothing more is sent once the account reader names somebody else, and the host loads the page
 * again. While the reader names nobody after it had named an account, sending waits.
 *
 * Rows that a page shows before its reader can name anybody belong to the first account it names.
 */
export interface Account {
  /** The host's name of the account reader, known once the document is bound. `replaced` runs when somebody else is found. */
  bind(reader: string | undefined, replaced: () => void): void;
  /** Whether the document may send what it holds now. Otherwise `again` runs once that may have changed. */
  open(again?: () => void): boolean;
}

export function createAccount(module?: PageModule): Account {
  let read: (() => unknown) | undefined;
  let owner: string | undefined;
  let replaced: (() => void) | undefined;
  let stale = false;
  let waiting: (() => void) | undefined;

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
    if (person !== null && owner !== undefined && person !== owner) {
      stale = true;
      replaced?.();
      return false;
    }
    owner = person ?? undefined;
    return true;
  }

  return {
    bind(name, listener) {
      const reader = name === undefined ? undefined : module?.readers?.[name];
      read = reader?.kind === "value" ? () => reader.read(document) : undefined;
      replaced = listener;
      if (stale) listener();
      else open();
    },
    open,
  };
}
