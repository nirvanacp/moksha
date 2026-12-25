import type { Observes } from "../read.js";
import type { Change } from "./invalidate.js";

/**
 * Watches the document: DOM mutations, field input, element sizes, and same-document
 * navigation. Each source reports `Change`s or a URL change; the runtime decides what they mean.
 */
export interface Observer {
  /** Replaces the elements whose size changes are reported. */
  measure(elements: Iterable<Element>): void;
  /** Replaces the same-origin frame documents and open shadow roots observed besides the document. */
  scopes(scopes: Set<Document | ShadowRoot>): void;
  /**
   * Narrows the mutations observed to what the open reads depend on: only the attributes they
   * read, and text changes only when one reads text. Every mutation is observed until then.
   */
  configure(observes: Observes): void;
  disconnect(): void;
}

export function observe(onChanges: (changes: Change[]) => void): Observer {
  const onMutations = (records: MutationRecord[]) => {
    const changes: Change[] = [];
    for (const record of records) {
      changes.push({ target: record.target, kind: record.type });
      // A removed node no longer leads up to the region it left; report it so an item or extent it was is found by itself.
      for (const node of record.removedNodes) changes.push({ target: node, kind: "childList", removed: true });
    }
    onChanges(changes);
  };
  const mutations = new MutationObserver(onMutations);
  let options: MutationObserverInit = { childList: true, subtree: true, attributes: true, characterData: true };
  let configured = "*true";
  mutations.observe(document, options);
  /** Observes the document and the scopes again with the current options, delivering what is queued first. */
  const reobserve = (scopes: Set<Document | ShadowRoot>) => {
    // MutationObserver cannot stop observing one node: deliver what is queued, then observe the new set.
    const queued = mutations.takeRecords();
    mutations.disconnect();
    mutations.observe(document, options);
    for (const scope of scopes) if (scope !== document) mutations.observe(scope, options);
    if (queued.length) onMutations(queued);
  };

  // The first node of the composed path is the field itself, also inside an open shadow root.
  // Nodes of a frame come from its realm, so they are recognized by `nodeType`, not `instanceof`.
  const onField = (event: Event) => {
    const target = event.composedPath()[0] ?? event.target;
    if (typeof (target as Node | null)?.nodeType === "number") onChanges([{ target: target as Node, kind: "field" }]);
  };
  // A frame that loads a new document replaces the nodes a watch read in it; report the frame.
  const onLoad = (event: Event) => {
    const target = event.target as Element | null;
    if (target?.localName === "iframe" || target?.localName === "frame") onChanges([{ target, kind: "childList" }]);
  };
  // `change` and `load` are not composed: they stay in the document or shadow root they fire in,
  // so each observed scope gets the listeners. A composed `input` may then arrive twice; a second
  // report of the same field only re-reads the same region.
  const listen = (scope: Document | ShadowRoot) => {
    scope.addEventListener("input", onField, true);
    scope.addEventListener("change", onField, true);
    scope.addEventListener("load", onLoad, true);
  };
  const unlisten = (scope: Document | ShadowRoot) => {
    scope.removeEventListener("input", onField, true);
    scope.removeEventListener("change", onField, true);
    scope.removeEventListener("load", onLoad, true);
  };
  listen(document);
  let observed = new Set<Document | ShadowRoot>();

  // ResizeObserver reports every element once when observed; only real size changes count.
  const sizes = new WeakMap<Element, string>();
  const resize = typeof ResizeObserver === "function" ? new ResizeObserver(entries => {
    const changed: Change[] = [];
    for (const entry of entries) {
      const size = `${entry.contentRect.width}x${entry.contentRect.height}`;
      const before = sizes.get(entry.target);
      sizes.set(entry.target, size);
      if (before !== undefined && before !== size) changed.push({ target: entry.target, kind: "resize" });
    }
    if (changed.length) onChanges(changed);
  }) : null;

  return {
    measure(elements) {
      if (!resize) return;
      resize.disconnect();
      for (const element of elements) resize.observe(element);
    },
    scopes(scopes) {
      if (scopes.size === observed.size && [...scopes].every(scope => observed.has(scope))) return;
      for (const scope of observed) if (scope !== document && !scopes.has(scope)) unlisten(scope);
      for (const scope of scopes) if (scope !== document && !observed.has(scope)) listen(scope);
      observed = new Set(scopes);
      reobserve(observed);
    },
    configure({ attributes, characterData }) {
      const key = attributes === null ? `*${characterData}` : `${[...attributes].sort().join(" ")}\n${characterData}`;
      if (key === configured) return;
      configured = key;
      options = { childList: true, subtree: true, characterData };
      if (attributes === null) options.attributes = true;
      else if (attributes.length > 0) options.attributeFilter = [...attributes];
      reobserve(observed);
    },
    disconnect() {
      mutations.disconnect();
      resize?.disconnect();
      unlisten(document);
      for (const scope of observed) if (scope !== document) unlisten(scope);
      observed = new Set();
    },
  };
}

/**
 * Calls `onUrl` after every same-document navigation: `pushState` and `replaceState` (patched on
 * the prototype, before any website script runs), `popstate`, `hashchange` and the Navigation API.
 * It stays installed for the document's lifetime, since the website keeps the patched methods.
 * One navigation can call `onUrl` more than once.
 */
export function watchNavigation(onUrl: () => void) {
  for (const name of ["pushState", "replaceState"] as const) {
    const original = History.prototype[name];
    History.prototype[name] = function (this: History, ...args: Parameters<History["pushState"]>) {
      const result = original.apply(this, args);
      try { onUrl(); } catch (error) { console.error("Moksha navigation handler failed", error); }
      return result;
    };
  }
  addEventListener("popstate", onUrl);
  addEventListener("hashchange", onUrl);
  // `navigation.navigate` moves the document through none of the above, and says so only here.
  (globalThis as { navigation?: EventTarget }).navigation?.addEventListener("currententrychange", onUrl);
}
