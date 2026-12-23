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
// tools/build/local.mjs stages both directories in the packed CLI.
const PACKAGE_ROOT = fileURLToPath(new URL('../../', import.meta.url));

function repositoryOr(repository, own, marker) {
  const base = MOKSHA_ROOT ? path.join(MOKSHA_ROOT, repository) : path.join(PACKAGE_ROOT, own);
  if (!path.isAbsolute(base) || !existsSync(path.join(base, marker))) {
    throw toolError('LOCAL_BUILD', 'Set MOKSHA_HOME to the workspace and run npm run build:local there.');
  }
  return base;
}

export const goLibrary = () => repositoryOr(path.join('sdk', 'servelet', 'go'), path.join('sdk', 'servelet', 'go'), 'go.mod');
export const templates = () => repositoryOr('cli/moksha/templates/servelets', 'templates/servelets', path.join('go-default', 'main.go'));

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
