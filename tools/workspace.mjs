import { existsSync, readdirSync, readFileSync, realpathSync, statSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CONFIG = 'moksha.workspace.json';
const DEFAULTS = { applets: 'applets' };
// The development records directory: local to each developer and ignored by Moksha.
const RECORDS = '.developer';
// Folders the applet finder never enters: they hold dependencies, build output, kit copies
// (hacklet/, and let/ in applets not yet moved to the hacklet package), servelets or kept history,
// never an applet of their own.
const SKIP = new Set(['node_modules', 'dist', 'build', 'published', 'hacklet', 'let', 'factory', 'legacy', 'servelets', 'target']);
const DEPTH = 6;
const help = 'Usage: npm run workspace -- path [applets] | applets | repositories | records | check';

function requireValue(condition, message) {
  if (!condition) throw new Error(message);
}

function isDirectory(file) {
  try { return statSync(file).isDirectory(); } catch { return false; }
}

/**
 * The main checkout of the Moksha repository when `root` is one of its linked worktrees, whose
 * `.git` is a file naming `<main>/.git/worktrees/<name>`; otherwise null.
 */
function mainCheckout() {
  const file = path.join(root, '.git');
  if (!existsSync(file) || isDirectory(file)) return null;
  const match = /^gitdir: (.+)[\\/]\.git[\\/]worktrees[\\/][^\\/]+\s*$/m.exec(readFileSync(file, 'utf8'));
  return match ? path.resolve(root, match[1]) : null;
}

/** Whether `directory` holds a git repository at any depth up to ${DEPTH}. */
function holdsRepository(directory) {
  return appletRepositories(directory).length > 0;
}

/**
 * Resolve applets relative to this checkout. Linked worktrees use the main
 * checkout's applets folder when its own holds no repository.
 */
export function readWorkspace() {
  const config = existsSync(path.join(root, CONFIG)) ? JSON.parse(readFileSync(path.join(root, CONFIG), 'utf8')) : {};
  const directories = {};
  for (const name of Object.keys(DEFAULTS)) {
    const { directory = DEFAULTS[name] } = config[name] ?? {};
    requireValue(typeof directory === 'string' && directory.trim(), `${CONFIG}: ${name}.directory must be a relative or absolute path`);
    directories[name] = path.resolve(root, directory);
  }
  const main = mainCheckout();
  if (main && directories.applets === path.resolve(root, DEFAULTS.applets) && !holdsRepository(directories.applets)) {
    directories.applets = path.resolve(main, DEFAULTS.applets);
  }
  return { appletsDirectory: directories.applets };
}

/**
 * The development records directory. Every checkout of one clone shares the main checkout's, so a
 * linked worktree uses that one unless it has a directory of its own.
 */
export function recordsDirectory() {
  const own = path.join(root, RECORDS);
  const main = mainCheckout();
  return main && !existsSync(own) ? path.join(main, RECORDS) : own;
}

/**
 * Every applet in the applets folder, as a map from applet id to its real directory. An applet is
 * a folder with hosted applet.json or standalone moksha.json. Discovery stops at its root. Repositories may nest folders
 * up to ${DEPTH} levels deep. Two folders with one id is an error that names both.
 */
export function findApplets(appletsDirectory = readWorkspace().appletsDirectory, { hostedOnly = false } = {}) {
  const applets = new Map();
  if (!existsSync(appletsDirectory)) return applets;
  const visit = (directory, depth) => {
    const hosted = path.join(directory, 'applet.json');
    const native = path.join(directory, 'moksha.json');
    const file = existsSync(hosted) ? hosted : native;
    if (existsSync(file)) {
      if (file === native && hostedOnly) return;
      let id;
      try {
        const manifest = JSON.parse(readFileSync(file, 'utf8'));
        id = file === hosted ? manifest.id : manifest.appletId;
      } catch (error) { throw new Error(`Cannot read ${file}: ${error.message}`); }
      requireValue(typeof id === 'string' && id, `${file} names no applet id`);
      const real = realpathSync(directory);
      requireValue(!applets.has(id) || applets.get(id) === real, `Two applets have the id ${id}: ${applets.get(id)} and ${real}. Keep one of them in ${appletsDirectory}.`);
      applets.set(id, real);
      return;
    }
    if (depth === DEPTH) return;
    for (const entry of readdirSync(directory, { withFileTypes: true })) {
      if (entry.name.startsWith('.') || SKIP.has(entry.name)) continue;
      // A linked folder counts too, so an applets folder can link to a checkout elsewhere.
      const child = path.join(directory, entry.name);
      if (entry.isDirectory() || entry.isSymbolicLink() && isDirectory(child)) visit(child, depth + 1);
    }
  };
  visit(appletsDirectory, 0);
  return applets;
}

/** The root of every git repository in the applets folder, up to ${DEPTH} levels deep. */
function appletRepositories(appletsDirectory) {
  const repositories = [];
  if (!existsSync(appletsDirectory)) return repositories;
  const visit = (directory, depth) => {
    if (existsSync(path.join(directory, '.git'))) repositories.push(directory);
    if (depth === DEPTH) return;
    for (const entry of readdirSync(directory, { withFileTypes: true })) {
      if (!entry.isDirectory() || entry.name.startsWith('.') || SKIP.has(entry.name)) continue;
      visit(path.join(directory, entry.name), depth + 1);
    }
  };
  visit(appletsDirectory, 0);
  return repositories;
}

/** The Moksha repository, every applet repository, each once. */
export function repositories() {
  const { appletsDirectory } = readWorkspace();
  return [root, ...appletRepositories(appletsDirectory)].filter(directory => existsSync(path.join(directory, '.git')));
}

export function checkLayout({ requireApplets = true } = {}) {
  const workspace = readWorkspace();
  const { appletsDirectory } = workspace;
  for (const dir of ['contracts', 'packages/core', 'packages/web', 'packages/page', 'packages/react', 'packages/react-native', 'packages/cli']) {
    requireValue(existsSync(path.join(root, dir, 'package.json')), 'Missing local workspace ' + dir);
  }
  requireValue(!requireApplets || existsSync(appletsDirectory), `Missing the applets folder ${appletsDirectory}. Run npm run setup and clone applet repositories into it as <owner>/<repository>, or set applets.directory in ${CONFIG}.`);
  return { ...workspace, applets: findApplets(appletsDirectory) };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const command = process.argv[2];
  try {
    if (command === 'path') {
      const name = process.argv[3] ?? 'applets';
      requireValue(name === 'applets', `Unknown directory ${name}; use applets`);
      const { appletsDirectory } = readWorkspace();
      console.log(appletsDirectory);
    }
    else if (command === 'applets') for (const [id, directory] of [...findApplets()].sort()) console.log(`${id}\t${directory}`);
    else if (command === 'repositories') for (const directory of repositories()) console.log(directory);
    else if (command === 'records') console.log(recordsDirectory());
    else if (command === 'check') {
      const { appletsDirectory, applets } = checkLayout();
      console.log(`Workspace matches ${CONFIG}: ${applets.size} applets in ${appletsDirectory} (${[...applets.keys()].sort().join(', ') || 'none'}).`);
    }
    else { console.log(help); if (command !== '--help') process.exitCode = 1; }
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
