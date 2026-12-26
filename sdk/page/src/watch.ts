import {
  entryKey,
  matchesGuard,
  type ErrorBody,
  type Limits,
  type PageEmitParams,
  type ReadSpec,
  type UrlGuard,
  type ViewId,
  type WatchPatch,
  type WatchSnapshot,
  type WatchStatus,
} from "@moksha/contracts";
import { MokshaError } from "@moksha/core/bridge";
import { readBatch } from "./engine/readBatch.js";
import { diffRegion, json, keepNear, mergeVirtualized, type PageRecord, type Region } from "./engine/diff.js";
import { invalidate, touches, type Change, type Invalidation, type RegionIndex } from "./engine/invalidate.js";
import { observe, type Observer } from "./engine/observe.js";
import { debug } from "./debug.js";
import { errorBody, PageError } from "./errors.js";
import { reach } from "./locate.js";
import { OBSERVES_ALL, type Compiled, type CompiledFeed, type CompiledList, type Observes } from "./read.js";
import type { Feeds } from "./feed.js";

/** Past this many unprocessed changes a batch re-reads every watch instead of tracking them. */
const CHANGES_MAX = 10000;
/** Virtualized lists whose records are kept after their view changed or their watch closed; the oldest goes first. */
const KEPT_MAX = 8;

export interface WatchHost {
  limits: Limits;
  view(): ViewId;
  /** Compiles a read specification; the watch's record lookups go through the registry. */
  compile(spec: ReadSpec): Compiled;
  /** Sends one `page.emit`. Rejects when the host refuses it. */
  emit(params: PageEmitParams): Promise<unknown>;
  /** The module's feeds; a change emits to their watches at once, without the DOM batch delay. */
  feeds?: Feeds;
  /** Whether what the page holds may be sent now; otherwise `again` runs once that may have changed. */
  open?(again: () => void): boolean;
}

/** What a watch read last. List records are `{ key, data }` in page order. */
interface State {
  status: "ready" | "error";
  error?: ErrorBody;
  value: unknown;
  records: PageRecord[];
  complete?: boolean;
  truncated?: boolean;
}

interface Watch {
  id: string;
  /** The specification as JSON, so kept records are never used under another one. */
  spec: string;
  compiled: Compiled;
  when?: UrlGuard[];
  seq: number;
  /** At most one send owns the bridge. New reads replace the unsent state. */
  sending?: symbol;
  retriedSend?: boolean;
  dirty?: boolean;
  incarnation?: number;
  /** The URL matches none of the guards; one `status { idle: true }` went out. */
  idle: boolean;
  /** The next emit is a snapshot: just opened, a new view, a resync, a refused patch. */
  snapshot: boolean;
  root: Element | null;
  /** Item elements and extent nodes to record keys. */
  items: WeakMap<Node, string>;
  /** Record key to item element, for locators and re-reads by key. */
  elements: Map<string, Element>;
  dependsOn: Element[];
  dependsOnMissing: boolean;
  /** Same-origin frame documents and open shadow roots the reads searched; their changes are observed too. */
  scopes: Set<Document | ShadowRoot>;
  state: State;
  /** What the client has: the state as last emitted. */
  sent: State | null;
  /** The records a virtualized list had when this view was last read, until the first read that finds items. */
  kept: PageRecord[] | null;
  /** The watch's region for invalidation; it reads the fields above as they are now. */
  index: RegionIndex;
}

export interface Watches {
  open(id: string, spec: ReadSpec, when?: UrlGuard[], incarnation?: number): void;
  close(id: string): void;
  /**
   * Emits a fresh snapshot of one watch, or of every watch. With `kept`, the records the client
   * has of this view from an earlier document, a virtualized list reads again and continues from them.
   */
  resync(id?: string, kept?: PageRecord[]): void;
  closeAll(): void;
  /**
   * The element of one record of a list watch: `null` without such a watch, `undefined` when the
   * record is not on the page. Throws `INVALID_ARGUMENT` for a feed's watch, whose records have no element.
   */
  record(id: string, key: string): Element | null | undefined;
  /** Processes pending changes now, so records reach the client before an action's result. */
  flush(): void;
  /** A same-document navigation changed the view: every watch emits a snapshot once the DOM settles. */
  viewChanged(): void;
  stop(): void;
}

export function createWatches(host: WatchHost): Watches {
  const { limits } = host;
  const watches = new Map<string, Watch>();
  let pending: Change[] = [];
  /** The next batch reads every watch again instead of following `pending`. */
  let overflow = false;
  let observer: Observer | null = null;
  let stopped = false;
  const absent = new WeakSet<PageRecord>();
  /**
   * The records of virtualized lists by watch and view. A website that comes back to a view, as
   * on Back, renders only the rows around its scroll position, so the list continues from the
   * records it had there instead of starting over with those few rows. They end with the
   * document; when Back loads a new one, the client sends its copy with `resync`.
   */
  const kept = new Map<string, PageRecord[]>();
  let viewKey = entryKey(location.href);
  /** The regions of the open watches, kept up to date as watches open and close. */
  let indexes: RegionIndex[] = [];
  const reindex = () => { indexes = [...watches.values()].map(watch => watch.index); };

  const keptKey = (watch: Watch) => `${viewKey}\n${watch.id}\n${watch.spec}`;

  /** Keeps a virtualized list's records for the view they were read in. */
  function keep(watch: Watch) {
    if (watch.compiled.kind !== "list" || !watch.compiled.virtualized || watch.state.records.length === 0) return;
    const key = keptKey(watch);
    kept.delete(key);
    kept.set(key, watch.state.records);
    if (kept.size > KEPT_MAX) kept.delete(kept.keys().next().value!);
  }

  const batch = readBatch(flush, Math.min(32, limits.publishQuietMs), limits.publishMaxDelayMs);

  function startObserving() {
    if (observer || stopped) return;
    observer = observe(changes => {
      if (stopped || overflow) return;
      // Attribute changes outside every watch change no record.
      for (const change of changes) {
        if (change.kind === "attributes" && !indexes.some(index => touches(index, change.target))) continue;
        // Past the cap the page resyncs instead, so a huge batch is never copied whole.
        if (pending.length >= CHANGES_MAX) { pending = []; overflow = true; break; }
        pending.push(change);
      }
      batch.schedule();
    });
    // A reader can depend on `document.readyState`, and parsing can end without another DOM change
    // (a script that blocks the end of the page), so every watch reads again once the page is parsed.
    if (document.readyState === "loading") {
      document.addEventListener("DOMContentLoaded", () => {
        if (!observer) return;
        pending = [];
        overflow = true;
        batch.schedule();
      }, { once: true });
    }
  }

  function stopObserving() {
    batch.cancel();
    observer?.disconnect();
    observer = null;
    pending = [];
    overflow = false;
  }

  // ---- Reading ----------------------------------------------------------------------------------

  /** Resolves the root and the `dependsOn` nodes, then reads everything. */
  function readAll(watch: Watch) {
    const { compiled } = watch;
    if (compiled.kind === "feed") return readFeed(watch, compiled);
    watch.dependsOn = [];
    watch.dependsOnMissing = false;
    for (const selector of compiled.dependsOn) {
      const found = [...document.querySelectorAll(selector)];
      if (found.length === 0) watch.dependsOnMissing = true;
      watch.dependsOn.push(...found);
    }
    watch.items = new WeakMap();
    watch.scopes = reach(() => guarded(watch, () => {
      watch.root = compiled.root();
      if (compiled.kind === "list") return readList(watch, compiled, "all");
      if (compiled.kind === "one") return ready(watch.root ? compiled.read(watch.root) : null);
      return ready(compiled.read());
    }));
  }

  /**
   * A feed's watch takes the feed's state as it is now; before the first publish it keeps loading,
   * or reports the error when the module's start failed.
   */
  function readFeed(watch: Watch, compiled: CompiledFeed) {
    const feed = compiled.state();
    if (!feed.published) {
      if (feed.failed) watch.state = { status: "error", error: feed.failed, value: null, records: [] };
      return;
    }
    if (compiled.shape === "value") {
      watch.state = ready(feed.value);
      return;
    }
    const state: State = { status: "ready", value: null, records: feed.records, complete: feed.complete };
    if (feed.truncated) state.truncated = true;
    if (feed.records.length > compiled.limit) {
      state.records = feed.records.slice(0, compiled.limit);
      state.truncated = true;
    }
    watch.state = state;
  }

  function ready(value: unknown): State {
    return { status: "ready", value: value === undefined ? null : value, records: [] };
  }

  /** Sets the state from `read`, or marks it `error` and keeps the last records. */
  function guarded(watch: Watch, read: () => State) {
    try {
      watch.state = read();
    } catch (error) {
      watch.state = { ...watch.state, status: "error", error: errorBody(error) };
    }
  }

  /**
   * Queries the items again. An item keeps its last record when its element is the same and its
   * key is not in `dirty`; every other item is read. Duplicate keys are the error `CONFLICT`.
   */
  function readList(watch: Watch, compiled: CompiledList, dirty: Set<string> | "all"): State {
    const previous = watch.state;
    let continued = previous.records;
    const elements = watch.root ? compiled.items(watch.root) : [];
    const before = new Map(previous.records.map(record => [record.key, record]));
    const known = watch.elements;
    const next = new Map<string, Element>();
    const records: PageRecord[] = [];
    let truncated = false;
    for (const element of elements) {
      const key = compiled.key(element);
      if (next.has(key)) throw new PageError("CONFLICT", `Two items have the key ${key}`);
      if (records.length >= compiled.limit) { truncated = true; break; }
      next.set(key, element);
      const old = before.get(key);
      records.push(dirty !== "all" && old && !absent.has(old) && !dirty.has(key) && known.get(key) === element ? old : readItem(watch, compiled, element, key));
    }
    watch.elements = next;
    const state: State = { status: "ready", value: null, records, complete: compiled.complete() };
    if (compiled.virtualized) {
      // The first rows the page shows decide: the kept records continue when one of them is among
      // these rows, and are dropped when the page shows another list.
      if (watch.kept && records.length > 0) {
        if (continued.length === 0 && watch.kept.some(record => next.has(record.key))) continued = watch.kept;
        watch.kept = null;
      }
      state.records = markAbsent(mergeVirtualized(continued, records, compiled.limit), next);
    }
    if (truncated) state.truncated = true;
    return state;
  }

  /** Records kept for a virtualized list that are no longer in the DOM carry `present: false`. */
  function markAbsent(records: PageRecord[], shown: Map<string, Element>): PageRecord[] {
    return records.map(record => {
      if (shown.has(record.key) || absent.has(record)) return record;
      const data = record.data;
      const marked = { key: record.key, data: isPlainObject(data) ? { ...data, present: false } : data };
      absent.add(marked);
      return marked;
    });
  }

  function readItem(watch: Watch, compiled: CompiledList, element: Element, key: string): PageRecord {
    const data = compiled.read(element);
    watch.items.set(element, key);
    for (const node of compiled.extent(element)) if (node) watch.items.set(node, key);
    return { key, data: data === undefined ? null : data };
  }

  /** Re-reads the items of `keys` in place; any surprise queries the items again. */
  function rereadKeys(watch: Watch, compiled: CompiledList, keys: Set<string>) {
    const state = watch.state;
    if (state.status === "error") return guarded(watch, () => readList(watch, compiled, keys));
    const records = state.records.slice();
    for (const key of keys) {
      const element = watch.elements.get(key);
      const i = records.findIndex(record => record.key === key);
      const member = element?.isConnected && watch.root?.contains(element);
      try {
        if (!element || !member || i === -1 || compiled.key(element) !== key) return guarded(watch, () => readList(watch, compiled, keys));
        records[i] = readItem(watch, compiled, element, key);
      } catch {
        return guarded(watch, () => readList(watch, compiled, keys));
      }
    }
    watch.state = { ...state, records, complete: compiled.complete() };
  }

  function apply(watch: Watch, change: Invalidation) {
    const { compiled } = watch;
    if (change.resolve || change.whole || compiled.kind !== "list") return readAll(watch);
    // Querying the items again can search new shadow roots; the next full read drops the ones left behind.
    const scopes = reach(() => change.membership ? guarded(watch, () => readList(watch, compiled, change.keys)) : rereadKeys(watch, compiled, change.keys));
    for (const scope of scopes) watch.scopes.add(scope);
  }

  // ---- Emitting ---------------------------------------------------------------------------------

  function send(watch: Watch, kind: PageEmitParams["kind"], data: WatchSnapshot | WatchPatch | WatchStatus) {
    const view = host.view();
    const params: PageEmitParams = { stream: watch.id, kind, seq: ++watch.seq, view, url: view.url, data };
    if (watch.incarnation !== undefined) params.incarnation = watch.incarnation;
    emitted++;
    return host.emit(params);
  }

  /**
   * Emits a snapshot of the current state, shrinking a virtualized list or reporting
   * `PAGE_TOO_LARGE` when it does not fit, and `INVALID_ARGUMENT` when the value is not JSON data.
   */
  function snapshot(watch: Watch, checked?: { state: State; data: WatchSnapshot; size: number | null }) {
    watch.snapshot = false;
    let state = watch.state;
    // The open already serialized this state to check it; it is not serialized again.
    const reuse = checked && checked.state === state;
    let data = reuse ? checked.data : snapshotData(watch, state);
    let size = reuse ? checked.size : fits(data, limits.pageMaxBytes);
    if (size !== null && isListFeed(watch) && (size > limits.pageMaxBytes ||
      (watch.incarnation !== undefined && state.records.length > 100)) && snapshotInParts(watch, state)) return;
    for (; size === null || size > limits.pageMaxBytes; size = fits(data, limits.pageMaxBytes)) {
      const smaller = size === null ? null : shrink(watch, state);
      if (!smaller) {
        state = { ...state, status: "error", error: size === null ? NOT_JSON : TOO_LARGE, records: [], value: null };
        data = snapshotData(watch, state);
        break;
      }
      state = smaller;
      data = snapshotData(watch, state);
    }
    watch.state = state;
    watch.sent = state;
    post(watch, "snapshot", data);
  }

  /**
   * A list feed too large for one snapshot: a snapshot of its first records, then patches with
   * the rest and the full order, each within the patch limits. False when even that cannot fit.
   */
  function snapshotInParts(watch: Watch, state: State): boolean {
    const budget = limits.pageMaxBytes / 2;
    const head: PageRecord[] = [];
    let size = 0;
    for (const record of state.records) {
      size += encoder.encode(json(record)).length + 1;
      // The first record may take the whole snapshot, so one large record does not fail the list.
      if (head.length > 0 && (size > budget || (watch.incarnation !== undefined && head.length === 30))) break;
      head.push(record);
    }
    if (head.length === 0 || head.length === state.records.length) return false;
    const first: State = { ...state, records: head, complete: false };
    if ((fits(snapshotData(watch, first), limits.pageMaxBytes) ?? Infinity) > limits.pageMaxBytes) return false;
    const patch = diffRegion(region(first), region(state));
    const patches = patch?.kind === "collection" ? split(patch.upsert ?? [], { remove: patch.remove, order: patch.order, complete: state.complete }) : [];
    // Embedded consumers commit each part independently. Introduce every new key in
    // the same frame as its row. Use the source order, including for numeric keys.
    if (watch.incarnation !== undefined && patches.length > 1) {
      let count = head.length;
      for (const part of patches.slice(0, -1)) {
        count += Object.keys(part.upsert ?? {}).length;
        part.order = state.records.slice(0, count).map(record => record.key);
      }
    }
    if (patches.some(item => (fits(item, limits.patchMaxBytes) ?? Infinity) > limits.patchMaxBytes)) return false;
    watch.state = state;
    watch.sent = state;
    if (watch.incarnation === undefined) {
      post(watch, "snapshot", snapshotData(watch, first));
      for (const item of patches) post(watch, "patch", item);
    } else transmit(watch, snapshotData(watch, first), patches);
    if (debug.on) debug.add("feed.parts", { watch: watch.id, records: state.records.length, head: head.length, patches: patches.length });
    return true;
  }

  function snapshotData(watch: Watch, state: State): WatchSnapshot {
    const data: WatchSnapshot = { status: state.status };
    if (isList(watch)) {
      data.order = state.records.map(record => record.key);
      data.records = Object.fromEntries(state.records.map(record => [record.key, record.data]));
      if (state.complete !== undefined) data.complete = state.complete;
    } else {
      data.value = state.value;
    }
    if (state.error) data.error = state.error;
    if (state.truncated) data.truncated = true;
    return data;
  }

  /** A virtualized list without a quarter of the records farthest from the ones in the DOM; null when none can go. */
  function shrink(watch: Watch, state: State): State | null {
    if (watch.compiled.kind !== "list" || !watch.compiled.virtualized) return null;
    const records = keepNear(state.records, new Set(watch.elements.keys()), Math.floor(state.records.length * 3 / 4));
    return records.length === state.records.length ? null : { ...state, records };
  }

  /** Emits what changed since the last emit. A value that cannot be compared (not JSON data) goes to `snapshot`, which reports it. */
  function update(watch: Watch) {
    if (watch.sending) { watch.dirty = true; return; }
    try {
      changes(watch);
    } catch {
      snapshot(watch);
    }
  }

  /** Emits what changed since the last emit: nothing, patches, or a snapshot. */
  function changes(watch: Watch) {
    const sent = watch.sent;
    const state = watch.state;
    if (watch.snapshot || !sent || sent.status !== state.status || !sameError(sent.error, state.error) || Boolean(sent.truncated) !== Boolean(state.truncated)) {
      return snapshot(watch);
    }
    if (!isList(watch)) {
      if (!sameValue(sent.value, state.value)) snapshot(watch);
      return;
    }
    const patch = diffRegion(region(sent), region(state));
    if (!patch) return;
    if (patch.kind !== "collection") return snapshot(watch);
    const patches = split(patch.upsert ?? [], { remove: patch.remove, order: patch.order, complete: patch.complete ?? (sent.complete !== state.complete ? state.complete : undefined) });
    // An incremental reorder may insert rows before existing keys. Rebuild a
    // bounded prefix instead of exposing a patch that references absent rows.
    if (watch.incarnation !== undefined && patch.order && patches.length > 1) return snapshot(watch);
    if (patches.some(item => (fits(item, limits.patchMaxBytes) ?? Infinity) > limits.patchMaxBytes)) return snapshot(watch);
    watch.sent = state;
    if (watch.incarnation === undefined) {
      for (const item of patches) post(watch, "patch", item);
    } else transmit(watch, null, patches);
  }

  /**
   * Splits one change so each patch carries at most `patchRecordsMax` upserts and stays under
   * `patchMaxBytes`. Only the last carries removals, order and `complete`, so the client sees
   * the new order only once every record it names has arrived.
   */
  function split(upsert: PageRecord[], rest: { remove?: string[]; order?: string[]; complete?: boolean }): WatchPatch[] {
    const tail: WatchPatch = {};
    if (rest.remove?.length) tail.remove = rest.remove;
    if (rest.order) tail.order = rest.order;
    if (rest.complete !== undefined) tail.complete = rest.complete;
    const budget = limits.patchMaxBytes - bytes(tail)! - 256;
    const chunks: PageRecord[][] = [];
    let chunk: PageRecord[] = [];
    let size = 0;
    for (const record of upsert) {
      const itemSize = encoder.encode(json(record)).length + 1;
      if (chunk.length && (chunk.length >= Math.min(100, limits.patchRecordsMax) || size + itemSize > budget)) {
        chunks.push(chunk);
        chunk = [];
        size = 0;
      }
      chunk.push(record);
      size += itemSize;
    }
    chunks.push(chunk);
    return chunks.map((records, i) => {
      const patch: WatchPatch = i === chunks.length - 1 ? { ...tail } : {};
      if (records.length) patch.upsert = Object.fromEntries(records.map(record => [record.key, record.data]));
      return patch;
    }).filter(patch => Object.keys(patch).length > 0);
  }

  /** Credit is returned only after the current foreground accepts this part.
   * Never attach an old continuation to a new document, view or subscription. */
  async function transmit(watch: Watch, head: WatchSnapshot | null, patches: WatchPatch[]) {
    const ticket = watch.sending = Symbol();
    const view = host.view();
    const valid = () => !stopped && watches.get(watch.id) === watch && watch.sending === ticket
      && host.view().generation === view.generation && host.view().n === view.n && host.view().url === view.url;
    try {
      if (head) await send(watch, "snapshot", head);
      for (const part of patches) {
        if (!valid() || watch.idle || watch.snapshot) return;
        // The account can have ended while the last part was on its way. `sent` already counts the
        // parts that are left, so whoever comes next needs the whole state.
        if (!mayEmit()) {
          watch.snapshot = true;
          return;
        }
        await send(watch, "patch", part);
      }
      if (valid()) watch.retriedSend = false;
    } catch (error) {
      if (valid() && !(error instanceof MokshaError && error.code === "RETIRED")) {
        watch.snapshot = true;
        // A quiet document may never mutate again. Only retry once, and only
        // if no newer send, host resync or navigation has taken over.
        if (!watch.retriedSend) {
          watch.retriedSend = true;
          const seq = watch.seq;
          setTimeout(() => {
            if (!stopped && watches.get(watch.id) === watch && watch.seq === seq && watch.snapshot &&
                !watch.sending && !watch.idle && host.view().generation === view.generation &&
                host.view().n === view.n && host.view().url === view.url) batch.schedule();
          }, 250);
        }
      }
    } finally {
      if (watch.sending === ticket) {
        const dirty = watch.dirty;
        watch.sending = undefined;
        watch.dirty = false;
        if (dirty && !stopped && watches.get(watch.id) === watch && !watch.idle && !unpublished(watch)) {
          if (host.view().n !== view.n) watch.snapshot = true;
          if (mayEmit()) isolated(watch, () => update(watch));
        }
      }
    }
  }

  function post(watch: Watch, kind: PageEmitParams["kind"], data: WatchSnapshot | WatchPatch | WatchStatus) {
    if (watch.incarnation !== undefined && kind === "snapshot") {
      void transmit(watch, data as WatchSnapshot, []);
      return;
    }
    send(watch, kind, data).catch((error: unknown) => {
      const code = error instanceof MokshaError ? error.code : null;
      if (code === "RETIRED" || stopped || watches.get(watch.id) !== watch) return;
      if (kind === "snapshot" && code === "PAGE_TOO_LARGE" && (data as WatchSnapshot).status !== "error") {
        watch.state = { ...watch.state, status: "error", error: { code, message: "The watch is too large to send" }, records: [], value: null };
        return snapshot(watch);
      }
      // A refused patch leaves the client behind; a snapshot catches it up.
      if (kind === "patch") {
        watch.snapshot = true;
        batch.schedule();
        return;
      }
      console.error("Moksha could not send a watch", error);
    });
  }

  // ---- Batches ----------------------------------------------------------------------------------

  /** True when the watch may read now; emits `status { idle: true }` once when its guards stop matching. */
  function active(watch: Watch): boolean {
    if (!watch.when) return true;
    if (matchesGuard(location.href, watch.when)) {
      if (watch.idle) {
        watch.idle = false;
        watch.snapshot = true;
      }
      return true;
    }
    if (!watch.idle) {
      watch.idle = true;
      post(watch, "status", { idle: true });
    }
    return false;
  }

  /** Emits sent since the last batch began, for the debug log. */
  let emitted = 0;

  /** False while nobody can say whose rows these are. Everything is then read again later. */
  const mayEmit = () => !host.open || host.open(() => {
    if (stopped) return;
    overflow = true;
    batch.schedule();
    scheduleFeeds();
  });

  function flush() {
    if (stopped || !mayEmit()) return;
    const started = debug.on ? performance.now() : 0;
    emitted = 0;
    const changes = pending;
    const whole = overflow;
    pending = [];
    overflow = false;
    const regions: { [id: string]: RegionIndex } = {};
    for (const watch of watches.values()) {
      if (!active(watch)) continue;
      // A feed's watch is read here only for a snapshot; its changes come through `flushFeeds`.
      if (watch.snapshot || whole || !watch.sent) isolated(watch, () => readAll(watch));
      else if (watch.compiled.kind !== "feed") regions[watch.id] = watch.index;
    }
    for (const [id, change] of invalidate(regions, changes, document)) {
      const watch = watches.get(id)!;
      isolated(watch, () => apply(watch, change));
    }
    for (const watch of watches.values()) {
      if (watch.idle || unpublished(watch)) continue;
      // The "more" link may sit outside every item; check it on every batch.
      if (watch.compiled.kind === "list" && watch.state.status === "ready") {
        try { watch.state = { ...watch.state, complete: watch.compiled.complete() }; } catch { /* the next read reports it */ }
      }
      isolated(watch, () => update(watch));
    }
    measure();
    observeScopes();
    syncLoads();
    if (debug.on && emitted > 0) debug.add("publish", { changes: changes.length, emits: emitted, ms: Math.round(performance.now() - started) });
  }

  /**
   * Emits the feed watches' changes; runs once per task however many publishes it had. `id` names
   * the feed state that changed; without one, every feed watch reads again.
   */
  let feedsScheduled = false;
  let feedsChanged: Set<string> | null = new Set();
  function scheduleFeeds(id?: string) {
    if (stopped) return;
    if (id === undefined) feedsChanged = null;
    else feedsChanged?.add(id);
    if (feedsScheduled) return;
    feedsScheduled = true;
    queueMicrotask(flushFeeds);
  }

  function flushFeeds() {
    const changed = feedsChanged;
    feedsScheduled = false;
    feedsChanged = new Set();
    // Asked for every publish, so that the page knows whose rows its feeds hold before anybody watches.
    if (stopped || !mayEmit()) return;
    const started = debug.on ? performance.now() : 0;
    emitted = 0;
    for (const watch of watches.values()) {
      if (watch.compiled.kind !== "feed" || !active(watch)) continue;
      if (changed && !changed.has(watch.compiled.id)) continue;
      isolated(watch, () => readAll(watch));
      if (!unpublished(watch)) isolated(watch, () => update(watch));
    }
    syncLoads();
    if (debug.on && emitted > 0) debug.add("feed.publish", { emits: emitted, ms: Math.round(performance.now() - started) });
  }
  const unlisten = host.feeds?.listen(id => scheduleFeeds(id));

  /** The running loads of keyed feeds by feed id, with the function that aborts each. */
  const loads = new Map<string, (() => void) | undefined>();

  /** Starts the load of every feed an open, active watch reads, and aborts the ones none reads now. */
  function syncLoads() {
    const wanted = new Map<string, CompiledFeed>();
    if (!stopped) {
      for (const watch of watches.values()) {
        if (watch.compiled.kind === "feed" && !watch.idle) wanted.set(watch.compiled.id, watch.compiled);
      }
    }
    for (const [id, abort] of [...loads]) {
      if (wanted.has(id)) continue;
      loads.delete(id);
      abort?.();
    }
    for (const [id, compiled] of wanted) {
      if (loads.has(id)) continue;
      loads.set(id, undefined);
      loads.set(id, compiled.load());
    }
  }

  /** Ends a load that failed before it had anything to show, so that the next `syncLoads` starts it once more. */
  function loadAgain(compiled: CompiledFeed) {
    const abort = loads.get(compiled.id);
    const state = compiled.state();
    if (!abort || state.published || !state.failed) return;
    loads.delete(compiled.id);
    abort();
  }

  /** Runs one watch's step of a batch; a throw becomes that watch's error, and the other watches go on. */
  function isolated(watch: Watch, run: () => void) {
    try {
      run();
    } catch (error) {
      watch.state = { ...watch.state, status: "error", error: errorBody(error), records: [], value: null };
      watch.snapshot = true;
    }
  }

  function measure() {
    if (!observer) return;
    const elements: Element[] = [];
    for (const watch of watches.values()) {
      if (!watch.compiled.measure || watch.idle) continue;
      if (watch.compiled.kind === "list") elements.push(...watch.elements.values());
      else if (watch.root) elements.push(watch.root);
    }
    observer.measure(elements);
  }

  /** Observes the frame documents and shadow roots the watches' last reads reached, and no others. */
  function observeScopes() {
    if (!observer) return;
    const scopes = new Set<Document | ShadowRoot>();
    for (const watch of watches.values()) for (const scope of watch.scopes) if (scope.isConnected) scopes.add(scope);
    observer.scopes(scopes);
    observer.configure(observes());
  }

  /** What the open watches' reads depend on together; a watch that cannot say makes it every mutation. */
  function observes(): Observes {
    const attributes = new Set<string>();
    let characterData = false;
    for (const watch of watches.values()) {
      const own = watch.compiled.observes ?? OBSERVES_ALL;
      if (own.attributes === null) return OBSERVES_ALL;
      for (const name of own.attributes) attributes.add(name);
      if (own.characterData) characterData = true;
    }
    return { attributes: [...attributes], characterData };
  }

  return {
    open(id, spec, when, incarnation) {
      if (watches.has(id)) throw new PageError("CONFLICT", `A watch ${id} is already open`);
      if (watches.size >= limits.watchesMax) throw new PageError("QUOTA_EXCEEDED", `At most ${limits.watchesMax} watches can be open`);
      const compiled = host.compile(spec);
      const watch: Watch = {
        id, incarnation, spec: JSON.stringify(spec), compiled, when, seq: 0, idle: false, snapshot: true, root: null, items: new WeakMap(), elements: new Map(),
        dependsOn: [], dependsOnMissing: false, scopes: new Set(), state: { status: "ready", value: null, records: [] }, sent: null,
        kept: null, index: null!,
      };
      watch.index = regionIndex(watch);
      watch.kept = kept.get(keptKey(watch)) ?? null;
      // Read and serialize before registering: a value that is not JSON data fails the open and leaves no watch behind.
      const reads = !when || matchesGuard(location.href, when);
      let checked: { state: State; data: WatchSnapshot; size: number | null } | undefined;
      if (reads && unpublished(watch)) {
        // A feed not yet published: the watch loads until the module's first publish.
      } else if (reads) {
        readAll(watch);
        const data = snapshotData(watch, watch.state);
        const size = fits(data, limits.pageMaxBytes);
        if (size === null) throw new PageError("INVALID_ARGUMENT", `The watch ${id} read a value that is not JSON data`);
        checked = { state: watch.state, data, size };
      }
      watches.set(id, watch);
      reindex();
      if (compiled.kind !== "feed") startObserving();
      observeScopes();
      if (active(watch) && !unpublished(watch) && mayEmit()) {
        snapshot(watch, checked);
        measure();
      }
      syncLoads();
    },
    close(id) {
      const watch = watches.get(id);
      if (watch) keep(watch);
      watches.delete(id);
      reindex();
      if (![...watches.values()].some(other => other.compiled.kind !== "feed")) stopObserving();
      else observeScopes();
      syncLoads();
    },
    resync(id, kept) {
      if (id !== undefined && !watches.has(id)) throw new PageError("NOT_FOUND", `No watch ${id} is open`);
      for (const watch of watches.values()) {
        if (id !== undefined && watch.id !== id) continue;
        watch.sending = undefined;
        watch.dirty = false;
        watch.snapshot = true;
        if (watch.compiled.kind === "feed") loadAgain(watch.compiled);
        if (kept && id !== undefined && watch.compiled.kind === "list" && watch.compiled.virtualized) {
          // Read from nothing, as in a new view, so the rows on the page decide whether the list continues.
          watch.elements = new Map();
          watch.state = { status: "ready", value: null, records: [] };
          watch.kept = kept;
        }
        // An idle watch says so again; the client may have lost the status.
        if (watch.idle) post(watch, "status", { idle: true });
      }
      batch.cancel();
      flush();
    },
    closeAll() {
      watches.clear();
      reindex();
      kept.clear();
      stopObserving();
      syncLoads();
    },
    record(id, key) {
      const watch = watches.get(id);
      if (watch?.compiled.kind === "feed") {
        throw new PageError("INVALID_ARGUMENT", `The watch ${id} reads a feed, and feed records have no element on the page: a record locator finds only a list() watch's records. Locate the element with css, role or text, or in a page module command`);
      }
      if (!watch || watch.compiled.kind !== "list") return null;
      const compiled = watch.compiled;
      const known = watch.elements.get(key);
      const keyOf = (element: Element) => { try { return compiled.key(element); } catch { return null; } };
      if (known?.isConnected && keyOf(known) === key) return known;
      const root = compiled.root();
      return root ? compiled.items(root).find(item => keyOf(item) === key) : undefined;
    },
    flush() {
      batch.cancel();
      flush();
    },
    viewChanged() {
      for (const watch of watches.values()) keep(watch);
      viewKey = entryKey(location.href);
      let doms = false;
      for (const watch of watches.values()) {
        watch.sending = undefined;
        watch.dirty = false;
        watch.snapshot = true;
        watch.sent = null;
        // A feed keeps its state across views; its watch sends it again for the new view at once.
        if (watch.compiled.kind === "feed") continue;
        doms = true;
        watch.elements = new Map();
        watch.state = { status: "ready", value: null, records: [] };
        watch.kept = kept.get(keptKey(watch)) ?? null;
      }
      // The website renders the new route after it changes the URL; read once the DOM settles.
      batch.cancel();
      if (doms) batch.schedule();
      if (watches.size) scheduleFeeds();
    },
    stop() {
      stopped = true;
      unlisten?.();
      watches.clear();
      reindex();
      stopObserving();
      syncLoads();
    },
  };
}

/** The watch's region, built once per open: each read goes to the watch, so it stays current as the watch reads. */
function regionIndex(watch: Watch): RegionIndex {
  return {
    get root() { return watch.root; },
    get items() { return watch.items; },
    get dependsOn() { return watch.dependsOn; },
    get dependsOnMissing() { return watch.dependsOnMissing; },
    fields: watch.compiled.fields,
    measure: watch.compiled.measure,
  };
}

/** A watch whose records are a keyed list: a DOM list or a list feed. */
function isList(watch: Watch): boolean {
  return watch.compiled.kind === "list" || isListFeed(watch);
}

function isListFeed(watch: Watch): boolean {
  return watch.compiled.kind === "feed" && watch.compiled.shape === "list";
}

/**
 * A feed's watch before the module's first publish: it emits nothing, so the client keeps loading.
 * A feed the failed start left unpublished emits its error instead.
 */
function unpublished(watch: Watch): boolean {
  if (watch.compiled.kind !== "feed") return false;
  const state = watch.compiled.state();
  return !state.published && !state.failed;
}

/** A list state in the region shape `diffRegion` compares. */
function region(state: State): Region {
  return { kind: "collection", status: "ready", items: state.records, complete: state.complete ?? true };
}

const NOT_JSON: ErrorBody = { code: "INVALID_ARGUMENT", message: "The watch read a value that is not JSON data" };
const TOO_LARGE: ErrorBody = { code: "PAGE_TOO_LARGE", message: "The watch is too large to send" };

const encoder = new TextEncoder();
/** The UTF-8 size of the value as JSON; null when it is not JSON data (a BigInt, a cycle). */
function bytes(value: unknown): number | null {
  try {
    return encoder.encode(JSON.stringify(value)).length;
  } catch {
    return null;
  }
}

/**
 * The UTF-8 size of the value as JSON, measured only when it matters: JSON text that cannot
 * reach `max` even at three bytes per UTF-16 unit is reported by its length, which is no more
 * than its size. Null when it is not JSON data.
 */
function fits(value: unknown, max: number): number | null {
  let text: string;
  try {
    text = JSON.stringify(value);
  } catch {
    return null;
  }
  if (typeof text !== "string") return null;
  return text.length * 3 <= max ? text.length : encoder.encode(text).length;
}

function sameError(a: ErrorBody | undefined, b: ErrorBody | undefined): boolean {
  return a?.code === b?.code && a?.message === b?.message;
}

/**
 * Whether two values serialize to the same JSON, walking them instead of serializing both. Plain
 * objects compare in key order, as JSON does; anything else that is not plain JSON data (a class
 * instance, a `toJSON`) falls back to comparing the serialized text.
 */
function sameValue(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  const same = jsonEqual(a, b);
  return same ?? JSON.stringify(a) === JSON.stringify(b);
}

/** True or false for plain JSON data; null when a value needs `JSON.stringify` to say. */
function jsonEqual(a: unknown, b: unknown): boolean | null {
  if (a === b) return typeof a === "number" ? Number.isFinite(a) || null : true;
  if (typeof a !== typeof b) return a === undefined || b === undefined || typeof a === "function" || typeof b === "function" ? null : false;
  if (typeof a === "number") return Number.isFinite(a) && Number.isFinite(b as number) ? false : null;
  if (typeof a !== "object" || a === null || b === null) return false;
  if (Array.isArray(a)) {
    if (!Array.isArray(b)) return false;
    if (a.length !== b.length) return false;
    for (let i = 0; i < a.length; i++) {
      const same = jsonEqual(a[i], b[i]);
      if (same !== true) return same;
    }
    return true;
  }
  if (Array.isArray(b)) return false;
  const plain = (value: object) => { const proto = Object.getPrototypeOf(value); return proto === Object.prototype || proto === null; };
  if (!plain(a) || !plain(b as object)) return null;
  const ka = Object.keys(a);
  const kb = Object.keys(b as object);
  if (ka.length !== kb.length) return null;
  for (let i = 0; i < ka.length; i++) {
    if (ka[i] !== kb[i]) return null;
    const same = jsonEqual((a as Record<string, unknown>)[ka[i]], (b as Record<string, unknown>)[kb[i]]);
    if (same !== true) return same;
  }
  return true;
}

function isPlainObject(value: unknown): value is { [key: string]: unknown } {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
