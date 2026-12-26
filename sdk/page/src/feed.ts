import { isErrorCode, type ErrorBody } from "@moksha/contracts";
import { debug } from "./debug.js";
import { errorBody, messageOf } from "./errors.js";
import type { PageRecord } from "./engine/diff.js";
import {
  FEED_KEYS_MAX,
  FEED_PUBLISH_BYTES_MAX,
  FEED_RECORD_BYTES_MAX,
  FEED_RECORDS_MAX,
  NET_BODY_MAX,
  type BlockRule,
  type FeedHandle,
  type FeedLoad,
  type NetResponse,
  type SocketEvent,
  type PageModule,
  type PageRecordInput,
  type PageRuntime,
} from "./module.js";

/**
 * Feeds: readers a page module writes from its `start` hook instead of reading the DOM, such as
 * records parsed from the website's own network responses. A feed keeps its last state for the
 * life of the document, with or without an open watch, and across same-document navigations;
 * a watch on it emits that state. A keyed feed keeps one such state per entity key.
 */

/** What a feed holds. `published` stays false until the first `publish` or `set`. */
export interface FeedState {
  shape: "list" | "value";
  published: boolean;
  records: PageRecord[];
  value: unknown;
  complete?: boolean;
  /** The last publish had more records than the feed keeps. */
  truncated?: boolean;
  /** Set while unpublished when the module's `start` failed: a watch reports it instead of loading. */
  failed?: ErrorBody;
}

interface FeedDefinition {
  shape: "list" | "value";
  keyed: boolean;
  max: number;
  load?: FeedLoad;
}

export interface Feeds {
  /** The feed reader `name`'s definition, or undefined when the module has none. */
  definition(name: string): { shape: "list" | "value"; keyed: boolean } | undefined;
  /**
   * The state of the feed `name`, of its entity `key` for a keyed feed; a key not seen yet starts
   * unpublished. Undefined when the module has no such feed or the key does not fit it.
   */
  get(name: string, key?: string): FeedState | undefined;
  /** The handle `start` writes the feed `name` (entity `key`) with. */
  handle(name: string, key?: string): FeedHandle;
  /**
   * Starts the feed's `load` for the entity `key`. Returns the function that aborts it, or
   * undefined when the feed has no `load` or the module's `start` failed.
   */
  load(name: string, key: string): (() => void) | undefined;
  /** Calls `listener` with the feed's id (`feedId`) after it changes. Returns an unsubscribe. */
  listen(listener: (id: string) => void): () => void;
  /**
   * The module's `start` threw: every feed not yet published, and every keyed entity seen later,
   * fails with this error, so its watches report it instead of loading forever. A later publish
   * or set still fills the feed.
   */
  fail(error: unknown): void;
}

/** One feed state's id: the name, and the entity key of a keyed feed. */
export function feedId(name: string, key?: string): string {
  return key === undefined ? name : `${name}\n${key}`;
}

export function createFeeds(module?: PageModule): Feeds {
  const definitions = new Map<string, FeedDefinition>();
  const states = new Map<string, FeedState>();
  /** A keyed feed's entity states, least recently used first. */
  const entities = new Map<string, Map<string, FeedState>>();
  for (const [name, reader] of Object.entries(module?.readers ?? {})) {
    if (reader.kind !== "feed") continue;
    const shape = reader.shape ?? "list";
    definitions.set(name, { shape, keyed: reader.keyed === true, max: reader.max ?? FEED_RECORDS_MAX, load: reader.load });
    if (reader.keyed) entities.set(name, new Map());
    else states.set(name, empty(shape));
  }
  const listeners = new Set<(id: string) => void>();
  const changed = (id: string) => { for (const listener of [...listeners]) listener(id); };
  let failure: ErrorBody | undefined;
  const fresh = (shape: "list" | "value"): FeedState => failure ? { ...empty(shape), failed: failure } : empty(shape);

  /** The state, or why there is none. Using a keyed entity makes it the most recent one. */
  function lookup(name: string, key: string | undefined): FeedState | string {
    const definition = definitions.get(name);
    if (!definition) return `The page module has no feed reader ${name}`;
    if (!definition.keyed) return key === undefined ? states.get(name)! : `The feed ${name} is not keyed; it takes no key`;
    if (typeof key !== "string" || key === "") return `The keyed feed ${name} needs a non-empty string key`;
    const keyed = entities.get(name)!;
    let state = keyed.get(key);
    if (state) keyed.delete(key);
    else state = fresh(definition.shape);
    keyed.set(key, state);
    while (keyed.size > FEED_KEYS_MAX) keyed.delete(keyed.keys().next().value!);
    return state;
  }

  function handle(name: string, key?: string): FeedHandle {
    const found = lookup(name, key);
    if (typeof found === "string") throw new Error(found);
    const { shape, max } = definitions.get(name)!;
    const id = feedId(name, key);
    // A key can hold what the person typed, so errors and warnings name the feed alone.
    const label = name;
    // The entity's current state: after an eviction, a write starts a new one.
    const state = () => lookup(name, key) as FeedState;
    return {
      publish(records, options) {
        if (shape !== "list") throw new Error(`The feed ${label} holds a value; use set`);
        const current = state();
        const replace = options?.replace !== false;
        // Values belong to the caller and can change between publishes.
        const sizes = new Map<PageRecord, number | null>();
        const incoming = withoutLarge(label, toRecords(label, records), sizes);
        const merged = replace ? incoming : merge(current.records, incoming);
        const kept = trim(label, merged, max, replace ? "end" : "start", sizes);
        current.records = kept;
        current.truncated = options?.truncated === true || kept.length < merged.length || incoming.length < records.length || (!replace && current.truncated === true);
        current.failed = undefined;
        if (typeof options?.complete === "boolean") current.complete = options.complete;
        else if (replace) current.complete = undefined;
        current.published = true;
        changed(id);
      },
      set(value) {
        if (shape !== "value") throw new Error(`The feed ${label} holds a list; use publish`);
        const next = value === undefined ? null : value;
        const size = jsonBytes(next);
        if (size === null) throw new Error(`The value of the feed ${label} is not JSON data`);
        if (size > FEED_PUBLISH_BYTES_MAX) throw new Error(`The value of the feed ${label} is larger than ${FEED_PUBLISH_BYTES_MAX} bytes`);
        const current = state();
        current.value = next;
        current.failed = undefined;
        current.published = true;
        changed(id);
      },
    };
  }

  return {
    definition(name) {
      const definition = definitions.get(name);
      return definition && { shape: definition.shape, keyed: definition.keyed };
    },
    get(name, key) {
      const found = lookup(name, key);
      return typeof found === "string" ? undefined : found;
    },
    handle,
    load(name, key) {
      const run = definitions.get(name)?.load;
      if (!run || failure) return undefined;
      const abort = new AbortController();
      const { signal } = abort;
      const target = handle(name, key);
      const feed: FeedHandle = {
        publish(records, options) { if (!signal.aborted) target.publish(records, options); },
        set(value) { if (!signal.aborted) target.set(value); },
      };
      const failed = (error: unknown) => {
        if (signal.aborted) return;
        // A plain fetch error or an aborted request has no code of ours. Its message can quote the page or what the
        // person typed, so only the kind of error is told. An error with one of our codes was worded by the module.
        const code = (error as { code?: unknown })?.code;
        const known = isErrorCode(code);
        console.error(`Moksha: the load of the feed ${name} failed (${known ? code : kindOf(error)})`);
        const state = lookup(name, key) as FeedState;
        if (state.published) return;
        state.failed = known ? { code, message: messageOf(error) } : { code: "SERVICE_FAILURE", message: `The feed ${name} could not load` };
        changed(feedId(name, key));
      };
      try {
        Promise.resolve(run(key, signal, feed)).catch(failed);
      } catch (error) {
        failed(error);
      }
      return () => {
        abort.abort();
        // The next watch loads again instead of starting with this attempt's error.
        const state = entities.get(name)?.get(key);
        if (state && !state.published) state.failed = undefined;
      };
    },
    listen(listener) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
    fail(error) {
      failure = { code: errorBody(error).code, message: `The page module's start failed: ${messageOf(error)}` };
      for (const [name, state] of states) {
        if (state.published) continue;
        state.failed = failure;
        changed(feedId(name));
      }
      for (const [name, keyed] of entities) {
        for (const [key, state] of keyed) {
          if (state.published) continue;
          state.failed = failure;
          changed(feedId(name, key));
        }
      }
    },
  };
}

function empty(shape: "list" | "value"): FeedState {
  return { shape, published: false, records: [], value: null };
}

/** The kind of an error, without its words. */
const kindOf = (error: unknown): string => error instanceof Error ? error.name : typeof error;

/**
 * The records a watch keeps, `{ key, data }`, checked. Always new record objects: the watch's diff
 * compares their JSON with what it sent, so a value the module changed in place is still seen.
 */
function toRecords(label: string, input: PageRecordInput[]): PageRecord[] {
  if (!Array.isArray(input)) throw new Error(`The feed ${label} takes an array of { key, value } records`);
  const seen = new Set<string>();
  return input.map((record, index) => {
    const key = record?.key;
    if (typeof key !== "string" || key === "") throw new Error(`A record of the feed ${label} needs a non-empty string key`);
    if (seen.has(key)) throw new Error(`The feed ${label} has the key of record ${index} twice`);
    seen.add(key);
    return { key, data: record.value === undefined ? null : record.value };
  });
}

/** The records whose JSON fits `FEED_RECORD_BYTES_MAX`; one warning says where the dropped ones stood. */
function withoutLarge(label: string, records: PageRecord[], sizes: Map<PageRecord, number | null>): PageRecord[] {
  const large: number[] = [];
  const kept = records.filter((record, index) => {
    const size = jsonBytes(record);
    sizes.set(record, size);
    if (size === null || size <= FEED_RECORD_BYTES_MAX) return true;
    large.push(index);
    return false;
  });
  if (large.length) console.warn(`Moksha: the feed ${label} dropped ${large.length} records larger than ${FEED_RECORD_BYTES_MAX} bytes, at ${large.join(", ")}`);
  return kept;
}

/** A merge: known keys are replaced in place, new ones appended in their order. */
function merge(current: PageRecord[], incoming: PageRecord[]): PageRecord[] {
  const byKey = new Map(incoming.map(record => [record.key, record]));
  const result = current.map(record => {
    const next = byKey.get(record.key);
    if (!next) return record;
    byKey.delete(record.key);
    return next;
  });
  for (const record of byKey.values()) result.push(record);
  return result;
}

/** The records within `max` and `FEED_PUBLISH_BYTES_MAX`, dropped from `from`. Throws on data that is not JSON. */
function trim(label: string, records: PageRecord[], max: number, from: "start" | "end", incoming: Map<PageRecord, number | null>): PageRecord[] {
  let kept = records.length > max ? (from === "end" ? records.slice(0, max) : records.slice(records.length - max)) : records;
  const sizes = kept.map(record => {
    const measured = incoming.get(record);
    const size = measured === undefined ? jsonBytes(record) : measured;
    if (size === null) throw new Error(`A record of the feed ${label} is not JSON data`);
    return size + 1;
  });
  let total = sizes.reduce((sum, size) => sum + size, 2);
  let start = 0;
  let end = kept.length;
  while (total > FEED_PUBLISH_BYTES_MAX && end > start) total -= from === "end" ? sizes[--end] : sizes[start++];
  if (start > 0 || end < kept.length) kept = kept.slice(start, end);
  if (kept.length < records.length && debug.on) debug.add("feed.trim", { records: records.length, kept: kept.length });
  return kept;
}

const encoder = new TextEncoder();

/** The UTF-8 size of the value as JSON; null when it is not JSON data (a BigInt, a cycle). */
function jsonBytes(value: unknown): number | null {
  try {
    const text = JSON.stringify(value);
    return text === undefined ? null : encoder.encode(text).length;
  } catch {
    return null;
  }
}

/** The page's own network, as the engine's bridge offers it (`window.__mokshaNet`). */
interface NativeNet {
  tap(patterns: string[], handler: (response: unknown) => void, options?: { requestBody?: boolean }): () => void;
  tapSocket?(patterns: string[], handler: (event: SocketEvent) => void): () => void;
  block(rule: { types: string[]; urls: string[] }): void;
  holdMedia?(on: boolean): void;
}

const BLOCKABLE = new Set(["image", "media", "font"]);

// A parser exception can quote private response text. Keep delivery synchronous and
// contain rejections too, even on engines that ignore the callback's return value.
function guardedTap<T>(handler: (value: T) => void, label: string) {
  const failed = () => console.error(label);
  return (value: T) => {
    try {
      const result: unknown = handler(value);
      if (result != null) void Promise.resolve(result).catch(failed);
    } catch {
      failed();
    }
  };
}

/** `PageRuntime.net` over the engine's bridge, or a no-op with `supported: false` without one. */
export function createNet(native: NativeNet | undefined): PageRuntime["net"] {
  if (!native) return { supported: false, tap: () => () => {}, tapSocket: () => () => {}, block() {}, holdMedia() {} };
  return {
    supported: true,
    tap(patterns, handler, options) {
      const requestBody = options?.requestBody === true;
      if (!Array.isArray(patterns) || patterns.some(pattern => typeof pattern !== "string" || pattern === "")) {
        throw new Error("net.tap takes an array of non-empty strings");
      }
      if (typeof handler !== "function") throw new Error("net.tap takes a handler function");
      const deliver = guardedTap(handler, "Moksha: a net.tap handler failed");
      return native.tap([...patterns], raw => {
        const response = toResponse(raw, requestBody);
        if (response) deliver(response);
      }, { requestBody });
    },
    tapSocket(patterns, handler) {
      if (!Array.isArray(patterns) || patterns.some(pattern => typeof pattern !== "string" || pattern === "")) {
        throw new Error("net.tapSocket takes an array of non-empty strings");
      }
      if (typeof handler !== "function") throw new Error("net.tapSocket takes a handler function");
      const deliver = guardedTap(handler, "Moksha: a net.tapSocket handler failed");
      return native.tapSocket?.([...patterns], deliver) ?? (() => {});
    },
    holdMedia(on) {
      native.holdMedia?.(on);
    },
    block(rule: BlockRule | string[]) {
      const { types = [], urls = [] } = Array.isArray(rule) ? { types: rule } : ((rule ?? {}) as BlockRule);
      if (!Array.isArray(types) || types.some(type => !BLOCKABLE.has(type))) throw new Error('net.block types must be an array of "image", "media" or "font"');
      if (!Array.isArray(urls) || urls.some(url => typeof url !== "string" || url === "")) throw new Error("net.block urls must be an array of non-empty match patterns");
      native.block({ types: [...types], urls: [...urls] });
    },
  };
}

/** A delivered response, checked; null (with a debug line) when it is malformed or too large. */
function toResponse(raw: unknown, requested: boolean): NetResponse | null {
  const value = raw as Partial<NetResponse> | null;
  if (!value || typeof value.url !== "string" || typeof value.body !== "string" || typeof value.status !== "number") return null;
  // UTF-8 takes at least one byte per UTF-16 unit and at most three.
  if (value.body.length > NET_BODY_MAX || (value.body.length * 3 > NET_BODY_MAX && encoder.encode(value.body).length > NET_BODY_MAX)) {
    if (debug.on) debug.add("net.drop", { bytes: value.body.length, max: NET_BODY_MAX });
    return null;
  }
  const request = requested && typeof value.requestBody === "string" && value.requestBody.length <= 65536 &&
    encoder.encode(value.requestBody).length <= 65536 ? { requestBody: value.requestBody } : {};
  const timing = Number.isFinite(value.sentAt) ? { sentAt: value.sentAt } : {};
  return { ...request, ...timing, url: value.url, method: typeof value.method === "string" ? value.method : "GET", status: value.status, body: value.body };
}
