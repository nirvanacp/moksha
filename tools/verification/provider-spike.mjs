import { execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { tmpdir } from 'node:os';
import { mkdtempSync, rmSync, readFileSync, statSync } from 'node:fs';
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
const enrollment = process.argv[4] === 'provider';
if (!process.env.JAVA_HOME) throw Error('Set JAVA_HOME for the disposable client signer');
if (enrollment) {
  gradle(resolve(root, 'android'), ':runtime-service:assembleDeveloper', ':runtime-service:lintDeveloper');
  gradle(project, ':client:assembleUntrustedDebug', ':client:assembleUntrustedDebugAndroidTest', ':client:lintUntrustedDebug');
} else {
  gradle(resolve(root, 'android'), ':runtime:buildHostDeveloper');
  gradle(project, ':service:assembleDebug', ':client:assembleDebug', ':client:assembleUntrustedDebugAndroidTest', ':client:assembleControlDebugAndroidTest', ':client:assembleFirstDebugAndroidTest', ':client:assembleSecondDebugAndroidTest',
    ':service:lintDebug', ':client:lintUntrustedDebug', ':client:lintControlDebug', ':client:lintFirstDebug', ':client:lintSecondDebug');
}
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
if (enrollment) collect(resolve(root, 'android/runtime-service/build/outputs/apk/developer'),
  'computer.nirvana.moksha.runtime.dev', true);
else collect(resolve(project, 'service/build/outputs/apk/debug'), prefix + 'service.dev', true);
const flavors = enrollment ? ['untrusted'] : ['untrusted', 'control', 'first', 'second'];
for (const flavor of flavors) {
  const id = prefix + 'client.dev.' + flavor;
  const apk = resolve(project, 'client/build/outputs/apk');
  collect(resolve(apk, flavor, 'debug'), id, flavor === 'control');
  collect(resolve(apk, 'androidTest', flavor, 'debug'), id + '.test');
}
// Re-sign only the negative-control pair. Never read a developer signing key.
const scratch = mkdtempSync(resolve(tmpdir(), 'provider-negative-'));
const key = resolve(scratch, 'fixture.p12');
const env = { ...process.env, PROBE_PASSWORD: randomBytes(24).toString('hex') };
try {
  execFileSync(resolve(process.env.JAVA_HOME, 'bin/keytool'), ['-genkeypair', '-alias', 'fixture',
    '-keyalg', 'RSA', '-validity', '1', '-dname', 'CN=Disposable', '-keystore', key,
    '-storepass:env', 'PROBE_PASSWORD'], { env });
  for (const item of artifacts.filter(item => item.id.startsWith(prefix + 'client.dev.untrusted'))) {
    const file = resolve(scratch, item.id + '.apk');
    execFileSync(resolve(sdk, 'build-tools/36.0.0/apksigner'), ['sign', '--v4-signing-enabled', 'false', '--ks', key, '--ks-pass',
      'env:PROBE_PASSWORD', '--out', file, item.file], { env });
    item.file = file;
  }
} catch (error) {
  rmSync(scratch, { recursive: true, force: true });
  throw error;
} finally {
  rmSync(key, { force: true });
  delete env.PROBE_PASSWORD;
}
const installed = [];
try {
  for (const { id, file } of artifacts) {
    const receipt = adb('install', '--no-incremental', '-R', file);
    installed.push(id);
    if (!receipt.split(/\r?\n/).includes('Success')) throw Error('Unexpected install response: ' + id);
  }
  for (const flavor of flavors) {
    const id = prefix + 'client.dev.' + flavor;
    const test = enrollment ? 'EnrollmentTest' : 'CoreTest';
    const result = adb('shell', 'am', 'instrument', '-w', '-e', 'class', prefix + 'client.' + test, id + '.test/androidx.test.runner.AndroidJUnitRunner');
    if (!result.includes('OK (1 test)') || !result.includes(test))
      throw Error('Provider check failed: ' + result.slice(-1800));
    if (enrollment) {
      console.log(JSON.stringify({ suite: 'provider', cases: ['consentAndRevocation'] }));
      continue;
    }
    if (flavor === 'untrusted') {
      if (!result.includes('PROBE denied')) throw Error('Missing permission check');
      console.log(JSON.stringify({ suite: 'provider-spike', flavor, cases: ['differentSignerDenied'] }));
      continue;
    }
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
  rmSync(scratch, { recursive: true, force: true });
  if (failed.length) throw Error('Probe cleanup failed: ' + failed.join(', '));
}
