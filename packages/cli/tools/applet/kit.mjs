import { mkdir, readFile, readdir, writeFile, lstat } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { readFileSync } from 'node:fs';
import { generateReference } from './reference.mjs';
import { createHash } from 'node:crypto';
import { COMPAT, runtime } from '@moksha/contracts';
import { toolError as creatorError } from './manifest.mjs';
import { TOOLS_VERSION } from './compat.mjs';
import { CHECKOUT } from '../checkout.mjs';

export const VERSIONS = Object.freeze({ sdk: TOOLS_VERSION, format: 1, compat: COMPAT });
export async function validateDestination(directory) {
  // Refuse redirects inside the output path before creating anything.
  const destination = path.resolve(directory);
  for (let dir = destination; dir !== path.dirname(dir); dir = path.dirname(dir)) {
    if (process.platform === 'darwin' && ['/var', '/tmp'].includes(dir)) break;
    try { await directoryOnly(dir); }
    catch (error) { if (error.code !== 'ENOENT') throw error; }
  }
}

export async function emptyDirectory(directory) {
  await validateDestination(directory);
  const target = path.resolve(directory);
  try {
    const info = await lstat(target);
    if (!info.isDirectory() || info.isSymbolicLink() || (await readdir(target)).length) throw creatorError('TARGET_NOT_EMPTY', 'Choose a new or empty ordinary directory');
  } catch (error) { if (error.code !== 'ENOENT') throw error; await mkdir(target, { recursive: true }); }
  return target;
}
const source = CHECKOUT ? path.join(CHECKOUT, 'factory') : fileURLToPath(new URL('../../factory/', import.meta.url));
const examples = {
  "kotlin": "examples/kotlin.kt",
  "java": "examples/java.java",
  "flutter": "examples/flutter.dart",
  "react-native": "examples/react-native.js",
  "web": "examples/web.js",
  "react-web": "examples/react-web.jsx"
};
export const targets = [...Object.keys(examples), 'servelet'];
const topics = 'safety discovery adapter data actions navigation design performance media debug verification records distribution'.split(' ');
const tasks = 'scope-and-inspect create-applet adapt-website design-screen implement-interaction build-servelet customize-applet profile-performance debug-run verify-applet'.split(' ');
const digest = data => createHash('sha256').update(data).digest('hex');
export function api(target) {
  if (target !== undefined && !Object.hasOwn(examples, target)) throw creatorError('USAGE', 'Choose an applet target');
  const references = CHECKOUT ? generateReference(CHECKOUT)
    : JSON.parse(readFileSync(new URL('./reference.json', import.meta.url), 'utf8'));
  if (!target) return { ...wire(), targets: references };
  const selected = references[target];
  if (selected.manifest.mode === 'hosted') return selected;
  // Include just the embedded manifest and the declarations it references.
  const definitions = {};
  const pending = new Set(['Applet']);
  for (const name of pending) {
    const schema = runtime.definitions[name];
    definitions[name] = schema;
    for (const [, ref] of JSON.stringify(schema).matchAll(/"\$ref":"#\/\$defs\/(\w+)"/g)) pending.add(ref);
  }
  return { ...selected, definitions };
}

function wire() {
  const { CONTRACT, definitions, operations, events, signatures } = runtime;
  return { CONTRACT, definitions, operations, events, signatures };
}

async function directoryOnly(dir) {
  if (!(await lstat(dir)).isDirectory()) throw creatorError('KIT_MISMATCH', 'Expected an ordinary Factory directory');
}

async function readSource(name) {
  let dir = source;
  await directoryOnly(dir);
  for (const part of name.split('/').slice(0, -1)) {
    dir = path.join(dir, part);
    await directoryOnly(dir);
  }
  const file = path.join(source, name);
  if (!(await lstat(file)).isFile()) throw creatorError('KIT_MISMATCH', 'Unsafe Factory source ' + name);
  return readFile(file, 'utf8');
}

export async function contents(target) {
  if (!targets.includes(target)) throw creatorError('USAGE', 'Choose a Factory target from ' + targets.join(', '));
  const stack = target === 'servelet' ? 'servelets/service.md' : 'stacks/' + target + '.md';
  const service = target === 'servelet';
  const routes = Object.fromEntries((service ? ['build-servelet'] : tasks).map(name => [name, 'skills/' + name + '/SKILL.md']));
  const names = service ? ['servelets/AGENTS.md', 'servelets/service.md', 'servelets/verify.md',
    'common/safety.md', 'common/records.md', ...Object.values(routes)] :
    ['AGENTS.md', 'applets/AGENTS.md', 'servelets/AGENTS.md', 'servelets/service.md', 'servelets/verify.md',
    ...topics.map(name => 'common/' + name + '.md'), ...Object.values(routes)];
  if (target !== 'servelet') names.push(stack, examples[target]);
  const files = new Map();
  for (const name of names) files.set(name, await readSource(name));
  if (service) files.set('AGENTS.md', await readSource('service-entry.md'));
  const index = {
    ...VERSIONS, target, stack, tasks: routes, contractHash: digest(JSON.stringify(wire())),
    files: Object.fromEntries([...files].map(([name, data]) => [name, digest(data)])),
  };
  files.set('kit.json', JSON.stringify(index, null, 2) + '\n');
  return files;
}

export async function exportKit(directory, target = 'web') {
  const files = await contents(target);
  const root = await emptyDirectory(directory);
  for (const [name, data] of files) {
    const file = path.join(root, name);
    await mkdir(path.dirname(file), { recursive: true });
    await writeFile(file, data, { flag: 'wx' });
  }
  return verifyKit(root, target);
}

async function readIndex(root) {
  const file = path.join(root, 'kit.json');
  await directoryOnly(root);
  if (!(await lstat(file)).isFile()) throw creatorError('KIT_MISMATCH', 'Invalid kit index');
  const data = await readFile(file, 'utf8');
  let index;
  try { index = JSON.parse(data); } catch { /* report invalid metadata below */ }
  if (!targets.includes(index?.target)) throw creatorError('KIT_MISMATCH', 'Invalid Factory index or target');
  return index;
}

// Never resolve paths supplied by a project index. Walk ordinary entries and
// compare their relative names against expected digests or the CLI allowlist.
async function compare(root, files, strict) {
  async function visit(prefix) {
    for (const child of await readdir(path.join(root, prefix), { withFileTypes: true })) {
      const name = prefix + child.name;
      if (!strict && child.isFile() && (name === 'kit.json' || ['.DS_Store', 'Thumbs.db'].includes(child.name))) continue;
      if (child.isDirectory() && [...files.keys()].some(key => key.startsWith(name + '/'))) {
        await visit(name + '/');
      } else if (child.isFile() && files.has(name)) {
        const data = await readFile(path.join(root, name), 'utf8');
        if (files.get(name) !== (strict ? data : digest(data))) throw creatorError('KIT_MISMATCH', 'Changed Factory entry ' + name);
        files.delete(name);
      } else throw creatorError('KIT_MISMATCH', 'Unexpected Factory entry ' + name);
    }
  }
  await visit('');
  if (files.size) throw creatorError('KIT_MISMATCH', 'Missing Factory entry ' + files.keys().next().value);
}

export async function verifyKit(directory, target) {
  const root = path.resolve(directory);
  try {
    const index = await readIndex(root);
    if (target && target !== index.target) throw creatorError('KIT_MISMATCH', 'Unexpected Factory target');
    await compare(root, await contents(index.target), true);
    return { directory: root, target: index.target, ...VERSIONS };
  } catch (error) {
    if (error.code === 'ENOENT') throw creatorError('KIT_MISMATCH', 'Missing Factory directory or index');
    throw error;
  }
}

// No index means this directory is unrelated to the builder kit.
export async function projectKit(root, target, sdk = TOOLS_VERSION, { inherited = false } = {}) {
  const refresh = 'Run moksha applet kit export --target ' + target + ' --out <new-directory> and replace the generated kit.';
  let index;
  try { index = await readIndex(root); }
  catch (error) {
    if (error.code === 'ENOENT' || inherited) return null;
    throw creatorError('KIT_MISMATCH', error.message + '. ' + refresh);
  }
  // Ancestors can belong to a different applet or another tool entirely.
  if (inherited && (index.target !== target || !index.contractHash || !index.files || !index.compat)) return null;
  if (index.target !== target || index.sdk !== sdk || index.format !== VERSIONS.format ||
      index.contractHash !== digest(JSON.stringify(wire())) ||
      Object.keys(COMPAT).some(key => index.compat?.[key] !== COMPAT[key])) {
    if (inherited) return ['Shared Factory version differs. Export a matching kit into this applet directory.'];
    throw creatorError('KIT_MISMATCH', 'Factory target, SDK or contract mismatch. ' + refresh);
  }
  try {
    await compare(root, new Map(Object.entries(index.files)), false);
    const current = JSON.parse((await contents(target)).get('kit.json'));
    if (JSON.stringify(index) === JSON.stringify(current)) return [];
  } catch {
    return ['Factory contents differ from their index. ' + refresh];
  }
  return ['Factory guidance differs from this CLI. ' + refresh];
}

export async function stageKit(directory, target) {
  await exportKit(path.join(directory, 'factory'), target);
  await writeFile(path.join(directory, 'AGENTS.md'),
    '# Project instructions\n\nUse [Factory](factory/AGENTS.md) for ' + target + '. Keep project decisions here or in .specs.\n', { flag: 'wx' });
  const specs = path.join(directory, '.specs');
  await mkdir(specs, { recursive: true });
  await writeFile(path.join(specs, 'current.md'),
    '# ' + target + ' project\n\nGenerated sample only. No journey verified.\n\n## Goals and exclusions\n\n## Origins and navigation\n\n## Ownership and effects\n\n## Checks and gaps\n', { flag: 'wx' });
  await writeFile(path.join(specs, 'change-template.md'),
    '# Change\n\n## Journey\n\n## Implementation\n\n## Observed checks\n\n## Remaining risks\n', { flag: 'wx' });
  await writeFile(path.join(specs, 'decisions.md'),
    '# Decisions\n\nRecord the date, choice, alternative, reason and consequence for each decision.\n', { flag: 'wx' });
}
