// Private Android releases stay local. Only "check" and "help" are for automation.
import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, realpathSync, statSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join, resolve } from 'node:path';
import { createInterface } from 'node:readline/promises';
import { checkProvider } from '../../cli/tools/applet/provider.mjs';
import { archive, capture, inspect, json, sha, signWithPasswords } from './private-apks.mjs';

const root = resolve(import.meta.dirname, '../..');
const home = homedir();
const settings = join(home, '.android-signing', 'config.json');
const manager = 'computer.nirvana.moksha';
const security = '/usr/bin/security';
const [mode = 'sign', ...args] = process.argv.slice(2);
const run = (cmd, argv, cwd = root) => execFileSync(cmd, argv, { cwd, stdio: 'inherit' });
const androidId = dir => 'app.moksha.a' + sha(json(join(dir, 'android/moksha.json')).appletId).slice(0, 20);

function references([directory, previous, label]) {
  const applet = realpathSync(directory);
  const id = androidId(applet);
  const manifest = resolve(previous, 'manifest.json');
  const files = existsSync(manifest) ? json(manifest).files : [];
  const cert = (name, pkg) => {
    const entry = files.find(file => file.id === pkg);
    if (entry && !/^[\w.-]+\.apk$/.test(entry.name)) throw Error('Invalid archive filename');
    const path = resolve(previous, entry?.name ?? name + '.apk');
    if (entry && sha(readFileSync(path)) !== entry.sha256) throw Error('Archive checksum mismatch for ' + name);
    return inspect(path, pkg, true).signer;
  };
  const platform = cert('Runtime', manager + '.runtime');
  const app = cert(label + '-Standalone', id);
  if (cert('Moksha', manager) !== platform || app === platform)
    throw Error('Expected one platform signer and a distinct applet signer');
  return { applet, id, label, platform, app };
}

function sources(applet) {
  const repos = { platform: root, applet };
  if (existsSync(join(process.env.MOKSHA_SERVELETS_DIR, '.git')))
    repos.services = process.env.MOKSHA_SERVELETS_DIR;
  return Object.fromEntries(Object.entries(repos).map(([name, dir]) => {
    const git = (...params) => capture('git', params, dir);
    if (realpathSync(git('rev-parse', '--show-toplevel')) !== dir) throw Error('Expected Git root for ' + name);
    if (git('status', '--porcelain')) {
      if (mode !== 'check') throw Error('Commit or resolve changes in ' + name + ' before signing');
      console.warn('Checking uncommitted changes in ' + name);
    }
    return [name, git('rev-parse', 'HEAD')];
  }));
}

function prepare({ applet, label, id, platform, app }) {
  if (id !== androidId(applet) || !/^[a-zA-Z0-9_-]+$/.test(label) ||
      ![platform, app].every(pin => /^[a-f0-9]{64}$/.test(pin) && !/^0+$/.test(pin)) || platform === app)
    throw Error('Invalid applet or signing references');
  const before = sources(applet);
  run('npm', ['run', 'app:version', '--', 'check']);
  run('npm', ['run', 'build:local']);
  run('android/gradlew', ['-p', 'android', '-Pmoksha.keystore.file=', '-Pmoksha.keystore.password=',
    '-Pmoksha.key.alias=', '-Pmoksha.key.password=', ':app:assembleRelease', ':runtime-service:assembleRelease']);
  run('npm', ['run', 'verify:source'], applet);
  process.env.MOKSHA_RUNTIME_RELEASE_SHA256 = platform;
  run('npm', ['run', 'build', '--', '--release', '--runtime', 'all'], applet);
  const artifacts = [];
  function add(name, folder, pkg, provider) {
    const metadata = json(join(folder, 'output-metadata.json'));
    const [entry] = metadata.elements;
    if (metadata.elements.length !== 1 || !/^[\w.-]+-unsigned\.apk$/.test(entry.outputFile))
      throw Error('Expected one unsigned APK for ' + name);
    const input = join(folder, entry.outputFile);
    const { version, code } = inspect(input, pkg, false);
    const expected = json(join(provider ? applet : root, 'package.json')).version;
    if (version !== expected || !/^[\w.-]+$/.test(version) || entry.versionCode !== code ||
        entry.versionName !== version || code < 1) throw Error('Unexpected version for ' + name);
    const policy = 'release\n' + platform + '\n';
    if (provider) checkProvider(input, provider, policy);
    artifacts.push({ label: name, id: pkg, version, code, input, provider, policy,
      signer: provider ? app : platform, digest: sha(readFileSync(input)) });
    console.log(name, pkg, version, 'code', code);
  }
  add('Moksha', join(root, 'apps/manager/build/outputs/apk/release'), manager);
  add('Runtime', join(root, 'apps/runtime/build/outputs/apk/release'), manager + '.runtime');
  const apk = join(applet, 'android/build/outputs/apk');
  add(label + '-Standalone', join(apk, 'standalone/release'), id, 'embedded');
  add(label + '-Lite', join(apk, 'lite/release'), id + '.lite', 'shared');
  if (artifacts[0].code !== artifacts[1].code || artifacts[2].code !== artifacts[3].code)
    throw Error('Release codes differ within a pair');
  if (JSON.stringify(before) !== JSON.stringify(sources(applet))) throw Error('Source changed during build');
  return { before, artifacts };
}

async function main() {
  if (mode === 'help' || mode === '--help') {
    console.log('npm run release:private -- check|setup APPLET_ROOT REFERENCE_DIRECTORY LABEL\n' +
      'Developer only: setup enrolls existing keys. npm run release:private builds and asks before signing.');
    return;
  }
  if (!['check', 'setup', 'sign'].includes(mode) || args.length !== (mode === 'sign' ? 0 : 3) ||
      (args.length && !/^[A-Za-z0-9_-]+$/.test(args[2]))) throw Error('See npm run release:private -- help');
  if (mode !== 'check' && (process.platform !== 'darwin' || process.env.CI ||
      !process.stdin.isTTY || !process.stdout.isTTY)) throw Error('Developer terminal on macOS required');
  process.env.MOKSHA_HOME = root;
  process.env.MOKSHA_SERVELETS_DIR ||= join(root, 'applets/servelets');
  process.env.ANDROID_HOME ||= join(home, 'Library/Android/sdk');
  process.env.JAVA_HOME = capture('/usr/libexec/java_home', ['-v', '17']);
  process.env.PATH = join(process.env.ANDROID_HOME, 'build-tools/36.0.0') + ':' + process.env.PATH;
  for (const key of ['KEYSTORE_FILE', 'KEYSTORE_PASSWORD', 'KEY_ALIAS', 'KEY_PASSWORD'])
    delete process.env['MOKSHA_' + key];
  if (mode === 'setup') return setup(references(args));
  if (mode === 'sign' && !existsSync(settings)) throw Error('Run setup first. See docs/building.md.');
  const config = mode === 'check' ? references(args) : json(settings);
  const { before, artifacts } = prepare(config);
  if (mode === 'check') return console.log('Unsigned checks passed. No signing or Keychain access.');
  console.log('Reviewed sources', before);
  const prompt = createInterface({ input: process.stdin, output: process.stdout });
  let answer;
  try { answer = await prompt.question('Type SIGN to create the four private APKs locally: '); }
  finally { prompt.close(); }
  if (answer !== 'SIGN') throw Error('Cancelled before Keychain access');
  if (JSON.stringify(before) !== JSON.stringify(sources(config.applet))) throw Error('Source changed');
  const output = archive(join(home, 'Releases/moksha'), before, artifacts,
    (item, aligned, dest) => sign(config.keys[item.provider ? 'app' : 'platform'], aligned, dest));
  console.log('Verified private release:', output);
}

main().catch(error => { console.error(error.message); process.exitCode = 1; });

async function setup(config) {
  if (existsSync(settings)) throw Error('Signing configuration already exists. See docs/building.md before changing it.');
  const keys = {};
  const prompt = createInterface({ input: process.stdin, output: process.stdout });
  try {
    for (const [role, label] of [['platform', 'Manager and Runtime'], ['app', config.label]]) {
      const path = (await prompt.question(label + ' existing keystore path: ')).trim();
      const file = realpathSync(path.replace(/^~\//, home + '/'));
      if (!statSync(file).isFile() || [root, config.applet].some(dir => file.startsWith(dir + '/')))
        throw Error('Choose a keystore file outside the source checkouts');
      const alias = (await prompt.question(label + ' key alias: ')).trim();
      if (!alias) throw Error('An alias is required');
      const separate = (await prompt.question('Separate private key password? [y/N] ')).trim();
      if (!/^(y|yes|n|no)?$/i.test(separate)) throw Error('Answer yes or no');
      keys[role] = { file, alias, separate: /^y/i.test(separate),
        service: manager + '.private.' + config[role] };
    }
    if (keys.platform.file === keys.app.file) throw Error('Select distinct platform and applet keystores');
    if (await prompt.question('Type SETUP to enroll passwords in your login Keychain: ') !== 'SETUP')
      throw Error('Cancelled');
  } finally {
    prompt.close();
  }
  for (const [role, key] of Object.entries(keys)) {
    for (const account of key.separate ? ['store', 'key'] : ['store']) {
      const args = ['-s', key.service, '-a', account];
      const existing = spawnSync(security, ['find-generic-password', ...args], { stdio: 'ignore' });
      if (existing.status === 0) {
        console.log('Reusing existing Keychain item for', role, account);
        continue;
      }
      if (existing.status !== 44) throw Error('Could not check login Keychain');
      console.log('Enter existing', role, account, 'password at the macOS prompt.');
      // -w must be last so security prompts. No application gets silent access.
      run(security, ['add-generic-password', ...args, '-T', '', '-w']);
    }
  }
  mkdirSync(join(home, '.android-signing'), { recursive: true, mode: 0o700 });
  writeFileSync(settings, JSON.stringify({ ...config, keys }, null, 2) + '\n', { mode: 0o600, flag: 'wx' });
  console.log('Saved local signing configuration. No APKs signed.');
}

function sign(key, aligned, output) {
  function password(account) {
    const result = spawnSync(security, ['find-generic-password', '-s', key.service, '-a', account, '-w']);
    if (result.status !== 0 || !result.stdout?.length) throw Error('Keychain access failed or was denied');
    const bytes = result.stdout;
    return bytes.at(-1) === 10 ? bytes.subarray(0, -1) : bytes;
  }
  const store = password('store');
  let entry;
  try {
    entry = key.separate ? password('key') : store;
    signWithPasswords(key, aligned, output, store, entry);
  } finally {
    store.fill(0);
    entry?.fill(0);
  }
}
