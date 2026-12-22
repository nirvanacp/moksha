import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { initialState, reduce } from '../typescript/dist/coordinator.js';

test('the browser driver and the foreground agree on history and sign-in effects', () => {
  const trace = JSON.parse(readFileSync(new URL('./traces/browser.json', import.meta.url)));
  const table = {
    origins: ['https://example.org'],
    contexts: [{ id: 'main', startUrl: 'https://example.org/' }],
    routes: [{ id: 'root', pattern: '/', screen: 'home' }], screens: ['home'],
  };
  let state = initialState(table);
  for (const [step, expected] of trace) {
    const id = 'main';
    const context = state.contexts[id];
    const event = {
      observed: { type: 'context.navigated', id, ...step, index: 0, size: 1, canGoBack: false },
      position: { type: 'context.navigated', id, ...step, url: context.url, size: step.index + 1, canGoBack: step.canBack },
      page: { type: 'context.page', id, ...step, account: null,
        view: { generation: step.generation, n: step.turn, url: context.url } },
      pin: { type: 'user.viewWebsite', id },
      guard: { type: 'guard', guard: step.message ? { message: step.message } : null },
      done: { type: 'user.done', id },
      back: { type: 'back' },
    }[step.kind];
    const result = reduce(state, event, table);
    state = result.state;
    const actions = result.effects.filter(e => !['schedule', 'cover', 'reveal'].includes(e.type));
    assert(actions.length <= 1);
    const action = actions[0];
    const actual = action?.type === 'context.navigate' ? { kind: 'navigate', url: action.url }
      : action?.type === 'context.back' ? { kind: 'back', steps: action.steps ?? 1 }
      : action?.type === 'confirmLeave' ? { kind: 'confirmLeave', message: action.message }
      : action ? { kind: action.type } : null;
    assert.deepEqual(actual, expected, JSON.stringify(step));
  }
});
