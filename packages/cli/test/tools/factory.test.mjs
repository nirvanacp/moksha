import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm, symlink, writeFile, readFile, mkdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, posix } from 'node:path';
import { targets, api, projectKit, exportKit, verifyKit, contents, VERSIONS } from '../../tools/applet/kit.mjs';

async function scratch(t) {
  const dir = await mkdtemp(join(tmpdir(), 'factory-check-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  return dir;
}

function lint(files) {
  const index = JSON.parse(files.get('kit.json'));
  const owners = new Set();
  for (const [name, body] of files) {
    if (!name.endsWith('.md')) continue;
    assert.doesNotMatch(body, /\.developer\b|\.agents\/|\/Users\/|platform developer|npm publish|git push|AGENTS\.local/);
    for (const [, id] of body.matchAll(/\*\*([A-Z]+-\d+)\*\*/g)) {
      assert(!owners.has(id), 'Duplicate owner ' + id);
      owners.add(id);
    }
    for (const [, ref] of body.matchAll(/\]\(([^)]+)\)/g)) {
      const resolved = posix.join(posix.dirname(name), ref);
      assert(!ref.startsWith('/') && files.has(resolved), name + ' -> ' + ref);
    }
    for (const [, key, number] of body.matchAll(/\b(protocol|manifestSchema|bundleFormat|adapterApi|sessionState)\s+(\d+)\b/gi)) {
      assert.equal(VERSIONS.compat[key], Number(number));
    }
    assert.doesNotMatch(body, /private (?:cached )?rows (?:may|can) appear immediately|automatically replay|shared sign-in by default/i);
  }
  const service = index.target === 'servelet';
  for (const id of service ? ['SAFE-01', 'GO-03', 'SVC-01'] : ['SAFE-01', 'DOM-01', 'DATA-02', 'DATA-03', 'ACT-03', 'UI-03', 'PERF-02', 'GO-03', 'QA-01']) assert(owners.has(id));
  assert.equal(Object.keys(index.tasks).length, service ? 1 : 10);
  if (service) {
    assert.deepEqual(Object.keys(index.tasks), ['build-servelet']);
    assert(!files.has('applets/AGENTS.md'));
  }
  for (const [name, skill] of Object.entries(index.tasks)) {
    const route = files.get(skill);
    assert(route.startsWith('---\nname: ' + name + '\ndescription: '));
    for (const marker of ['Excludes ', 'Inputs include ', '1. ', '2. ', '3. Run ', 'Return ']) assert(route.includes(marker));
    const initial = ['AGENTS.md', 'common/safety.md', skill, index.stack,
      index.target === 'servelet' ? 'servelets/AGENTS.md' : 'applets/AGENTS.md'];
    assert(initial.map(p => files.get(p)).join(' ').split(/\s+/).length <= 2000);
  }
  const stacks = [...files.keys()].filter(name => name.startsWith('stacks/'));
  assert.deepEqual(stacks, index.target === 'servelet' ? [] : [index.stack]);
  if (stacks.length) {
    const mode = index.target.includes('web') ? 'hosted' : 'embedded';
    assert(files.get(index.stack).includes('--target ' + index.target + ' --mode ' + mode));
  }
}

test('Factory routes only the chosen stack and coherent contract', async t => {
  const root = await scratch(t);
  assert.deepEqual([...targets].sort(), ['flutter', 'java', 'kotlin', 'react-native', 'react-web', 'servelet', 'web']);
  for (const op of Object.keys(api().operations)) assert(api().signatures['request.' + op]);
  for (const target of targets) {
    const dir = join(root, target);
    await exportKit(dir, target);
    const files = await contents(target);
    lint(files);
    assert.equal((await verifyKit(dir)).target, target);
    await assert.rejects(verifyKit(dir, target === 'web' ? 'java' : 'web'));
    await assert.rejects(exportKit(dir, target));
    const index = JSON.parse(await readFile(join(dir, 'kit.json')));
    for (const key of ['sdk', 'format', 'contractHash', 'compat', 'tasks']) {
      await writeFile(join(dir, 'kit.json'), JSON.stringify({ ...index, [key]: null }, null, 2) + '\n');
      await assert.rejects(verifyKit(dir));
    }
  }
});

test('Factory rejects tampering, platform instructions and output redirects', async t => {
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
  const file = join(dir, 'AGENTS.md');
  await writeFile(file, 'changed');
  await assert.rejects(verifyKit(dir));
  await rm(file);
  await assert.rejects(verifyKit(dir));
  await symlink(join(dir, 'kit.json'), file);
  await assert.rejects(verifyKit(dir));
  for (const invalid of ['[bad](../outside.md)', '[bad](missing.md)', '**SAFE-01**', 'protocol 99',
    'Private rows may appear immediately', '.agents/skills']) {
    const files = await contents('kotlin');
    files.set('AGENTS.md', invalid);
    assert.throws(() => lint(files));
  }
});

test('optional guidance warns on stale text but rejects incompatible kit identity', async t => {
  const root = await scratch(t);
  const kit = join(root, 'factory');
  await mkdir(kit);
  assert.equal(await projectKit(kit, 'kotlin'), null);
  await exportKit(kit, 'kotlin');
  await writeFile(join(kit, '.DS_Store'), '');
  assert.deepEqual(await projectKit(kit, 'kotlin'), []);
  await assert.rejects(verifyKit(kit), { code: 'KIT_MISMATCH' });
  const file = join(kit, 'kit.json');
  const original = JSON.parse(await readFile(file));
  const mismatch = { code: 'KIT_MISMATCH' };
  for (const patch of [{ target: 'web' }, { sdk: 'old' }, { contractHash: 'old' }, { target: null }, { target: 'unknown' }]) {
    await writeFile(file, JSON.stringify({ ...original, ...patch }));
    await assert.rejects(projectKit(kit, 'kotlin'), mismatch);
    await assert.rejects(verifyKit(kit), mismatch);
  }
  await writeFile(file, JSON.stringify(original));
  await writeFile(join(kit, 'AGENTS.md'), 'older text');
  assert.match((await projectKit(kit, 'kotlin'))[0], /differ from their index/);
  const { createHash } = await import('node:crypto');
  original.files['AGENTS.md'] = createHash('sha256').update('older text').digest('hex');
  await writeFile(file, JSON.stringify(original));
  assert.match((await projectKit(kit, 'kotlin'))[0], /guidance differs.*kit export/);
});

test('per-target SDK and source manifest declarations stay discoverable', () => {
  for (const [target, names] of Object.entries({
    web: ['connect', 'createRouter', 'projectedStore', 'forget(', 'retireSource', 'feedStore', 'createScheduler', 'derived<'],
    'react-web': ['useStore', 'HackletProvider', 'ScreenStack'],
    'react-native': ['verifyAccount', 'openNative', 'projectedStore'],
    kotlin: ['Session.open', 'verifyAccount', 'observe', 'perform'],
    java: ['Session.Builder.open', 'verifyAccount', 'observe', 'perform'],
    flutter: ['MokshaSession', 'verifyAccount', 'observe', 'perform'],
  })) {
    const { sdk, manifest, definitions } = api(target);
    for (const name of [...names, 'definePageModule', 'startAgent']) {
      assert(JSON.stringify(sdk).includes(name), target + ' missing ' + name);
    }
    if (target.includes('web')) {
      assert.equal(definitions, undefined);
      assert.equal(manifest.file, 'applet.json');
      for (const key of ['schemaVersion', 'foreground', 'BuildConfig']) assert(JSON.stringify(manifest).includes(key));
    } else {
      assert.equal(manifest.file, 'moksha.json');
      assert(definitions.Applet && definitions.Context);
    }
  }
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
