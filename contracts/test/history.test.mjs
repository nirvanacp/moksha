import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { initialState, reduce } from '../typescript/dist/coordinator.js';

test('renderer screen history replays on the foreground coordinator', () => {
  const trace = JSON.parse(readFileSync(new URL('./traces/history.json', import.meta.url)));
  const table = {
    origins: ['https://example.org'],
    contexts: [{ id: 'main', startUrl: 'https://example.org/' }],
    routes: [{ id: 'root', pattern: '/', screen: 'home' }],
    screens: ['home', 'details', 'edit', 'preview'],
  };
  let state = initialState(table);
  for (const [i, [mode, id, expected]] of trace.entries()) {
    const event = mode === 'back' ? { type: 'back' } : {
      type: 'navigate.screen', mode: mode === 'open' ? 'root' : mode,
      screen: { id, key: String(i), params: {} },
    };
    state = reduce(state, event, table).state;
    assert.equal(state.overlay.at(-1)?.id ?? 'home', expected);
  }
});
