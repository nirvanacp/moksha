import assert from 'node:assert/strict';
import test from 'node:test';
import { debug, startDebug, flush } from '@moksha/core/debug';
import { createScheduler, derived } from '@moksha/core/data/store';
import { projectedStore } from '@moksha/core/data/projected';
import { projectedStore as publicStore } from '@moksha/core';

test('derived stores coalesce invalidations and preserve equal snapshots', async () => {
  assert.equal(projectedStore, publicStore);
  const scheduler = createScheduler();
  let count = 1;
  const state = derived(scheduler, () => ({ count }), (a, b) => a.count === b.count);
  const original = state.getSnapshot();
  const next = Promise.withResolvers();
  const stop = state.subscribe(() => next.resolve(state.getSnapshot()));
  scheduler.schedule();
  scheduler.schedule();
  assert.equal(await next.promise, original);
  assert.equal(scheduler.version, 2);
  stop();
  count++;
  const changed = Promise.withResolvers();
  const unsubscribe = state.subscribe(() => changed.resolve(state.getSnapshot()));
  scheduler.schedule();
  assert.deepEqual(await changed.promise, { count: 2 });
  unsubscribe();
});

test('diagnostics accept only registered events and bounded integer metrics', () => {
  const batches = [];
  startDebug(entries => batches.push(entries));
  try {
    debug.add('unknown', { count: 1 });
    debug.add('input', { count: 2, bytes: -1, route: 65536, ms: 1.5, text: 'discard' });
    flush();
    assert.equal(batches.length, 1);
    assert.deepEqual(batches[0].map(({ ev, d }) => [ev, d]), [['input', { count: 2 }]]);
  } finally {
    debug.on = false;
  }
});
