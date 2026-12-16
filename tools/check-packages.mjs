import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkLayout, findApplets, importHacklet, readWorkspace, root } from './workspace.mjs';

// The applet tools of the hacklet package in the framework checkout that hacklet.workspace.json names.
const { readApplet, requireValue } = await importHacklet('packages/hacklet/tools/applet/manifest.mjs');
const { appletCompat, formatMismatches } = await importHacklet('packages/hacklet/tools/applet/compat.mjs');
const COMPAT_SOURCE = 'packages/hacklet/src/contracts/compat.ts';

/** `COMPAT` as written in the framework's `packages/hacklet/src/contracts/compat.ts`. */
async function typescriptTable() {
  const source = await readFile(path.join(readWorkspace().hackletDirectory, COMPAT_SOURCE), 'utf8');
  const body = source.match(/export const COMPAT = \{([^}]*)\}/)?.[1];
  requireValue(body, `The framework's ${COMPAT_SOURCE} must define COMPAT`);
  const table = {};
  for (const [, name, value] of body.matchAll(/^\s*([A-Za-z]+):\s*(\d+),/gm)) table[name] = Number(value);
  return table;
}

/** The constants of `pub mod compat` in `crates/contracts/src/lib.rs`, keyed in camelCase. */
async function rustTable() {
  const source = await readFile(path.join(root, 'crates/contracts/src/lib.rs'), 'utf8');
  const body = source.match(/pub mod compat \{([^}]*)\}/)?.[1];
  requireValue(body, 'crates/contracts/src/lib.rs must define pub mod compat');
  const table = {};
  for (const [, name, value] of body.matchAll(/pub const ([A-Z_]+): u32 = (\d+);/g)) {
    table[name.toLowerCase().replace(/_([a-z])/g, (_, c) => c.toUpperCase())] = Number(value);
  }
  return table;
}

/** Fails unless the TypeScript and Rust tables hold the same nine versions. Returns the TypeScript table. */
export async function checkCompatMirror() {
  const table = await typescriptTable();
  const rust = await rustTable();
  const names = [...new Set([...Object.keys(table), ...Object.keys(rust)])].sort();
  const differences = names.filter(name => table[name] !== rust[name])
    .map(name => `  ${name}: compat.ts ${table[name] ?? 'missing'}, contracts ${rust[name] ?? 'missing'}`);
  requireValue(differences.length === 0, `The compat tables differ:\n${differences.join('\n')}`);
  requireValue(names.length === 9, `Expected 9 compat versions, found ${names.length}: ${names.join(', ')}`);
  return table;
}

/** The version of the hacklet package in the framework checkout. */
async function frameworkVersion() {
  const file = path.join(readWorkspace().hackletDirectory, 'packages/hacklet/package.json');
  return JSON.parse(await readFile(file, 'utf8')).version;
}

const REPOSITORY = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;
const SHA256 = /^[0-9a-f]{64}$/;

/** A `release` object: the GitHub repository, the release tag and the SHA-256 of its bundle asset. */
function releaseEntry(release) {
  requireValue(release && typeof release === 'object' && !Array.isArray(release)
    && Object.keys(release).every(key => ['repository', 'tag', 'sha256'].includes(key))
    && typeof release.repository === 'string' && REPOSITORY.test(release.repository)
    && typeof release.tag === 'string' && release.tag.trim() !== ''
    && typeof release.sha256 === 'string' && SHA256.test(release.sha256),
  'Invalid bundle selection release: use { repository: "owner/name", tag, sha256 } with a 64-character hex sha256');
  return { repository: release.repository, tag: release.tag, sha256: release.sha256 };
}

/**
 * One `hacklet.packages.json` entry: an applet id, or `{ id, drawer, release }` where `drawer: true` gives the bundled applet an app drawer entry and
 * `release` names its published GitHub release. An entry without `release` is source only.
 */
function selectionEntry(entry) {
  if (typeof entry === 'string') return { id: entry, drawer: false, release: null };
  requireValue(entry && typeof entry === 'object' && !Array.isArray(entry) && typeof entry.id === 'string'
    && Object.keys(entry).every(key => ['id', 'drawer', 'release'].includes(key))
    && (entry.drawer === undefined || typeof entry.drawer === 'boolean'), 'Invalid bundle selection entry');
  return { id: entry.id, drawer: entry.drawer === true, release: entry.release === undefined ? null : releaseEntry(entry.release) };
}

/**
 * The selected applets from `hacklet.packages.json`: each one's id, drawer choice and release, and
 * `base`, the real path of the applet with that id in the applets folder that
 * `hacklet.workspace.json` names, or null when the folder has no such applet or is missing.
 */
async function readSelection(packagesIndex) {
  const selection = JSON.parse(await readFile(path.join(root, 'hacklet.packages.json'), 'utf8'));
  requireValue(selection.schemaVersion === packagesIndex && Array.isArray(selection.applets), 'Invalid bundle selection');
  const entries = selection.applets.map(selectionEntry);
  requireValue(new Set(entries.map(e => e.id)).size === entries.length, 'Invalid bundle selection');
  const applets = findApplets();
  return entries.map(entry => ({ ...entry, base: applets.get(entry.id) ?? null }));
}

/** Fails for a selected applet that has neither its source directory nor a published release. */
export function requireSource({ id, release, base }) {
  requireValue(base || release, `Selected applet ${id} is not in the applets folder ${readWorkspace().appletsDirectory} and names no published release. Clone its repository there, or pin its release in hacklet.packages.json.`);
}

/**
 * Every selected applet: `{ id, drawer, release, base }`, plus the applet read and validated from
 * its source directory when `base` is set. Fails on the first invalid one. An applet with neither
 * source nor release is returned too, so the build can say what its variant needs.
 */
export async function readPackages() {
  const table = await typescriptTable();
  const packages = [], ids = new Set();
  for (const entry of await readSelection(table.packagesIndex)) {
    if (!entry.base) { packages.push(entry); continue; }
    const applet = await readApplet(entry.base);
    requireValue(!ids.has(applet.manifest.id), 'Duplicate selected applet ID'); ids.add(applet.manifest.id); packages.push({ ...applet, ...entry });
  }
  return packages;
}

/**
 * The workspace checks: the workspace layout, the compat mirror and the selected applets.
 * A selected applet built for other versions is reported, not failed: `hacklet applet check`
 * and the APK build refuse it. Without an applets directory, as in the release workflow, every
 * selected applet must name its published release, which is checked from that `release` entry.
 */
async function checkWorkspace() {
  checkLayout({ requireApplets: false });
  const table = await checkCompatMirror();
  const framework = await frameworkVersion();
  const passed = [], incompatible = [], ids = new Set();
  for (const entry of await readSelection(table.packagesIndex)) {
    requireSource(entry);
    const { base, id, release } = entry;
    if (!base) { passed.push(`${id} (release ${release.tag})`); continue; }
    const compat = await appletCompat(base);
    if (compat.mismatches.length > 0) { incompatible.push(`${base} (${compat.id}):\n${formatMismatches(compat.mismatches)}`); continue; }
    const { manifest } = await readApplet(base);
    requireValue(!ids.has(manifest.id), 'Duplicate selected applet ID'); ids.add(manifest.id); passed.push(manifest.id);
  }
  return { framework, passed, incompatible };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    const { framework, passed, incompatible } = await checkWorkspace();
    for (const applet of incompatible) console.warn(`warning: selected applet needs an update and cannot be built: ${applet}`);
    console.log(`Package checks passed: compat tables agree, hacklet ${framework} in the framework checkout, selected applets ready: ${passed.join(', ') || 'none'}. Device qualification is recorded separately.`);
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
