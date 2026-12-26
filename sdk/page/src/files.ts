import { PageError } from "./errors.js";

/**
 * Receives picked files the shell posts to this page for `attachFiles`. The bytes come straight
 * from the shell through the page's bridge, never through the host: per file, a header
 * `{"type":"moksha.file", token, index, name, mime, size, parts?, chunks?}` and then either `parts`
 * `ArrayBuffer` messages (one when left out) or `chunks` messages `{"type":"moksha.fileChunk", token, index, seq, data}`
 * of base64 text; the transfer ends with `{"type":"moksha.filesEnd", token}`, or with
 * `{"type":"moksha.filesCancel", token}` when it broke off. The shell answers
 * `page.files` only after the end message, so the finished transfer is here when it resolves.
 */
export interface FileReceiver {
  /** The bridge's `message` listener. */
  handle(event: { data: unknown }): void;
  /** The files of the last finished transfer, once; `FILE_UNAVAILABLE` unless there are `count` of them. */
  take(count: number): File[];
  /** Forgets every file and part, for a transfer nobody waits for any more. */
  clear(): void;
}

/** A transfer message starts with this text, so other listeners can skip it without parsing. */
export const FILE_MESSAGE_PREFIX = '{"type":"moksha.file';

interface Header {
  token: number;
  index: number;
  name: string;
  mime: string;
  size: number;
  parts?: number;
  chunks?: number;
}

export function createFileReceiver(): FileReceiver {
  let token: number | null = null;
  let files: File[] = [];
  let header: Header | null = null;
  let chunks: string[] = [];
  let parts: ArrayBuffer[] = [];
  let finished: File[] | null = null;

  const add = (body: BlobPart[]) => {
    if (!header) return;
    files[header.index] = new File(body, header.name, { type: header.mime });
    header = null;
    chunks = [];
    parts = [];
  };

  const clear = () => {
    token = null;
    files = [];
    header = null;
    chunks = [];
    parts = [];
    finished = null;
  };

  return {
    clear,
    handle(event) {
      const data = event.data;
      if (data instanceof ArrayBuffer) {
        if (!header || header.chunks !== undefined) return;
        parts.push(data);
        if (parts.length === (header.parts ?? 1)) add(parts);
        return;
      }
      if (typeof data !== "string" || !data.startsWith(FILE_MESSAGE_PREFIX)) return;
      let message: any;
      try { message = JSON.parse(data); } catch { return; }
      if (typeof message?.token !== "number") return;
      if (message.type === "moksha.filesCancel") {
        if (message.token === token) clear();
        return;
      }
      if (message.token !== token) {
        clear();
        token = message.token;
      }
      switch (message.type) {
        case "moksha.file":
          header = message as Header;
          parts = [];
          if (header.chunks === 0 || header.parts === 0) add([]);
          break;
        case "moksha.fileChunk":
          if (!header || message.index !== header.index || typeof message.data !== "string") return;
          chunks[message.seq] = message.data;
          if (chunks.filter(chunk => chunk !== undefined).length === header.chunks) add(chunks.map(decode));
          break;
        case "moksha.filesEnd":
          finished = files;
          token = null;
          files = [];
          break;
      }
    },
    take(count) {
      const done = finished;
      finished = null;
      if (!done || done.length !== count || done.some(file => file === undefined)) {
        throw new PageError("FILE_UNAVAILABLE", "The picked files did not reach the page");
      }
      return done;
    },
  };
}

function decode(base64: string): Uint8Array<ArrayBuffer> {
  const text = atob(base64);
  const bytes = new Uint8Array(text.length);
  for (let i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i);
  return bytes;
}
