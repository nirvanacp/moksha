import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { contentHash } from '../../src/artifacts.mjs';
import { createHash } from 'node:crypto';

test('doctor and create reject stale source even when the tarball digest matches', async t => {
  const home = mkdtempSync(join(tmpdir(), 'moksha-stale-'));
  t.after(() => rmSync(home, { recursive: true, force: true }));
  const write = (file, text) => {
    const full = join(home, file);
    mkdirSync(dirname(full), { recursive: true });
    writeFileSync(full, text);
  };
  const cli = resolve(import.meta.dirname, '../../bin/moksha.mjs');
  const version = execFileSync(process.execPath, [cli, '--version'], { encoding: 'utf8' }).trim();
  for (const file of ['package-lock.json', 'tsconfig.base.json', 'tools/build/local.mjs', 'tools/build/javascript.mjs',
    'sdk/servelet/go/go.mod', 'cli/moksha/templates/servelets/go-default/main.go',
    'contracts/schema/runtime.mjs', 'contracts/typescript/tsconfig.json', 'contracts/typescript/package.json', 'contracts/typescript/LICENSE', 'contracts/typescript/src/data.ts']) write(file, '');
  const file = 'moksha-contracts-' + version + '.tgz';
  const hash = await contentHash(home, 'contracts');
  write('target/local/' + file, 'test');
  write('target/local/manifest.json', JSON.stringify({ version, packages: [{
    file, version, name: '@moksha/contracts', contentHash: hash,
    sha256: createHash('sha256').update('test').digest('hex'),
  }] }));
  write('contracts/typescript/src/data.ts', 'export const updated = true;');
  for (const args of [['doctor'], ['applet', 'create', 'reader', '--target', 'react-native', '--mode', 'embedded']]) {
    const run = spawnSync(process.execPath, [cli, ...args, '--json'], {
      cwd: home, env: { ...process.env, MOKSHA_HOME: home }, encoding: 'utf8',
    });
    assert.equal(run.status, 1);
    assert.match(run.stderr + run.stdout, /Stale @moksha\/contracts.*npm run build:local/);
  }
});
