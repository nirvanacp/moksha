import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { mkdtemp, readdir, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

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
function run(cwd, args, { node = [], keys = '' } = {}) {
  return new Promise((done, failed) => {
    const child = spawn(process.execPath, [...node, command, ...args], { cwd, timeout: 60000 });
    let output = '';
    for (const stream of [child.stdout, child.stderr]) stream.setEncoding('utf8').on('data', text => { output += text; });
    child.on('error', failed);
    child.on('close', status => done({ status, output }));
    child.stdin.end(keys);
  });
}
const json = async (...path) => JSON.parse(await readFile(join(...path), 'utf8'));

test('create-moksha-app uses its defaults with --yes', async t => {
  const cwd = await folder(t);
  const { status, output } = await run(cwd, ['--yes', '--no-git']);
  assert.equal(status, 0, output);
  assert.deepEqual(await readdir(cwd), ['my-moksha-app']);
  const app = await json(cwd, 'my-moksha-app/moksha.json');
  assert.equal(app.target, 'java');
  assert.deepEqual(app.origins, ['https://example.com']);
  assert.match(app.appletId, /^my-moksha-app\.[0-9a-f]{6}$/);
  assert.match((await json(cwd, 'my-moksha-app/package.json')).scripts.build, /--runtime embedded$/);
  assert.equal(existsSync(join(cwd, 'my-moksha-app/.git')), false);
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
