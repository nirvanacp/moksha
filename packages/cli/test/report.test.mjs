import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { crc32, deflateRawSync } from 'node:zlib';
import { summarize } from '../tools/report.mjs';

function archive(events, name = 'events-0.jsonl') {
  const plain = Buffer.from(events.map(e => JSON.stringify(e) + '\n').join(''));
  const bytes = deflateRawSync(plain);
  const local = Buffer.alloc(30);
  local.writeUInt32LE(0x04034b50);
  local.writeUInt16LE(0x808, 6);
  local.writeUInt16LE(8, 8);
  local.writeUInt16LE(name.length, 26);
  const footer = Buffer.alloc(16);
  footer.writeUInt32LE(0x08074b50);
  footer.writeUInt32LE(crc32(plain), 4);
  footer.writeUInt32LE(bytes.length, 8);
  footer.writeUInt32LE(plain.length, 12);
  const central = Buffer.alloc(46);
  central.writeUInt32LE(0x02014b50);
  local.copy(central, 8, 6, 10);
  footer.copy(central, 16, 4);
  central.writeUInt16LE(name.length, 28);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50);
  end.writeUInt16LE(1, 8);
  end.writeUInt16LE(1, 10);
  end.writeUInt32LE(46 + name.length, 12);
  end.writeUInt32LE(30 + name.length + bytes.length + 16, 16);
  return Buffer.concat([local, Buffer.from(name), bytes, footer, central, Buffer.from(name), end]);
}

const first = { run: '00000000-0000-4000-8000-000000000000', layer: 'CLIENT', stage: 'REQUEST', ms: 0, seq: 1, op: 1 };
test('reads Android ZIP descriptors and links delayed and uncertain operations', () => {
  const result = summarize(archive([first, { ...first, seq: 3, layer: 'TRANSPORT' },
    { ...first, seq: 4, stage: 'UNCERTAIN', ms: 120, duration: 120 },
    { ...first, seq: 5, op: 2, parent: 1, ms: 125 }]));
  assert.equal(result.groups[0].events.length, 3);
  assert.deepEqual(result.incomplete, [2]);
  assert.equal(result.slow.length, 1);
  assert.equal(result.uncertain.length, 1);
  assert.equal(result.missing, 1);
  assert.equal(result.interrupted, true);
});

test('rejects unexpected fields, names, mixed runs, invalid codes and damaged bytes', () => {
  for (const bad of [{ url: 'canary' }, { code: 'canary' }, { ms: -1 }, { op: '1' },
    { run: '10000000-0000-4000-8000-000000000000' }]) {
    assert.throws(() => summarize(archive([first, { ...first, seq: 2, ...bad }])));
  }
  assert.throws(() => summarize(archive([first], '../events-0.jsonl')));
  const zip = archive([first]);
  zip[50] ^= 1;
  assert.throws(() => summarize(zip));
});

test('report reader accepts every Android diagnostic enum and no extra names', () => {
  const android = readFileSync(new URL('../../../android/runtime-api/src/main/kotlin/computer/nirvana/moksha/runtime/RuntimeTypes.kt', import.meta.url), 'utf8');
  const reader = readFileSync(new URL('../tools/report.mjs', import.meta.url), 'utf8');
  for (const name of ['Layer', 'Stage', 'Engine']) {
    const names = android.split('enum class Debug' + name + ' {')[1].split('}')[0].trim().split(/,\s*/);
    const accepted = reader.split(name.toLowerCase() + ": '")[1].split("'")[0].split(' ');
    assert.deepEqual(accepted, names);
  }
});
