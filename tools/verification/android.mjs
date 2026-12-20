import { spawnSync } from 'node:child_process';
import { mkdirSync, readFileSync, readdirSync, rmdirSync, statSync } from 'node:fs';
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
if (suite !== 'embedded-probe') throw new Error('Expected --suite embedded-probe');

const project = resolve(root, 'android/spikes/embedded');
const results = resolve(project, 'build/outputs/androidTest-results/connected/debug');
const lock = resolve(root, 'target/verification.lock');
mkdirSync(resolve(root, 'target'), { recursive: true });
mkdirSync(lock);
try {
  const started = Date.now();
  const run = spawnSync(resolve(root, 'android/gradlew'), [
    '-p', project, 'connectedDebugAndroidTest', 'lintDebug', '--max-workers=2',
  ], { cwd: root, stdio: 'inherit' });
  if (run.error) throw run.error;
  if (run.status !== 0) throw new Error('Android instrumentation or lint failed');

  const reports = readdirSync(results).filter(name => name.startsWith('TEST-') && name.endsWith('.xml'))
    .map(name => resolve(results, name)).filter(path => statSync(path).mtimeMs >= started);
  if (reports.length !== 1) throw new Error('Expected fresh instrumentation results for one emulator');
  const report = readFileSync(reports[0], 'utf8');
  const summary = report.match(/<testsuites\b[^>]*>/)?.[0] ?? '';
  const cases = Array.from(report.matchAll(/<testcase\b[^>]*?\bname="([^"]+)"/g), match => match[1]);
  if (!cases.includes('loadsAndUpdatesBehindOpaqueNativeScreen') ||
      !cases.includes('exercisesLocalJourneyFixtures') ||
      !cases.includes('revealResumeAndRecreate') ||
      !['failures', 'errors', 'skipped'].every(field => summary.includes(field + '="0"')) ||
      !summary.includes('tests="' + cases.length + '"')) {
    throw new Error('Missing, skipped or unsuccessful embedded browser checks');
  }
  console.log(JSON.stringify({ suite, device, cases, elapsedMs: Date.now() - started }));
} finally {
  rmdirSync(lock);
}
