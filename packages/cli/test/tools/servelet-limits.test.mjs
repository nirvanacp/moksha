import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { resolve } from 'node:path';
import { checkCompilationLimits, inspectModule } from '../../tools/servelet/build.mjs';

function u32(value) {
  return value < 128 ? [value] : [(value & 127) | 128, ...u32(value >>> 7)];
}
function section(id, data) {
  return Uint8Array.from([0, 97, 115, 109, 1, 0, 0, 0, id, ...u32(data.length), ...data]);
}

test('rejects oversized Wasm declarations before compilation and catches truncation', () => {
  for (const [bytes, message] of [
    [section(3, u32(50_001)), /defined functions/],
    [section(11, u32(250_001)), /data segments/],
    [section(10, [1, ...u32(1024 * 1024 + 1)]), /Function body exceeds/],
    [section(10, [1, 20]), /Truncated function body/],
    [section(3, [128]), /Truncated module length/],
    [section(11, [255, 255, 255, 255, 16]), /Invalid module length/],
  ]) {
    assert.throws(() => inspectModule(bytes), { code: 'INVALID_MODULE', message });
  }
  checkCompilationLimits(section(3, u32(50_000)));
  checkCompilationLimits(section(11, u32(250_000)));
});

test('invalid workspace does not break help or print a stack trace', () => {
  const cli = resolve(import.meta.dirname, '../../bin/moksha.mjs');
  for (const home of ['.', '/nonexistent']) {
    const run = args => spawnSync(process.execPath, [cli, ...args, '--json'], {
      encoding: 'utf8', env: { ...process.env, MOKSHA_HOME: home },
    });
    for (const noun of ['applet', 'servelet']) {
      const help = run([noun, '--help']);
      assert.equal(help.status, 0);
      assert.equal(JSON.parse(help.stdout).ok, true);
    }
    const result = run(['servelet', 'create', 'unavailable-template']);
    assert.equal(result.status, 1);
    assert.equal(result.stderr, '');
    assert.equal(JSON.parse(result.stdout).error.code, 'LOCAL_BUILD');
  }
});
