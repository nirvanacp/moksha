import { USER_ACTION_DEADLINE_MS, type DownloadSave, type FileHandle, type FilesPick, type FilesPicked, type ShareInput } from "@moksha/contracts";
import { optionalRequest, optionalVoid, type Unavailable } from "./session.js";
import type { Session } from "./session.js";

/** Where the applet UI shows picked files, for an `<img>` or `<video>` source: on its own origin. */
const PREVIEW_PATH = "/hacklet-files/";

/** A picked file with the URL the applet UI shows it at. */
export interface PickedFile extends FileHandle {
  /** Loads the file in the applet UI only, while it is held. */
  previewUrl: string;
}

/**
 * Picked files. They stay with Moksha: the applet holds ids, valid until released, until the
 * applet is retired or its window closes, or for 30 minutes. Never store an id.
 */
export interface Files {
  begin(input: { name: string; mime: string; size: number }): Promise<{ transferId: number } | Unavailable>;
  chunk(input: { transferId: number; seq: number; data: string }): Promise<void | Unavailable>;
  cancel(input: { transferId: number }): Promise<void | Unavailable>;
  save(input: { transferId: number }): Promise<{ saved: boolean } | Unavailable>;
  share(input: { transferId: number }): Promise<{ opened: true } | Unavailable>;
  /** Opens Android's picker; resolves with no files when the user cancels. Needs a fresh user activation. */
  pick(options?: FilesPick): Promise<PickedFile[]>;
  /** Lets go of picked files. */
  release(ids: ReadonlyArray<string>): Promise<void>;
}

export interface Downloads {
  /** Saves an https URL with the cookies of `context`, or a `data:` URL, to Downloads. Needs a fresh user activation. */
  save(input: DownloadSave): Promise<void>;
}

export interface Links {
  /** Opens a mailto, tel, sms, smsto, geo, intent or https URL in another app. Needs a fresh user activation. */
  openExternal(url: string): Promise<void>;
}

/**
 * A foreground touch, handled activation key or accessibility click allows one action within
 * 3 seconds. Use semantic controls. WebView may expose a generic clickable div as static text.
 * Hidden browser input never counts. Without activation the request rejects with `USER_ACTION_REQUIRED`.
 */
interface UserActions {
  readonly files: Files;
  readonly downloads: Downloads;
  /** Opens Android's share sheet. Needs a fresh user activation. */
  share(input: ShareInput): Promise<void>;
  readonly links: Links;
}

export function previewUrl(id: string): string {
  return location.origin + PREVIEW_PATH + id;
}

export function createUserActions(session: Session): UserActions {
  // The user may stay in a picker or a prompt, so these wait as long as the host does.
  const act = <T>(method: Parameters<Session["request"]>[0], params: unknown) =>
    session.request<T>(method, params, { timeoutMs: USER_ACTION_DEADLINE_MS });
  return {
    files: {
      begin: input => optionalRequest<{ transferId: number }>(session, "files.begin", input),
      chunk: input => optionalVoid(session, "files.chunk", input),
      cancel: input => optionalVoid(session, "files.cancel", input),
      save: input => optionalRequest<{ saved: boolean }>(session, "files.save", input, USER_ACTION_DEADLINE_MS),
      share: input => optionalRequest<{ opened: true }>(session, "files.share", input, USER_ACTION_DEADLINE_MS),
      async pick(options = {}) {
        const { files } = await act<FilesPicked>("files.pick", { ...options });
        return files.map(file => ({ ...file, previewUrl: previewUrl(file.id) }));
      },
      async release(ids) {
        if (ids.length) await session.request("files.release", { ids: [...ids] });
      },
    },
    downloads: {
      async save(input) {
        await act("downloads.save", { ...input });
      },
    },
    async share(input) {
      await act("share.open", { ...input });
    },
    links: {
      async openExternal(url) {
        await act("links.openExternal", { url });
      },
    },
  };
}
