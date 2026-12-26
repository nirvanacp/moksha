/**
 * Maps DOM changes to the records they can affect. Pure: it reads only the chain of nodes above
 * the ones it is given (`parentNode`, then a shadow root's host or a frame document's iframe), so
 * tests can pass plain objects instead of DOM nodes.
 */

export interface TreeNode {
  readonly parentNode: TreeNode | null;
}

export type ChangeKind = "childList" | "attributes" | "characterData" | "field" | "resize";

/** One mutation record, field event or size change, reduced to what invalidation needs. */
export interface Change {
  target: TreeNode;
  kind: ChangeKind;
  /** A `childList` change for a node the mutation removed; `target` is that node. */
  removed?: boolean;
}

/** What the runtime knows about one region since its last read. */
export interface RegionIndex {
  /** The resolved root, or null when the root selector matched nothing. */
  root: TreeNode | null;
  /** Item elements and extent nodes, each mapped to its record key. Empty for a single region. */
  items: { get(node: TreeNode): string | undefined };
  /** Nodes the `dependsOn` selectors matched. */
  dependsOn: TreeNode[];
  /** A `dependsOn` selector matched nothing, so any node added anywhere may be it. */
  dependsOnMissing: boolean;
  /** The region listens to field events. */
  fields: boolean;
  /** The region listens to size changes. */
  measure: boolean;
}

/** What to read again in one region. */
export interface Invalidation {
  /** Record keys whose item or extent changed. */
  keys: Set<string>;
  /** Read every item again: a change in the root outside any item or extent, or in a `dependsOn` node. */
  whole: boolean;
  /** Query the items again for membership and order: a `childList` change inside the root. */
  membership: boolean;
  /** Resolve the root selector again: the root is missing or left the document. */
  resolve: boolean;
}

const kinds: Record<ChangeKind, number> = { childList: 1, attributes: 2, characterData: 4, field: 8, resize: 16 };

/** The same change can arrive many times before a read. Keep the first occurrence, including its order. */
function distinctChanges(changes: Change[]): Change[] {
  if (changes.length < 32) return changes;
  // Large insertions often touch each node once. Only build a full index if a sampled node repeats.
  if (changes.length >= 512) {
    const sample = new Set<TreeNode>();
    if (!changes.some(({ target }, i) => {
      if (sample.has(target)) return true;
      if (i < 32) sample.add(target);
      return false;
    })) return changes;
  }
  const seen = new Map<TreeNode, number>();
  let kept: Change[] | undefined;
  for (let i = 0; i < changes.length; i++) {
    const change = changes[i]!;
    const bit = kinds[change.kind] << (change.removed ? 5 : 0);
    const previous = seen.get(change.target) ?? 0;
    if (previous & bit) {
      kept ??= changes.slice(0, i);
    } else {
      seen.set(change.target, previous | bit);
      kept?.push(change);
    }
  }
  return kept ?? changes;
}

/**
 * Returns the invalidations of the regions a batch of changes touches, keyed by region name.
 * `top` is the document: a node whose parent chain does not reach it has been removed.
 * Anything it cannot place is conservative: the whole region.
 */
export function invalidate(regions: { [name: string]: RegionIndex }, changes: Change[], top: TreeNode): Map<string, Invalidation> {
  const result = new Map<string, Invalidation>();
  const entry = (name: string) => {
    let value = result.get(name);
    if (!value) result.set(name, (value = { keys: new Set(), whole: false, membership: false, resolve: false }));
    return value;
  };

  const batch = distinctChanges(changes);
  const childList = batch.some(change => change.kind === "childList");
  for (const [name, region] of Object.entries(regions)) {
    if (!region.root) {
      if (childList) entry(name).resolve = true; // The root may have appeared.
      continue;
    }
    if (!attached(region.root, top)) {
      entry(name).resolve = true;
      continue;
    }
    if (region.dependsOn.some(node => !attached(node, top)) || (region.dependsOnMissing && childList)) {
      entry(name).whole = true;
    }
    for (const change of batch) {
      if (change.kind === "field" && !region.fields) continue;
      if (change.kind === "resize" && !region.measure) continue;
      // A removed node that holds the root (and was put back, or the root would be detached) moved the whole region.
      if (change.removed && attached(region.root, change.target)) entry(name).whole = true;
      const place = locate(region, change.target);
      if (place.dependent) entry(name).whole = true;
      if (!place.inRoot) continue;
      if (change.kind === "childList") entry(name).membership = true;
      if (place.key === undefined) entry(name).whole = true;
      else entry(name).keys.add(place.key);
    }
  }
  return result;
}

/** Whether a change to `target` can affect a region's records: it is in the root, an item's extent, or a `dependsOn` node. */
export function touches(region: RegionIndex, target: TreeNode): boolean {
  const place = locate(region, target);
  return place.inRoot || place.dependent;
}

/** Where a changed node sits relative to one region: the first item or extent above it, inside the root, inside a `dependsOn` node. */
function locate(region: RegionIndex, target: TreeNode): { key?: string; inRoot: boolean; dependent: boolean } {
  let key: string | undefined;
  let inRoot = false;
  let dependent = false;
  for (let node: TreeNode | null = target; node; node = above(node)) {
    key ??= region.items.get(node);
    if (node === region.root) inRoot = true;
    if (region.dependsOn.includes(node)) dependent = true;
  }
  // An extent node may sit outside the root; it still belongs to its item.
  if (key !== undefined) inRoot = true;
  return { key, inRoot, dependent };
}

function attached(node: TreeNode, top: TreeNode): boolean {
  for (let current: TreeNode | null = node; current; current = above(current)) {
    if (current === top) return true;
  }
  return false;
}

/**
 * The node above: the parent, else the host of a shadow root or the iframe of a same-origin frame
 * document, so a change inside either reaches the regions around it.
 */
function above(node: TreeNode): TreeNode | null {
  if (node.parentNode) return node.parentNode;
  const outer = node as { nodeType?: number; host?: TreeNode; defaultView?: { frameElement: TreeNode | null } | null };
  if (outer.nodeType === 11) return outer.host ?? null;
  if (outer.nodeType === 9) return outer.defaultView?.frameElement ?? null;
  return null;
}
