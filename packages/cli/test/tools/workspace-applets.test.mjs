import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync, realpathSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { findApplets } from '../../../../tools/workspace.mjs';

test('discover standalone and hosted projects without putting APKs in the hosted index', t => {
  const root = realpathSync(mkdtempSync(join(tmpdir(), 'applet-projects-')));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  function project(dir, file, data) {
    mkdirSync(join(root, dir), { recursive: true });
    writeFileSync(join(root, dir, file), JSON.stringify(data));
  }
  project('owner/app/android', 'moksha.json', { appletId: 'sample', target: 'kotlin' });
  project('owner/app/android/build/generated', 'moksha.json', { appletId: 'ignored' });
  project('hosted', 'applet.json', { id: 'web' });
  const all = findApplets(root);
  assert.equal(all.get('sample'), join(root, 'owner/app/android'));
  assert.equal(all.size, 2);
  assert.deepEqual([...findApplets(root, { hostedOnly: true }).keys()], ['web']);
  project('copy', 'applet.json', { id: 'sample' });
  assert.throws(() => findApplets(root), /Two applets/);
});
