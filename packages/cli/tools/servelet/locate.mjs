import { existsSync } from 'node:fs';
import { readFile, stat } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { validateServelet } from '@moksha/contracts';
import { CHECKOUT } from '../checkout.mjs';

/** An error with a code; the CLI prints `CODE: message` and exits with 1. */
export function toolError(code, message) { return Object.assign(new Error(message), { code }); }

/**
 * The Moksha repository checkout these tools run from, where the Go library and the templates sit
 * beside the packages, or null when they run from an installed package.
 */
export const MOKSHA_ROOT = process.env.MOKSHA_HOME || CHECKOUT;
/** The package directory. A packed package carries its own `go/servelet` and `templates` (see prepack.mjs). */
const PACKAGE_ROOT = fileURLToPath(new URL('../../', import.meta.url));

/**
 * `repository` in the Moksha checkout when these tools run from one, otherwise the package's own
 * copy `own`. The checkout wins, so a packed copy left in the package directory by `npm pack`
 * never hides later edits to the Go library or the templates. `marker` is a file that only the
 * real directory has.
 */
function repositoryOr(repository, own, marker) {
  if (MOKSHA_ROOT) {
    const checkout = path.join(MOKSHA_ROOT, repository);
    if (existsSync(path.join(checkout, marker))) return checkout;
  }
  return path.join(PACKAGE_ROOT, own);
}

export const GO_LIBRARY = repositoryOr(path.join('go', 'servelet'), path.join('go', 'servelet'), 'go.mod');
export const TEMPLATES = repositoryOr(path.join('factory', 'servelets', 'templates'), 'templates', path.join('go-default', 'main.go'));

async function isDirectory(directory) {
  try { return (await stat(directory)).isDirectory(); } catch { return false; }
}

/** Search independently per id, so local and shared servelets can coexist. */
async function* serveletRoots(appletDirectory, options) {
  const applet = path.resolve(appletDirectory);
  const local = path.join(applet, 'servelets');
  if (await isDirectory(local)) yield local;
  const env = (process.env.MOKSHA_SERVELETS_DIR ?? '').split(path.delimiter);
  for (const root of [...[options.servelets].flat(), ...env]) {
    if (root) yield path.resolve(root);
  }
  for (let directory = applet; path.dirname(directory) !== directory;) {
    directory = path.dirname(directory);
    const root = path.join(directory, 'servelets');
    if (await isDirectory(root)) yield root;
  }
}

/** First root for callers that need one directory. */
export async function serveletsRoot(appletDirectory, options = {}) {
  for await (const root of serveletRoots(appletDirectory, options)) return root;
  return null;
}

export async function locateServelet(appletDirectory, id, options = {}) {
  const tried = new Set();
  for await (const root of serveletRoots(appletDirectory, options)) {
    const directory = path.join(root, id);
    if (tried.has(directory)) continue;
    tried.add(directory);
    if (await isDirectory(directory)) return directory;
  }
  const where = [...tried].join(', ') || `servelets/${id} in ${path.resolve(appletDirectory)} and its ancestors`;
  throw toolError('SERVELET_NOT_FOUND', `Servelet ${id} not found; looked in ${where}. Pass --servelets <dir> or set MOKSHA_SERVELETS_DIR.`);
}

/** Reads and validates `servelet.json`; its id must equal the directory name. */
export async function readServelet(directory) {
  const file = path.join(directory, 'servelet.json');
  let json;
  try { json = JSON.parse(await readFile(file, 'utf8')); }
  catch (error) { throw toolError('INVALID_SERVELET', `Cannot read ${file}: ${error.message}`); }
  const result = validateServelet(json);
  if ('errors' in result) throw toolError('INVALID_SERVELET', `${file}:\n${result.errors.map(e => `  ${e.path || '/'} ${e.message}`).join('\n')}`);
  if (result.value.id !== path.basename(path.resolve(directory))) {
    throw toolError('INVALID_SERVELET', `${file}: id ${result.value.id} must equal the directory name ${path.basename(path.resolve(directory))}`);
  }
  return result.value;
}
