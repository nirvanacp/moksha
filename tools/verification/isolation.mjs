import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '../..');
const sdk = process.env.ANDROID_HOME;
const serial = process.env.ANDROID_SERIAL;
const manager = 'computer.nirvana.moksha.dev';
// The places for GeckoView's helper services in the common provider manifest.
const SLOTS = 64;
const packages = { kotlin: 'app.moksha.a06870666fafbf201b721.dev', java: 'app.moksha.a338ffc3a736f95b58f36.dev' };
if (!sdk || !/^emulator-\d+$/.test(serial) || process.argv[2] !== serial || process.argv[3] !== manager)
  throw Error('Pass the assigned emulator and the Dev application ID');
const adb = (...args) => execFileSync(join(sdk, 'platform-tools/adb'), ['-s', serial, ...args],
  { encoding: 'utf8', timeout: 90000 }).trim();
const packagesOnDevice = () => adb('shell', 'pm', 'list', 'packages', '-u').split(/\r?\n/);
const installed = [];
const temp = mkdtempSync(join(tmpdir(), 'moksha-isolation-'));
const run = (file, args) => execFileSync(process.execPath, [join(root, file), ...args],
  { cwd: temp, stdio: 'inherit', env: { ...process.env, MOKSHA_HOME: root } });
function install(id, apk) {
  const inspect = (...args) => execFileSync(join(sdk, 'cmdline-tools/latest/bin/apkanalyzer'),
    ['manifest', ...args, apk], { encoding: 'utf8' }).trim();
  if (inspect('application-id') !== id) throw Error('Unexpected application');
  const list = packagesOnDevice();
  if (!list.includes('package:android') || list.includes('package:' + id)) throw Error('Need an empty slot for ' + id);
  if (id !== manager) {
    const manifest = inspect('print');
    const components = manifest.match(/<(?:provider|service|receiver)\b[^>]*>/g) ?? [];
    const grants = [
      ['computer.nirvana.moksha.runtime.DiagnosticProvider', '.moksha.diagnostics'],
      ['computer.nirvana.moksha.browser.engine.EngineProvider', '.clipboard'],
    ];
    const privateProvider = tag => /^<provider\s/.test(tag) && tag.includes('android:exported="false"') &&
      grants.some(([name, suffix]) => tag.includes('android:name="' + name + '"') &&
        tag.includes('android:authorities="' + id + suffix + '"'));
    const exposed = components.some(tag => (tag.includes('android:grantUriPermissions="true"') && !privateProvider(tag)) ||
      (tag.includes('android:exported="true"') && !(tag.includes('androidx.profileinstaller.ProfileInstallReceiver') &&
        tag.includes('android:permission="android.permission.DUMP"'))));
    const activities = manifest.match(/<activity(?:-alias)?\b[^>]*>/g) ?? [];
    const permissions = manifest.match(/<uses-permission[^>]*>/g) ?? [];
    const allowed = ['android.permission.INTERNET', id + '.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION',
      'android.permission.ACCESS_NETWORK_STATE', 'android.permission.MODIFY_AUDIO_SETTINGS', 'android.permission.WAKE_LOCK'];
    const launcher = activities.filter(tag => /^<activity\s/.test(tag) &&
      tag.includes('android:name="applet.MainActivity"') && tag.includes('android:exported="true"'));
    const internal = activities.filter(tag => /^<activity\s/.test(tag) &&
      tag.includes('android:name="com.google.android.gms.common.api.GoogleApiActivity"') &&
      tag.includes('android:exported="false"'));
    // An applet looks for Moksha, which supplies GeckoView, and for nothing else. Only what is checked
    // here is left out of the search for other endpoints.
    const platform = manager.slice(0, -4);
    const attribute = (tag, name) => tag.match(new RegExp('android:' + name + '="([^"]*)"'))?.[1];
    const queries = [...manifest.matchAll(/<queries>([\s\S]*?)<\/queries>/g)];
    const wanted = queries.length === 1 ? queries[0][1].match(/<\w[^>]*>/g) ?? [] : [];
    if (wanted.some(tag => !/^<package\s/.test(tag)) ||
        wanted.map(tag => attribute(tag, 'name')).sort().join() !== platform + ',' + manager)
      throw Error('Unexpected package visibility');
    const engine = platform + '.browser.engine.';
    const clipboard = components.filter(tag => attribute(tag, 'name') === engine + 'EngineProvider');
    if (clipboard.length !== 1 || !privateProvider(clipboard[0])) throw Error('Unexpected clipboard provider');
    const slots = components.filter(tag => attribute(tag, 'name')?.startsWith(engine + 'Slots$'));
    const helper = tag => [attribute(tag, 'name').slice(engine.length + 6), attribute(tag, 'process'),
      attribute(tag, 'isolatedProcess') ?? 'false', attribute(tag, 'exported'), /^<service\s/.test(tag)].join();
    const places = ['Isolated,:engine_disable_art_image_,true,false,true',
      ...Array.from({ length: SLOTS }, (_, n) => 'S' + n + ',:engine' + n + '_disable_art_image_,false,false,true')];
    if (slots.map(helper).sort().join('\n') !== places.sort().join('\n')) throw Error('Unexpected engine services');
    const known = [platform + '.runtime.DiagnosticProvider', engine + 'EngineProvider', ...slots.map(tag => attribute(tag, 'name'))];
    const endpoints = manifest.replace(queries[0][0], '')
      .replace(/android:name="([^"]*)"/g, (all, name) => known.includes(name) ? '' : all);
    if (exposed || endpoints.includes(manager.slice(0, -4)) || /sharedUserId|<queries\b/.test(endpoints) ||
        launcher.length !== 1 || internal.length > 1 || activities.length !== 1 + internal.length ||
        permissions.some(tag => !allowed.some(name => tag.includes('android:name="' + name + '"'))))
      throw Error('Unexpected cross-package endpoint or permission');
  }
  if (!adb('install', apk).includes('Success')) throw Error('Install failed');
  installed.push(id);
  console.log(JSON.stringify({ id, bytes: statSync(apk).size }));
}
function uninstall(id) {
  if (!installed.includes(id) || !adb('uninstall', id).includes('Success')) throw Error('Cleanup failed for ' + id);
  installed.splice(installed.indexOf(id), 1);
}
function sample(lang, id) {
  const dir = join(temp, lang);
  const cli = 'cli/moksha/bin/moksha.mjs';
  run(cli, ['applet', 'create', dir, '--target', lang, '--mode', 'embedded', '--origin',
    'https://example.invalid', '--id', 'test.isolation.' + lang]);
  const source = join(dir, 'src/main/java/applet');
  const activity = join(source, 'MainActivity.' + (lang === 'java' ? 'java' : 'kt'));
  const code = readFileSync(activity, 'utf8');
  const point = lang === 'java' ? 'Feed<String> source' : 'session.get("notes"';
  if (!code.includes(point)) throw Error('Activity fixture needs updating');
  writeFileSync(activity, code.replace(point, 'Fixture.load(root);\n                ' + point));
  writeFileSync(join(source, 'Fixture.java'), readFileSync(join(root, 'tools/verification/fixtures/Fixture.java')));
  run(cli, ['applet', 'build', dir]);
  const apk = join(dir, 'build/outputs/apk/standalone/developer/applet-standalone-developer.apk');
  install(id, apk);
}
function probe(mode) {
  process.env.MOKSHA_ISOLATION = mode;
  run('tools/verification/android.mjs', ['--suite', 'isolation', '--device', serial, '--application', manager]);
}
try {
  if (packagesOnDevice().includes('package:' + manager)) throw Error('Isolation needs an empty Dev slot');
  for (const [lang, id] of Object.entries(packages)) sample(lang, id);
  probe('standalone');
  install(manager, join(root, 'apps/moksha/build/outputs/apk/developer/app-developer.apk'));
  probe('coexist');
  uninstall(manager);
  uninstall(packages.kotlin);
  probe('survivor');
} finally {
  const failures = [];
  for (const id of [...installed].reverse()) try { uninstall(id); } catch { failures.push(id); }
  rmSync(temp, { recursive: true, force: true });
  if (failures.length) throw Error('Remove task installs: ' + failures.join(', '));
}
