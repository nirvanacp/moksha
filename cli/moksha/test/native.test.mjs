import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readFile, writeFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createNative, prepareNative, variantTasks } from '../src/applet/native.mjs';

for (const target of ['kotlin', 'java', 'flutter', 'react-native']) {
  test(target + ' embedded applet binds its assets and rejects mismatched inputs', async t => {
    const dir = await mkdtemp(join(tmpdir(), 'moksha-native-'));
    t.after(() => rm(dir, { recursive: true, force: true }));
    await createNative(dir, { target });
    await assert.rejects(createNative(dir, { target }), { code: 'TARGET_NOT_EMPTY' });
    const built = await prepareNative(dir, true);
    const code = await readFile(join(dir, 'build/generated/moksha/java/applet/Bindings.java'), 'utf8');
    assert.ok(code.includes(built.configHash) && code.includes(built.moduleHash));
    assert.deepEqual(await prepareNative(dir), built);
    const file = join(dir, 'moksha.json');
    const config = JSON.parse(await readFile(file, 'utf8'));
    for (const mutate of [
      app => { app.contexts[0].startUrl = 'https://other.invalid/'; },
      app => { app.commands.select.accountReader = ''; },
      app => { app.pageModule = '../reader.js'; },
      app => { app.feeds.entries.fields = { 'a;b': 'string' }; },
      app => { app.feeds.entries.fields.title = 'unsupported'; },
      app => { app.contexts.push(app.contexts[0]); },
    ]) {
      const input = structuredClone(config);
      mutate(input);
      await writeFile(file, JSON.stringify(input));
      await assert.rejects(prepareNative(dir));
    }
    await writeFile(file, '{"target":"java",' + JSON.stringify(config).slice(1));
    await assert.rejects(prepareNative(dir));
  });
}

test('only the selected variant asset merge is forced before packaging', () => {
  for (const [mode, release, variant] of [
    ['embedded', false, 'StandaloneDeveloper'],
    ['shared', false, 'LiteDeveloper'],
    ['embedded', true, 'StandaloneRelease'],
    ['shared', true, 'LiteRelease'],
  ]) {
    for (const prefix of ['', ':app:']) {
      assert.deepEqual(variantTasks(prefix, mode, release), [
        prefix + 'merge' + variant + 'Assets', '--rerun',
        prefix + 'assemble' + variant, prefix + 'lint' + variant,
      ]);
    }
  }
});
