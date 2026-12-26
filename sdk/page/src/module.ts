import type { Evidence, Step } from "@moksha/contracts";

/**
 * Page modules: applet code that runs in the website page next to the page agent. A module names
 * readers (what a watch or a `read` can ask for with `{ reader }`) and commands (what `invoke`
 * runs). Nothing here touches the DOM when imported, so tooling can import a module in Node.
 */

interface ReaderOptions {
  /** Selectors of nodes outside the root that `read` also depends on; a change inside them reads again. */
  dependsOn?: string[];
  /** Listen to `input` and `change` inside the root and read again on them. */
  fields?: boolean;
  /** Read again when an element of the reader changes size. */
  measure?: boolean;
}

export interface ListOptions<T = unknown> extends ReaderOptions {
  /** Selector of the element that contains the items. */
  root: string;
  /** Selector of the items, matched inside `root`. */
  items: string;
  /** A non-empty string unique within the list. */
  key: (item: Element) => string;
  /** Pure and synchronous: reads only the item, its descendants and its `extent`, and returns JSON. */
  read: (item: Element, args?: unknown) => T;
  /** Nodes besides the item that `read` touches, such as a sibling row. */
  extent?: (item: Element) => (Node | null | undefined)[];
  /** Selector of the "more" link; while it is present the list is not complete. */
  more?: string;
  /** Items leaving the DOM stay in the list for the current view, marked `present: false`. */
  virtualized?: boolean;
}

export interface OneOptions<T = unknown> extends ReaderOptions {
  /** Selector of the element the record is read from. No match reads `null`. */
  root: string;
  /** Pure and synchronous: reads only the root and its descendants, and returns JSON. */
  read: (root: Element, args?: unknown) => T;
}

export interface ValueOptions extends ReaderOptions {
  /** The value is read again when the document changes under this element (default the whole document). */
  root?: string;
}

export type ListReader<T = unknown> = ListOptions<T> & { kind: "list" };
export type OneReader<T = unknown> = OneOptions<T> & { kind: "one" };
export type ValueReader<T = unknown> = ValueOptions & { kind: "value"; read: (doc: Document, args?: unknown) => T };
export interface FeedOptions {
  /** `list` (default): keyed records in order, set with `publish`. `value`: any JSON value, set with `set`. */
  shape?: "list" | "value";
  /**
   * The feed holds one state per entity key, such as one thread per post id: the module writes
   * `page.feed(name, key)` and a watch reads `{ reader: name, key }`. The page keeps the
   * `FEED_KEYS_MAX` keys written or read last.
   */
  keyed?: boolean;
  /**
   * The applet's watches of this feed open with `persist`, so Moksha replays its last copy, marked
   * stale, before the page publishes. A declaration for the applet's data layer and tools; the page
   * itself keeps no copy.
   */
  persist?: boolean;
  /** List shape: the most records the feed keeps (default `FEED_RECORDS_MAX`, 150). */
  max?: number;
  /** Keyed feeds only: fetches an entity when a watch wants it. See `FeedLoad`. */
  load?: FeedLoad;
}

/**
 * Fills one entity of a keyed feed. Runs when the first watch of `key` opens, and again when one
 * opens after the last closed, even if the entity was published before. `signal` aborts when the
 * last watch closes or the page stops; pass it to `fetch`. After that, writes to `feed` are
 * ignored. A throw or a rejection before the first publish is the error its watches report, as
 * `SERVICE_FAILURE` unless the error's `code` is one of Moksha's; a later one is logged and the
 * published state stays. The key comes from the applet: check it
 * before building a URL from it.
 */
export type FeedLoad = (key: string, signal: AbortSignal, feed: FeedHandle) => void | Promise<void>;

/**
 * A reader the module feeds itself, from `start`, instead of reading the DOM: a watch on it
 * emits what the module last published, and loads until the first `publish` or `set`.
 */
export type FeedReader = FeedOptions & { kind: "feed" };
export type Reader = ListReader<any> | OneReader<any> | ValueReader<any> | FeedReader;

/** What a command receives. `element` is the element of the call's `target`, or null without one. */
export interface CommandContext<A = any> {
  document: Document;
  url: string;
  element: Element | null;
  args: A;
}

/** Steps a command asks the agent to run, with the same rules as the `run` operation. */
export interface CommandSteps {
  /** Recheck account and target after asynchronous preparation, before each effect. */
  guard?: (element: Element | null, completed: number) => boolean;
  steps: Step[];
  /** Evidence that the steps took effect; in a module it may be a function of the document. */
  until?: Evidence | ((doc: Document) => boolean);
  navigates?: boolean;
  deadlineMs?: number;
}

/**
 * Synchronous and without side effects of its own: returns a JSON value, `{ satisfied: true }`
 * when the wanted state already holds, or steps for the agent to run.
 */
export type Command<A = any> = (context: CommandContext<A>, args: A) => unknown;

/**
 * Runs in the page at once, outside the input queue: play, pause, seek or read the position of the
 * site's own player. It returns JSON, or a promise of it. It must not act for the account, because
 * the host checks no account before it. Use a command for that.
 */
export type Control<A = any> = (args: A, document: Document) => unknown;

/** One record of a list feed: a non-empty key unique within the list, and its JSON value. */
export interface PageRecordInput {
  key: string;
  value: unknown;
}

export interface PublishOptions {
  /** The producer omitted part of the list before publication. */
  truncated?: boolean;
  /** False while the website has more records to load below; absent leaves it unknown (on a merge, unchanged). */
  complete?: boolean;
  /**
   * True (default): `records` become the whole ordered list. False: a merge, where a record whose
   * key the list has replaces it in place and the others are appended in the given order.
   */
  replace?: boolean;
}

/** What `start` writes a feed reader with. A feed keeps its state for the document's life, open watch or not. */
export interface FeedHandle {
  /**
   * List shape: sets the ordered list (see `replace`). Watches receive the difference from what
   * they last sent. A record whose JSON is larger than 48,000 bytes (`FEED_RECORD_BYTES_MAX`) is
   * dropped, with a console warning, since the host could not send it in one patch. Past the
   * feed's `max` records or `FEED_PUBLISH_BYTES_MAX` bytes of JSON, records are dropped from the
   * end, or from the start after a merge, which appends. Throws on a value feed, a key that is not
   * a non-empty string, a repeated key, or a value that is not JSON data.
   */
  publish(records: PageRecordInput[], options?: PublishOptions): void;
  /** Value shape: replaces the value (any JSON up to `FEED_PUBLISH_BYTES_MAX` bytes). Throws on a list feed or a larger value. */
  set(value: unknown): void;
}

/** The resource types `net.block` can cancel. */
export type BlockType = "image" | "media" | "font";

/** What `net.block` cancels. Each call replaces the previous rule; `{}` stops blocking. */
export interface BlockRule {
  types?: BlockType[];
  /**
   * Whole-URL patterns with `*` wildcards, independent of resource type. WebView throws a
   * RangeError above 64 patterns, 512 characters per pattern or 8 wildcards per pattern.
   */
  urls?: string[];
}

/**
 * A response of the page's own, copied as it arrived. `body` is the text, decoded as UTF-8; a
 * response without a body, such as a 204, has `body: ""`. An XMLHttpRequest response read as an
 * `arraybuffer` or a `blob` is copied only when its content type is text, JSON, JavaScript, XML
 * or a form. Every handler gets its own copy of the object, on every engine.
 */
export interface NetResponse {
  /** Opt-in target evidence. Never log or publish the request. */
  requestBody?: string;
  /** Wall-clock milliseconds at send, when available on this engine. */
  sentAt?: number;
  url: string;
  method: string;
  status: number;
  body: string;
}

/** What one of the page's own WebSockets did. `url` has no query. `data` comes with a message only. */
export interface SocketEvent {
  url: string;
  event: "open" | "message" | "close";
  data?: string | ArrayBuffer;
}

/** What `start` receives. */
export interface PageRuntime {
  net: {
    /**
     * Copies the document's fetch and XMLHttpRequest replies whose final URL contains a
     * nonempty substring in `patterns`. Skips bodies over 4 MiB. Request text is opt-in
     * and can be absent even when requested. Returns an unsubscribe. No-op without support.
     */
    tap(patterns: string[], handler: (response: NetResponse) => void, options?: { requestBody?: boolean }): () => void;
    /**
     * A passive copy of what the page's own WebSockets receive, in order for each socket, for those
     * whose address without its query contains one of `patterns`. What the page sends is never given.
     * A socket can drop and come back, and what was sent meanwhile is lost: read the list again after
     * a second `open`. Messages over 4 MiB are dropped. While reading a blob, each socket
     * queues at most 1,024 messages and 16 MiB. Refresh after gaps. Returns an unsubscribe. Does nothing on
     * engines without support, GeckoView among them, so keep another way to refresh.
     */
    tapSocket(patterns: string[], handler: (event: SocketEvent) => void): () => void;
    /**
     * Replaces this document's rule for hidden-page resources. Showing the website suspends
     * blocking. Pass `{}` to clear the rule. No-op without support. While `media` is blocked and the
     * website hidden, the page's own `fetch` for a film learns of it up to ten seconds late, so that a
     * player which asks again at once can rest.
     */
    block(rule: BlockRule): void;
    /** @deprecated The types alone; use `block({ types })`. */
    block(types: BlockType[]): void;
    /** Pause audio and video while covered. Lifting the hold never starts playback. */
    holdMedia(on: boolean): void;
    supported: boolean;
  };
  /**
   * The handle of a reader made with `feed()`; for a keyed feed, of its entity `key`. Throws for
   * any other name, a keyed feed without a key, or a key on a feed that is not keyed.
   */
  feed(name: string, key?: string): FeedHandle;
  document: Document;
  location: Location;
  /**
   * Calls `handler` with the document once it is parsed (`DOMContentLoaded`, or at once when it
   * already is) and again after each same-document navigation, once the page's DOM has settled.
   * For modules that read records from the document a server rendered. Returns an unsubscribe.
   */
  onDocument(handler: (doc: Document) => void): () => void;
}

export interface PageModuleDefinition {
  readers?: { [name: string]: Reader };
  commands?: { [name: string]: Command };
  /** Local playback and presentation calls, by name. */
  controls?: { [name: string]: Control };
  /** Reject missing or mismatched arguments before a page command can prepare effects. */
  allowCommand?: (document: Document, name: string, args: unknown) => boolean;
  /** Runs once when the agent starts in a page, before any watch opens. */
  start?: (page: PageRuntime) => void;
}

export type PageModule = PageModuleDefinition & { kind: "page-module" };

const NAME = /^[A-Za-z][A-Za-z0-9_.-]{0,63}$/;

export function list<T>(options: ListOptions<T>): ListReader<T> {
  return { ...options, kind: "list" };
}

export function one<T>(options: OneOptions<T>): OneReader<T> {
  return { ...options, kind: "one" };
}

/** A reader that returns any JSON value from a function of the document and the read's `args`. */
export function value<T>(read: (doc: Document, args?: unknown) => T, options: ValueOptions = {}): ValueReader<T> {
  return { ...options, read, kind: "value" };
}

/** The most records a list feed keeps when it names no `max`. */
export const FEED_RECORDS_MAX = 150;
/** The largest JSON of one `publish` or `set`, in UTF-8 bytes. */
export const FEED_PUBLISH_BYTES_MAX = 200_000;
/** The largest JSON of one published record, in UTF-8 bytes; a larger one is dropped. */
export const FEED_RECORD_BYTES_MAX = 48_000;
/** The entity keys a keyed feed keeps, the ones written or read last. */
export const FEED_KEYS_MAX = 50;
/** A tapped response body larger than this many bytes is dropped, with a debug log line. */
export const NET_BODY_MAX = 4 * 1024 * 1024;

/** A reader fed by the module's `start` rather than read from the DOM. */
export function feed(options: FeedOptions = {}): FeedReader {
  return { ...options, kind: "feed" };
}

/** Checks the module's shape and returns it marked as a page module. Throws an Error naming the first bad field. */
export function definePageModule(definition: PageModuleDefinition): PageModule {
  const fail = (path: string, message: string): never => { throw new Error(`Page module ${path} ${message}`); };
  const selector = (value: unknown, path: string) => {
    if (typeof value !== "string" || value.trim() === "") fail(path, "must be a CSS selector");
  };
  const optionalFunction = (value: unknown, path: string) => {
    if (value !== undefined && typeof value !== "function") fail(path, "must be a function");
  };
  const names = (value: unknown, path: string) => {
    if (value === undefined) return {};
    if (!isObject(value)) fail(path, "must be an object");
    for (const name of Object.keys(value as object)) {
      if (!NAME.test(name)) fail(`${path}.${name}`, "is not a valid name (a letter, then up to 63 letters, digits, _ . or -)");
    }
    return value as { [name: string]: any };
  };

  if (!isObject(definition)) fail("definition", "must be an object");
  for (const [name, reader] of Object.entries(names(definition.readers, "readers"))) {
    const at = `readers.${name}`;
    if (!isObject(reader) || !["list", "one", "value", "feed"].includes(reader.kind)) fail(at, "must be made with list(), one(), value() or feed()");
    if (reader.kind === "feed") {
      if (reader.shape !== undefined && reader.shape !== "list" && reader.shape !== "value") fail(`${at}.shape`, 'must be "list" or "value"');
      if (reader.keyed !== undefined && typeof reader.keyed !== "boolean") fail(`${at}.keyed`, "must be a boolean");
      if (reader.persist !== undefined && typeof reader.persist !== "boolean") fail(`${at}.persist`, "must be a boolean");
      if (reader.load !== undefined) {
        if (typeof reader.load !== "function") fail(`${at}.load`, "must be a function");
        if (reader.keyed !== true) fail(`${at}.load`, "applies to a keyed feed only");
      }
      if (reader.max !== undefined) {
        if (reader.shape === "value") fail(`${at}.max`, "applies to a list feed only");
        if (!Number.isInteger(reader.max) || reader.max < 1) fail(`${at}.max`, "must be a positive integer");
      }
      continue;
    }
    if (typeof reader.read !== "function") fail(`${at}.read`, "must be a function");
    if (reader.kind !== "value" || reader.root !== undefined) selector(reader.root, `${at}.root`);
    if (reader.dependsOn !== undefined) {
      if (!Array.isArray(reader.dependsOn)) fail(`${at}.dependsOn`, "must be an array of selectors");
      reader.dependsOn.forEach((value: unknown, i: number) => selector(value, `${at}.dependsOn.${i}`));
    }
    if (reader.kind === "list") {
      selector(reader.items, `${at}.items`);
      if (typeof reader.key !== "function") fail(`${at}.key`, "must be a function");
      optionalFunction(reader.extent, `${at}.extent`);
      if (reader.more !== undefined) selector(reader.more, `${at}.more`);
    }
  }
  for (const [name, command] of Object.entries(names(definition.commands, "commands"))) {
    if (typeof command !== "function") fail(`commands.${name}`, "must be a function");
  }
  for (const [name, control] of Object.entries(names(definition.controls, "controls"))) {
    if (typeof control !== "function") fail(`controls.${name}`, "must be a function");
  }
  optionalFunction(definition.allowCommand, "allowCommand");
  optionalFunction(definition.start, "start");
  return { ...definition, kind: "page-module" };
}

function isObject(value: unknown): value is { [key: string]: any } {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
