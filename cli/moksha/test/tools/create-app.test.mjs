import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { mkdtemp, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const command = fileURLToPath(new URL('../../../create-moksha-app/bin/create-moksha-app.mjs', import.meta.url));
const preload = source => ['--import', 'data:text/javascript,' + encodeURIComponent(source)];
// A pipe that the command treats as a terminal, so that a test can type the answers.
const terminal = preload('process.stdin.isTTY = process.stdout.isTTY = true; process.stdin.setRawMode = () => process.stdin;');
const down = '\x1b[B', enter = '\r', interrupt = '\x03';

async function folder(t) {
  const cwd = await mkdtemp(join(tmpdir(), 'create-moksha-app-'));
  t.after(() => rm(cwd, { recursive: true, force: true }));
  return cwd;
}
function run(cwd, args, { node = [], keys = '', env = {} } = {}) {
  return new Promise((done, failed) => {
    const child = spawn(process.execPath, [...node, command, ...args], {
      cwd, timeout: 60000, env: { ...process.env, GIT_ALLOW_PROTOCOL: 'file', ...env },
    });
    let output = '';
    for (const stream of [child.stdout, child.stderr]) stream.setEncoding('utf8').on('data', text => { output += text; });
    child.on('error', failed);
    child.on('close', status => done({ status, output }));
    child.stdin.end(keys);
  });
}
const json = async (...path) => JSON.parse(await readFile(join(...path), 'utf8'));

// Use a real local remote so the generator exercises Git without contacting GitHub.
const git = (cwd, ...args) => execFileSync('git', args, { cwd, encoding: 'utf8' }).trim();
async function localGuides(t) {
  const remote = await folder(t);
  const config = join(await folder(t), 'gitconfig');
  const url = 'https://github.com/nirvanacp/mstack.git';
  git(remote, 'config', '--file', config, 'url.' + pathToFileURL(remote).href + '.insteadOf', url);
  git(remote, 'config', '--file', config, 'user.name', 'Starter Test');
  git(remote, 'config', '--file', config, 'user.email', 'starter@example.invalid');
  const env = { GIT_CONFIG_GLOBAL: config };
  execFileSync('git', ['init', '--quiet', '-b', 'develop'], { cwd: remote, env: { ...process.env, ...env } });
  await writeFile(join(remote, 'START.md'), '# Test guide');
  git(remote, 'add', 'START.md');
  execFileSync('git', ['commit', '-qm', 'Sample guide'], { cwd: remote, env: { ...process.env, ...env } });
  return env;
}

test('choosing Yes commits the starter and a working MStack submodule together', async t => {
  const cwd = await folder(t);
  const env = await localGuides(t);
  const { status, output } = await run(cwd, ['reader'], { node: terminal, keys: enter.repeat(5), env });
  assert.equal(status, 0, output);
  const app = join(cwd, 'reader');
  assert.equal(git(app, 'log', '--format=%B'), 'Initial commit');
  assert.equal(git(app, 'status', '--porcelain'), '');
  assert.match(git(app, 'show', 'HEAD:AGENTS.md'), /mstack\/START.md/);
  assert.match(git(app, 'show', 'HEAD:README.md'), /git submodule update --init -- mstack/);
  assert.match(git(app, 'show', 'HEAD:.gitmodules'), /https:\/\/github.com\/nirvanacp\/mstack\.git/);
  assert.equal(git(app, 'rev-parse', 'HEAD:mstack'), git(join(app, 'mstack'), 'rev-parse', 'HEAD'));
  assert.match(git(app, 'ls-tree', 'HEAD', 'mstack'), /^160000 commit/);
  assert.equal(await readFile(join(app, 'mstack/START.md'), 'utf8'), '# Test guide');
  assert(!existsSync(join(app, 'factory')));
});

test('inside a repository the starter keeps a local MStack clone without touching the parent index', async t => {
  const cwd = await folder(t);
  git(cwd, 'init', '-q');
  const { status, output } = await run(cwd, ['reader', '--yes'], { env: await localGuides(t) });
  assert.equal(status, 0, output);
  assert(!existsSync(join(cwd, 'reader/.git')));
  assert(existsSync(join(cwd, 'reader/mstack/START.md')));
  assert.equal(git(cwd, 'check-ignore', 'reader/mstack'), 'reader/mstack');
  assert.equal(git(cwd, 'ls-files'), '');
});

test('offline creation keeps the initial commit and explains how to add MStack', async t => {
  const cwd = await folder(t);
  const env = { ...await localGuides(t), GIT_ALLOW_PROTOCOL: 'none' };
  const { status, output } = await run(cwd, ['reader', '--yes', '--git'], { env });
  assert.equal(status, 0, output);
  assert.match(output, /git submodule add/);
  assert.equal(git(join(cwd, 'reader'), 'log', '--format=%s'), 'Initial commit');
});

test('missing Git identity keeps the staged starter and explains how to finish', async t => {
  const cwd = await folder(t);
  const env = await localGuides(t);
  git(cwd, 'config', '--file', env.GIT_CONFIG_GLOBAL, '--unset', 'user.email');
  git(cwd, 'config', '--file', env.GIT_CONFIG_GLOBAL, 'user.useConfigOnly', 'true');
  const { status, output } = await run(cwd, ['reader', '--yes'], {
    env: { ...env, GIT_AUTHOR_EMAIL: undefined, GIT_COMMITTER_EMAIL: undefined },
  });
  assert.equal(status, 0, output);
  assert.match(output, /Initial commit failed.*git commit -m "Initial commit"/);
  assert.equal(git(join(cwd, 'reader'), 'ls-files', 'mstack', 'page.ts'), 'mstack\npage.ts');
});

test('create-moksha-app uses its defaults with --yes', async t => {
  const cwd = await folder(t);
  const { status, output } = await run(cwd, ['--yes', '--no-git'], { env: await localGuides(t) });
  assert.equal(status, 0, output);
  assert.deepEqual(await readdir(cwd), ['my-moksha-app']);
  const app = await json(cwd, 'my-moksha-app/moksha.json');
  assert.equal(app.target, 'java');
  assert.deepEqual(app.origins, ['https://example.com']);
  assert.match(app.appletId, /^my-moksha-app\.[0-9a-f]{6}$/);
  assert.match((await json(cwd, 'my-moksha-app/package.json')).scripts.build, /--runtime embedded$/);
  assert.equal(existsSync(join(cwd, 'my-moksha-app/.git')), false);
  assert(existsSync(join(cwd, 'my-moksha-app/mstack/START.md')));
});

test('create-moksha-app applies its options', async t => {
  const cwd = await folder(t);
  const { status, output } = await run(cwd, ['news', '--yes', '--stack', 'kotlin', '--build', 'lite', '--name', 'Daily news',
    '--site', 'example.org/today', '--id', 'example.news', '--no-git']);
  assert.equal(status, 0, output);
  assert.match(output, /Daily news is ready/);
  const app = await json(cwd, 'news/moksha.json');
  assert.deepEqual([app.target, app.appletId, app.origins], ['kotlin', 'example.news', ['https://example.org']]);
  assert.match((await json(cwd, 'news/package.json')).scripts.build, /--runtime shared$/);
});

test('create-moksha-app rejects invalid options and creates nothing', async t => {
  const cwd = await folder(t);
  for (const [args, message] of [
    [['--stack', 'swift'], /--stack must be one of java, kotlin, react-native, flutter/],
    [['--build', 'shared'], /--build must be standalone or lite/],
    [['--site', 'http://example.com'], /--site: Use a website that starts with https/],
    [['--name', '<app>'], /--name: Leave out/],
    [['--id', 'A'], /--id: Use 3 to 100/],
    [['--stack', 'java', '--stack', 'kotlin'], /--stack is given twice/],
    [['one', 'two'], /Expected one folder/],
    [['--unknown'], /Unknown option/],
  ]) {
    const { status, output } = await run(cwd, [...args, '--yes']);
    assert.equal(status, 2, output);
    assert.match(output, message);
  }
  assert.deepEqual(await readdir(cwd), []);
});

test('create-moksha-app asks its questions and uses the answers', async t => {
  const cwd = await folder(t);
  // Folder, name (default), website, the second stack, the first build, then No to git.
  const keys = ['my-reader', enter, enter, 'example.org', enter, down, enter, enter, down, enter].join('');
  const { status, output } = await run(cwd, [], { node: terminal, keys });
  assert.equal(status, 0, output);
  const app = await json(cwd, 'my-reader/moksha.json');
  assert.deepEqual([app.target, app.origins], ['kotlin', ['https://example.org']]);
  assert.match(output, /My reader is ready/);
  assert.equal(existsSync(join(cwd, 'my-reader/.git')), false);
});

test('cancelling create-moksha-app creates nothing', async t => {
  const cwd = await folder(t);
  const { status, output } = await run(cwd, [], { node: terminal, keys: 'my-reader' + enter + interrupt });
  assert.equal(status, 130, output);
  assert.match(output, /Nothing was created/);
  assert.deepEqual(await readdir(cwd), []);
});

// Another run fills the folder while this one loads the generator, or while it writes its own copy.
const fill = "const fill = () => { fs.mkdirSync('app', { recursive: true }); fs.writeFileSync('app/theirs', 'kept'); };";
for (const [moment, source] of [
  ['loads', `import fs from 'node:fs'; import { registerHooks } from 'node:module'; ${fill}
    registerHooks({ resolve(name, context, next) { if (name.endsWith('/applet/native.mjs')) fill(); return next(name, context); } });`],
  ['writes', `import fs from 'node:fs'; import { syncBuiltinESMExports } from 'node:module'; ${fill}
    const make = fs.mkdtempSync;
    fs.mkdtempSync = (...args) => { fill(); return make(...args); };
    syncBuiltinESMExports();`],
]) {
  test(`create-moksha-app keeps a project that another run wrote while it ${moment}`, async t => {
    const cwd = await folder(t);
    const { status, output } = await run(cwd, ['app', '--yes', '--no-git'], { node: preload(source) });
    assert.deepEqual(await readdir(cwd), ['app']);
    assert.deepEqual(await readdir(join(cwd, 'app')), ['theirs']);
    assert.equal(status, 1, output);
    assert.match(output, /already has files in it|Choose a new or empty/);
  });
}
