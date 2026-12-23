import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm, symlink, writeFile, readFile, mkdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { targets, api, exportKit, verifyKit, contents, stageProject } from '../../tools/applet/kit.mjs';

async function scratch(t) {
  const dir = await mkdtemp(join(tmpdir(), 'kit-check-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  return dir;
}

test('SDK export contains only the selected example and contract', async t => {
  const root = await scratch(t);
  assert.deepEqual([...targets].sort(), ['flutter', 'java', 'kotlin', 'react-native', 'servelet']);
  for (const op of Object.keys(api().operations)) assert(api().signatures['request.' + op]);
  for (const target of targets) {
    const dir = join(root, target);
    await exportKit(dir, target);
    const files = await contents(target);
    const indexData = JSON.parse(files.get('kit.json'));
    assert.deepEqual(indexData.tasks, {});
    assert(files.has(indexData.stack));
    if (target === 'servelet') {
      assert(files.has('servelets/go-default/store.go'));
      assert(files.has('servelets/go-default/servelet.json'));
    } else {
      assert.deepEqual(JSON.parse(files.get('api.json')), api(target));
    }
    assert(!files.has('AGENTS.md'));
    assert.equal((await verifyKit(dir)).target, target);
    await assert.rejects(verifyKit(dir, target === 'java' ? 'kotlin' : 'java'));
    await assert.rejects(exportKit(dir, target));
    const index = JSON.parse(await readFile(join(dir, 'kit.json')));
    for (const key of ['sdk', 'format', 'contractHash', 'compat', 'tasks']) {
      await writeFile(join(dir, 'kit.json'), JSON.stringify({ ...index, [key]: null }, null, 2) + '\n');
      await assert.rejects(verifyKit(dir));
    }
  }
});

test('SDK export rejects tampering, extra files and output redirects', async t => {
  const root = await scratch(t);
  const dir = join(root, 'kit');
  await assert.rejects(exportKit(dir, '../web'));
  await mkdir(join(root, 'empty'));
  await symlink(join(root, 'empty'), join(root, 'redirect'));
  await assert.rejects(exportKit(join(root, 'redirect/child')));
  await exportKit(dir);
  await mkdir(join(dir, '.agents'));
  await assert.rejects(verifyKit(dir));
  await rm(join(dir, '.agents'), { recursive: true });
  const file = join(dir, 'api.json');
  await writeFile(file, 'changed');
  await assert.rejects(verifyKit(dir));
  await rm(file);
  await assert.rejects(verifyKit(dir));
  await symlink(join(dir, 'kit.json'), file);
  await assert.rejects(verifyKit(dir));
});

test('project instructions make guidance optional without exporting it', async t => {
  const root = await scratch(t);
  await stageProject(root, 'kotlin');
  assert.match(await readFile(join(root, 'AGENTS.md'), 'utf8'), /mstack\/START.md/);
  for (const folder of ['factory', 'mstack']) {
    await assert.rejects(readFile(join(root, folder)), { code: 'ENOENT' });
  }
});

test('per-target SDK and source manifest declarations stay discoverable', () => {
  for (const [target, names] of Object.entries({
    'react-native': ['verifyAccount', 'openNative', 'projectedStore'],
    kotlin: ['Session.open', 'verifyAccount', 'observe', 'perform'],
    java: ['Session.Builder.open', 'verifyAccount', 'observe', 'perform'],
    flutter: ['MokshaSession', 'verifyAccount', 'observe', 'perform'],
  })) {
    const { sdk, manifest, definitions } = api(target);
    for (const name of [...names, 'definePageModule', 'startAgent']) {
      assert(JSON.stringify(sdk).includes(name), target + ' missing ' + name);
    }
    assert.equal(manifest.file, 'moksha.json');
    assert(definitions.Applet && definitions.Context);
  }
  assert.throws(() => api('web'));
  assert.throws(() => api('react-web'));
  assert.throws(() => api('../java'));
});

test('native declarations cover account epochs, asynchronous results and resource cleanup', () => {
  for (const target of ['java', 'kotlin']) {
    const { declarations: d } = Object.values(api(target).sdk)[1];
    const session = d.Session.join('\n');
    assert.match(session, target === 'java' ? /verifyAccount\(context: String\): CompletableFuture<Boolean>/ : /verifyAccount\(context: String\): Boolean/);
    for (const method of ['perform', 'lookup', 'markReviewed', 'back', 'navigate', 'call', 'close', 'onSignal']) {
      assert(session.includes(' ' + method + '('), method);
    }
    assert.match(d.SessionSignal.join(' '), /Account\(val context: String, val epoch: String, val verified: Boolean\)/);
    assert(d.ActionHandle && d.Subscription);
    if (target === 'java') {
      assert(d.Builder.some(line => line.includes('service(')));
      assert(d.Feed && d.Files);
    } else {
      assert.match(session, /pickFiles\(/);
      assert.match(d.values.join(' '), /FeedState/);
    }
  }
});
