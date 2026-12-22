import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { initialState, presentation } from '../typescript/dist/coordinator.js';

const cases = JSON.parse(readFileSync(new URL('./presentation.json', import.meta.url)));
test('website fallback matrix', () => {
  for (const [status, stale, expired, pin, onError, website, expected] of cases) {
    const table = {
      origins: ['https://example.org'],
      contexts: [{ id: 'main', startUrl: 'https://example.org/' }],
      routes: [{ id: 'root', pattern: '/', screen: 'home', onError, website }],
    };
    const context = initialState(table).contexts.main;
    context.pin = pin;
    Object.assign(context.page, { status, stale, expired });
    assert.equal(presentation(context, table), expected);
  }
});
