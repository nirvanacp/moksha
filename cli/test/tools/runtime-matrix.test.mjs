import test from 'node:test';
import assert from 'node:assert/strict';
import { runtimeMatrix, verifyRuntimes } from '../../tools/applet/runtime-matrix.mjs';

const dual = { supported: ['shared', 'embedded'], purpose: 'development' };

test('normal edits run once even when the app supports both providers', async () => {
  for (const runtime of [undefined, 'shared', 'embedded']) {
    const calls = [];
    await verifyRuntimes({ ...dual, runtime }, {
      common: () => calls.push('common'),
      verify: id => calls.push(id),
    });
    assert.deepEqual(calls, ['common', runtime ?? 'embedded']);
  }
  assert.deepEqual(runtimeMatrix({ ...dual, supported: ['shared'] }), ['shared']);
});

test('release and explicit rehearsal share preparation and serialize both providers', async () => {
  for (const selection of [{ ...dual, purpose: 'release' }, { ...dual, purpose: 'integration', runtime: 'all' }]) {
    const calls = [];
    await verifyRuntimes(selection, {
      common: () => calls.push('common'),
      verify: async id => {
        calls.push(id);
        await Promise.resolve();
        calls.push('complete');
      },
    });
    assert.deepEqual(calls, ['common', 'embedded', 'complete', 'shared', 'complete']);
  }
});

test('invalid selection and narrowing a release fail before any work', () => {
  for (const options of [{ supported: [] }, { supported: ['shared', 'shared'] },
    { purpose: 'release', runtime: 'embedded' }, { purpose: 'release', runtime: 'shared' },
    { purpose: 'integration' }, { purpose: 'typo' }, { runtime: 'typo' }, { supported: ['embedded'], runtime: 'shared' }])
    assert.throws(() => runtimeMatrix({ ...dual, ...options }));
});

test('a provider failure fails the complete run', async () => {
  await assert.rejects(verifyRuntimes({ ...dual, purpose: 'release' }, {
    common: () => {},
    verify: id => { if (id === 'shared') throw Error('missing service'); },
  }), /missing service/);
});
