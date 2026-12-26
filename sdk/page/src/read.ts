import { TEXT_MAX, type Field, type Fields, type ListValue, type Locator, type ReadSpec, type Take } from "@moksha/contracts";
import { PageError } from "./errors.js";
import { feedId, type FeedState, type Feeds } from "./feed.js";
import { locate, locateAll, type RecordLookup } from "./locate.js";
import type { PageModule, Reader } from "./module.js";

/**
 * One engine for both kinds of read: a JSON `ReadSpec` and a page module's reader compile to the
 * same `Compiled` shape, which the `read` operation runs once and a watch keeps running.
 */
interface Common {
  /** The element changes are watched under; null when it is not on the page. */
  root(): Element | null;
  dependsOn: string[];
  fields: boolean;
  measure: boolean;
  /** The DOM changes the read can depend on, for a watch's observer; all of them when absent. */
  observes?: Observes;
}

/**
 * The mutations a read depends on: the attribute names (`null` for every attribute) and whether
 * text node changes count. Child list changes always count.
 */
export interface Observes {
  attributes: string[] | null;
  characterData: boolean;
}

/** Every mutation: the answer for anything whose dependencies cannot be listed, such as a reader. */
export const OBSERVES_ALL: Observes = { attributes: null, characterData: true };

export interface CompiledList extends Common {
  kind: "list";
  items(root: Element): Element[];
  key(item: Element): string;
  read(item: Element): unknown;
  extent(item: Element): (Node | null | undefined)[];
  /** False while the page offers more items; undefined when the list has no "more" link. */
  complete(): boolean | undefined;
  virtualized: boolean;
  limit: number;
}

export interface CompiledOne extends Common {
  kind: "one";
  read(root: Element): unknown;
}

export interface CompiledValue extends Common {
  kind: "value";
  read(): unknown;
}

/** A feed reader: no DOM, its state comes from the module's `publish` and `set`. */
export interface CompiledFeed extends Common {
  kind: "feed";
  /** The feed state's id (`feedId`): the reader's name, and the key of a keyed feed's entity. */
  id: string;
  shape: "list" | "value";
  state(): FeedState;
  /** Starts the module's `load` for a keyed feed; see `Feeds.load`. */
  load(): (() => void) | undefined;
  limit: number;
}

export type Compiled = CompiledList | CompiledOne | CompiledValue | CompiledFeed;

/** Nothing in the DOM: what a feed's watch observes. */
const OBSERVES_NONE: Observes = { attributes: [], characterData: false };

export interface CompileContext {
  module?: PageModule;
  records: RecordLookup;
  /** The largest list a read returns: `patchRecordsMax` times 5. */
  listMax: number;
  feeds?: Feeds;
}

/** Compiles a validated read specification. An unknown reader is `NOT_FOUND`. */
export function compile(spec: ReadSpec, context: CompileContext): Compiled {
  if ("reader" in spec) {
    const reader = context.module?.readers?.[spec.reader];
    if (!reader) throw new PageError("NOT_FOUND", `The page module has no reader ${spec.reader}`);
    if (reader.kind === "feed") return compileFeed(spec.reader, spec.key, context);
    if (spec.key !== undefined) throw new PageError("INVALID_ARGUMENT", `The reader ${spec.reader} is not a keyed feed; it takes no key`);
    return compileReader(reader, spec.args, context.listMax);
  }
  const { records } = context;
  if ("one" in spec) {
    const locator = spec.one;
    return {
      kind: "one",
      root: () => optional(() => locate(locator, records)),
      read: element => readFields(element, spec.fields),
      dependsOn: [],
      fields: readsForm(spec.fields),
      measure: spec.measure === true,
      observes: spec.measure === true ? OBSERVES_ALL : observesOf([spec.one], spec.fields),
    };
  }
  const within = spec.within;
  const limit = Math.min(spec.limit ?? context.listMax, context.listMax);
  return {
    kind: "list",
    root: () => within ? optional(() => locate(within, records)) : document.documentElement,
    items: root => locateAll(spec.list, records, root),
    key: item => keyString(readField(item, spec.key)),
    read: item => readFields(item, spec.fields),
    extent: () => [],
    complete: () => undefined,
    virtualized: spec.virtualized === true,
    limit,
    dependsOn: [],
    fields: readsForm(spec.fields) || readsForm({ key: spec.key }),
    measure: false,
    observes: observesOf(within ? [spec.list, within] : [spec.list], { ...spec.fields, "": spec.key }),
  };
}

/**
 * Whether a field, at any depth, takes `value` or `checked`: typing and toggling change those
 * properties without a DOM mutation, so the watch listens to `input` and `change` for them.
 */
function readsForm(fields: Fields): boolean {
  return Object.values(fields).some(field => field.take === "value" || field.take === "checked" || (field.fields !== undefined && readsForm(field.fields)));
}

/** A feed reader's read: its state, looked up at each read, since a keyed entity can be evicted and written again. */
function compileFeed(name: string, key: string | undefined, context: CompileContext): CompiledFeed {
  const definition = context.feeds?.definition(name);
  if (!definition) throw new PageError("NOT_FOUND", `The page module has no feed ${name}`);
  if (definition.keyed && key === undefined) throw new PageError("INVALID_ARGUMENT", `The feed ${name} is keyed; the read needs a key`);
  if (!definition.keyed && key !== undefined) throw new PageError("INVALID_ARGUMENT", `The feed ${name} is not keyed; it takes no key`);
  const feeds = context.feeds!;
  return {
    kind: "feed",
    id: feedId(name, key),
    shape: definition.shape,
    state: () => feeds.get(name, key)!,
    load: () => key === undefined ? undefined : feeds.load(name, key),
    limit: context.listMax,
    root: () => null,
    dependsOn: [],
    fields: false,
    measure: false,
    observes: OBSERVES_NONE,
  };
}

function compileReader(reader: Exclude<Reader, { kind: "feed" }>, args: unknown, listMax: number): Compiled {
  const common = { dependsOn: reader.dependsOn ?? [], fields: reader.fields === true, measure: reader.measure === true, observes: OBSERVES_ALL };
  if (reader.kind === "value") {
    const selector = reader.root;
    return {
      ...common,
      kind: "value",
      root: () => selector ? document.querySelector(selector) : document.documentElement,
      read: () => sync(reader.read(document, args)),
    };
  }
  if (reader.kind === "one") {
    return { ...common, kind: "one", root: () => document.querySelector(reader.root), read: root => sync(reader.read(root, args)) };
  }
  const more = reader.more;
  return {
    ...common,
    kind: "list",
    root: () => document.querySelector(reader.root),
    items: root => [...root.querySelectorAll(reader.items)],
    key: item => {
      const key = reader.key(item);
      if (typeof key !== "string" || key === "") throw new PageError("INVALID_ARGUMENT", "key must return a non-empty string");
      return key;
    },
    read: item => sync(reader.read(item, args)),
    extent: item => reader.extent?.(item) ?? [],
    complete: () => more ? document.querySelector(more) === null : undefined,
    virtualized: reader.virtualized === true,
    limit: listMax,
  };
}

/** Runs a compiled read once: a record (or null), a value, or a list. */
export function readOnce(compiled: Compiled): unknown {
  if (compiled.kind === "feed") return readFeedOnce(compiled);
  const root = compiled.root();
  if (compiled.kind === "value") return json(compiled.read());
  if (compiled.kind === "one") return root ? json(compiled.read(root)) : null;
  const items = root ? compiled.items(root) : [];
  // No prototype, so keys such as `constructor` or `__proto__` are plain keys.
  const value: ListValue & { complete?: boolean } = { order: [], records: Object.create(null) };
  for (const item of items) {
    if (value.order.length >= compiled.limit) {
      value.truncated = true;
      break;
    }
    const key = compiled.key(item);
    if (Object.hasOwn(value.records, key)) throw new PageError("CONFLICT", `Two items have the key ${key}`);
    value.order.push(key);
    value.records[key] = json(compiled.read(item));
  }
  const complete = compiled.complete();
  if (complete !== undefined) value.complete = complete;
  return value;
}

/** A feed's state as a read returns it; a feed not yet published reads null, or an empty list. */
function readFeedOnce(compiled: CompiledFeed): unknown {
  const state = compiled.state();
  if (compiled.shape === "value") return json(state.value);
  const records = state.records.slice(0, compiled.limit);
  const value: ListValue & { complete?: boolean } = { order: records.map(record => record.key), records: Object.create(null) };
  for (const record of records) value.records[record.key] = record.data;
  if (records.length < state.records.length || state.truncated) value.truncated = true;
  if (state.complete !== undefined) value.complete = state.complete;
  return value;
}

/** A reader's value as JSON data: `undefined` becomes null, and a promise is `ASYNC_READ`. */
export function sync(value: unknown): unknown {
  if (typeof (value as { then?: unknown } | null)?.then === "function") throw new PageError("ASYNC_READ", "A reader must return its data synchronously");
  return value === undefined ? null : value;
}

function json(value: unknown): unknown {
  return value === undefined ? null : value;
}

/** The element, or null when it is not on the page. Other errors (a strict locator, a frame) still throw. */
function optional(find: () => Element): Element | null {
  try {
    return find();
  } catch (error) {
    if (error instanceof PageError && (error.code === "NOT_FOUND" || error.code === "TARGET_NOT_FOUND") && !error.details) return null;
    throw error;
  }
}

function keyString(value: unknown): string {
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  if (typeof value !== "string" || value === "") throw new PageError("INVALID_ARGUMENT", "The list key read no value");
  return value;
}

// ---- Fields ------------------------------------------------------------------------------------

export function readFields(element: Element, fields: Fields): { [name: string]: unknown } {
  const record: { [name: string]: unknown } = {};
  for (const [name, field] of Object.entries(fields)) record[name] = readField(element, field);
  return record;
}

function readField(element: Element, field: Field): unknown {
  const { at, take, all } = field;
  if (take === "count") return at ? element.querySelectorAll(at).length : 1;
  if (take === "exists" && !all) return at ? element.querySelector(at) !== null : true;
  const one = (target: Element) => field.fields ? readFields(target, field.fields) : readTake(target, take!, field.max ?? TEXT_MAX);
  if (all) return (at ? [...element.querySelectorAll(at)] : [element]).map(one);
  const target = at ? element.querySelector(at) : element;
  return target ? one(target) : null;
}

function readTake(element: Element, take: Take, max: number): unknown {
  if (typeof take === "object") {
    // `getAttribute` ignores case in HTML, so the protected name is compared the same way.
    if (take.attr.toLowerCase() === "value" && isProtected(element)) return null;
    return element.getAttribute(take.attr);
  }
  switch (take) {
    case "text": return cut(collapse(textOf(element)), max);
    case "ownText": return cut(collapse([...element.childNodes].filter(node => node.nodeType === Node.TEXT_NODE).map(node => node.textContent).join("")), max);
    case "number": return numberIn(textOf(element));
    case "url": return urlOf(element);
    case "value": return isProtected(element) ? null : (element as HTMLInputElement).value ?? null;
    case "checked": return checkedOf(element);
    case "visible": return isVisible(element);
    case "rect": return rectOf(element);
    case "exists": return true;
    default: return null;
  }
}

/** The rendered text when the element has layout, else its text content. */
export function textOf(element: Element): string {
  return (element as HTMLElement).innerText ?? element.textContent ?? "";
}

export function collapse(text: string): string {
  return text.replace(/\s+/g, " ").trim();
}

function cut(text: string, max: number): string {
  return text.length > max ? text.slice(0, max) : text;
}

/** The first number in the text, with thousands separators removed; null when there is none. */
export function numberIn(text: string): number | null {
  const match = /-?\d[\d,]*(?:\.\d+)?/.exec(text);
  if (!match) return null;
  const value = Number(match[0].replace(/,/g, ""));
  return Number.isFinite(value) ? value : null;
}

function urlOf(element: Element): string | null {
  const raw = element.getAttribute("href") ?? element.getAttribute("src");
  if (raw === null) return null;
  try { return new URL(raw, element.ownerDocument.baseURI).href; } catch { return null; }
}

export function checkedOf(element: Element): boolean | null {
  if (isInput(element) && (element.type === "checkbox" || element.type === "radio")) return element.checked;
  const aria = element.getAttribute("aria-checked") ?? element.getAttribute("aria-pressed") ?? element.getAttribute("aria-selected");
  if (aria === "true" || aria === "mixed") return true;
  if (aria === "false") return false;
  return null;
}

/** Has a box and is not hidden by `display`, `visibility` or `opacity: 0` style. */
export function isVisible(element: Element): boolean {
  if (!element.isConnected) return false;
  const rect = element.getBoundingClientRect();
  if (rect.width === 0 && rect.height === 0) return false;
  const style = getComputedStyle(element);
  return style.display !== "none" && style.visibility !== "hidden" && style.visibility !== "collapse";
}

export function rectOf(element: Element): { x: number; y: number; width: number; height: number } {
  const rect = element.getBoundingClientRect();
  const round = (value: number) => Math.round(value * 10) / 10;
  return { x: round(rect.x), y: round(rect.y), width: round(rect.width), height: round(rect.height) };
}

const PROTECTED_AUTOCOMPLETE = new Set(["current-password", "new-password", "one-time-code"]);

/**
 * Tag tests by `localName`. An element of a same-origin frame comes from the frame's realm, where
 * `instanceof HTMLInputElement` of this window is false, so the agent never uses `instanceof`
 * for page elements.
 */
export const isInput = (element: Element): element is HTMLInputElement => element.localName === "input";
export const isTextArea = (element: Element): element is HTMLTextAreaElement => element.localName === "textarea";
export const isSelect = (element: Element): element is HTMLSelectElement => element.localName === "select";
/** An input or a textarea, whose value the agent sets. */
export const isTextField = (element: Element): element is HTMLInputElement | HTMLTextAreaElement => isInput(element) || isTextArea(element);

/** Fields whose value the agent never reads or writes: passwords, hidden inputs, one-time codes, card data. */
export function isProtected(element: Element): boolean {
  if (!(isTextField(element) || isSelect(element))) return false;
  if (isInput(element) && (element.type === "password" || element.type === "hidden")) return true;
  const autocomplete = (element.getAttribute("autocomplete") ?? "").trim().toLowerCase().split(/\s+/);
  return autocomplete.some(token => PROTECTED_AUTOCOMPLETE.has(token) || token.startsWith("cc-"));
}

// ---- Dependencies ------------------------------------------------------------------------------

/** Structural pseudo-classes: they match by the tree alone, never by an attribute or state. */
const STRUCTURAL = new Set([
  "not", "is", "where", "has", "scope", "root", "first-child", "last-child", "only-child",
  "first-of-type", "last-of-type", "only-of-type", "nth-child", "nth-last-child", "nth-of-type", "nth-last-of-type",
]);

/** The attributes each take reads, beside the selectors that find its element. */
const TAKE_ATTRIBUTES: { [take: string]: string[] } = {
  exists: [],
  count: [],
  ownText: [],
  url: ["href", "src"],
  value: ["value", "type", "autocomplete"],
  checked: ["checked", "type", "aria-checked", "aria-pressed", "aria-selected"],
};

/**
 * The mutations a JSON read depends on, or every mutation when it cannot say: a take that reads
 * rendered text, layout or style (`text`, `number`, `visible`, `rect`), a locator that matches by
 * text, role, name or another watch's record, or a selector it does not fully understand.
 */
function observesOf(locators: Locator[], fields: Fields): Observes {
  const attributes = new Set<string>();
  let characterData = false;
  const addSelector = (selector: string) => {
    const names = selectorAttributes(selector);
    if (!names) return false;
    for (const name of names) attributes.add(name);
    return true;
  };
  const addLocator = (locator: Locator | undefined): boolean => {
    if (!locator) return true;
    if (locator.text !== undefined || locator.role !== undefined || locator.name !== undefined || locator.record !== undefined) return false;
    if (locator.css !== undefined && !addSelector(locator.css)) return false;
    return addLocator(locator.within) && addLocator(locator.has) && addLocator(locator.frame);
  };
  const addFields = (fields: Fields): boolean => Object.values(fields).every(field => {
    if (field.at !== undefined && !addSelector(field.at)) return false;
    if (field.fields) return addFields(field.fields);
    const take = field.take;
    if (take === undefined) return true;
    if (typeof take === "object") {
      attributes.add(take.attr.toLowerCase());
      if (take.attr.toLowerCase() === "value") for (const name of TAKE_ATTRIBUTES.value) attributes.add(name);
      return true;
    }
    const names = TAKE_ATTRIBUTES[take];
    if (!names) return false;
    for (const name of names) attributes.add(name);
    if (take === "ownText") characterData = true;
    return true;
  });
  if (!locators.every(addLocator) || !addFields(fields)) return OBSERVES_ALL;
  return { attributes: [...attributes], characterData };
}

/** The attribute names a CSS selector matches by; null when it may depend on anything else. */
function selectorAttributes(selector: string): string[] | null {
  // Escapes and quoted values can hide any character; such selectors are not taken apart.
  if (/[\\"']/.test(selector)) return null;
  const names = new Set<string>();
  // Attribute selectors first, so the dots and colons inside them are not read as classes or pseudo-classes.
  const rest = selector.replace(/\[\s*(?:[\w-]*\|)?([\w-]+)[^\]]*\]/g, (_, name: string) => {
    names.add(name.toLowerCase());
    return " ";
  });
  if (rest.includes("[") || rest.includes("]")) return null;
  if (rest.includes(".")) names.add("class");
  if (rest.includes("#")) names.add("id");
  for (const match of rest.matchAll(/:+([\w-]+)/g)) {
    if (!STRUCTURAL.has(match[1].toLowerCase())) return null;
  }
  return [...names];
}
