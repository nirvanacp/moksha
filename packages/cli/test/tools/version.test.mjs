import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';

test('version set aligns both lockfiles, SDKs and consumer dependencies', t => {
  const cwd = mkdtempSync(join(tmpdir(), 'moksha-version-'));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const root = resolve(import.meta.dirname, '../../../..');
  const run = (...args) => execFileSync(process.execPath, ['tools/version.mjs', ...args], { cwd });
  const source = file => readFileSync(join(root, file), 'utf8');
  const version = JSON.parse(source('package.json')).version;
  const files = ['tools/version.mjs', 'android/app/build.gradle.kts', 'Cargo.lock', 'Cargo.toml',
    'package.json', 'package-lock.json', 'packages/web/src/version.ts', 'flutter/moksha/pubspec.yaml',
    ...JSON.parse(source('package-lock.json')).packages[''].workspaces
      .flatMap(dir => dir === 'packages/*' ? ['packages/core', 'packages/web', 'packages/page', 'packages/cli', 'packages/react', 'packages/react-native'] : dir)
      .map(dir => dir + '/package.json'),
    ...[...source('Cargo.toml').match(/members\s*=\s*\[([^\]]+)/)[1].matchAll(/"([^"]+)"/g)].map(m => m[1] + '/Cargo.toml')];
  for (const file of files) {
    const path = join(cwd, file);
    mkdirSync(dirname(path), { recursive: true });
    const body = source(file);
    writeFileSync(path, file === 'tools/version.mjs' ? body : body.replace('version: ' + version, 'version: 0.0.0-fixture').replaceAll('"' + version + '"', '"0.0.0-fixture"'));
  }
  const code = () => Number(readFileSync(join(cwd, files[1]), 'utf8').match(/versionCode = (\d+)/)[1]);
  const before = code();
  run('set', version);
  run('check');
  assert.equal(code(), before + 1);
  for (const file of ['contracts/package.json', 'applets/example.com/package.json', 'packages/web/src/version.ts', 'flutter/moksha/pubspec.yaml']) {
    assert.equal(readFileSync(join(cwd, file), 'utf8'), source(file));
  }
});
