import { createHash } from 'node:crypto';
import { addVectors } from './fixtures/toolkits.mjs';
import { execFileSync } from 'node:child_process';
import { checkProvider } from '../../packages/cli/tools/applet/provider.mjs';
import { readFileSync, writeFileSync, copyFileSync, appendFileSync, mkdtempSync, rmSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { resolve, join } from 'node:path';

const root = resolve(import.meta.dirname, '../..');
const cli = join(root, 'packages/cli/bin/moksha.mjs');
if (!process.env.ANDROID_HOME) throw Error('Set ANDROID_HOME to build Android consumers');
const [, , device, application, subset] = process.argv;
const timing = subset === 'timing';
const faults = subset === 'faults';
const toolkit = ['toolkits', 'lite-toolkit'].includes(subset);
const lite = timing || faults || subset === 'lite' || subset === 'lite-toolkit';
if (!lite && !toolkit && subset !== undefined && subset !== 'optimized' && subset !== 'consumers' && subset !== 'preflight') throw Error('Unknown sample suite');
const optimized = subset === 'optimized';
const consumersOnly = lite || optimized || subset === 'consumers';
if (process.argv.length > 2 && (!/^emulator-\d+$/.test(device) ||
    device !== process.env.ANDROID_SERIAL || application !== 'computer.nirvana.moksha.dev'))
  throw Error('Pass the assigned emulator and the Dev application ID');
const expected = {
  kotlin: 'app.moksha.a60fa5234f656724ee233.dev', java: 'app.moksha.a1ac3f3111d4e6ee72ac5.dev',
  flutter: 'app.moksha.a36196a1dbc1f366c17f5.dev', 'react-native': 'app.moksha.af9026f23082b010c4f93.dev',
};
const installed = [];
const verified = new Map();
const adb = (...args) => execFileSync(join(process.env.ANDROID_HOME, 'platform-tools/adb'),
  ['-s', device, ...args], { encoding: 'utf8', timeout: 120000 }).trim();
function requireEmpty(id) {
  const packages = adb('shell', 'pm', 'list', 'packages', '-u').split(/\r?\n/);
  if (!packages.includes('package:android') || packages.includes('package:' + id))
    throw Error('Expected an empty emulator slot for ' + id);
}
if (subset === 'preflight') {
  requireEmpty(expected.kotlin);
  requireEmpty(expected.java);
  process.exit(0);
}
function install(id, apk) {
  requireEmpty(id);
  if (!adb('install', '--no-incremental', '-R', apk).endsWith('Success')) throw Error('Could not install ' + id);
  installed.push(id);
  if (timing) verified.set(id, createHash('sha256').update(readFileSync(apk)).digest('hex'));
}
const dir = mkdtempSync(join(tmpdir(), 'moksha-consumers-'));
function applet(...args) {
  const json = execFileSync(process.execPath, [cli, 'applet', ...args, '--json'], {
    cwd: dir, env: { ...process.env, MOKSHA_HOME: root }, stdio: ['ignore', 'pipe', 'inherit'], encoding: 'utf8',
  });
  return JSON.parse(json).result;
}
try {
  if (lite && !faults) {
    const service = 'computer.nirvana.moksha.runtime.dev';
    requireEmpty(service);
    execFileSync(join(root, 'android/gradlew'), ['-p', join(root, 'android'), '--max-workers=2',
      ':runtime-service:assembleDeveloper'], { stdio: 'inherit' });
    const apk = join(root, 'android/runtime-service/build/outputs/apk/developer/runtime-service-developer.apk');
    install(service, apk);
  }
  const ids = new Set();
  const targets = timing ? ['kotlin'] : toolkit ? ['flutter', 'react-native'] : consumersOnly ? ['kotlin', 'java'] : ['kotlin', 'java', 'flutter', 'react-native'];
  for (const target of targets) {
    const base = join(dir, target);
    // Pin the fixture identity independently of template defaults. Only these
    // four disposable package names may be installed or removed by this suite.
    applet('create', base, '--target', target, '--mode', 'embedded', '--id', 'example.reader.' + target,
      ...(timing ? ['--origin', 'https://example.invalid'] : []));
    if (timing) {
      const source = join(base, 'src/main/java/applet');
      copyFileSync(join(root, 'tools/verification/fixtures/Fixture.java'), join(source, 'Fixture.java'));
      const file = join(source, 'MainActivity.kt');
      const activity = readFileSync(file, 'utf8');
      const probe = activity.replace('override fun onCreate(savedInstanceState: Bundle?) {', `
        private var startedAt = 0L
        private var pressedAt = 0L
        private var firstRows = true
        private fun frame(stage: String, start: Long) {
            if (android.os.Build.VERSION.SDK_INT < 29) return
            val view = window.decorView
            fun register() {
                view.viewTreeObserver.registerFrameCommitCallback {
                    android.util.Log.i("MokshaFixtureFrame", stage + " " + (android.os.SystemClock.uptimeMillis() - start))
                }
                view.invalidate()
            }
            if (stage == "resume") view.postOnAnimation { register() } else register()
        }
        override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP) pressedAt = e.eventTime
            return super.dispatchTouchEvent(e)
        }
        override fun onResume() {
            super.onResume()
            if (!firstRows) frame("resume", android.os.SystemClock.uptimeMillis())
        }
        override fun onCreate(savedInstanceState: Bundle?) {
            startedAt = android.os.SystemClock.uptimeMillis()`)
        .replace('for (line in lines)', `if (firstRows && "Fixture empty" in lines) SideEffect {
                firstRows = false
                frame("rows", startedAt)
            }
            for (line in lines)`)
        .replace('session.get("notes"', 'Fixture.load(root)\n                session.get("notes"')
        .replace('Button("View website")', 'var count by remember { mutableStateOf(0) }\n            LaunchedEffect(count) { if (count > 0) frame("tap" + count, pressedAt) }\n            BasicText("Tap " + count, Modifier.clickable { count++ }.padding(16.dp))\n            Button("View website")')
        .replace('notes = navigate(Destination("notes")).name == "notes"\n            }',
          'notes = navigate(Destination("notes")).name == "notes"\n            }\n            repeat(32) { BasicText("Sample row " + it, Modifier.padding(12.dp)) }');
      if (!probe.includes('Fixture.load') || !probe.includes('Sample row') || !probe.includes('Tap '))
        throw Error('Native timing template changed');
      writeFileSync(file, probe);
    }
    if (device && ['flutter', 'react-native'].includes(target)) addVectors(base, target);
    applet('kit', 'verify', join(base, 'factory'), '--target', target);
    const ext = { kotlin: 'kt', java: 'java', flutter: 'dart', 'react-native': 'js' }[target];
    const example = join(base, 'factory/examples', target + '.' + ext);
    if (target === 'flutter') {
      copyFileSync(example, join(base, 'lib/settings.dart'));
    } else if (target === 'react-native') {
      appendFileSync(join(base, 'index.js'), "\nimport './factory/examples/react-native.js';\n");
    } else {
      copyFileSync(example, join(base, 'src/main/java/applet/Settings.' + ext));
    }
    if (optimized) {
      const file = join(base, 'build.gradle.kts');
      const source = readFileSync(file, 'utf8');
      const marker = 'initWith(getByName("debug"))';
      if (!source.includes(marker)) throw Error('Missing developer variant');
      writeFileSync(file, source.replace(marker, [
        marker, 'isDebuggable = false', 'isMinifyEnabled = true',
        'proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))',
      ].join('\n            ')));
    }
    const check = applet('check', base);
    const result = applet('build', base, '--runtime', faults || timing ? 'all' : lite ? 'shared' : 'embedded');
    const build = faults || timing ? result.artifacts.find(item => item.runtime === 'shared') : result;
    if (faults || timing) {
      const other = result.artifacts.find(item => item.runtime === 'embedded');
      if (other.applicationId !== expected[target]) throw Error('Unexpected standalone sample');
      install(other.applicationId, other.apk);
    }
    if (optimized) {
      execFileSync(join(root, 'android/gradlew'), ['-p', base, '--max-workers=2', 'assembleStandaloneRelease'],
        { cwd: base, stdio: 'inherit' });
      const release = join(base, 'build/outputs/apk/standalone/release');
      const { elements } = JSON.parse(readFileSync(join(release, 'output-metadata.json'), 'utf8'));
      if (elements.length !== 1) throw Error('Expected one release APK');
      checkProvider(join(release, elements[0].outputFile));
    }
    if (target === targets[0]) execFileSync(process.execPath, [join(root, 'tools/verification/provider-boundary.mjs')], { stdio: 'inherit' });
    const id = execFileSync(join(process.env.ANDROID_HOME, 'cmdline-tools/latest/bin/apkanalyzer'),
      ['manifest', 'application-id', build.apk], { encoding: 'utf8' }).trim();
    if (!/^app\.moksha\.a[a-f0-9]{20}(?:\.lite)?\.dev$/.test(id) || id !== build.applicationId || ids.has(id) ||
        check.configHash !== build.configHash || check.moduleHash !== build.moduleHash) throw Error('Unexpected Android output');
    if (id !== (lite ? expected[target].replace('.dev', '.lite.dev') : expected[target])) throw Error('Unexpected sample ID for ' + target);
    if (target === 'flutter') {
      execFileSync('flutter', ['analyze', '--no-pub', 'lib/settings.dart'], { cwd: base, stdio: 'inherit' });
      const files = execFileSync(join(process.env.ANDROID_HOME, 'cmdline-tools/latest/bin/apkanalyzer'),
        ['files', 'list', build.apk], { encoding: 'utf8' }).split(/\r?\n/);
      if (files.some(file => file.endsWith('/kernel_blob.bin')) ||
          ['arm64-v8a', 'x86_64'].some(abi => !files.includes('/lib/' + abi + '/libapp.so')))
        throw Error('Expected Flutter AOT libraries without a JIT kernel');
    }
    ids.add(id);
    if (device) install(id, build.apk);
    console.log(JSON.stringify({ target, id, bytes: statSync(build.apk).size }));
  }
  if (device) {
    if (faults) requireEmpty('computer.nirvana.moksha.runtime.dev');
    const suites = timing ? ['native-timing'] : faults ? ['missing-runtime', 'lost-runtime', 'removed-runtime'] : toolkit ? [subset] : lite ? ['lite-restore'] : consumersOnly ? ['consumers'] : ['consumers', 'toolkits', 'react-sdk', 'adapter'];
    for (const suite of suites) {
      if (faults && suite === 'lost-runtime') install('computer.nirvana.moksha.runtime.dev',
        join(root, 'android/runtime-service/build/outputs/apk/developer/runtime-service-developer.apk'));
      if (faults && suite === 'removed-runtime') {
        const service = 'computer.nirvana.moksha.runtime.dev';
        if (installed.at(-1) !== service || !adb('uninstall', service).endsWith('Success')) throw Error('Runtime removal failed');
        installed.pop();
      }
      execFileSync(process.execPath, [join(root, 'tools/verification/android.mjs'),
        '--suite', suite, '--device', device, '--application', application], {
        cwd: root, stdio: 'inherit', env: { ...process.env, MOKSHA_DISPOSABLE_SAMPLES: '1',
            MOKSHA_TIMING_APKS: timing ? [expected.kotlin, expected.kotlin.replace('.dev', '.lite.dev'),
              'computer.nirvana.moksha.runtime.dev'].map(id => verified.get(id)).join(':') : '' },
      });
    }
  }
} finally {
  const failed = [];
  for (const id of installed.reverse()) {
    try { if (!adb('uninstall', id).endsWith('Success')) failed.push(id); }
    catch { failed.push(id); }
  }
  rmSync(dir, { recursive: true, force: true });
  if (failed.length) throw Error('Could not remove disposable samples: ' + failed.join(', '));
}
