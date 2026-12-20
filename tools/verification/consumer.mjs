import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync, mkdirSync, copyFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

const home = resolve(import.meta.dirname, '../..');
const cli = join(home, 'packages/cli/bin/moksha.mjs');
const version = JSON.parse(readFileSync(join(home, 'package.json'))).version;
const run = (cwd, cmd, args, env = process.env) => execFileSync(cmd, args, { cwd, env, stdio: 'inherit' });

function verify(dir, offline) {
  let lock = null;
  if (!offline) {
    try { lock = JSON.parse(readFileSync(join(dir, 'package-lock.json'), 'utf8')); }
    catch (cause) { throw Error('Missing or unreadable package-lock.json. Regenerate it with npm 11', { cause }); }
  }
  if (!offline && (!lock?.packages || lock.lockfileVersion < 2)) throw Error('Regenerate package-lock.json with npm 11');
  if (lock) {
    for (const [key, entry] of Object.entries(lock.packages)) {
      if (!key) continue;
      const name = key.split('node_modules/').at(-1);
      if (!name.startsWith('@moksha/') && !entry.name?.startsWith('@moksha/')) continue;
      const target = name.slice('@moksha/'.length);
      if (!['contracts', 'cli', 'web', 'page', 'react', 'react-native'].includes(target) ||
          entry.resolved !== 'file:.moksha/moksha-' + target + '-' + version + '.tgz') {
        throw Error('Expected local SDK archive in lockfile for ' + name);
      }
    }
  }
  const pkg = JSON.parse(readFileSync(join(dir, 'package.json')));
  for (const key of ['dependencies', 'devDependencies', 'optionalDependencies', 'peerDependencies']) {
    for (const [name, value] of Object.entries(pkg[key] ?? {})) {
      if (!name.startsWith('@moksha/')) continue;
      const target = name.slice('@moksha/'.length);
      if (!['contracts', 'cli', 'web', 'page', 'react', 'react-native'].includes(target)) throw Error('Unknown local SDK');
      const file = 'moksha-' + target + '-' + version + '.tgz';
      if (value !== 'file:.moksha/' + file) throw Error('Expected local archive for ' + name);
      mkdirSync(join(dir, '.moksha'), { recursive: true });
      copyFileSync(join(home, 'target/local', file), join(dir, '.moksha', file));
    }
  }
  for (const name of ['cli', 'web', 'page', 'contracts']) {
    if (!pkg.dependencies?.['@moksha/' + name]) throw Error('Missing local ' + name);
  }
  const env = { ...process.env, MOKSHA_HOME: home, npm_config_offline: String(offline), npm_config_audit: 'false' };
  run(dir, 'npm', [...(offline ? ['install', '--offline'] : ['ci']), '--ignore-scripts', '--no-audit'], env);
  for (const script of ['check', 'build']) run(dir, 'npm', ['run', script], env);
}

if (process.argv[2]) {
  verify(resolve(process.argv[2]), false);
} else {
  const base = mkdtempSync(join(tmpdir(), 'moksha-check-'));
  try {
    for (const target of ['web', 'react-web']) {
      const dir = join(base, target);
      run(home, process.execPath, [cli, 'applet', 'create', dir, '--mode', 'hosted', '--target', target]);
      rmSync(join(dir, '.moksha'), { recursive: true });
      verify(dir, true);
      const installed = join(dir, 'node_modules/@moksha/cli/bin/moksha.mjs');
      const native = target === 'web' ? 'java' : 'kotlin';
      const project = join(base, native);
      const local = { ...process.env, MOKSHA_HOME: home, npm_config_offline: 'true' };
      run(dir, process.execPath, [installed, 'applet', 'create', project, '--mode', 'embedded', '--target', native], local);
      run(project, process.execPath, [installed, 'applet', 'prepare', '.'], local);
      for (const linked of [false, true]) {
        const env = { ...process.env, GOPROXY: 'off' };
        if (linked) env.MOKSHA_HOME = home;
        else delete env.MOKSHA_HOME;
        const name = linked ? 'linked' : 'packed';
        run(dir, process.execPath, [installed, 'servelet', 'create', name], env);
        run(dir, process.execPath, [installed, 'servelet', 'check', name], env);
      }
    }
  } finally {
    rmSync(base, { recursive: true, force: true });
  }
}
