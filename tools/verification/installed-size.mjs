import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { checkProvider } from '../../packages/cli/tools/applet/provider.mjs';

const root = resolve(import.meta.dirname, '../..');
const [, , device, application] = process.argv;
if (!/^emulator-\d+$/.test(device) || device !== process.env.ANDROID_SERIAL ||
    application !== 'computer.nirvana.moksha.dev') throw Error('Use the assigned emulator and Dev application');
const sdk = process.env.ANDROID_HOME;
if (!sdk) throw Error('Set ANDROID_HOME to measure installed applets');
const adb = (...args) => execFileSync(join(sdk, 'platform-tools/adb'), ['-s', device, ...args],
  { encoding: 'utf8', timeout: 120000 }).trim();
const installed = [];
function install(id, apk) {
  const actual = execFileSync(join(sdk, 'cmdline-tools/latest/bin/apkanalyzer'),
    ['manifest', 'application-id', apk], { encoding: 'utf8' }).trim();
  if (actual !== id) throw Error('Unexpected measurement artifact');
  const packages = adb('shell', 'pm', 'list', 'packages', '-u').split(/\r?\n/);
  if (!packages.includes('package:android') || packages.includes('package:' + id))
    throw Error('Measurement needs an empty slot for ' + id);
  if (!adb('install', '--no-incremental', '-R', apk).endsWith('Success')) throw Error('Install failed for ' + id);
  installed.push(id);
}

const temp = mkdtempSync(join(tmpdir(), 'moksha-size-'));
const base = join(temp, 'sample');
const service = 'computer.nirvana.moksha.runtime.dev';
const cli = join(root, 'packages/cli/bin/moksha.mjs');
const run = (file, ...args) => execFileSync(file, args, { cwd: temp, stdio: 'inherit',
  env: { ...process.env, MOKSHA_HOME: root } });
try {
  run(process.execPath, cli, 'applet', 'create', base, '--target', 'java', '--mode', 'embedded', '--id', 'example.size.java');
  run(process.execPath, cli, 'applet', 'build', base, '--runtime', 'all');
  install(service, join(root, 'android/runtime-service/build/outputs/apk/developer/runtime-service-developer.apk'));
  const policy = readFileSync(join(base, 'build/generated/moksha/liteDeveloperAssets/moksha-runtime.txt'), 'utf8');
  // Hold the generated app and SDK constant. Only Android package identity changes.
  const gradle = join(base, 'build.gradle.kts');
  const source = readFileSync(gradle, 'utf8');
  for (let i = 1; i <= 10; i++) {
    const id = 'app.moksha.measure.sample' + i;
    writeFileSync(gradle, source.replace(/applicationId = "app\.moksha\.a[a-f0-9]+"/, 'applicationId = "' + id + '"'));
    run(join(root, 'android/gradlew'), '-p', base, '--max-workers=2', 'assembleStandaloneDeveloper', 'assembleLiteDeveloper');
    for (const flavor of i % 2 ? ['lite', 'standalone'] : ['standalone', 'lite']) {
      const folder = join(base, 'build/outputs/apk', flavor, 'developer');
      const { elements } = JSON.parse(readFileSync(join(folder, 'output-metadata.json')));
      const apk = join(folder, elements[0].outputFile);
      checkProvider(apk, flavor === 'lite' ? 'shared' : 'embedded', policy);
      install(id + (flavor === 'lite' ? '.lite.dev' : '.dev'), apk);
    }
  }
  run(process.execPath, join(root, 'tools/verification/android.mjs'), '--suite', 'installed-code',
    '--device', device, '--application', application);
} finally {
  const failed = [];
  for (const id of installed.reverse()) {
    try { if (!adb('uninstall', id).endsWith('Success')) failed.push(id); }
    catch { failed.push(id); }
  }
  rmSync(temp, { recursive: true, force: true });
  if (failed.length) throw Error('Measurement cleanup failed for ' + failed.join(', '));
}
