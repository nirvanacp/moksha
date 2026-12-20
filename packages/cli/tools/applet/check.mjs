import { spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { mkdtemp, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import os from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { gzipSync } from 'node:zlib';
import { build } from 'esbuild';
import { MAX_APPLET_DEPTH } from './repo.mjs';
import { checkServelet } from '../servelet/index.mjs';
import { containedFile, readApplet, requireValue, toolError } from './manifest.mjs';
import { requireCompatible, TOOLS_TABLE } from './compat.mjs';

const require = createRequire(import.meta.url);

/** esbuild plugin: the page script runs in website pages, where the React bindings have no place. */
export const noReactInPage = {
  name: 'hacklet-no-react-in-page',
  setup(builder) {
    builder.onResolve({ filter: /^@moksha\/react$/ }, args => ({
      errors: [{ text: `The page script must not import ${args.path} (imported by ${args.importer})` }],
    }));
  },
};

const PAGE_ENTRY = 'hacklet:page-entry';

/**
 * esbuild plugin: the page script's entry, which starts the page agent with the applet's page
 * module, or with none when `page` is undefined. The applet's module stays a plain definition
 * that tooling can import.
 */
export function pageEntry(base, page) {
  const contents = page === undefined
    ? 'import { startAgent } from "@moksha/page";\nstartAgent();\n'
    : `import { startAgent } from "@moksha/page";\nimport definition from ${JSON.stringify('./' + page)};\nstartAgent(definition);\n`;
  return {
    name: 'hacklet-page-entry',
    setup(builder) {
      builder.onResolve({ filter: /^hacklet:page-entry$/ }, () => ({ path: PAGE_ENTRY, namespace: 'hacklet' }));
      builder.onLoad({ filter: /.*/, namespace: 'hacklet' }, () => ({ resolveDir: base, loader: 'js', contents }));
    },
  };
}

export { PAGE_ENTRY };

const buildErrors = error => error.errors?.map(e => e.text).join('; ') ?? error.message;

/** Runs a project command from `build` through the shell in the applet directory. */
export function runCommand(base, command, label) {
  const result = spawnSync(command, { cwd: base, shell: true, encoding: 'utf8', maxBuffer: 16 * 1024 * 1024 });
  requireValue(!result.error && result.status === 0, `${label} \`${command}\` failed\n${result.stdout ?? ''}${result.stderr ?? ''}`.trimEnd());
}

/**
 * Type checks the applet: the project's own `build.check` command when it declares one (for
 * example `vue-tsc --noEmit`), otherwise `tsc --noEmit` when it has a `tsconfig.json`.
 */
function typeCheck(base, check) {
  if (check !== undefined) return runCommand(base, check, 'build.check');
  if (!existsSync(path.join(base, 'tsconfig.json'))) return;
  const compiler = path.join(path.dirname(require.resolve('typescript/package.json')), 'lib/tsc.js');
  const result = spawnSync(process.execPath, [compiler, '-p', 'tsconfig.json', '--noEmit'], { cwd: base, encoding: 'utf8', maxBuffer: 4 * 1024 * 1024 });
  requireValue(!result.error && result.status === 0, `TypeScript check failed\n${result.stdout ?? ''}${result.stderr ?? ''}`);
}

/**
 * Bundles the page module for Node and imports it. This runs the applet's own code. Returns
 * the definition and the applet's own source files the module is built from.
 */
async function importPageModule(base, page) {
  let result;
  try {
    result = await build({
      absWorkingDir: base, entryPoints: [path.join(base, page)], bundle: true, write: false, format: 'esm', platform: 'node', metafile: true,
      logLevel: 'silent', plugins: [noReactInPage], loader: { '.css': 'empty' }, define: { __HACKLET_DEBUG__: 'false' },
    });
  } catch (error) {
    requireValue(false, `Page module ${page}: ${buildErrors(error)}`);
  }
  const directory = await mkdtemp(path.join(os.tmpdir(), 'hacklet-check-'));
  try {
    const file = path.join(directory, 'page.mjs');
    await writeFile(file, result.outputFiles[0].contents);
    const module = await import(pathToFileURL(file).href);
    const files = Object.keys(result.metafile.inputs)
      .filter(input => !input.includes(':') && !input.split('/').includes('node_modules') && !input.startsWith('..'));
    return { definition: module.default, files };
  } catch (error) {
    throw toolError('PAGE_MODULE_INVALID', `Page module ${page} failed to load: ${error.message}`);
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
}

/** Builds the page script as the build does, to report browser bundling errors here. Returns its bytes. */
async function bundlePageScript(base, page) {
  try {
    const result = await build({
      absWorkingDir: base, entryPoints: [PAGE_ENTRY], bundle: true, write: false, format: 'iife', platform: 'browser',
      target: 'es2022', minify: true, legalComments: 'none',
      logLevel: 'silent', plugins: [pageEntry(base, page), noReactInPage], define: { __HACKLET_DEBUG__: 'false' },
    });
    return Buffer.from(result.outputFiles[0].contents);
  } catch (error) {
    requireValue(false, `Page script: ${buildErrors(error)}`);
  }
}

/**
 * Size budgets, in gzip bytes. The page script runs in every website page the applet opens, and
 * the UI's JavaScript loads before its first screen. In November 2026 the largest bundled applet
 * used about 120 KiB and 31 KiB, so an applet over these has grown well past its peers.
 */
export const FOREGROUND_JS_BUDGET = 350 * 1024;
export const PAGE_SCRIPT_BUDGET = 100 * 1024;

const kib = bytes => `${(bytes / 1024).toFixed(1)} KiB`;

/**
 * Contexts past this many draw a warning. Every started context is a live website in memory, and
 * the websites' WebViews share one renderer process; on a 4 GB phone a few heavy sites are enough
 * for Android to trim or kill it, which stops the applet until the person reloads it.
 */
export const CONTEXTS_ADVISED = 3;

/** A warning for a manifest with more than `CONTEXTS_ADVISED` contexts, naming the ones not lazy. */
export function contextWarnings(manifest) {
  const contexts = manifest.contexts ?? [];
  if (contexts.length <= CONTEXTS_ADVISED) return [];
  const eager = contexts.slice(1).filter(context => context.start !== 'lazy').map(context => context.id);
  const lazy = eager.length === 0 ? '' : `; start ${eager.join(', ')} "lazy"`;
  return [`applet.json declares ${contexts.length} contexts, over ${CONTEXTS_ADVISED}: each is a live website in memory, so keep only the ones the app needs${lazy}`];
}

/**
 * Warnings for bundle sizes over budget: `foreground` is the built UI's files by path (its `.js`
 * and `.mjs` files count, compressed one by one), `page` the page script's bytes. Either may be
 * null when it is not known.
 */
export function sizeWarnings({ foreground = null, page = null, from = '' }) {
  const warnings = [];
  if (foreground) {
    let size = 0;
    for (const [name, bytes] of foreground) if (['.js', '.mjs'].includes(path.extname(name))) size += gzipSync(bytes).length;
    if (size > FOREGROUND_JS_BUDGET) {
      warnings.push(`The UI's JavaScript${from} is ${kib(size)} gzip, over the ${kib(FOREGROUND_JS_BUDGET)} budget: split or drop large dependencies`);
    }
  }
  if (page) {
    const size = gzipSync(page).length;
    if (size > PAGE_SCRIPT_BUDGET) {
      warnings.push(`The page script is ${kib(size)} gzip, over the ${kib(PAGE_SCRIPT_BUDGET)} budget: it runs in every website page, so keep the page module small`);
    }
  }
  return warnings;
}

/** The UI's JavaScript files of the applet's last build in `dist/`, by path, or null without one. */
async function lastBuildForeground(base) {
  const revision = path.join(base, 'dist', 'revision');
  if (!existsSync(path.join(base, 'dist', '.hacklet-output'))) return null;
  const files = new Map();
  const walk = async (directory, prefix) => {
    for (const entry of await readdir(directory, { withFileTypes: true })) {
      const name = prefix + entry.name;
      if (entry.isDirectory()) await walk(path.join(directory, entry.name), `${name}/`);
      else if (entry.isFile() && name !== 'page.js' && ['.js', '.mjs'].includes(path.extname(name))) files.set(name, await readFile(path.join(directory, entry.name)));
    }
  };
  try { await walk(revision, ''); } catch { return null; }
  return files;
}

const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const ICON_MAX_BYTES = 256 * 1024;

/** Checks `shell.icon`: a square PNG of 192 to 1024 px and at most 256 KiB, copied by the build from `assets/`. */
async function checkIcon(base, icon) {
  const fail = message => { throw toolError('INVALID_MANIFEST', `/shell/icon: ${message}`); };
  const file = await containedFile(base, icon).catch(() => fail(`file ${icon} does not exist in the applet`));
  const bytes = await readFile(file);
  if (bytes.length > ICON_MAX_BYTES) fail(`${icon} is ${bytes.length} bytes; the limit is ${ICON_MAX_BYTES}`);
  if (bytes.length < 24 || !bytes.subarray(0, 8).equals(PNG_SIGNATURE) || bytes.toString('latin1', 12, 16) !== 'IHDR') {
    fail(`${icon} is not a PNG file`);
  }
  const width = bytes.readUInt32BE(16), height = bytes.readUInt32BE(20);
  if (width !== height) fail(`${icon} is ${width}x${height}; it must be square`);
  if (width < 192 || width > 1024) fail(`${icon} is ${width} px wide; it must be 192 to 1024 px`);
}

const isAsync = fn => typeof fn === 'function' && fn.constructor?.name === 'AsyncFunction';

/** Reader and command names of a page module, and the readers with an `async` function. */
function describePageModule(definition) {
  const asyncReads = [];
  for (const [name, reader] of Object.entries(definition.readers ?? {})) {
    if (Object.values(reader ?? {}).some(isAsync)) asyncReads.push(name);
  }
  return {
    module: { readers: Object.keys(definition.readers ?? {}), commands: Object.keys(definition.commands ?? {}) },
    asyncReads,
  };
}

/** Names a page module may not reach into: the website's framework state and the extension world of an engine. */
const PAGE_WORLD = "page modules read the DOM, not the website's JavaScript";
const SAME_ON_BOTH = 'page modules run the same in WebView and GeckoView and do not branch on the browser';

/**
 * What a page module's own files must not use, each with the reason it is refused. Rules match
 * the code with comments and the contents of strings, templates and regular expressions blanked,
 * so a selector or a message that names one of these words passes. A rule with `strings` also
 * matches inside strings, because its name is read by a string key, such as `el["__reactFiber$x"]`.
 */
/**
 * An import of a UI framework, matched with strings kept: `from "x"`, `import "x"`, `import("x")`
 * and `require("x")`, including the framework's subpaths and scoped packages.
 */
const UI_FRAMEWORK_IMPORT = /(?:\bfrom\s*|\bimport\s*\(?\s*|\brequire\s*\(\s*)["'](react|react-dom|preact|vue|svelte|solid-js|lit|lit-html|lit-element|mithril|inferno|@angular\/[^"'/]+|@(?:preact|vue|sveltejs|lit)\/[^"'/]+|@moksha\/react)(?:\/[^"']*)?["']/;

const PAGE_MODULE_RULES = [
  { strings: true, pattern: UI_FRAMEWORK_IMPORT, reason: name => `imports ${name}; page modules run in the website page and use no UI framework` },
  { pattern: /\beval\s*\(/, reason: () => 'calls eval' },
  { pattern: /\bnew\s+Function\b/, reason: () => 'uses new Function' },
  { pattern: /\bfetch\s*\(/, reason: () => 'calls fetch; page modules issue no requests of their own (they may copy the website\'s own responses with page.net.tap)' },
  { pattern: /\bXMLHttpRequest\b/, reason: () => 'uses XMLHttpRequest; page modules issue no requests of their own (they may copy the website\'s own responses with page.net.tap)' },
  { pattern: /\bdocument\.cookie\b/, reason: () => 'reads document.cookie' },
  { pattern: /\b(localStorage|sessionStorage|indexedDB)\b/, reason: name => `uses ${name}; page modules keep no storage` },
  { pattern: /\b(wrappedJSObject|unsafeWindow|cloneInto|exportFunction)\b/, reason: name => `uses ${name}; ${PAGE_WORLD}` },
  // React's keys end in a random suffix, so they are found by a string; `#__NEXT_DATA__` is also a script element's id, which a module may read.
  { strings: true, pattern: /(__reactFiber|__reactProps|__reactInternalInstance)/, reason: name => `reads ${name}; ${PAGE_WORLD}` },
  { pattern: /\b(__vue__|__NEXT_DATA__|__NUXT__)\b/, reason: name => `reads ${name}; ${PAGE_WORLD}` },
  { pattern: /\b((?:browser|chrome)\s*\.\s*(?:runtime|storage))\b/, reason: name => `uses ${name.replace(/\s/g, '')}; page modules use no browser extension APIs` },
  { pattern: /\bnavigator\s*\.\s*(userAgent|userAgentData|vendor|platform|appVersion)\b/, reason: name => `reads navigator.${name}; ${SAME_ON_BOTH}` },
  { strings: true, pattern: /\bnavigator\s*\[\s*["'`](userAgent|userAgentData|vendor|platform|appVersion)["'`]\s*\]/, reason: name => `reads navigator.${name}; ${SAME_ON_BOTH}` },
  { pattern: /\b(userAgentData)\b/, reason: name => `reads navigator.${name}; ${SAME_ON_BOTH}` },
  { pattern: /\{[^}]*\b(userAgent)\b[^}]*\}\s*=\s*(?:(?:window|globalThis|self)\s*\.\s*)?navigator\b/, reason: name => `reads navigator.${name}; ${SAME_ON_BOTH}` },
];

/** Words before which a `/` starts a regular expression rather than a division. */
const REGEX_KEYWORDS = new Set(['return', 'typeof', 'case', 'do', 'else', 'in', 'of', 'void', 'yield', 'await', 'delete', 'throw', 'new', 'instanceof']);

/**
 * Two copies of a source file with the same length and line breaks: `text` has comments blanked,
 * and `code` also has the contents of strings, templates (outside `${}`) and regular expressions
 * blanked. A small scanner, not a parser: it tells a regular expression from a division by the
 * code before it.
 */
function maskSource(source) {
  const code = source.split(''), text = source.split('');
  const n = source.length;
  const blank = (array, i) => { if (i < n && array[i] !== '\n') array[i] = ' '; };
  const comment = i => { blank(code, i); blank(text, i); };
  /** Open `${` expressions inside templates, each with its count of open braces. */
  const braces = [];
  let last = -1; // index of the last code character that is not a space

  function regexAllowed() {
    if (last < 0) return true;
    const c = source[last];
    if (/[\w$]/.test(c)) {
      let start = last;
      while (start > 0 && /[\w$]/.test(source[start - 1])) start--;
      return REGEX_KEYWORDS.has(source.slice(start, last + 1));
    }
    // After `x++`, `x--` or a TypeScript non-null `x!`, a `/` divides.
    if ((c === '+' || c === '-') && source[last - 1] === c) return false;
    if (c === '!' && last > 0 && /[\w$)\]]/.test(source[last - 1])) return false;
    return /[(,=:[!&|?{};+\-*%<>~^]/.test(c);
  }
  /**
   * Blanks a quoted string's contents from `i`, its opening quote; returns the index after it.
   * A quote without its closing quote on the same line was misread (it sits in a regular
   * expression read as a division), so it is left as code and scanning continues after it.
   */
  function string(i, quote) {
    let j = i + 1;
    while (j < n && source[j] !== quote && source[j] !== '\n') j += source[j] === '\\' ? 2 : 1;
    if (j >= n || source[j] !== quote) return i + 1;
    for (let k = i + 1; k < j; k++) blank(code, k);
    return j + 1;
  }
  /** Blanks template text from `i` until its end or a `${`; returns the index after the delimiter. */
  function template(i) {
    let j = i;
    while (j < n) {
      if (source[j] === '\\') { blank(code, j); blank(code, j + 1); j += 2; continue; }
      if (source[j] === '`') return j + 1;
      if (source[j] === '$' && source[j + 1] === '{') { braces.push(0); return j + 2; }
      blank(code, j++);
    }
    return j;
  }
  /**
   * Blanks a regular expression's body from `i`, its opening slash; returns the index after it.
   * A slash without its closing slash on the same line was a division, so scanning continues
   * after it.
   */
  function regex(i) {
    let j = i + 1, inClass = false;
    while (j < n && source[j] !== '\n') {
      const c = source[j];
      if (c === '\\') { if (source[j + 1] === '\n') break; j += 2; continue; }
      if (c === '/' && !inClass) break;
      if (c === '[') inClass = true;
      else if (c === ']') inClass = false;
      j++;
    }
    if (j >= n || source[j] !== '/') return i + 1;
    for (let k = i + 1; k < j; k++) blank(code, k);
    return j + 1;
  }

  let i = 0;
  while (i < n) {
    const c = source[i], next = source[i + 1];
    if (c === '/' && next === '/') {
      while (i < n && source[i] !== '\n') comment(i++);
      continue;
    }
    if (c === '/' && next === '*') {
      comment(i++); comment(i++);
      while (i < n && !(source[i] === '*' && source[i + 1] === '/')) comment(i++);
      comment(i++); comment(i++);
      continue;
    }
    if (c === '"' || c === "'") { last = i; i = string(i, c); continue; }
    if (c === '`') { last = i; i = template(i + 1); continue; }
    if (c === '/' && regexAllowed()) { last = i; i = regex(i); continue; }
    if (braces.length > 0 && c === '{') braces[braces.length - 1]++;
    if (braces.length > 0 && c === '}') {
      if (braces[braces.length - 1] === 0) {
        braces.pop();
        last = i;
        i = template(i + 1);
        continue;
      }
      braces[braces.length - 1]--;
    }
    if (!/\s/.test(c)) last = i;
    i++;
  }
  return { code: code.join(''), text: text.join('') };
}

/**
 * Checks the applet's own page module files line by line against `PAGE_MODULE_RULES`. A text
 * lint, not a sandbox: files outside the applet directory and indirect uses are not seen.
 */
async function checkPageModuleFiles(base, files) {
  const problems = [];
  for (const file of files) {
    const { code, text } = maskSource(await readFile(path.join(base, file), 'utf8'));
    const codeLines = code.split('\n'), textLines = text.split('\n');
    codeLines.forEach((line, i) => {
      for (const rule of PAGE_MODULE_RULES) {
        const match = rule.pattern.exec(rule.strings ? textLines[i] : line);
        if (match) problems.push(`  ${file}:${i + 1}: ${rule.reason(match[1] ?? match[0])}`);
      }
    });
  }
  if (problems.length > 0) throw toolError('PAGE_MODULE_INVALID', `The page module breaks the page module rules (checked in the applet's own files only):\n${problems.join('\n')}`);
}

/** The folders of the data layer: what a renderer reads, and what the page module is made of. */
const DATA_LAYER = ['src/data', 'src/shared', 'src/page'];
/** The page module's own file beside `src/page/`, such as `src/page.ts`, which `src/page` covers too. */
const PAGE_FILE = /^page\.(?:[cm]?[jt]sx?|vue|svelte)$/;
/** Source files the data layer may hold; component files belong to a renderer. */
const DATA_LAYER_SOURCE = /\.(?:[cm]?[jt]s)$/;
const COMPONENT_FILE = /\.(?:tsx|jsx|vue|svelte)$/;

/** The files under `directory`, relative to `base`, without `node_modules`. */
async function listFiles(base, directory) {
  const files = [];
  const walk = async relative => {
    let entries;
    try { entries = await readdir(path.join(base, relative), { withFileTypes: true }); } catch { return; }
    for (const entry of entries) {
      const name = `${relative}/${entry.name}`;
      if (entry.isDirectory() && entry.name !== 'node_modules') await walk(name);
      else if (entry.isFile()) files.push(name);
    }
  };
  await walk(directory);
  return files.sort();
}

/**
 * Checks the renderer seam: the files under `src/data`, `src/shared` and `src/page`, and the page
 * module file `src/page.ts` (or `.js`) beside `src/page/`, import no UI framework and are no component files, so a renderer other than the shipped one can read the
 * same data layer.
 */
async function checkDataLayer(base) {
  const problems = [];
  let pageFiles = [];
  try { pageFiles = (await readdir(path.join(base, 'src'), { withFileTypes: true })).filter(entry => entry.isFile() && PAGE_FILE.test(entry.name)).map(entry => `src/${entry.name}`); } catch {}
  for (const directory of DATA_LAYER) {
    const files = await listFiles(base, directory);
    if (directory === 'src/page') files.unshift(...pageFiles);
    for (const file of files) {
      const area = pageFiles.includes(file) ? file : directory;
      if (COMPONENT_FILE.test(file)) {
        problems.push(`  ${file}: is a UI component file; ${area} holds no UI code`);
        continue;
      }
      if (!DATA_LAYER_SOURCE.test(file)) continue;
      const { code, text } = maskSource(await readFile(path.join(base, file), 'utf8'));
      const codeLines = code.split('\n');
      text.split('\n').forEach((line, i) => {
        const match = UI_FRAMEWORK_IMPORT.exec(line);
        // The keyword must be code: an import written inside a string or a template is text.
        if (match && codeLines[i][match.index] === line[match.index]) problems.push(`  ${file}:${i + 1}: imports ${match[1]}; ${area} uses no UI framework`);
      });
    }
  }
  if (problems.length > 0) {
    throw toolError('DATA_LAYER_INVALID', `The data layer imports a UI framework (src/data, src/shared, src/page and src/page.ts stay renderer-free):\n${problems.join('\n')}`);
  }
}

/** `page.feed("name")` and `page.feed("name", key)` with a literal name, matched with strings kept. */
const FEED_CALL = /\.\s*feed\s*\(\s*(["'`])([^"'`$\\]+)\1/g;

/**
 * Warnings for a page module that reads the website's DOM with `list()` or `one()` readers, and
 * for a `.feed("name")` call in its files whose literal name no `feed()` reader declares. Names
 * built at run time are not seen.
 */
async function pageModuleWarnings(base, definition, files) {
  const warnings = [];
  const feeds = new Set();
  for (const [name, reader] of Object.entries(definition.readers ?? {})) {
    if (reader?.kind === 'list' || reader?.kind === 'one') {
      warnings.push(`Reader ${name}: ${reader.kind}() reads the website's DOM; declare a feed() reader and publish it from the module's start`);
    }
    if (reader?.kind === 'feed') feeds.add(name);
  }
  for (const file of files) {
    const { text } = maskSource(await readFile(path.join(base, file), 'utf8'));
    text.split('\n').forEach((line, i) => {
      for (const match of line.matchAll(FEED_CALL)) {
        if (!feeds.has(match[2])) warnings.push(`${file}:${i + 1}: page.feed("${match[2]}") names no feed() reader of the page module`);
      }
    });
  }
  return warnings;
}

/** Source files of the UI side that may open a feed store. */
const UI_SOURCE = /\.(?:[cm]?[jt]sx?)$/;

/**
 * The arguments of each `feedStore(...)` call in `text`, split at top-level commas. `code` is the
 * same text with strings blanked, so brackets and commas inside strings do not count.
 */
function feedStoreCalls(code, text) {
  const calls = [];
  for (const match of code.matchAll(/\bfeedStore\s*(?:<[^>()]*>\s*)?\(/g)) {
    const args = [];
    let depth = 0, start = match.index + match[0].length, i = start;
    for (; i < code.length; i++) {
      const c = code[i];
      if (c === '(' || c === '[' || c === '{') depth++;
      else if (c === ')' || c === ']' || c === '}') {
        if (depth === 0) break;
        depth--;
      } else if (c === ',' && depth === 0) {
        args.push(text.slice(start, i).trim());
        start = i + 1;
      }
    }
    args.push(text.slice(start, i).trim());
    calls.push({ args, line: code.slice(0, match.index).split('\n').length });
  }
  return calls;
}

/**
 * Warnings for a feed whose `persist` on the page module's `feed()` disagrees with the
 * `feedStore(context, name, { persist })` calls of the UI side, which decide whether Moksha keeps
 * a copy. A feed name is read from a string literal or from the property of a member expression
 * such as `FEEDS.home`; a call whose name or `persist` is not literal is skipped.
 */
async function persistWarnings(base, definition, pageFiles) {
  const declared = new Map();
  for (const [name, reader] of Object.entries(definition.readers ?? {})) {
    if (reader?.kind === 'feed') declared.set(name, reader.persist === true);
  }
  if (declared.size === 0) return [];
  const skip = new Set(pageFiles);
  const warnings = [];
  for (const file of await listFiles(base, 'src')) {
    if (!UI_SOURCE.test(file) || skip.has(file)) continue;
    const { code, text } = maskSource(await readFile(path.join(base, file), 'utf8'));
    if (!code.includes('feedStore')) continue;
    for (const { args, line } of feedStoreCalls(code, text)) {
      const nameArg = args[1] ?? '';
      const name = /^(["'`])([^"'`$\\]+)\1$/.exec(nameArg)?.[2] ?? /^[\w$]+\s*\.\s*([\w$]+)$/.exec(nameArg)?.[1];
      if (name === undefined || !declared.has(name)) continue;
      const options = args[2] ?? '';
      const persist = /\bpersist\s*:\s*true\b/.test(options) ? true : /\bpersist\b/.test(options) && !/\bpersist\s*:\s*false\b/.test(options) ? null : false;
      if (persist === null || persist === declared.get(name)) continue;
      warnings.push(persist
        ? `${file}:${line}: feedStore persists the feed ${name}, but its feed() reader does not declare persist: true`
        : `${file}:${line}: the feed ${name} declares persist: true, but this feedStore does not pass persist: true, so Moksha keeps no copy for it`);
    }
  }
  return warnings;
}

/** A file input in built UI code: `type="file"` in markup, `type: "file"` in compiled JSX. */
const FILE_INPUT = /\btype\s*[:=]\s*["'`]file["'`]/;

/**
 * Warnings for the built UI files: a file input there opens no picker, since the applet UI has
 * no file chooser; the UI picks files with `hacklet.files.pick` instead.
 */
export function uiWarnings(files) {
  const names = [];
  for (const [name, bytes] of files) {
    if (['.js', '.mjs', '.html'].includes(path.extname(name)) && FILE_INPUT.test(bytes.toString('utf8'))) names.push(name);
  }
  return names.length ? [`${names.join(', ')}: the applet UI cannot open a file picker; use hacklet.files.pick`] : [];
}

/**
 * Checks every local service: its servelet builds and passes its own checks. Background
 * notification polling needs an address, so it cannot name a local service. Returns the servelet
 * check results by service id.
 */
async function checkLocalServices(base, manifest, services) {
  const local = services.filter(service => service.runtime === 'local');
  const polled = manifest.capabilities.notifications?.service;
  if (polled !== undefined && local.some(service => service.serviceId === polled)) {
    throw toolError('NOTIFICATIONS_NEED_REMOTE', 'Background notification checks need a remote service; a local servelet runs only while Moksha runs.');
  }
  const results = [];
  for (const service of local) {
    // A shared checkout may be read-only or in use by another applet.
    const output = path.dirname(service.directory) === path.join(base, 'servelets')
      ? undefined : path.join(base, 'node_modules', '.cache', 'hacklet', service.serviceId);
    try { results.push({ serviceId: service.serviceId, ...await checkServelet(service.directory, output) }); }
    catch (error) { throw toolError(error.code ?? 'SERVELET_FAILED', `Servelet ${service.servelet} (service ${service.serviceId}): ${error.message}`); }
  }
  return results;
}

/**
 * Checks an applet: compatibility with these tools first, then the manifest and its `build`
 * section, the type check, and the page module named by `build.page`, which is bundled and
 * imported in Node and checked against the page module rules, and the renderer seam: no UI
 * framework under `src/data`, `src/shared` or `src/page`. Returns the applet with the
 * module's reader and command names (null without a page module) and the warnings, which include
 * the size budgets: the page script's, and with `lastBuild` the UI's from the last build in `dist/` when there is one.
 */
export async function checkApplet(directory, { servelets, lastBuild = true } = {}) {
  const compat = await requireCompatible(path.resolve(directory));
  const applet = await readApplet(directory, { servelets });
  const { base, manifest, build: config } = applet;
  if (manifest.shell?.icon !== undefined) await checkIcon(base, manifest.shell.icon);
  await checkDataLayer(base);
  typeCheck(base, config.check);

  let module = null, warnings = contextWarnings(manifest);
  const kitWarning = await guidanceWarning(base, compat.applet.installedSdk);
  if (kitWarning) throw toolError('KIT_MISMATCH', kitWarning);
  if (config.page !== undefined) {
    const { definition, files } = await importPageModule(base, config.page);
    if (definition?.kind !== 'page-module') {
      throw toolError('PAGE_MODULE_INVALID', `${config.page} must default-export definePageModule({ readers, commands })`);
    }
    const described = describePageModule(definition);
    module = described.module;
    warnings.push(...described.asyncReads.map(name => `Reader ${name}: a function is async; readers must return data synchronously`));
    await checkPageModuleFiles(base, files);
    warnings.push(...await pageModuleWarnings(base, definition, files));
    warnings.push(...await persistWarnings(base, definition, files));
  }
  const page = await bundlePageScript(base, config.page);
  warnings.push(...sizeWarnings({ page }));
  if (lastBuild) warnings.push(...sizeWarnings({ foreground: await lastBuildForeground(base), from: ' of the last build in dist/' }));
  const local = await checkLocalServices(base, manifest, applet.services);
  return { ...applet, module, warnings, local, compat: { applet: compat.applet, tools: TOOLS_TABLE } };
}

// Prefer the applet's kit over a shared repository kit. A kit is optional and
// its guidance version does not determine runtime compatibility.
async function guidanceWarning(base, installedSdk) {
  if (!installedSdk) return;
  const local = path.join(base, 'factory');
  if (existsSync(local)) {
    const { verifyKit } = await import('./kit.mjs');
    const kit = await verifyKit(local);
    if (!['web', 'react-web'].includes(kit.target) || kit.sdk !== installedSdk) return 'Expected a matching hosted Factory kit';
    const manifest = path.join(base, 'package.json');
    if (existsSync(manifest)) {
      const pkg = JSON.parse(await readFile(manifest, 'utf8'));
      const dependencies = { ...pkg.devDependencies, ...pkg.dependencies };
      const expected = dependencies['@moksha/react'] ? 'react-web' : 'web';
      if (kit.target !== expected) return 'Expected a ' + expected + ' Factory kit';
    }
    return;
  }
  let directory = base;
  for (let depth = 0; depth <= MAX_APPLET_DEPTH; depth++) {
    const file = path.join(directory, 'factory', 'kit.json');
    try {
      const kit = JSON.parse(await readFile(file, 'utf8'));
      if (typeof kit?.sdk !== 'string' || !kit.sdk) return 'Invalid factory/kit.json: missing SDK version';
      if (kit.sdk !== installedSdk) {
        return 'Builder kit ' + kit.sdk + ' differs from installed SDK ' + installedSdk +
          '. Use a kit matching the installed local SDK.';
      }
      return;
    } catch (error) {
      if (error.code !== 'ENOENT') return 'Cannot read factory/kit.json: ' + error.message;
    }
    const parent = path.dirname(directory);
    if (existsSync(path.join(directory, '.git')) || parent === directory) return;
    directory = parent;
  }
}
