// Private standalone APKs. Only help and check are for automation.
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readdirSync, readFileSync, realpathSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join, resolve } from 'node:path';
import { createInterface } from 'node:readline/promises';
import { checkProvider } from '../../cli/moksha/src/applet/provider.mjs';
import { archive, capture, inspect, json, sha } from './private-apks.mjs';

const root = resolve(import.meta.dirname, '../..');
const home = homedir();
const [mode, directory, reference, ...extra] = process.argv.slice(2);
const run = (cmd, args, cwd = root) => execFileSync(cmd, args, { cwd, stdio: 'inherit' });

async function ask(question) {
  const prompt = createInterface({ input: process.stdin, output: process.stdout });
  try { return (await prompt.question(question)).trim(); }
  finally { prompt.close(); }
}

async function setup(id, folder, settings, applet) {
  if (existsSync(settings)) throw Error('This applet already has a signing identity.');
  mkdirSync(folder, { recursive: true, mode: 0o700 });
  let file, alias, signer;
  if (reference === '--first') {
    file = join(folder, 'release.p12');
    alias = 'release';
    const cert = join(folder, 'release.der');
    console.log('First release only. Back up the keystore and password securely:', file);
    if (existsSync(file)) {
      console.log('Resuming setup with the existing file. No new key will be created.');
    } else {
      if (await ask('Type CREATE to create a new signing key for ' + id + ': ') !== 'CREATE')
        throw Error('Cancelled');
      run('keytool', ['-genkeypair', '-storetype', 'PKCS12', '-keystore', file, '-alias', alias,
        '-keyalg', 'RSA', '-keysize', '4096', '-validity', '10000', '-dname', 'CN=' + id]);
    }
    run('keytool', ['-exportcert', '-keystore', file, '-alias', alias, '-file', cert]);
    signer = sha(readFileSync(cert));
  } else {
    signer = inspect(resolve(reference), id, true).signer;
    const path = await ask('Existing keystore path: ');
    file = realpathSync(path.replace(/^~\//, home + '/'));
    alias = await ask('Existing key alias: ');
    if (!alias || [root, applet].some(dir => file.startsWith(dir + '/'))) throw Error('Use an alias and a keystore outside the checkout.');
  }
  console.log('Certificate SHA-256:', signer);
  if (await ask('Type SETUP to save this identity: ') !== 'SETUP') throw Error('Cancelled');
  writeFileSync(settings, JSON.stringify({ file, alias, signer }) + '\n', { flag: 'wx', mode: 0o600 });
  console.log('Identity saved. No passwords stored by this command.');
}

function revisions(repos) {
  return Object.fromEntries(Object.entries(repos).map(([name, cwd]) => {
    const git = (...args) => capture('git', args, cwd).trim();
    if (realpathSync(git('rev-parse', '--show-toplevel')) !== cwd) throw Error('Expected Git root for ' + name);
    if (git('status', '--porcelain')) {
      if (mode === 'sign') throw Error('Commit or resolve changes in ' + name + ' before signing');
      console.warn('Checking uncommitted changes in ' + name);
    }
    return [name, git('rev-parse', 'HEAD')];
  }));
}

async function main() {
  if (mode === 'help' || mode === '--help') {
    console.log('npm run release:applet -- check APPLET_ROOT (set MOKSHA_REFERENCE_APK)\n' +
      'Developer only: setup APPLET_ROOT --first | setup APPLET_ROOT TRUSTED_APK | sign APPLET_ROOT');
    return;
  }
  if (!['check', 'setup', 'sign'].includes(mode) || !directory || extra.length ||
      (mode === 'setup') !== Boolean(reference)) throw Error('See npm run release:applet -- help');
  if (mode !== 'check' && (process.platform !== 'darwin' || process.env.CI ||
      !process.stdin.isTTY || !process.stdout.isTTY)) throw Error('Use a personal macOS Terminal session.');
  process.umask(0o077);
  for (const key of ['KEYSTORE_FILE', 'KEYSTORE_PASSWORD', 'KEY_ALIAS', 'KEY_PASSWORD'])
    delete process.env['MOKSHA_' + key];
  process.env.ANDROID_HOME ||= join(home, 'Library/Android/sdk');
  process.env.JAVA_HOME = capture('/usr/libexec/java_home', ['-v', '17']);
  process.env.PATH = join(process.env.ANDROID_HOME, 'build-tools/36.0.0') + ':' +
    join(process.env.JAVA_HOME, 'bin') + ':' + process.env.PATH;
  const applet = realpathSync(directory);
  if (realpathSync(capture('git', ['rev-parse', '--show-toplevel'], applet)) !== applet)
    throw Error('Pass the applet repository root.');
  const project = existsSync(join(applet, 'moksha.json')) ? applet : join(applet, 'android');
  const { appletId, target } = json(join(project, 'moksha.json'));
  if (!appletId || target !== 'kotlin') throw Error('Expected a Kotlin applet.');
  const id = 'app.moksha.a' + sha(appletId).slice(0, 20);
  const folder = join(home, '.android-signing', 'applets', id);
  const settings = join(folder, 'identity.json');
  console.log(appletId, id);
  if (mode === 'setup') return setup(id, folder, settings, applet);

  const repos = { platform: root, applet };
  const service = join(applet, 'tools/service.mjs');
  if (existsSync(service)) {
    repos.services = realpathSync(process.env.MOKSHA_SERVELETS_DIR || join(root, 'applets/servelets'));
    process.env.MOKSHA_SERVELETS_DIR = repos.services;
  }
  const before = revisions(repos);
  const trusted = process.env.MOKSHA_REFERENCE_APK;
  if (!trusted) throw Error('Set MOKSHA_REFERENCE_APK to a trusted signed Moksha APK.');
  const platform = inspect(realpathSync(trusted), 'computer.nirvana.moksha', true).signer;
  process.env.MOKSHA_RUNTIME_RELEASE_SHA256 = platform;
  const flags = ['--release', '--runtime', 'all'];
  if (project === applet) {
    process.env.MOKSHA_HOME = root;
    const cli = join(root, 'cli/moksha/bin/moksha.mjs');
    run(process.execPath, [cli, 'applet', 'check', '.'], applet);
    if (repos.services) {
      run(process.execPath, [cli, 'applet', 'prepare', '.'], applet);
      run(process.execPath, [service], applet);
    }
    run(process.execPath, [cli, 'applet', 'build', '.', ...flags], applet);
  } else {
    delete process.env.MOKSHA_HOME;
    run('npm', ['run', 'verify:source'], applet);
    run('npm', ['run', 'build', '--', ...flags], applet);
  }
  const output = join(project, 'build/outputs/apk/standalone/release');
  const metadata = json(join(output, 'output-metadata.json'));
  const [entry] = metadata.elements;
  if (metadata.applicationId !== id || metadata.elements.length !== 1 ||
      !/^[\w.-]+-unsigned\.apk$/.test(entry.outputFile)) throw Error('Expected one unsigned standalone APK');
  const input = join(output, entry.outputFile);
  const { version, code } = inspect(input, id, false);
  if (!/^[\w.-]+$/.test(version) || entry.versionName !== version || code < 1 || entry.versionCode !== code)
    throw Error('Missing or inconsistent applet version');
  const policy = 'release\n' + platform + '\n';
  checkProvider(input, 'embedded', policy);
  const lite = join(project, 'build/outputs/apk/lite/release');
  const variants = json(join(lite, 'output-metadata.json')).elements;
  const [shared] = variants;
  if (variants.length !== 1 || !/^[\w.-]+-unsigned\.apk$/.test(shared.outputFile)) throw Error('Expected unsigned Lite APK');
  const liteApk = join(lite, shared.outputFile);
  const other = inspect(liteApk, id + '.lite', false);
  if (other.version !== version || other.code !== code) throw Error('Release versions differ');
  checkProvider(liteApk, 'shared', policy);
  if (repos.services) {
    const assets = join(project, 'build/generated/services/moksha-services');
    const modules = readdirSync(assets).filter(name => name.endsWith('.wasm'));
    if (!modules.length) throw Error('Missing generated service modules');
    for (const name of modules) {
      const expected = sha(readFileSync(join(assets, name)));
      const path = 'assets/moksha-services/' + name;
      const bytes = execFileSync('unzip', ['-p', input, path], { maxBuffer: 128 * 1024 * 1024 });
      if (sha(bytes) !== expected || capture('unzip', ['-p', input, path + '.sha256']) !== expected)
        throw Error('Unexpected service payload: ' + name);
    }
  }
  const digest = sha(readFileSync(input));
  console.log('Reviewed sources', before);
  console.log('Standalone', id, version, 'code', code, 'SHA-256', digest);
  if (mode === 'check') return console.log('Unsigned checks passed:', input);
  if (!existsSync(settings)) throw Error('Run setup for this applet first.');
  const { file, alias, signer } = json(settings);
  if (signer === platform) throw Error('The applet must use its own signing identity.');
  if (await ask('Type SIGN to sign this APK locally: ') !== 'SIGN') throw Error('Cancelled');
  if (JSON.stringify(revisions(repos)) !== JSON.stringify(before)) throw Error('Source changed during build');
  const artifact = { label: id, id, version, code, input, digest, provider: 'embedded', signer, policy };
  const dest = archive(join(home, 'Releases/moksha/applets', id), before, [artifact],
    (_, aligned, signed) => run('apksigner', ['sign', '--v4-signing-enabled', 'false',
      '--ks', file, '--ks-key-alias', alias, '--out', signed, aligned]));
  console.log('Verified private release:', dest);
}

main().catch(error => { console.error(error.message); process.exitCode = 1; });
