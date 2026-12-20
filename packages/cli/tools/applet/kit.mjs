import { mkdir, readFile, readdir, writeFile, lstat } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { COMPAT, runtime } from '@moksha/contracts';
import { toolError as creatorError } from './manifest.mjs';
import { TOOLS_VERSION } from './compat.mjs';
import { CHECKOUT } from '../checkout.mjs';

export const VERSIONS = Object.freeze({ sdk: TOOLS_VERSION, format: 1, compat: COMPAT });
export async function emptyDirectory(directory) {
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
export function api() {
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
  const routes = Object.fromEntries(tasks.map(name => [name, 'skills/' + name + '/SKILL.md']));
  const names = ['AGENTS.md', 'applets/AGENTS.md', 'servelets/AGENTS.md', 'servelets/service.md',
    ...topics.map(name => 'common/' + name + '.md'), ...Object.values(routes)];
  if (target !== 'servelet') names.push(stack, examples[target]);
  const files = new Map();
  for (const name of names) files.set(name, await readSource(name));
  const index = {
    ...VERSIONS, target, stack, tasks: routes, contractHash: digest(JSON.stringify(api())),
    files: Object.fromEntries([...files].map(([name, data]) => [name, digest(data)])),
  };
  files.set('kit.json', JSON.stringify(index, null, 2) + '\n');
  return files;
}

export async function exportKit(directory, target = 'web') {
  const files = await contents(target);
  // Refuse redirects inside the output path before creating anything.
  const destination = path.resolve(directory);
  for (let dir = destination; dir !== path.dirname(dir); dir = path.dirname(dir)) {
    if (process.platform === 'darwin' && ['/var', '/tmp'].includes(dir)) break;
    try { await directoryOnly(dir); }
    catch (error) { if (error.code !== 'ENOENT') throw error; }
  }
  const root = await emptyDirectory(directory);
  for (const [name, data] of files) {
    const file = path.join(root, name);
    await mkdir(path.dirname(file), { recursive: true });
    await writeFile(file, data, { flag: 'wx' });
  }
  return verifyKit(root, target);
}

export async function verifyKit(directory, target) {
  const root = path.resolve(directory);
  await directoryOnly(root);
  const index = path.join(root, 'kit.json');
  if (!(await lstat(index)).isFile()) throw creatorError('KIT_MISMATCH', 'Invalid kit index');
  const selected = target ?? JSON.parse(await readFile(index, 'utf8')).target;
  const files = await contents(selected);
  async function visit(prefix) {
    const children = await readdir(path.join(root, prefix), { withFileTypes: true });
    for (const child of children) {
      const name = prefix + child.name;
      if (child.isDirectory() && [...files.keys()].some(key => key.startsWith(name + '/'))) {
        await visit(name + '/');
      } else if (child.isFile() && files.has(name) && await readFile(path.join(root, name), 'utf8') === files.get(name)) {
        files.delete(name);
      } else throw creatorError('KIT_MISMATCH', 'Unexpected or stale Factory entry ' + name);
    }
  }
  await visit('');
  if (files.size) throw creatorError('KIT_MISMATCH', 'Missing Factory entry ' + files.keys().next().value);
  return { directory: root, target: selected, ...VERSIONS };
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
