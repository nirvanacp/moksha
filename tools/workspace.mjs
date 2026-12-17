import { spawnSync } from 'node:child_process';
import { existsSync, readdirSync, readFileSync, realpathSync, statSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CONFIG = 'hacklet.workspace.json';
const DEFAULTS = { hacklet: 'hacklet', applets: 'applets' };
// The development records directory: local to each developer and ignored by Moksha.
const RECORDS = '.developer';
// Folders the applet finder never enters: they hold dependencies, build output, kit copies
// (hacklet/, and let/ in applets not yet moved to the hacklet package), servelets or kept history,
// never an applet of their own.
const SKIP = new Set(['node_modules', 'dist', 'build', 'published', 'hacklet', 'let', 'legacy', 'servelets', 'target']);
const DEPTH = 6;
const help = `Usage: npm run workspace -- <command>   (or node tools/workspace.mjs <command>)

  path [hacklet|applets]
          print a directory named in ${CONFIG} (default applets)
  applets print every applet the finder sees in the applets folder: id and directory
  repositories
          print the Moksha repository, the framework and every git repository in the applets folder
  records print the development records directory (${RECORDS}/), whether or not it exists yet
  check   fail unless the framework and the applets folder are where ${CONFIG} says and no
          two applets share an id
  typecheck
          build and typecheck the hacklet package in the framework checkout
  pin [--release]
          print the framework commit the hacklet submodule pins in HEAD and the hacklet version
          there; with --release, fail unless that commit is the release tag hacklet-v<version>

The workspace is a clone of the Moksha repository: the framework is its git submodule hacklet/,
and the untracked applets/ folder holds applet repositories at any depth. In a linked worktree, a
default applets folder that holds no repository is the main checkout's, and so is the development
records directory unless the worktree has its own.`;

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
 * The framework checkout and the applets folder from `hacklet.workspace.json`. Each `directory` is
 * relative to the Moksha root or absolute; the defaults are the submodule `hacklet/` and the
 * untracked `applets/`. A linked worktree has no clones in its own `applets/`, so it uses the main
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
  return { hackletDirectory: directories.hacklet, appletsDirectory: directories.applets };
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

function git(args, cwd = root) {
  const result = spawnSync('git', args, { cwd, encoding: 'utf8', shell: false });
  requireValue(!result.error && result.status === 0, `git ${args.join(' ')} failed: ${(result.stderr || result.error?.message || '').trim()}`);
  return result.stdout.trim();
}

/**
 * The framework commit the hacklet/ submodule pins in HEAD, and the hacklet package version there.
 * With `release`, fails unless nirvanacp/hacklet's tag hacklet-v<version> is that commit: develop may
 * pin any framework commit, but a release builds with a released framework.
 */
export function checkPin({ release = false } = {}) {
  const entry = git(['ls-tree', 'HEAD', DEFAULTS.hacklet]);
  const match = /^160000 commit ([0-9a-f]{40})\t/.exec(entry);
  requireValue(match, `HEAD has no ${DEFAULTS.hacklet} submodule. Run git submodule add https://github.com/nirvanacp/hacklet.git ${DEFAULTS.hacklet}.`);
  const commit = match[1];
  const directory = path.join(root, DEFAULTS.hacklet);
  const version = JSON.parse(git(['show', `${commit}:packages/hacklet/package.json`], directory)).version;
  if (release) {
    const tag = `hacklet-v${version}`;
    const url = git(['config', '--file', '.gitmodules', `submodule.${DEFAULTS.hacklet}.url`]);
    const refs = git(['ls-remote', url, `refs/tags/${tag}`, `refs/tags/${tag}^{}`]).split('\n').filter(Boolean)
      .map(line => line.split('\t'));
    requireValue(refs.length > 0, `The framework pin ${commit} has hacklet ${version}, but ${url} has no tag ${tag}. Release the framework, then pin its tag.`);
    const tagged = (refs.find(([, ref]) => ref.endsWith('^{}')) ?? refs[0])[0];
    requireValue(tagged === commit, `The framework pin ${commit} has hacklet ${version}, but the tag ${tag} is ${tagged}. Pin the release: git -C ${DEFAULTS.hacklet} checkout ${tag}, then commit ${DEFAULTS.hacklet}.`);
  }
  return { commit, version };
}

/** Imports a module of the framework checkout, such as `packages/hacklet/tools/applet/manifest.mjs`. */
export async function importHacklet(file) {
  return import(pathToFileURL(path.join(readWorkspace().hackletDirectory, file)).href);
}

/**
 * Every applet in the applets folder, as a map from applet id to its real directory. An applet is
 * a folder with `applet.json`; the finder does not look inside it. Repositories may nest folders
 * up to ${DEPTH} levels deep. Two folders with one id is an error that names both.
 */
export function findApplets(appletsDirectory = readWorkspace().appletsDirectory) {
  const applets = new Map();
  if (!existsSync(appletsDirectory)) return applets;
  const visit = (directory, depth) => {
    if (existsSync(path.join(directory, 'applet.json'))) {
      let id;
      try { id = JSON.parse(readFileSync(path.join(directory, 'applet.json'), 'utf8')).id; }
      catch (error) { throw new Error(`Cannot read ${path.join(directory, 'applet.json')}: ${error.message}`); }
      requireValue(typeof id === 'string' && id, `${path.join(directory, 'applet.json')} names no applet id`);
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

/** The Moksha repository, the framework checkout and every applet repository, each once. */
export function repositories() {
  const { hackletDirectory, appletsDirectory } = readWorkspace();
  return [root, hackletDirectory, ...appletRepositories(appletsDirectory)].filter(directory => existsSync(path.join(directory, '.git')));
}

/**
 * Fails with what to fix when the framework or the applets folder is missing or two applets share an
 * id. With `requireApplets: false`, a missing applets folder is accepted: a release checkout has only
 * the Moksha repository and its framework submodule, and its bundled applets come from their published releases.
 */
export function checkLayout({ requireApplets = true } = {}) {
  const workspace = readWorkspace();
  const { hackletDirectory, appletsDirectory } = workspace;
  requireValue(existsSync(path.join(hackletDirectory, 'packages/hacklet/package.json')), `Missing the Hacklet framework in ${hackletDirectory}. Run npm run setup, or git submodule update --init, or set hacklet.directory in ${CONFIG}.`);
  requireValue(!requireApplets || existsSync(appletsDirectory), `Missing the applets folder ${appletsDirectory}. Run npm run setup and clone applet repositories into it as <owner>/<repository>, or set applets.directory in ${CONFIG}.`);
  return { ...workspace, applets: findApplets(appletsDirectory) };
}

/** The folder whose node_modules serves an applet: the nearest one up to the applets folder with a package.json. */
function packageRoot(base, appletsDirectory) {
  const top = realpathSync(appletsDirectory);
  for (let directory = base; directory.startsWith(top); directory = path.dirname(directory)) {
    if (existsSync(path.join(directory, 'package.json'))) return directory;
    if (directory === top) break;
  }
  return null;
}

/**
 * Makes the node_modules that serves the applet at `base` hold this workspace's `hacklet` package, for
 * a debug build from applet source: the framework's link-framework script reinstalls it when the copy
 * there is missing or came from other framework files, or from the registry.
 */
export async function ensureFramework(base) {
  const { appletsDirectory } = readWorkspace();
  const directory = packageRoot(base, appletsDirectory);
  requireValue(directory, `${base} has no package.json between it and ${appletsDirectory}`);
  (await importHacklet('scripts/link-framework.mjs')).ensureFramework(directory);
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const command = process.argv[2];
  try {
    if (command === 'path') {
      const name = process.argv[3] ?? 'applets';
      requireValue(name === 'applets' || name === 'hacklet', `Unknown directory ${name}; use hacklet or applets`);
      const { hackletDirectory, appletsDirectory } = readWorkspace();
      console.log(name === 'hacklet' ? hackletDirectory : appletsDirectory);
    }
    else if (command === 'applets') for (const [id, directory] of [...findApplets()].sort()) console.log(`${id}\t${directory}`);
    else if (command === 'repositories') for (const directory of repositories()) console.log(directory);
    else if (command === 'records') console.log(recordsDirectory());
    else if (command === 'check') {
      const { hackletDirectory, appletsDirectory, applets } = checkLayout();
      console.log(`Workspace matches ${CONFIG}: the framework in ${hackletDirectory}, ${applets.size} applets in ${appletsDirectory} (${[...applets.keys()].sort().join(', ') || 'none'}).`);
    }
    else if (command === 'typecheck') {
      const { hackletDirectory } = checkLayout({ requireApplets: false });
      const result = spawnSync('npm', ['run', 'typecheck'], { cwd: hackletDirectory, stdio: 'inherit', shell: false });
      requireValue(!result.error && result.status === 0, `npm run typecheck failed in ${hackletDirectory}`);
    }
    else if (command === 'pin') {
      const release = process.argv.includes('--release');
      const { commit, version } = checkPin({ release });
      console.log(`hacklet ${version} at ${commit}${release ? `, the release tag hacklet-v${version}` : ''}`);
    }
    else { console.log(help); if (command !== '--help') process.exitCode = 1; }
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
