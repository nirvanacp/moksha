import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, writeFileSync, unlinkSync, mkdirSync, readFileSync, readdirSync, statSync } from 'node:fs';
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
if (application !== 'computer.nirvana.moksha.dev') throw new Error('Only Moksha (Dev) is supported');
if (['baseline', 'manager'].includes(suite) && !process.env.ANDROID_HOME) {
  throw Error('Set ANDROID_HOME to the Android SDK directory before running ' + suite);
}
if (suite === 'native-timing' && !/^[a-f0-9]{64}(:[a-f0-9]{64}){2}$/.test(process.env.MOKSHA_TIMING_APKS ?? ''))
  throw Error('Start native timing through the disposable SDK fixture driver');
if (suite === 'installed-size') {
  execFileSync(process.execPath, [resolve(root, 'tools/verification/installed-size.mjs'), device, application],
    { cwd: root, stdio: 'inherit' });
  process.exit(0);
}
if (suite === 'provider-service') {
  if (!process.env.ANDROID_HOME) throw Error('Set ANDROID_HOME for service verification');
  const packages = execFileSync(resolve(process.env.ANDROID_HOME, 'platform-tools/adb'),
    ['-s', device, 'shell', 'pm', 'list', 'packages', '-u'], { encoding: 'utf8' }).split(/\r?\n/);
  const id = 'computer.nirvana.moksha.dev';
  if (!packages.includes('package:android') || [id, id + '.test'].some(name => packages.includes('package:' + name)))
    throw Error('Service verification requires empty Dev slots');
  const start = Date.now();
  execFileSync(resolve(root, 'android/gradlew'), ['-p', resolve(root, 'android'), '--max-workers=2',
    ':runtime-ipc:lintDeveloper', ':app:lintDeveloper', ':app:connectedDeveloperAndroidTest',
    '-Pandroid.testInstrumentationRunnerArguments.package=computer.nirvana.moksha.service'],
    { cwd: root, stdio: 'inherit' });
  const dir = resolve(root, 'apps/manager/build/outputs/androidTest-results/connected/developer');
  const reports = readdirSync(dir).filter(name => name.startsWith('TEST-') && name.endsWith('.xml'))
    .map(name => resolve(dir, name)).filter(path => statSync(path).mtimeMs >= start);
  const expectedCases = ['registeredRenderer', 'grantIsInstallationAndManifestSpecific', 'roundTrip', 'rejectsMalformedMessages'];
  if (reports.length !== 1) throw Error('Missing unique fresh service report');
  const report = readFileSync(reports[0], 'utf8');
  const cases = [...report.matchAll(/<testcase\b[^>]*?\bname="([^"]+)"/g)].map(match => match[1]);
  if (cases.length !== expectedCases.length || expectedCases.some(name => !cases.includes(name)) ||
      /<(failure|error|skipped)\b/.test(report)) throw Error('Service checks incomplete');
  console.log(JSON.stringify({ suite, cases, elapsedMs: Date.now() - start }));
  process.exit(0);
}
if (suite === 'provider-spike' || suite === 'provider') {
  execFileSync(process.execPath, [resolve(root, 'tools/verification/provider-spike.mjs'), device, application, suite],
    { cwd: root, stdio: 'inherit' });
  process.exit(0);
}
if (suite === 'native-matrix') {
  for (const group of ['adapter', 'react-sdk', 'distribution', 'provider-faults']) {
    execFileSync(process.execPath, [process.argv[1], '--suite', group, '--device', device, '--application', application],
      { cwd: root, stdio: 'inherit' });
  }
  process.exit(0);
}
if (suite === 'provider-faults') {
  execFileSync(process.execPath, [resolve(root, 'tools/verification/sdks.mjs'), device, application, 'faults'],
    { cwd: root, stdio: 'inherit' });
  process.exit(0);
}
if (suite === 'distribution') {
  for (const group of ['consumers', 'lite', 'toolkits', 'lite-toolkit']) {
    execFileSync(process.execPath, [resolve(root, 'tools/verification/sdks.mjs'), device, application, group],
      { cwd: root, stdio: 'inherit', env: { ...process.env, ANDROID_SERIAL: device } });
  }
  process.exit(0);
}
if (['sdks', 'kit', 'optimized-providers', 'lite-consumers', 'shared-toolkit-samples'].includes(suite)) {
  execFileSync(process.execPath, [resolve(root, 'tools/verification/sdks.mjs'), device, application,
    ...(suite === 'optimized-providers' ? ['optimized'] : suite === 'lite-consumers' ? ['lite'] : suite === 'shared-toolkit-samples' ? ['lite-toolkit'] : [])],
    { cwd: root, stdio: 'inherit' });
  process.exit(0);
}
if (suite === 'isolation' && !process.env.MOKSHA_ISOLATION) {
  execFileSync(process.execPath, [resolve(root, 'tools/verification/isolation.mjs'), device, application],
    { cwd: root, stdio: 'inherit' });
  process.exit(0);
}
const suites = new Map([
  ['shell-direct', [
    'anonymousDownloadsWaitForPageName',
    'archivePrioritizesPublishedAndCountsSkippedFiles',
    'copyHonorsExactLimitAcrossBuffers',
    'denyLocalDestinationsBeforeOpeningSocket',
    'debugConsentFollowsShellTheme',
    'legacyDiagnosticCleanupIsScoped',
    'hostedDiagnosticBoundary',
    'disappearingPageRestoresAccessibilityAndBackStack',
    'exportedCopyExpiresAndStagingIsPrivate',
    'failedSaveReturnsOnlyOpaqueFailure',
    'grantScopeAndRevocation',
    'handoffRequiresAnExternalDestination',
    'lateResultAfterCancellationIsIgnored',
    'launcherDropsRemovedAndIncompatibleEntries',
    'linkTrimmingPreservesBackslash',
    'nativeFallbackRequiresAnExplicitCurrentMiss',
    'notificationLinksStayOnDeclaredOrigins',
    'onlyInitialUnmodifiedActivationKeysCount',
    'providerBoundariesAndDiagnosticRedaction',
    'reentrantCancelCannotAnswerTwice',
    'referenceListIsParsedAndTruncatedInputRejected',
    'saveCancelShareAndRetire',
    'serviceRequiresAnHttpsOrigin',
    'validateFullBatchBeforeDispatch',
  ]],
  ['react-sdk', ['reactStoreLifecycle']],
  ['profiles', ['isolatedSignOut']],
  ['media', ['grantsExpireAndStayInWindow', 'stalledProvidersReleaseDecoders', 'sharedDecodeAndRevocation', 'trimCancelsHiddenWork', 'saturatedQueueMakesProgress']],
  ['isolation', ['independentSessions']],
  ['installed-code', ['measurePairs']],
  ['missing-runtime', ['missingRuntime']],
  ['lost-runtime', ['runtimeDeath']],
  ['removed-runtime', ['missingRuntime']],
  ['lite-restore', ['restoreLiteKotlin', 'restoreLiteJava']],
  ['consumers', ['restoreJava', 'restoreKotlin']],
  ['lite-toolkit', ['flutterLiteReader', 'reactNativeLiteReader']],
  ['toolkits', ['flutterReader', 'reactNativeReader']],
  ['java-sdk', ['publicJavaSession']],
  ['debug', ['debugPrivacyAndExpiry', 'debugStopAndDelete', 'debugConsent', 'debugRecovery', 'debugPressure', 'debugReplay', 'debugEmptyAndFailed', 'debugEvictionOrder']],
  ['client', ['snapshotRetryCoalescesAndCancels', 'transientServiceFailuresPreserveSession', 'consentRestartsOpeningBudget', 'lateProviderClosesOnce', 'openingCancelsPendingProvider', 'toolkitSession', 'roundTripAndLifecycle', 'boundedDeliveryAndStaleReplies', 'closingInterruptsUnansweredExchange', 'feedDeliveryAndRefresh', 'embeddedDomLifecycle', 'startupProjection', 'privateProjection', 'storageAndServices', 'publicKotlinSession']],
  ['adapter', ['adapterPublishesDomChanges', 'liveAccountControlsReplay', 'grantDrivesPageCommand']],
  ['receipts', ['navigationAfterInput', 'serializedEffectsAndSupersededToggles', 'cancellationAroundDispatch', 'interruptedInputNeverReplays', 'expiredGrantDoesNotClick', 'oneBrowserEffectAfterLostConfirmation']],
  ['cache', ['bindingOwnershipAndDisposal', 'visibleExpiry', 'privateProofAndExpiry', 'publicExpiryClockAndKeyLoss', 'lateReadsLoseToLiveAndRevocation', 'damagedCacheAndByteLimit', 'evictionAndProfileIsolation']],
  ['endpoints', ['windowRestoresSafeRoute', 'expiredQueuedRequest', 'newerNavigationWins', 'safeScreenRecovery', 'isolatesAndRetires', 'replayBrowserHistory', 'replayScreenHistory', 'staleBrowserEvents', 'projectedDomRows']],
  ['schema', ['generatedModelsFromJava']],
  ['origins', ['controlledResponses']],
  ['native-timing', ['pairedLatency']],
  ['manager', ['managerIntentsAndAppearance']],
  ['baseline', ['referenceFeedRoundTrip']],
  ['fixture-selftest', ['exercisesLocalJourneyFixtures']],
  ['embedded-probe', ['loadsAndUpdatesBehindOpaqueNativeScreen', 'revealResumeAndRecreate', 'replaceLostRenderer']],
]);
// Keep each fixture's install, lock, fresh result check and teardown in its own process.
if (['core', 'shell', 'embedded'].includes(suite)) {
  if (!process.env.ANDROID_HOME) throw Error('Set ANDROID_HOME for Android suites');
  const samples = resolve(root, 'tools/verification/sdks.mjs');
  if (suite === 'embedded') execFileSync(process.execPath, [samples, device, application, 'preflight'],
    { cwd: root, stdio: 'inherit' });
  const groups = suite === 'embedded'
    ? ['schema', 'client', 'java-sdk', 'media', 'receipts', 'adapter', 'embedded-probe', 'endpoints', 'consumers']
    : suite === 'shell'
    ? ['shell-direct', 'manager', 'profiles', 'embedded-probe', 'endpoints', 'adapter']
    : ['schema', 'endpoints', 'client', 'java-sdk', 'cache', 'media', 'receipts', 'adapter', 'debug'];
  const start = Date.now();
  for (const group of groups) {
    const args = group === 'consumers'
      ? [samples, device, application, 'consumers']
      : [process.argv[1], '--suite', group, '--device', device, '--application', application];
    const child = spawnSync(process.execPath, args, { cwd: root, stdio: 'inherit' });
    if (child.error) throw child.error;
    if (child.status !== 0) throw Error(suite + ' verification failed at ' + group);
  }
  console.log(JSON.stringify({ suite, device, application, groups,
    cases: groups.flatMap(group => suites.get(group)), elapsedMs: Date.now() - start }));
  process.exit(0);
}
const required = suites.get(suite);
if (!required) throw new Error('Unknown suite. Choose core, shell or ' + [...suites.keys()].join(' or '));

const direct = suite === 'shell-direct';
const project = resolve(root, direct ? 'apps/manager' : 'tests/integration/embedded');
const variant = direct ? 'developer' : 'debug';
const results = resolve(project, 'build/outputs/androidTest-results/connected', variant);
// A kernel-owned lock is released even when the Node process is killed.
const lock = resolve(root, 'target/verification.lock');
mkdirSync(resolve(root, 'target'), { recursive: true });
const { DatabaseSync } = await import('node:sqlite');
function checkedCases() {
  const reports = readdirSync(results).filter(name => name.startsWith('TEST-') && name.endsWith('.xml'))
    .map(name => resolve(results, name)).filter(path => statSync(path).mtimeMs >= started);
  if (reports.length !== 1) throw new Error('Expected fresh instrumentation results for one emulator');
  const report = readFileSync(reports[0], 'utf8');
  const summary = report.match(/<testsuites\b[^>]*>/)?.[0] ?? '';
  const cases = Array.from(report.matchAll(/<testcase\b[^>]*?\bname="([^"]+)"/g), match => match[1]);
  if (cases.length !== required.length || !required.every(name => cases.includes(name)) ||
      !['failures', 'errors', 'skipped'].every(field => summary.includes(field + '="0"')) ||
      !summary.includes('tests="' + cases.length + '"')) {
    throw new Error('Missing, skipped or unsuccessful Android checks');
  }
  return cases;
}

let started, uninstallFixture;
const db = new DatabaseSync(lock + '.sqlite');
try {
  try {
    db.exec('BEGIN EXCLUSIVE');
  } catch (error) {
    throw new Error('Cannot acquire verification lock. Check for an active Gradle run before retrying.', { cause: error });
  }
  if (suite === 'baseline') {
    const expectedHash = process.env.MOKSHA_REFERENCE_APK_SHA256;
    if (!/^[a-f0-9]{64}$/.test(expectedHash)) throw new Error('Set MOKSHA_REFERENCE_APK_SHA256 for the frozen Dev APK');
    const adb = resolve(process.env.ANDROID_HOME, 'platform-tools/adb');
    const shell = (...args) => execFileSync(adb, ['-s', device, 'shell', ...args],
      { encoding: 'utf8', timeout: 30000 }).trim();
    const apk = shell('pm', 'path', application).match(/^package:(\/data\/app\/[\w~=/+.-]+\/base\.apk)$/)?.[1];
    if (!apk || shell('sha256sum', apk).split(/\s/)[0] !== expectedHash) {
      throw new Error('Installed Dev APK does not match the reference');
    }
  }
  if (suite === 'react-sdk') {
    const { build } = await import('esbuild');
    await build({
      entryPoints: [resolve(root, 'tools/verification/fixtures/react.jsx')],
      jsx: 'automatic', bundle: true, format: 'iife', define: { 'process.env.NODE_ENV': '"development"' },
      outfile: resolve(project, 'build/probe-adapter/react.js'),
    });
  }
  if (suite === 'client') {
    const { createServelet } = await import('../../cli/moksha/src/servelet/create.mjs');
    const { buildServelet } = await import('../../cli/moksha/src/servelet/build.mjs');
    const { mkdtemp, rm } = await import('node:fs/promises');
    const base = await mkdtemp(resolve(root, 'target/embedded-service-'));
    try {
      const notes = resolve(base, 'notes');
      await createServelet(notes);
      const module = await buildServelet(notes);
      const assets = resolve(project, 'build/probe-adapter/moksha-services');
      mkdirSync(assets, { recursive: true });
      const { createHash } = await import('node:crypto');
      const bytes = readFileSync(module.wasm);
      const digest = createHash('sha256').update(bytes).digest('hex');
      for (const name of ['notes', 'second', 'altered']) {
        if (name === 'altered') bytes[bytes.length - 1] ^= 1;
        writeFileSync(resolve(assets, name + '.wasm'), bytes);
        writeFileSync(resolve(assets, name + '.wasm.sha256'), digest);
      }
    } finally {
      await rm(base, { recursive: true, force: true });
    }
  }
  if (['adapter', 'client', 'java-sdk'].includes(suite)) {
    const { build } = await import('esbuild');
    await build({
      stdin: { resolveDir: root, contents: `
        import { startAgent, definePageModule, feed, value } from '@moksha/page';
        startAgent(definePageModule({
          commands: {
            activate: () => ({ steps: [{ op: 'click', input: 'trusted', target: { css: 'button' } }] })
          },
          readers: { launchRows: feed({ max: 10 }), longList: feed({ max: 200 }), detail: feed({ keyed: true, shape: 'value' }), rows: feed({ max: 100 }), secured: feed({ max: 100 }), account: value(doc => doc.body.dataset.owner ?? null),
            receipt: value(doc => {
              const count = Number(doc.querySelector('button').dataset.count);
              return count === 2 ? { target: 'control', submissionId: 'second', attemptId: 'second-try',
                revision: '3', accepted: true } : { revision: String(count + 1) };
            }) },
          start(page) {
            page.onDocument(doc => {
              const main = doc.querySelector('main');
              page.feed('longList').publish(Array.from({ length: 180 }, (_, index) => ({
                key: 'item' + index, value: { label: String(index), text: 'a'.repeat(740) },
              })), { complete: true });
              page.feed('detail', 'a').set({ label: 'first' });
              page.feed('detail', 'b').set({ label: 'second' });
              const publish = () => ['rows', 'secured', 'launchRows'].filter(name => name !== 'secured' || !main.hasAttribute('data-hold')).forEach(name => page.feed(name).publish([
                {key: 'first', value: {label: main.textContent, other: 'omitted'}}
              ], {complete: true}));
              publish();
              new MutationObserver(publish).observe(main, {childList: true});
            });
          }
        }));
      ` },
      // Count document observers in this disposable adapter only. The fixture's
      // own main-element observer lives for the document and is excluded.
      banner: { js: `(() => {
        const live = new Set();
        let starts = 0;
        globalThis.probeCounts = () => [starts, live.size];
        globalThis.MutationObserver = class extends MutationObserver {
          observe(node, options) {
            super.observe(node, options);
            if (node === document && !live.has(this)) { live.add(this); starts++; }
          }
          disconnect() { live.delete(this); super.disconnect(); }
        };
      })();` },
      bundle: true, format: 'iife', outfile: resolve(project, 'build/probe-adapter/reader.js'),
    });
    writeFileSync(resolve(project, 'build/probe-adapter/moksha.json'), JSON.stringify({
      appletId: 'main', revision: '1', target: 'kotlin', entry: 'Main', pageModule: 'reader.js',
      origins: ['https://example.invalid'],
      contexts: ['main', 'guest'].map(id => ({ id, startUrl: 'https://example.invalid/', lazy: true })),
      routes: ['home', 'edit'], capabilities: ['storage', 'files', 'media', 'diagnostics'], feeds: { secured: { context: 'main', cache: 'private', launchFields: ['label'], accountReader: 'account' }, launchRows: { context: 'guest', cache: 'public', launchFields: ['label'] }, rows: { context: 'main' }, longList: { context: 'main' }, detail: { context: 'main' } },
      commands: {
        activate: { context: 'main', actionClass: 'once', accountReader: 'account', evidenceReader: 'receipt' },
        check: { context: 'guest', actionClass: 'once', accountReader: 'account' },
      },
      services: [], classification: 'memory',
    }));
  }
  const build = spawnSync(resolve(root, 'android/gradlew'), [
    '--max-workers=2', ...(direct
      ? ['-p', resolve(root, 'android'), ':app:assembleDeveloper', ':app:assembleDeveloperAndroidTest']
      : ['-p', project, ':assembleDebug', ':assembleDebugAndroidTest']),
  ], { cwd: root, stdio: 'inherit' });
  if (build.error) throw build.error;
  if (build.status !== 0) throw new Error('Probe assembly failed');
  const expected = direct ? application : 'computer.nirvana.moksha.probe.embedded.dev';
  for (const [folder, id] of [[variant, expected], ['androidTest/' + variant, expected + '.test']]) {
    const metadata = resolve(project, 'build/outputs/apk', folder, 'output-metadata.json');
    if (JSON.parse(readFileSync(metadata)).applicationId !== id) throw new Error('Unexpected probe ID');
  }
  if (direct) {
    const sdk = process.env.ANDROID_HOME;
    if (!sdk) throw Error('Set ANDROID_HOME for shell instrumentation');
    const installed = execFileSync(resolve(sdk, 'platform-tools/adb'),
      ['-s', device, 'shell', 'pm', 'list', 'packages', '-u'], { encoding: 'utf8' }).split(/\r?\n/);
    if (!installed.includes('package:android') ||
        [expected, expected + '.test'].some(id => installed.includes('package:' + id))) {
      throw Error('Shell instrumentation needs empty Dev and Dev test slots');
    }
  }
  const testClass = ({ 'native-timing': 'NativeTimingTest', 'missing-runtime': 'ConsumerTest', 'removed-runtime': 'ConsumerTest', 'lost-runtime': 'ConsumerTest', 'installed-code': 'InstalledCodeTest', debug: 'DebugTest', toolkits: 'ConsumerTest', 'lite-toolkit': 'ConsumerTest', isolation: 'ConsumerTest', consumers: 'ConsumerTest', 'lite-restore': 'ConsumerTest', 'java-sdk': 'JavaTest', client: 'ClientTest', profiles: 'ProfileTest', media: 'MediaTest', adapter: 'EndpointTest', receipts: 'ReceiptTest', cache: 'CacheTest', endpoints: 'EndpointTest', schema: 'ContractTest', baseline: 'BaselineTest', manager: 'BaselineTest', origins: 'OriginTest' })[suite] ?? 'HostingTest';
  if (suite === 'manager') {
    // Own the entire disposable install. Refuse a pre-existing Dev even if it is disabled.
    const sdk = process.env.ANDROID_HOME;
    const adb = (...args) => execFileSync(resolve(sdk, 'platform-tools/adb'), ['-s', device, ...args],
      { encoding: 'utf8', timeout: 120000 }).trim();
    const apk = resolve(root, 'apps/manager/build/outputs/apk/developer/app-developer.apk');
    const id = execFileSync(resolve(sdk, 'cmdline-tools/latest/bin/apkanalyzer'),
      ['manifest', 'application-id', apk], { encoding: 'utf8' }).trim();
    if (id !== application) throw Error('Unexpected Dev package');
    const list = adb('shell', 'pm', 'list', 'packages', '-u').split(/\r?\n/);
    if (!list.includes('package:android') || list.includes('package:' + application)) {
      throw Error('Use a disposable emulator with an empty Dev slot. Existing data must be preserved.');
    }
    if (!adb('install', '-R', apk).endsWith('Success')) throw Error('Dev install failed');
    uninstallFixture = () => {
      if (!adb('uninstall', application).endsWith('Success')) throw Error('Dev fixture cleanup failed');
    };
  }
  started = Date.now();
  const measured = process.env.MOKSHA_MEASURE_WORK === '1' && suite === 'baseline';
  const run = spawnSync(resolve(root, 'android/gradlew'), [
    '--max-workers=2', ...(direct
      ? ['-p', resolve(root, 'android'), ':app:connectedDeveloperAndroidTest', ':app:lintDeveloper',
        // The provider-service suite runs these.
        '-Pandroid.testInstrumentationRunnerArguments.notPackage=computer.nirvana.moksha.service']
      : ['-p', project, ':connectedDebugAndroidTest', 'lintDebug',
    ...(suite === 'isolation' && ['standalone', 'coexist', 'survivor'].includes(process.env.MOKSHA_ISOLATION)
      ? ['-Pandroid.testInstrumentationRunnerArguments.isolation=' + process.env.MOKSHA_ISOLATION] : []),
    ...(['native-timing', 'missing-runtime', 'lost-runtime', 'removed-runtime', 'consumers', 'toolkits', 'lite-toolkit', 'lite-restore'].includes(suite) && process.env.MOKSHA_DISPOSABLE_SAMPLES === '1'
      ? ['-Pandroid.testInstrumentationRunnerArguments.samples=disposable'] : []),
    ...(suite === 'native-timing' ? ['-Pandroid.testInstrumentationRunnerArguments.timingApks=' + process.env.MOKSHA_TIMING_APKS] : []),
    ...(suite === 'native-timing' && process.env.MOKSHA_TIMING_SMOKE === '1'
      ? ['-Pandroid.testInstrumentationRunnerArguments.timingSmoke=1'] : []),
    ...(measured && suite === 'baseline' && process.env.MOKSHA_MEASURE_CACHE === '1'
      ? ['-Pandroid.testInstrumentationRunnerArguments.measureCache=1'] : []),
    ...(process.env.MOKSHA_ACCESSIBILITY === '1' ? ['-Pandroid.testInstrumentationRunnerArguments.accessibility=1'] : []),
    ...(measured ? ['-Pandroid.testInstrumentationRunnerArguments.measureWork=1'] : []),
    '-Pandroid.testInstrumentationRunnerArguments.class=' +
      required.map(name => 'computer.nirvana.moksha.probe.embedded.' + testClass + '#' + name).join(',')]),
  ], { cwd: root, stdio: 'inherit' });
  if (run.error) throw run.error;
  if (run.status !== 0) throw new Error('Android instrumentation or lint failed');

  const cases = checkedCases();
  let timing;
  if (suite === 'native-timing') {
    const logs = readdirSync(results, { recursive: true })
      .filter(name => name.endsWith('.NativeTimingTest-pairedLatency.txt'))
      .map(name => resolve(results, name)).filter(path => statSync(path).mtimeMs >= started);
    const samples = logs.flatMap(file => [...readFileSync(file, 'utf8').matchAll(
      /NativeTiming: (app\.moksha\.a60fa5234f656724ee233(?:\.lite)?\.dev) (\w+) (\d+)/g)]);
    const smoke = process.env.MOKSHA_TIMING_SMOKE === '1';
    timing = {};
    for (const lite of [false, true]) {
      const rows = samples.filter(([, id]) => id.includes('.lite.') === lite);
      const stats = {};
      for (const key of new Set(rows.map(row => row[2]))) {
        const values = rows.filter(row => row[2] === key).map(row => Number(row[3])).sort((a, b) => a - b);
        stats[key] = { n: values.length, p95: values[Math.ceil(values.length * 0.95) - 1], values };
      }
      for (const key of ['tap', 'tapFrame', 'rowsFrame', 'resumeFrame', 'coldRows', 'warmRows', 'idleCpuTicks', 'scrollCpuTicks', 'idlePssKiB', 'scrollPssKiB',
        'scrollTotal', 'scrollJanky', 'idleTotal', 'idleJanky']) {
        const expected = key.startsWith('tap') ? (smoke ? 3 : 100) : smoke ? 1 : key.endsWith('Rows') || key.endsWith('Frame') ? 30 : 3;
        if (stats[key]?.n !== expected) throw Error('Missing timing samples for ' + key);
      }
      if (stats.scrollTotal.values.some(count => count === 0)) throw Error('No scroll frames measured');
      stats.withinLatencyTargets = smoke ? null : stats.tapFrame.p95 <= 100 && stats.resumeFrame.p95 <= 300;
      timing[lite ? 'lite' : 'standalone'] = stats;
    }
  }
  if (suite === 'installed-code') {
    const logs = readdirSync(results, { recursive: true })
      .filter(name => name.endsWith('.InstalledCodeTest-measurePairs.txt'))
      .map(name => resolve(results, name)).filter(path => statSync(path).mtimeMs >= started);
    timing = logs.flatMap(file => [...readFileSync(file, 'utf8').matchAll(
      /MokshaInstalled: clients=(\d+) standalone=(\d+) lite=(\d+) service=(\d+)/g)]
      .map(([, clients, standalone, lite, service]) => ({
        clients: Number(clients), standalone: Number(standalone), lite: Number(lite), service: Number(service),
      })));
    if (timing.map(row => row.clients).join(',') !== '1,2,5,10') throw Error('Missing installed sizes');
  }
  if (suite === 'debug') {
    const output = resolve(project, 'build/outputs/connected_android_test_additional_output/debugAndroidTest/connected');
    const reports = readdirSync(output, { recursive: true }).filter(name => name.endsWith('/synthetic-run.zip'))
      .map(name => resolve(output, name)).filter(path => statSync(path).mtimeMs >= started);
    if (reports.length !== 1) throw Error('Missing synthetic Android debug archive');
    const { readReport } = await import('../../cli/moksha/src/report.mjs');
    const result = readReport(reports[0]);
    const rotated = readReport(resolve(reports[0], '../rotated-run.zip'));
    if (rotated.events < 30000 || !rotated.missing || rotated.interrupted)
      throw Error('Rotated diagnostic archive lost order or terminal state');
    if (result.events !== 405 || result.missing || result.dropped || result.interrupted ||
        result.uncertain.length !== 1 || result.slow.length !== 1 || result.groups[0]?.events.length !== 3)
      throw Error('Android report reader mismatch');
    const logs = readdirSync(results, { recursive: true }).filter(name => name.endsWith('.DebugTest-debugReplay.txt'))
      .map(name => resolve(results, name)).filter(path => statSync(path).mtimeMs >= started);
    const sample = logs.length === 1 && readFileSync(logs[0], 'utf8').match(/MokshaReplay: events=400 offNs=(\d+) onNs=(\d+)/);
    if (!sample) throw Error('Missing replay measurements');
    timing = { events: 400, offNs: Number(sample[1]), onNs: Number(sample[2]) };
    // Guard gross regressions in a synthetic burst, independent of actual UI frame budgets.
    if (timing.offNs > 16_000_000 || timing.onNs - timing.offNs > 50_000_000)
      throw Error('Diagnostic enqueue overhead exceeded the replay budget');
  }
  if (suite === 'isolation') {
    const files = readdirSync(results, { recursive: true })
      .filter(name => name.endsWith('.ConsumerTest-independentSessions.txt'))
      .map(name => resolve(results, name)).filter(path => statSync(path).mtimeMs >= started);
    timing = files.flatMap(file => [...readFileSync(file, 'utf8').matchAll(
      /MokshaIsolation: (\w+) (\w+) readyMs=(\d+) idleFrames=(-?\d+)/g)]
      .map(([, mode, target, ready, frames]) => ({ mode, target, readyMs: Number(ready), idleFrames: Number(frames) })));
    const phase = process.env.MOKSHA_ISOLATION;
    const expected = { standalone: 'kotlin,java,kotlin', coexist: 'java,kotlin', survivor: 'java' };
    if (timing.map(row => row.target).join(',') !== expected[phase] ||
        timing.some(row => row.mode !== phase || row.readyMs <= 0 || row.idleFrames < 0))
      throw Error('Missing isolation measurements for ' + phase + ' (' + timing.length + ')');
    // Gross stalls or continuous redraws on the synthetic APKs. These are
    // emulator smoke limits, independent of the renderer performance budgets.
    if (timing.some(row => row.readyMs > 10000 || row.idleFrames > 40))
      throw Error('Isolation startup or idle regression ' + JSON.stringify(timing));
  }
  if (suite === 'baseline') {
    const logs = readdirSync(results, { recursive: true })
      .filter(name => name.endsWith('.BaselineTest-referenceFeedRoundTrip.txt'))
      .map(name => resolve(results, name)).filter(path => statSync(path).mtimeMs >= started);
    const sample = logs.length === 1 && readFileSync(logs[0], 'utf8')
      .match(/MokshaBaseline: coldMs=(\d+) openMs=(\d+) confirmMs=(\d+) frames=(\d+) longestNs=(\d+)/);
    if (!sample) throw new Error('Missing baseline measurement');
    timing = { coldMs: Number(sample[1]), openMs: Number(sample[2]), confirmMs: Number(sample[3]),
      frames: Number(sample[4]), longestNs: Number(sample[5]) };
    if (measured) {
      const work = readFileSync(logs[0], 'utf8').match(/MokshaWork: Work((?: [0-9]+){7})/);
      if (!work) throw Error('Missing extraction metrics');
      const [rows, extractionUs, deliveryMs, pages, valueBytes, buttons, renderUs] = work[1].trim().split(' ').map(Number);
      if (rows !== 5000 || buttons !== rows || pages !== 50 || valueBytes !== 23994) throw Error('Unequal work ' + work[1]);
      if (suite === 'baseline' && process.env.MOKSHA_MEASURE_CACHE === '1') {
        const match = readFileSync(logs[0], 'utf8').match(/MokshaCache: Replay (\d+) (\d+) (\d+) (\d+)/);
        if (!match) throw Error('Missing launch cache comparison');
        const [referenceReplayUs, referenceBytes, encryptedWriteUs, encryptedReadUs] = match.slice(1).map(Number);
        timing.cache = { rows: 32, referenceReplayUs, referenceBytes, encryptedWriteUs, encryptedReadUs };
      }
      timing.work = { rows, extractionUs, deliveryMs, pages, valueBytes, buttons, renderUs };
    }
  }
  console.log(JSON.stringify({ suite, device, timing, application: suite === 'manager' || suite === 'baseline' ? application : expected, cases, elapsedMs: Date.now() - started }));
} finally {
  try {
    if (started && existsSync(results)) {
      for (const name of readdirSync(results, { recursive: true })) {
        if (!/(^|\/)logcat-[^/]+\.txt$/.test(name)) continue;
        const path = resolve(results, name);
        if (statSync(path).mtimeMs >= started) unlinkSync(path);
      }
    }
  } finally {
    try { uninstallFixture?.(); } finally { db.close(); }
  }
}
