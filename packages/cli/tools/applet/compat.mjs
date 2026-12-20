import { readFile, realpath } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { COMPAT } from '@moksha/contracts';
import { toolError } from './manifest.mjs';

const own = JSON.parse(await readFile(new URL('../../package.json', import.meta.url), 'utf8'));
/** The `Moksha` version of these tools, written into every bundle's `compat` block. */
export const TOOLS_VERSION = own.version;

/**
 * The contract numbers these tools build against. The app accepts a bundle by these numbers, not by
 * the `Moksha` version, so an applet may depend on any `Moksha` version that builds them.
 */
export const TOOLS_TABLE = COMPAT;

const PACKAGE = '@moksha/web';
/** The contract numbers that must agree between the tools and the `Moksha` package the applet resolves. */
const CONTRACTS = ['protocol', 'bundleFormat', 'adapterApi', 'manifestSchema'];
const OWN_ROOT = fileURLToPath(new URL('../../../web/', import.meta.url));

async function readJson(file, { optional = false } = {}) {
  try { return JSON.parse(await readFile(file, 'utf8')); }
  catch (error) {
    if (optional && error.code === 'ENOENT') return null;
    throw toolError('INVALID_PACKAGE', `Cannot read ${file}: ${error.message}`);
  }
}

/** The `Moksha` package the applet resolves: its root directory and package.json, or null when it is not installed. */
async function resolvedPackage(base) {
  let file;
  try { file = createRequire(path.join(base, 'package.json')).resolve(`${PACKAGE}/package.json`); }
  catch { return null; }
  const json = await readJson(file, { optional: true });
  return json?.name === PACKAGE && typeof json.version === 'string' ? { root: path.dirname(file), json } : null;
}

/** The version of the `Moksha` package the applet resolves, or null when it is not installed. */
export async function installedSdk(base) {
  return (await resolvedPackage(base))?.json.version ?? null;
}

/**
 * The contract numbers of the `Moksha` package the applet resolves, when it is another copy than
 * these tools' own: the applet's SDK speaks those numbers, the tools build the bundle with theirs.
 * Null when the applet resolves no `Moksha` package or resolves the tools' own copy.
 */
async function sdkContracts(base, installed) {
  if (!installed) return null;
  const [theirs, ours] = await Promise.all([realpath(installed.root), realpath(OWN_ROOT)]);
  if (theirs === ours) return null;
  let file;
  try { file = createRequire(path.join(base, 'package.json')).resolve(`${PACKAGE}/contracts`); }
  catch (error) { throw toolError('INVALID_PACKAGE', `Cannot resolve ${PACKAGE}/contracts in ${installed.root}: ${error.message}`); }
  let compat;
  try { ({ COMPAT: compat } = await import(pathToFileURL(file).href)); }
  catch (error) { throw toolError('INVALID_PACKAGE', `Cannot load ${file}: ${error.message}`); }
  if (!compat || typeof compat !== 'object') throw toolError('INVALID_PACKAGE', `${file} exports no COMPAT table`);
  return compat;
}

/**
 * Compares the applet with these tools: its `applet.json` schemaVersion with the one the tools
 * read, and, when the applet resolves another copy of `Moksha` than the tools', that copy's
 * contract numbers (protocol, bundleFormat, adapterApi and manifestSchema) with the tools' ones.
 * The `Moksha` versions may differ while the contract numbers agree. Reads the files raw, so it
 * runs before the manifest parse.
 */
export async function appletCompat(base) {
  const manifest = await readJson(path.join(base, 'applet.json'));
  const pkg = await readJson(path.join(base, 'package.json'), { optional: true });
  const installed = await resolvedPackage(base);
  const applet = {
    manifestSchema: manifest?.schemaVersion ?? null,
    sdk: pkg?.dependencies?.[PACKAGE] ?? pkg?.devDependencies?.[PACKAGE] ?? null,
    installedSdk: installed?.json.version ?? null,
  };
  const mismatches = [];
  if (applet.manifestSchema !== COMPAT.manifestSchema) {
    mismatches.push({ field: 'schemaVersion', applet: applet.manifestSchema === null ? 'missing' : String(applet.manifestSchema), current: String(COMPAT.manifestSchema) });
  }
  const contracts = await sdkContracts(base, installed);
  if (contracts) {
    for (const field of CONTRACTS) {
      if (contracts[field] !== COMPAT[field]) mismatches.push({ field, applet: String(contracts[field] ?? 'missing'), current: String(COMPAT[field]), sdk: true });
    }
  }
  return { id: typeof manifest?.id === 'string' ? manifest.id : path.basename(base), applet, mismatches };
}

/** One line per mismatch, such as `schemaVersion 5 → 6`. */
export function formatMismatches(mismatches) {
  return mismatches.map(m => `  ${m.field} ${m.applet} → ${m.current}`).join('\n');
}

/** What to update when the applet's schemaVersion differs from the tools' one. */
function schemaAdvice(applet) {
  const tools = `Moksha ${TOOLS_VERSION} reads applet.json schemaVersion ${COMPAT.manifestSchema}`;
  if (typeof applet !== 'number') return `applet.json has no numeric schemaVersion; ${tools}. Set "schemaVersion": ${COMPAT.manifestSchema}.`;
  if (applet < COMPAT.manifestSchema) {
    return `applet.json has schemaVersion ${applet}; ${tools}. Update the applet: bring applet.json to schemaVersion ${COMPAT.manifestSchema}.`;
  }
  return `applet.json has schemaVersion ${applet}; ${tools}. Rebuild the local Moksha tools.`;
}

/** What to update when the applet's `Moksha` package builds other contract numbers than these tools. */
function sdkAdvice(installedVersion, mismatches) {
  const numbers = mismatches.map(m => `${m.field} ${m.applet}`).join(', ');
  const tools = mismatches.map(m => `${m.field} ${m.current}`).join(', ');
  const older = mismatches.every(m => Number(m.applet) < Number(m.current));
  const newer = mismatches.every(m => Number(m.applet) > Number(m.current));
  const update = older ? 'Update the applet with the local SDK artifacts.'
    : newer ? 'Update the tools to Moksha ' + installedVersion : 'Rebuild matching local SDK artifacts.';
  return `the applet resolves Moksha ${installedVersion} (${numbers}); these tools are Moksha ${TOOLS_VERSION} (${tools}). ${update}`;
}

/**
 * Fails with `APPLET_INCOMPATIBLE` when the applet's schemaVersion is not the one these tools read,
 * or when the `Moksha` package the applet resolves builds other contract numbers than these tools.
 */
export async function requireCompatible(base) {
  const result = await appletCompat(base);
  const schema = result.mismatches.find(m => m.field === 'schemaVersion');
  if (schema) throw toolError('APPLET_INCOMPATIBLE', `${result.id}: ${schemaAdvice(result.applet.manifestSchema)}`);
  const sdk = result.mismatches.filter(m => m.sdk);
  if (sdk.length) throw toolError('APPLET_INCOMPATIBLE', `${result.id}: ${sdkAdvice(result.applet.installedSdk, sdk)}`);
  return result;
}

/** The `compat` block of `bundle.json`: what the bundle was built against. */
export function bundleCompat(sdk, builtAt = new Date()) {
  return {
    manifestSchema: COMPAT.manifestSchema,
    bundleFormat: COMPAT.bundleFormat,
    protocol: COMPAT.protocol,
    adapterApi: COMPAT.adapterApi,
    sdk,
    tools: TOOLS_VERSION,
    builtAt: builtAt.toISOString().replace(/\.\d{3}Z$/, 'Z'),
  };
}
