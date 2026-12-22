import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { decodeFrame } from '../typescript/dist/runtime.js';
import { MAX_BYTES } from '../typescript/dist/runtime.generated.js';
const cases = JSON.parse(readFileSync(new URL('../generated/frames.json', import.meta.url)));
for (const {name, valid, wire} of cases) {
  test(name, () => {
    if (valid) assert.deepEqual(decodeFrame(wire), JSON.parse(wire));
    else assert.throws(() => decodeFrame(wire), /invalidInput|incompatible/);
  });
}
test('frame limit counts UTF-8 bytes, including supplementary characters', () => {
  const message = JSON.parse(cases.find(c => c.name === 'request.storagePut').wire);
  const encode = value => JSON.stringify({...message, body: {...message.body, value}});
  const length = MAX_BYTES - Buffer.byteLength(encode(''));
  const value = '🌱'.repeat(Math.floor(length / 4)) + 'a'.repeat(length % 4);
  assert.equal(Buffer.byteLength(encode(value)), MAX_BYTES);
  decodeFrame(encode(value));
  assert.throws(() => decodeFrame(encode(value + 'a')));
});
