import { execFileSync } from 'node:child_process';
import { readFileSync, statSync } from 'node:fs';
import { resolve } from 'node:path';

const root = resolve(import.meta.dirname, '../..');
const project = resolve(root, 'android/spikes/provider');
const { ANDROID_HOME: sdk, ANDROID_SERIAL: serial } = process.env;
const [, , device, application] = process.argv;
if (!sdk || !/^emulator-\d+$/.test(device) || serial !== device || application !== 'computer.nirvana.moksha.dev')
  throw Error('Expected assigned emulator and Moksha Dev');

const adb = (...args) => execFileSync(resolve(sdk, 'platform-tools/adb'), ['-s', device, ...args],
  { encoding: 'utf8', timeout: 90000 }).trim();
const gradle = (directory, ...tasks) => execFileSync(resolve(root, 'android/gradlew'),
  ['-p', directory, '--max-workers=2', ...tasks], { cwd: root, stdio: 'inherit', timeout: 600000 });
gradle(resolve(root, 'android'), ':runtime:assembleDeveloper');
gradle(project, ':service:assembleDebug', ':client:assembleDebug', ':client:assembleControlDebugAndroidTest', ':client:assembleFirstDebugAndroidTest', ':client:assembleSecondDebugAndroidTest',
  ':service:lintDebug', ':client:lintControlDebug', ':client:lintFirstDebug', ':client:lintSecondDebug');

const prefix = 'computer.nirvana.moksha.probe.';
const packages = adb('shell', 'pm', 'list', 'packages', '-u').split(/\r?\n/);
if (!packages.includes('package:android')) throw Error('Cannot verify installed packages');
const artifacts = [];
function collect(folder, id, expectsHost = false) {
  if (packages.includes('package:' + id)) throw Error('Occupied probe slot: ' + id);
  const metadata = JSON.parse(readFileSync(resolve(folder, 'output-metadata.json'), 'utf8'));
  if (metadata.applicationId !== id || metadata.elements.length !== 1) throw Error('Unexpected probe metadata');
  const file = resolve(folder, metadata.elements[0].outputFile);
  const entries = execFileSync('unzip', ['-Z1', file], { encoding: 'utf8' });
  if (expectsHost !== entries.includes('/libmoksha_host.so')) throw Error('Unexpected JNI placement');
  artifacts.push({ id, file, bytes: statSync(file).size });
}
collect(resolve(project, 'service/build/outputs/apk/debug'), prefix + 'service.dev', true);
const flavors = ['control', 'first', 'second'];
for (const flavor of flavors) {
  const id = prefix + 'client.dev.' + flavor;
  const apk = resolve(project, 'client/build/outputs/apk');
  collect(resolve(apk, flavor, 'debug'), id, flavor === 'control');
  collect(resolve(apk, 'androidTest', flavor, 'debug'), id + '.test');
}
const installed = [];
try {
  for (const { id, file } of artifacts) {
    if (!adb('install', '-R', file).endsWith('Success')) throw Error('Install failed: ' + id);
    installed.push(id);
  }
  for (const flavor of flavors) {
    const id = prefix + 'client.dev.' + flavor;
    const result = adb('shell', 'am', 'instrument', '-w', id + '.test/androidx.test.runner.AndroidJUnitRunner');
    if (!result.includes('OK (1 test)') || !result.includes('CoreTest'))
      throw Error('Provider check failed: ' + result.slice(-1800));
    const metrics = JSON.parse(result.match(/^PROBE (.+)$/m)?.[1] ?? 'null');
    if (!metrics?.p95us || (flavor !== 'control' && !metrics.detached)) throw Error('Missing probe measurements');
    console.log(JSON.stringify({ suite: 'provider-spike', flavor, metrics, cases: ['browserCoreRoundTrip'],
      bytes: artifacts.find(item => item.id === id).bytes, serviceBytes: artifacts[0].bytes }));
  }
} finally {
  const failed = [];
  for (const id of installed.reverse()) {
    try { if (!adb('uninstall', id).endsWith('Success')) failed.push(id); }
    catch { failed.push(id); }
  }
  if (failed.length) throw Error('Probe cleanup failed: ' + failed.join(', '));
}
