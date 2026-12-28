import { openSync, fstatSync, readSync, closeSync } from 'node:fs';
import { crc32, inflateRawSync } from 'node:zlib';
import { runtime } from '@moksha/contracts';

const segment = 2 * 1024 * 1024;
function check(ok) {
  if (!ok) throw Error('Invalid diagnostic report');
}

// Read only the Android writer's four fixed entry names. Never extract to disk.
function segments(zip) {
  const end = zip.length - 22;
  const u16 = at => zip.readUInt16LE(at);
  const u32 = at => zip.readUInt32LE(at);
  check(u32(end) === 0x06054b50 && u16(end + 20) === 0 && u32(end + 4) === 0);
  const count = u16(end + 10);
  let pos = u32(end + 16);
  check(count >= 1 && count <= 4 && u16(end + 8) === count && pos + u32(end + 12) === end);
  const files = [];
  let offset = 0;
  for (let i = count - 1; i >= 0; i--) {
    check(u32(pos) === 0x02014b50 && u32(pos + 42) === offset && u16(pos + 34) === 0);
    const name = Buffer.from('events-' + i + '.jsonl');
    const flags = u16(pos + 8);
    const method = u16(pos + 10);
    const size = u32(pos + 24);
    const compressed = u32(pos + 20);
    const crc = u32(pos + 16);
    check((flags & ~0x808) === 0 && (method === 8 || method === 0) && size <= segment);
    check((u32(pos + 38) >>> 28) !== 10 && u16(pos + 28) === name.length);
    check(zip.subarray(pos + 46, pos + 46 + name.length).equals(name));
    check(u32(offset) === 0x04034b50 && u16(offset + 6) === flags && u16(offset + 8) === method);
    check(u16(offset + 26) === name.length && zip.subarray(offset + 30, offset + 30 + name.length).equals(name));
    const start = offset + 30 + name.length + u16(offset + 28);
    const data = zip.subarray(start, start + compressed);
    const plain = method === 8 ? inflateRawSync(data, { maxOutputLength: segment }) : data;
    check(plain.length === size && crc32(plain) === crc);
    const descriptor = start + compressed;
    if (flags & 8) check(u32(descriptor) === 0x08074b50);
    const fields = flags & 8 ? descriptor + 4 : offset + 14;
    check(u32(fields) === crc && u32(fields + 4) === compressed && u32(fields + 8) === size);
    offset = descriptor + (flags & 8 ? 16 : 0);
    files.push(new TextDecoder('utf-8', { fatal: true }).decode(plain));
    pos += 46 + name.length + u16(pos + 30) + u16(pos + 32);
  }
  check(offset === u32(end + 16) && pos === end);
  return files;
}

const enums = {
  layer: 'SYSTEM SHELL HOST PAGE UI CLIENT TRANSPORT RUNTIME RENDERER SERVICE'.split(' '),
  stage: 'START STOP INTERRUPTED TIMEOUT CRASH DROPPED BACKGROUND FOREGROUND OPEN CLOSE LOAD READY NAVIGATE BACK REVEAL COVER RENDER FRAME INPUT REQUEST REPLY SUBSCRIBE BATCH RESYNC RETRY CACHE SERVICE QUEUE PICKER GRANTED DENIED VERIFIED REVOKED PENDING CONFIRMED CANCELLED UNCERTAIN FAILED ERROR'.split(' '),
  engine: 'WEBVIEW GECKO NATIVE'.split(' '),
  code: runtime.definitions.Fault.properties.code.enum,
};
const limits = { seq: 2147483647, ms: 1800000, duration: 1800000, exit: 3, api: 100, context: 65535, route: 65535,
  op: 2147483647, parent: 2147483647, count: 2147483647, bytes: 2147483647, depth: 2147483647, build: 2147483647 };

export function summarize(zip) {
  let run, engine, previous = 0, missing = 0, dropped = 0, last;
  const operations = new Map();
  const slow = [], uncertain = [], errors = [];
  for (const text of segments(zip)) {
    check(text.endsWith('\n'));
    for (const line of text.slice(0, -1).split('\n')) {
      check(line.length <= 1024);
      const e = JSON.parse(line);
      check(e && typeof e.run === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(e.run));
      run ??= e.run;
      check(e.run === run && e.seq > previous && e.ms >= 0 && e.layer && e.stage);
      for (const [key, value] of Object.entries(e)) {
        if (key === 'run') continue;
        if (Object.hasOwn(enums, key)) check(enums[key].includes(value));
        else check(Object.hasOwn(limits, key) && Number.isInteger(value) && value >= 0 && value <= limits[key]);
      }
      missing += e.seq - previous - 1;
      previous = e.seq;
      last = e;
      // The start names the expected engine, and each opened window the one it got.
      engine = e.engine ?? engine;
      if (e.stage === 'DROPPED') dropped += e.count ?? 0;
      const { seq, ms, layer, stage, duration, code, op, parent } = e;
      const point = { seq, ms, layer, stage, duration, code, op, parent };
      if (op) {
        if (!operations.has(op)) operations.set(op, { op, events: [] });
        const group = operations.get(op);
        if (parent) group.parent = parent;
        group.events.push(point);
      }
      if (duration >= (stage === 'FRAME' ? 17 : 100)) slow.push(point);
      if (stage === 'UNCERTAIN' || code === 'uncertainExecution') uncertain.push(point);
      if (code || ['CRASH', 'TIMEOUT', 'FAILED', 'ERROR'].includes(stage)) errors.push(point);
    }
  }
  const groups = [...operations.values()];
  const incomplete = groups.filter(g => (g.parent && !operations.has(g.parent)) ||
    (g.events.some(e => e.stage === 'REQUEST') &&
      !g.events.some(e => ['REPLY', 'ERROR', 'CANCELLED', 'FAILED', 'UNCERTAIN'].includes(e.stage)))).map(g => g.op);
  const interrupted = last.layer !== 'SYSTEM' || !['STOP', 'TIMEOUT', 'FAILED'].includes(last.stage);
  return { engine, events: previous - missing, missing, dropped, interrupted, incomplete, uncertain, slow, errors, groups };
}

export function readReport(path) {
  const fd = openSync(path, 'r');
  try {
    const stat = fstatSync(fd);
    check(stat.isFile() && stat.size > 0 && stat.size <= 4 * segment + 65536);
    const bytes = Buffer.alloc(stat.size);
    check(readSync(fd, bytes) === stat.size);
    return summarize(bytes);
  } finally { closeSync(fd); }
}
