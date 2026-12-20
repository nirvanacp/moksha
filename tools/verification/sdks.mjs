import { execFileSync } from 'node:child_process';
import { mkdtempSync, rmSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { resolve, join } from 'node:path';

const root = resolve(import.meta.dirname, '../..');
const cli = join(root, 'packages/cli/bin/moksha.mjs');
if (!process.env.ANDROID_HOME) throw Error('Set ANDROID_HOME to build Android consumers');
const dir = mkdtempSync(join(tmpdir(), 'moksha-consumers-'));
function applet(...args) {
  const json = execFileSync(process.execPath, [cli, 'applet', ...args, '--json'], {
    cwd: dir, env: { ...process.env, MOKSHA_HOME: root }, stdio: ['ignore', 'pipe', 'inherit'], encoding: 'utf8',
  });
  return JSON.parse(json).result;
}
try {
  const ids = new Set();
  for (const target of ['kotlin', 'java']) {
    const base = join(dir, target);
    applet('create', base, '--target', target, '--mode', 'embedded');
    const check = applet('check', base);
    const build = applet('build', base);
    const id = execFileSync(join(process.env.ANDROID_HOME, 'cmdline-tools/latest/bin/apkanalyzer'),
      ['manifest', 'application-id', build.apk], { encoding: 'utf8' }).trim();
    if (!/^app\.moksha\.a[a-f0-9]{20}\.dev$/.test(id) || id !== build.applicationId || ids.has(id) ||
        check.configHash !== build.configHash || check.moduleHash !== build.moduleHash) throw Error('Unexpected Android output');
    ids.add(id);
    console.log(JSON.stringify({ target, id, bytes: statSync(build.apk).size }));
  }
} finally {
  rmSync(dir, { recursive: true, force: true });
}
