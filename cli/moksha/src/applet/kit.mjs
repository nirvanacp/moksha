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
const source = fileURLToPath(new URL('../../templates/', import.meta.url));
const examples = {
  "kotlin": "examples/kotlin.kt",
  "java": "examples/java.java",
  "flutter": "examples/flutter.dart",
  "react-native": "examples/react-native.js",
};
export const targets = [...Object.keys(examples), 'servelet'];
const digest = data => createHash('sha256').update(data).digest('hex');
export function api(target) {
  if (target !== undefined && !Object.hasOwn(examples, target)) throw creatorError('USAGE', 'Choose an applet target');
  const references = CHECKOUT ? generateReference(CHECKOUT)
    : JSON.parse(readFileSync(new URL('./reference.json', import.meta.url), 'utf8'));
  if (!target) return { ...wire(), targets: references };
  const selected = references[target];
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
  if (!(await lstat(dir)).isDirectory()) throw creatorError('KIT_MISMATCH', 'Expected an ordinary kit directory');
}

async function readSource(name) {
  let dir = source;
  await directoryOnly(dir);
  for (const part of name.split('/').slice(0, -1)) {
    dir = path.join(dir, part);
    await directoryOnly(dir);
  }
  const file = path.join(source, name);
  if (!(await lstat(file)).isFile()) throw creatorError('KIT_MISMATCH', 'Unsafe kit source ' + name);
  return readFile(file, 'utf8');
}

export async function contents(target) {
  if (!targets.includes(target)) throw creatorError('USAGE', 'Choose a kit target from ' + targets.join(', '));
  const files = new Map();
  const example = target === 'servelet' ? 'servelets/go-default/main.go' : examples[target];
  if (target === 'servelet') {
    for (const name of ['main.go', 'store.go', 'go.mod', 'servelet.json', 'checks.json', 'README.md', 'gitignore']) {
      const file = 'servelets/go-default/' + name;
      files.set(file, await readSource(file));
    }
  } else {
    files.set(example, await readSource(example));
    files.set('api.json', JSON.stringify(api(target), null, 2) + '\n');
  }
  const index = {
    ...VERSIONS, target, stack: example, tasks: {}, contractHash: digest(JSON.stringify(wire())),
    files: Object.fromEntries([...files].map(([name, data]) => [name, digest(data)])),
  };
  files.set('kit.json', JSON.stringify(index, null, 2) + '\n');
  return files;
}

export async function exportKit(directory, target = 'kotlin') {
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
  if (!targets.includes(index?.target)) throw creatorError('KIT_MISMATCH', 'Invalid kit index or target');
  return index;
}

// Never resolve paths supplied by a project index. Walk ordinary entries and
// compare their relative names against the CLI allowlist.
async function compare(root, files) {
  async function visit(prefix) {
    for (const child of await readdir(path.join(root, prefix), { withFileTypes: true })) {
      const name = prefix + child.name;
      if (child.isDirectory() && [...files.keys()].some(key => key.startsWith(name + '/'))) {
        await visit(name + '/');
      } else if (child.isFile() && files.has(name)) {
        const data = await readFile(path.join(root, name), 'utf8');
        if (files.get(name) !== data) throw creatorError('KIT_MISMATCH', 'Changed kit entry ' + name);
        files.delete(name);
      } else throw creatorError('KIT_MISMATCH', 'Unexpected kit entry ' + name);
    }
  }
  await visit('');
  if (files.size) throw creatorError('KIT_MISMATCH', 'Missing kit entry ' + files.keys().next().value);
}

export async function verifyKit(directory, target) {
  const root = path.resolve(directory);
  try {
    const index = await readIndex(root);
    if (target && target !== index.target) throw creatorError('KIT_MISMATCH', 'Unexpected kit target');
    await compare(root, await contents(index.target));
    return { directory: root, target: index.target, ...VERSIONS };
  } catch (error) {
    if (error.code === 'ENOENT') throw creatorError('KIT_MISMATCH', 'Missing kit directory or index');
    throw error;
  }
}

export async function stageProject(directory, target) {
  if (target !== 'servelet') {
    const files = {
      'AGENTS.md': `# Applet instructions

This ${target} applet uses moksha.json and page.ts. Read mstack/START.md from the project or the matching Moksha checkout. Follow the selected guide's safety and repository instructions.

Read SPEC.md for the intended experience and TODO.md for open work. Reconcile affected tasks when interpreting the spec, implementing features or confirming existing behavior. For applet commits follow skills/mstack-commit/SKILL.md in MStack. Keep the detailed change record in the commit body.
`,
      'SPEC.md': `# Applet specification

## Goals and exclusions

## Journeys, navigation and themes

## Origins, account ownership and effects

## Acceptance and recovery
`,
      'TODO.md': `# Applet tasks

- [ ] Describe the first journey, its limits and its acceptance criteria in SPEC.md.
- [ ] Confirm the theme selection and record the initial theme.
- [ ] Implement the first journey and verify its return and failure paths.
`,
    };
    for (const [name, contents] of Object.entries(files)) {
      await writeFile(path.join(directory, name), contents, { flag: 'wx' });
    }
    return;
  }

  await writeFile(path.join(directory, 'AGENTS.md'),
    '# Project instructions\n\nFor Moksha tasks read .specs/current.md and follow mstack/START.md when installed. This project targets ' + target + '. Keep project decisions here or in .specs.\n', { flag: 'wx' });
  const specs = path.join(directory, '.specs');
  await mkdir(specs, { recursive: true });
  await writeFile(path.join(specs, 'current.md'),
    '# ' + target + ' project\n\nGenerated sample only. No journey verified.\n\n## Goals and exclusions\n\n## Origins and navigation\n\n## Ownership and effects\n\n## Checks and gaps\n', { flag: 'wx' });
  await writeFile(path.join(specs, 'change-template.md'),
    '# Change\n\n## Journey\n\n## Implementation\n\n## Observed checks\n\n## Remaining risks\n', { flag: 'wx' });
  await writeFile(path.join(specs, 'decisions.md'),
    '# Decisions\n\nRecord the date, choice, alternative, reason and consequence for each decision.\n', { flag: 'wx' });
}
