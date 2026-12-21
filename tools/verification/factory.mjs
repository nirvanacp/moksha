import { execFileSync } from 'node:child_process';
import { renameSync, symlinkSync, existsSync, mkdtempSync, rmSync, readFileSync, appendFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import assert from 'node:assert/strict';
import { localArtifacts } from '../../packages/cli/tools/artifacts.mjs';

const root = resolve(import.meta.dirname, '../..');
const dir = mkdtempSync(join(tmpdir(), 'factory-exercises-'));
const cli = join(root, 'packages/cli/bin/moksha.mjs');
const run = (cwd, command, args) => execFileSync(command, args, {
  cwd, encoding: 'utf8', env: { ...process.env, MOKSHA_HOME: root }, stdio: ['ignore', 'pipe', 'inherit'],
});
const moksha = (cwd, ...args) => JSON.parse(run(cwd, process.execPath, [cli, ...args, '--json'])).result;

try {
  console.log(run(root, process.execPath, ['--test', 'packages/cli/test/tools/factory.test.mjs']));
  for (const args of [
    ['create', 'hosted', '--target', 'web', '--mode', 'hosted'],
    ['create', 'hosted', '--target', 'react-web', '--mode', 'hosted'],
    ['build', dir], ['check', dir], ['dev', 'install', dir],
  ]) {
    assert.throws(() => moksha(dir, 'applet', ...args), error => {
      const reply = JSON.parse(error.stdout);
      return reply.error.code === 'USAGE' && /Hosted/.test(reply.error.message);
    });
    assert(!existsSync(join(dir, 'hosted')));
  }
  const redirect = join(dir, 'redirect');
  symlinkSync(dir, redirect);
  for (const [noun, name, ...args] of [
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
  const version = JSON.parse(readFileSync(join(root, 'package.json'))).version;
  const artifacts = await localArtifacts(version, false);
  await artifacts.stage(dir);
  writeFileSync(join(dir, 'package.json'), JSON.stringify({ private: true, dependencies: artifacts.dependencies }));
  run(dir, 'npm', ['install', '--offline', '--no-audit', '--no-fund']);
  const packed = join(dir, 'node_modules/.bin/moksha');
  for (const target of ['kotlin', 'java', 'flutter', 'react-native']) {
    const base = join(dir, target);
    run(dir, packed, ['applet', 'create', target, '--target', target, '--mode', 'embedded',
      '--origin', 'https://example.com']);
    const args = ['applet', 'kit', 'api', '--target', target, '--json'];
    assert.deepEqual(JSON.parse(run(base, packed, args)).result, moksha(base, ...args.slice(0, -1)));
    run(base, packed, ['applet', 'kit', 'verify', 'factory', '--target', target]);
    run(base, packed, ['applet', 'kit', 'export', '--out', 'fresh', '--target', target]);
    moksha(base, 'applet', 'kit', 'verify', 'fresh', '--target', target);
    const wrong = target === 'java' ? 'kotlin' : 'java';
    assert.throws(() => execFileSync(packed, ['applet', 'kit', 'verify', 'factory', '--target', wrong],
      { cwd: base, stdio: 'pipe' }));
    // The Android matrix compiles each exported example and its full APK.
    // Check the actual adapter and generated assets here, using the packed CLI.
    const prepare = () => JSON.parse(run(base, packed, ['applet', 'prepare', '.', '--json'])).result;
    const original = prepare();
    assert.equal(original.target, target);
    assert(existsSync(join(base, 'build/generated/moksha/java/applet/Bindings.java')));
    renameSync(join(base, 'factory'), join(base, 'saved-kit'));
    assert.equal(prepare().moduleHash, original.moduleHash);
    renameSync(shared, join(dir, 'shared-kit'));
    writeFileSync(shared, 'unrelated');
    run(base, packed, ['applet', 'check', '.']);
    rmSync(shared);
    renameSync(join(dir, 'shared-kit'), shared);
    renameSync(join(base, 'saved-kit'), join(base, 'factory'));
    const page = join(base, 'page.ts');
    appendFileSync(page, '\ndocument.documentElement.dataset.exercise = "updated";\n');
    const modified = prepare();
    assert.notEqual(modified.moduleHash, original.moduleHash);
    const valid = readFileSync(page);
    appendFileSync(page, '\nimport "./missing-adapter.js";\n');
    assert.throws(prepare, error => JSON.parse(error.stdout).error.message.includes("missing-adapter"));
    writeFileSync(page, valid);
    assert.equal(prepare().moduleHash, modified.moduleHash);
    console.log(target, 'packed create, kit, adapter modification, broken import and recovery passed');
  }
  moksha(dir, 'servelet', 'create', 'storage');
  const base = join(dir, 'storage');
  moksha(base, 'applet', 'kit', 'verify', 'factory', '--target', 'servelet');
  moksha(base, 'servelet', 'check', '.');
  console.log('servelet creation, kit, health and CRUD checks passed');
} finally {
  rmSync(dir, { recursive: true, force: true });
}
