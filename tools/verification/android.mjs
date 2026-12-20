import { spawnSync } from 'node:child_process';
import { mkdirSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { resolve } from 'node:path';
import { parseArgs } from 'node:util';

const root = resolve(import.meta.dirname, '../..');
const { values } = parseArgs({
  options: { device: { type: 'string' }, application: { type: 'string' }, suite: { type: 'string' } },
});
const { device, application, suite } = values;
if (!/^emulator-\d+$/.test(device) || device !== process.env.ANDROID_SERIAL) {
  throw new Error('Pass the assigned emulator in both --device and ANDROID_SERIAL');
}
if (application !== 'computer.nirvana.moksha.dev') throw new Error('Only Moksha Dev is supported');
const suites = new Map([
  ['fixture-selftest', ['exercisesLocalJourneyFixtures']],
  ['embedded-probe', ['loadsAndUpdatesBehindOpaqueNativeScreen', 'revealResumeAndRecreate']],
]);
const required = suites.get(suite);
if (!required) throw new Error('Unknown suite. Choose ' + [...suites.keys()].join(' or '));

const project = resolve(root, 'android/spikes/embedded');
const results = resolve(project, 'build/outputs/androidTest-results/connected/debug');
// A kernel-owned lock is released even when the Node process is killed.
const lock = resolve(root, 'target/verification.lock');
mkdirSync(resolve(root, 'target'), { recursive: true });
const { DatabaseSync } = await import('node:sqlite');
const db = new DatabaseSync(lock + '.sqlite');
try {
  try {
    db.exec('BEGIN EXCLUSIVE');
  } catch (error) {
    throw new Error('Cannot acquire verification lock. Check for an active Gradle run before retrying.', { cause: error });
  }
  const build = spawnSync(resolve(root, 'android/gradlew'), [
    '-p', project, 'assembleDebug', 'assembleDebugAndroidTest', '--max-workers=2',
  ], { cwd: root, stdio: 'inherit' });
  if (build.error) throw build.error;
  if (build.status !== 0) throw new Error('Probe assembly failed');
  const expected = 'computer.nirvana.moksha.probe.embedded.dev';
  for (const [folder, id] of [['debug', expected], ['androidTest/debug', expected + '.test']]) {
    const metadata = resolve(project, 'build/outputs/apk', folder, 'output-metadata.json');
    if (JSON.parse(readFileSync(metadata)).applicationId !== id) throw new Error('Unexpected probe ID');
  }
  const started = Date.now();
  const run = spawnSync(resolve(root, 'android/gradlew'), [
    '-p', project, 'connectedDebugAndroidTest', 'lintDebug', '--max-workers=2',
    '-Pandroid.testInstrumentationRunnerArguments.class=' +
      required.map(name => 'computer.nirvana.moksha.probe.embedded.HostingTest#' + name).join(','),
  ], { cwd: root, stdio: 'inherit' });
  if (run.error) throw run.error;
  if (run.status !== 0) throw new Error('Android instrumentation or lint failed');

  const reports = readdirSync(results).filter(name => name.startsWith('TEST-') && name.endsWith('.xml'))
    .map(name => resolve(results, name)).filter(path => statSync(path).mtimeMs >= started);
  if (reports.length !== 1) throw new Error('Expected fresh instrumentation results for one emulator');
  const report = readFileSync(reports[0], 'utf8');
  const summary = report.match(/<testsuites\b[^>]*>/)?.[0] ?? '';
  const cases = Array.from(report.matchAll(/<testcase\b[^>]*?\bname="([^"]+)"/g), match => match[1]);
  if (cases.length !== required.length || !required.every(name => cases.includes(name)) ||
      !['failures', 'errors', 'skipped'].every(field => summary.includes(field + '="0"')) ||
      !summary.includes('tests="' + cases.length + '"')) {
    throw new Error('Missing, skipped or unsuccessful embedded browser checks');
  }
  console.log(JSON.stringify({ suite, device, application: expected, cases, elapsedMs: Date.now() - started }));
} finally {
  db.close();
}
