import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { matchRoute } from '../typescript/dist/routes.js';

const table = JSON.parse(readFileSync(new URL('./routes.json', import.meta.url)));
for (const [url, expected] of table.cases) {
  test('classify ' + url, () => assert.deepEqual(matchRoute(table, url), expected));
}
