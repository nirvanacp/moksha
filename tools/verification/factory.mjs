import { execFileSync } from 'node:child_process';
import { renameSync, symlinkSync, existsSync, mkdtempSync, rmSync, readFileSync, appendFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import assert from 'node:assert/strict';
import { build } from 'esbuild';

const root = resolve(import.meta.dirname, '../..');
const dir = mkdtempSync(join(tmpdir(), 'factory-exercises-'));
const cli = join(root, 'packages/cli/bin/moksha.mjs');
const run = (cwd, command, args) => execFileSync(command, args, {
  cwd, encoding: 'utf8', env: { ...process.env, MOKSHA_HOME: root }, stdio: ['ignore', 'pipe', 'inherit'],
});
const moksha = (cwd, ...args) => JSON.parse(run(cwd, process.execPath, [cli, ...args, '--json'])).result;

try {
  console.log(run(root, process.execPath, ['--test', 'packages/cli/test/tools/factory.test.mjs']));
  const redirect = join(dir, 'redirect');
  symlinkSync(dir, redirect);
  for (const [noun, name, ...args] of [
    ['applet', 'hosted', '--target', 'web', '--mode', 'hosted'],
    ['applet', 'native', '--target', 'kotlin', '--mode', 'embedded'],
    ['servelet', 'local'],
  ]) {
    const attempt = [cli, noun, 'create', join(redirect, name), ...args, '--json'];
    assert.throws(() => execFileSync(process.execPath, attempt, {
      cwd: dir, env: { ...process.env, MOKSHA_HOME: root }, stdio: 'pipe',
    }), error => (error.stdout + error.stderr).includes('ordinary Factory directory'));
    assert(!existsSync(join(dir, name)), 'Redirect left a partial project');
  }
  const shared = join(dir, 'factory');
  moksha(dir, 'applet', 'kit', 'export', '--target', 'kotlin', '--out', shared);
  for (const target of ['web', 'react-web']) {
    const base = join(dir, target);
    moksha(dir, 'applet', 'create', target, '--target', target, '--mode', 'hosted', '--language', 'javascript',
      '--origin', 'https://example.com');
    run(base, 'npm', ['install', '--no-audit', '--no-fund']);
    const packed = join(base, 'node_modules/.bin/moksha');
    const args = ['applet', 'kit', 'api', '--target', target, '--json'];
    assert.deepEqual(JSON.parse(run(base, packed, args)).result, moksha(base, ...args.slice(0, -1)));
    run(base, packed, ['applet', 'kit', 'verify', 'factory', '--target', target]);
    run(base, packed, ['applet', 'kit', 'export', '--out', 'fresh', '--target', target]);
    moksha(base, 'applet', 'kit', 'verify', 'fresh', '--target', target);
    const wrong = target === 'web' ? 'react-web' : 'web';
    assert.throws(() => execFileSync(packed, ['applet', 'kit', 'verify', 'factory', '--target', wrong],
      { cwd: base, stdio: 'pipe' }));
    const example = 'factory/examples/' + target + (target === 'web' ? '.js' : '.jsx');
    await build({ absWorkingDir: base, entryPoints: [example], bundle: true, write: false });
    for (const action of ['check', 'build']) run(base, packed, ['applet', action, '.']);
    renameSync(join(base, 'factory'), join(base, 'saved-kit'));
    for (const action of ['check', 'build']) run(base, packed, ['applet', action, '.']);
    renameSync(shared, join(dir, 'shared-kit'));
    writeFileSync(shared, 'unrelated');
    run(base, packed, ['applet', 'check', '.']);
    rmSync(shared);
    renameSync(join(dir, 'shared-kit'), shared);
    renameSync(join(base, 'saved-kit'), join(base, 'factory'));
    appendFileSync(join(base, 'src/theme.css'), '\nbutton { min-height: 48px; }\n');
    run(base, packed, ['applet', 'build', '.']);
    const page = join(base, 'src/page.js');
    const original = readFileSync(page);
    appendFileSync(page, '\nimport "./missing-adapter.js";\n');
    assert.throws(() => execFileSync(packed, ['applet', 'build', '.'], { cwd: base, stdio: 'pipe' }));
    writeFileSync(page, original);
    run(base, packed, ['applet', 'build', '.']);
    console.log(target, 'packed export, example, initial build, modification, broken import and recovery passed');
  }
  moksha(dir, 'servelet', 'create', 'storage');
  const base = join(dir, 'storage');
  moksha(base, 'applet', 'kit', 'verify', 'factory', '--target', 'servelet');
  moksha(base, 'servelet', 'check', '.');
  console.log('servelet creation, kit, health and CRUD checks passed');
} finally {
  rmSync(dir, { recursive: true, force: true });
}
