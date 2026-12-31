import { runtimeMatrix } from './runtime-matrix.mjs';
import { developerCertificate, checkGraph, checkProvider, namesMoksha, validateProviderScope } from './provider.mjs';
import { localArtifacts } from '../artifacts.mjs';
import { TOOLS_VERSION } from './compat.mjs';
import { build } from 'esbuild';
import { createHash } from 'node:crypto';
import { readFile, readdir, writeFile, mkdir, access, cp, lstat, rm } from 'node:fs/promises';
import { spawnSync } from 'node:child_process';
import { basename, dirname, resolve, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { decodeApplet } from '@moksha/contracts';
import { emptyDirectory, stageProject } from './kit.mjs';
import { existsSync } from 'node:fs';
import { CHECKOUT, DISTRIBUTION } from '../checkout.mjs';

const templates = fileURLToPath(new URL('../../templates/native/', import.meta.url));
// The starter reuses the reader's Gradle files and icons. A file here replaces the reader's file.
const starterFiles = fileURLToPath(new URL('../../templates/starter/', import.meta.url));
const hash = value => createHash('sha256').update(value).digest('hex');
const native = ['kotlin', 'java', 'flutter', 'react-native'];
const validName = /^[A-Za-z][A-Za-z0-9_]{0,79}$/;
const packageRoot = fileURLToPath(new URL('../../', import.meta.url));
const root = () => {
  if (DISTRIBUTION) return packageRoot;
  const path = process.env.MOKSHA_HOME || CHECKOUT;
  if (!path || !existsSync(join(path, 'android/gradlew')) || !existsSync(join(path, 'sdk/page/dist/index.js')))
    throw Error('Set MOKSHA_HOME to the workspace and run npm run build:local there.');
  return resolve(path);
};
export async function isNative(directory) {
  try { await access(resolve(directory, 'moksha.json')); return true; }
  catch (error) { if (error.code === 'ENOENT') return false; throw error; }
}

export async function createNative(directory, options) {
  const { target, origin = 'https://example.com', template: kind = 'reader' } = options;
  if (!native.includes(target)) throw Error('Use kotlin, java, flutter or react-native with --mode embedded');
  if (!['reader', 'starter'].includes(kind)) throw Error('Use reader or starter with --template');
  const starter = kind === 'starter';
  const { name = starter ? 'My app' : 'Reading room', id = `example.${kind}.${target}` } = options;
  if (!/^[a-z][a-z0-9_.-]{2,99}$/.test(id) || !name.trim() || name.length > 80 || /[<>&@?%\\'"\x00-\x1f]/.test(name))
    throw Error('Choose a lowercase applet ID and a plain display name');
  const url = new URL(origin);
  if (url.origin !== origin || url.protocol !== 'https:') throw Error('Use an HTTPS origin without a path');
  const dir = await emptyDirectory(directory);
  const app = {
    appletId: id, revision: '1', target, entry: 'MainActivity', origins: [origin],
    contexts: [{ id: 'main', startUrl: url.href, lazy: false }], routes: ['home', 'notes'],
    pageModule: 'reader.js', capabilities: ['storage', 'services', 'files', 'media', 'diagnostics'],
    feeds: { entries: { context: 'main', fields: { title: 'string' } } },
    commands: { select: { context: 'main', actionClass: 'once', accountReader: 'principal', evidenceReader: 'receipt' } },
    services: ['summary'], classification: 'memory',
  };
  if (starter) Object.assign(app, {
    routes: ['home'], capabilities: ['diagnostics'], commands: {}, services: [],
    feeds: { page: { context: 'main', fields: { title: 'string', body: 'string', link: 'string', linkLabel: 'string' } } },
  });
  const applicationId = 'app.moksha.a' + hash(id).slice(0, 20);
  const created = { directory: dir, target, appletId: id, mode: 'embedded', ...starter && { template: kind } };
  async function template(source, destination = source) {
    const path = join(dir, destination);
    await mkdir(dirname(path), { recursive: true });
    const own = join(starterFiles, source);
    let content = await readFile(starter && existsSync(own) ? own : join(templates, source), 'utf8');
    if (starter && source.endsWith('AndroidManifest.xml')) content = content.replace(/android:theme="[^"]*"/, 'android:theme="@style/AppTheme"');
    // Kotlin and Dart read $ in a string as the start of a variable.
    const label = /\.(kt|dart)$/.test(destination) ? name.replaceAll('$', '\\$') : name;
    await writeFile(path, content.replaceAll('__VERSION__', TOOLS_VERSION).replaceAll('__TARGET__', target).replaceAll('__LABEL__', () => label)
      .replaceAll('__HOST__', url.host)
      .replaceAll('__THEME__', target === 'react-native' ? 'Theme.AppCompat' : 'android:Theme.Material')
      .replaceAll('__APP__', applicationId)
      .replaceAll('__TARGET_IS_KOTLIN__', String(target === 'kotlin'))
      .replaceAll('__COMPOSE__', target === 'kotlin' ? 'alias(libs.plugins.compose)' : '')
      .replaceAll('__FOUNDATION__', target === 'kotlin' ? 'implementation(libs.compose.foundation)' : ''));
  }
  await writeFile(join(dir, 'moksha.json'), JSON.stringify(app, null, 2) + '\n');
  await stageProject(dir, target);
  const project = starter ? starterProject(dir, { target, name, origin, applicationId,
    showData: (await readFile(join(starterFiles, `show-data/${target}.md`), 'utf8')).trim() }) : null;
  if (project) await writeFile(join(dir, 'README.md'), project.readme);
  // Both builds share one name, and developer builds add (Dev). Only the Lite icon carries the Moksha badge.
  const src = join(dir, target === 'react-native' ? 'android/app/src' : 'src');
  for (const flavor of ['main', 'lite', 'liteDeveloper'])
    await cp(join(templates, 'res', flavor), join(src, flavor, 'res'), { recursive: true });
  if (starter) {
    await cp(join(starterFiles, 'res/main'), join(src, 'main/res'), { recursive: true });
    const res = target === 'react-native' ? 'android/app/src/main/res' : 'src/main/res';
    for (const night of ['', '-night']) await template(`theme${night}.xml`, `${res}/values${night}/theme.xml`);
  }
  await cp(join(templates, 'flavors'), src, { recursive: true });
  const flutter = target === 'flutter';
  const ignore = '.moksha/sdk/\n.gradle/\n.kotlin/\nbuild/\nlocal.properties\n';
  await writeFile(join(dir, '.gitignore'), ignore + (flutter ? '.dart_tool/\n.flutter-plugins*\n' : ''));
  if (target === 'react-native') {
    const sdk = DISTRIBUTION ? null : await localArtifacts(TOOLS_VERSION, true, true);
    await sdk?.stage(dir);
    await writeFile(join(dir, '.gitignore'), ignore + 'node_modules/\n.cxx/\n');
    const pkg = JSON.parse(await readFile(join(templates, 'react-native/package.json'), 'utf8'));
    if (project) Object.assign(pkg, project.pkg);
    Object.assign(pkg.dependencies, sdk?.dependencies ?? { '@nirvanacp/moksha': TOOLS_VERSION });
    await writeFile(join(dir, 'package.json'), JSON.stringify(pkg, null, 2) + '\n');
    for (const file of [
      'index.js', 'metro.config.js', 'babel.config.js', 'android/build.gradle',
      'android/settings.gradle', 'android/gradle.properties', 'android/app/build.gradle',
      'android/app/src/main/AndroidManifest.xml', 'android/app/src/main/java/applet/MainActivity.kt',
      'android/app/src/main/java/applet/MainApplication.kt',
    ]) await template('react-native/' + file, file);
    await template('page.ts');
    const wrapper = 'android/gradle/wrapper/gradle-wrapper.jar';
    for (const path of ['android/gradlew', wrapper]) await cp(join(root(), path), join(dir, path));
    const properties = wrapper.replace('.jar', '.properties');
    const config = await readFile(join(root(), properties), 'utf8');
    await writeFile(join(dir, properties), config
      .replace(/gradle-[\d.]+-bin\.zip/, 'gradle-9.6.0-bin.zip')
      .replace(/distributionSha256Sum=.*/, 'distributionSha256Sum=bbaeb2fef8710818cf0e261201dab964c572f92b942812df0c3620d62a529a01'));
    return created;
  }
  if (project) await writeFile(join(dir, 'package.json'), JSON.stringify(project.pkg, null, 2) + '\n');
  const prefix = flutter ? 'flutter/' : '';
  for (const file of ['build.gradle.kts', 'settings.gradle.kts']) await template(prefix + file, file);
  for (const file of ['gradle.properties', 'page.ts']) await template(file);
  await template(prefix + 'AndroidManifest.xml', 'src/main/AndroidManifest.xml');
  const activity = 'MainActivity.' + (target === 'java' ? 'java' : 'kt');
  await template(prefix + activity, 'src/main/java/applet/' + activity);
  if (target === 'kotlin') await template('Kit.kt', 'src/main/java/applet/Kit.kt');
  if (starter && target === 'java') await template('Kit.java', 'src/main/java/applet/Kit.java');
  if (flutter) {
    await template('flutter/pubspec.yaml', 'pubspec.yaml');
    await template('flutter/main.dart', 'lib/main.dart');
    const vendor = join(dir, 'vendor/moksha');
    for (const path of ['pubspec.yaml', 'lib', 'android/build.gradle', 'android/src/main']) {
      await cp(join(root(), DISTRIBUTION ? 'sdk/applet/flutter' : 'target/local/native/sdk/flutter', path), join(vendor, path), {
        recursive: true, filter: async source => {
          if ((await lstat(source)).isSymbolicLink()) throw Error('Unexpected SDK symlink');
          return true;
        },
      });
    }
    await cp(join(root(), 'LICENSE'), join(vendor, 'LICENSE'));
  }
  return created;
}

/** The starter's README and npm scripts, which build the Standalone app. */
function starterProject(dir, { target, name, origin, applicationId, showData }) {
  const reactNative = target === 'react-native';
  const cli = DISTRIBUTION ? `npx --yes @nirvanacp/cli@${TOOLS_VERSION}` : `node ${JSON.stringify(join(packageRoot, 'bin/moksha.mjs'))}`;
  const apk = `${reactNative ? 'android/app/' : ''}build/outputs/apk/standalone/developer/${reactNative ? 'app' : 'applet'}-standalone-developer.apk`;
  const slug = basename(dir).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '') || 'moksha-app';
  const pkg = {
    name: slug, version: '0.0.1', private: true,
    scripts: {
      start: `npm run build && adb install -r ${apk} && adb shell am start -n ${applicationId}.dev/applet.MainActivity`,
      build: `${cli} applet build . --runtime embedded`,
      check: `${cli} applet check .`,
    },
  };
  const screen = { java: 'src/main/java/applet/MainActivity.java', kotlin: 'src/main/java/applet/MainActivity.kt',
    flutter: 'lib/main.dart', 'react-native': 'index.js' }[target];
  const style = { java: 'src/main/java/applet/Kit.java', kotlin: 'src/main/java/applet/Kit.kt' }[target];
  const needs = ['JDK 17', 'Android SDK 37, with `ANDROID_HOME` set to its directory',
    ...target === 'flutter' ? ['the `flutter` command with Dart 3.6 or later'] : [],
    ...reactNative ? ['Android NDK 28.2.13676358 and CMake 3.22.1'] : []];
  const readme = `# ${name}

An Android app with its own screen on top of ${origin}, built with [Moksha](https://github.com/nirvanacp/moksha).

## Run it

You need:

${needs.map(need => `- ${need}`).join('\n')}

Connect a device or start an emulator, then run:

\`\`\`sh
npm start
\`\`\`

It builds the app, installs it with \`adb\` and opens it. To build without a device, run \`npm run build\`. The app is written to \`${apk}\`.

## Make it yours

| File | What it does |
| --- | --- |
| \`page.ts\` | Runs inside the website and turns the page into data |
| \`${screen}\` | Draws the screen |
${style ? `| \`${style}\` | ${target === 'java' ? 'Colours, text and buttons' : 'Text, buttons and other controls'} |\n` : ''}| \`moksha.json\` | Names the website and declares each field \`page.ts\` returns |

### Keep Moksha Settings available

Keep the starter's Moksha Settings action reachable before sign-in and after a failed connection. The Android application metadata \`moksha.browserEngine\` and \`moksha.debugMode\` set the defaults. Choose \`webview\` or \`gecko\` and a boolean. WebView works everywhere. GeckoView comes from the installed Moksha, and the applet uses WebView without it. Each engine remembers its own sign-in. Choosing another engine reopens the applet. The user's choices survive upgrades until reset.

### Show something from the website

\`page.ts\` already reads the page's title, first paragraph and first link. The screen does not show them yet.

${showData}

To read something else, add it in \`page.ts\`, declare the field in \`moksha.json\`, then add its name next to \`linkLabel\` above. Run \`npm run check\` to check \`page.ts\` and \`moksha.json\` without a full build.

## Coding with MStack

Start with \`AGENTS.md\` and \`mstack/START.md\`. Describe the intended experience in \`SPEC.md\` and track work in \`TODO.md\`.
If \`.gitmodules\` lists MStack, run \`git submodule update --init -- mstack\` after cloning this app.
For a missing local copy, see the [MStack installation guide](https://github.com/nirvanacp/mstack).
The app builds without MStack.
`;
  return { pkg, readme };
}

function validate(app) {
  if (!native.includes(app.target) || app.pageModule !== 'reader.js' || !app.routes.length ||
      !app.contexts.length || !app.origins.length) throw Error('Invalid Android applet configuration');
  const ids = new Set(app.contexts.map(c => c.id));
  if (ids.size !== app.contexts.length || new Set(app.services).size !== app.services.length ||
      app.origins.some(s => new URL(s).origin !== s || !s.startsWith('https://'))) throw Error('Invalid origin, service or context');
  for (const context of app.contexts) {
    const url = new URL(context.startUrl);
    if (url.username || url.password || !app.origins.includes(url.origin)) throw Error('Undeclared start origin');
  }
  const accounts = new Map();
  for (const kind of ['feeds', 'commands']) {
    for (const [name, spec] of Object.entries(app[kind])) {
      if (!validName.test(name) || !ids.has(spec?.context)) throw Error('Invalid ' + kind + ' declaration');
      if (kind === 'commands' && (!['once', 'toggle'].includes(spec.actionClass) ||
          (spec.evidenceReader !== undefined && !validName.test(spec.evidenceReader)))) throw Error('Invalid command');
      if (spec.launchWhen !== undefined && (!spec.launchFields || typeof spec.launchWhen !== 'string' ||
          !validName.test(spec.launchWhen))) throw Error('Invalid launch condition');
      if (spec.launchFields !== undefined && (kind !== 'feeds' ||
          !['public', 'private'].includes(spec.cache) || !Array.isArray(spec.launchFields) ||
          !spec.launchFields.length || spec.launchFields.length > 128 ||
          spec.launchFields.some(field => typeof field !== 'string' || !validName.test(field) || field === '__mokshaRowId')))
        throw Error('Invalid launch fields');
      if (kind === 'commands' || spec.cache === 'private') {
        if (!spec.accountReader || !validName.test(spec.accountReader) ||
            (accounts.has(spec.context) && accounts.get(spec.context) !== spec.accountReader))
          throw Error('Select one account reader per context');
        accounts.set(spec.context, spec.accountReader);
      }
    }
  }
}

export async function prepareNative(directory, emit = false) {
  const dir = resolve(directory);
  const config = await readFile(join(dir, 'moksha.json'), 'utf8');
  const app = decodeApplet(config);
  validate(app);
  const gradleFile = join(dir, app.target === 'react-native' ? 'android/app/build.gradle' : 'build.gradle.kts');
  if (existsSync(gradleFile)) validateProviderScope(await readFile(gradleFile, 'utf8'));
  const packed = await build({ entryPoints: [join(dir, 'page.ts')], nodePaths: DISTRIBUTION
    ? [resolve(dirname(fileURLToPath(import.meta.resolve('@nirvanacp/moksha/package.json'))), '../..')]
    : [join(root(), 'node_modules')],
    bundle: true, platform: 'browser', format: 'iife', target: 'es2022', write: false, logLevel: 'silent' });
  const script = packed.outputFiles[0].contents;
  if (!script.length || script.length > 4194304) throw Error('Page module exceeds limit');
  const configHash = hash(config), moduleHash = hash(script);
  const binding = bindings(app, configHash, moduleHash);
  if (emit) {
    const base = join(dir, 'build/generated/moksha');
    for (const folder of ['assets', 'java/applet']) await mkdir(join(base, folder), { recursive: true });
    await writeFile(join(base, 'assets/moksha.json'), config);
    await writeFile(join(base, 'assets/reader.js'), script);
    await writeFile(join(base, 'java/applet/Bindings.java'), binding);
  }
  return { appletId: app.appletId, target: app.target, configHash, moduleHash, warnings: [] };
}

function bindings(app, config, module) {
  const lines = ['package applet;', 'public final class Bindings {', '  private Bindings() {}',
    '  public static final String CONFIG = "' + config + '";', '  public static final String MODULE = "' + module + '";'];
  const types = { string: ['String', 'getString'], boolean: ['boolean', 'getBoolean'], number: ['double', 'getDouble'] };
  for (const [name, spec] of Object.entries(app.feeds)) {
    const fields = Object.entries(spec.fields ?? {});
    if (!fields.length) continue;
    lines.push('  public static final class Row_' + name + ' {');
    for (const [field, type] of fields) {
      if (!validName.test(field) || !Object.hasOwn(types, type)) throw Error('Invalid row field or type');
      lines.push('    public final ' + types[type][0] + ' field_' + field + ';');
    }
    lines.push('    public Row_' + name + '(String json) {', '      try {', '        org.json.JSONObject row = new org.json.JSONObject(json);');
    for (const [field, type] of fields)
      lines.push('        field_' + field + ' = row.' + types[type][1] + '("' + field + '");');
    lines.push('      } catch (org.json.JSONException ex) { throw new IllegalArgumentException("Invalid row"); }', '    }', '  }');
  }
  return [...lines, '}', ''].join('\n');
}

// The CLI writes trust outside Gradle, under the ignored build directory.
// Refresh only this variant's merge, including upgrades from an unnamed
// build. Compilation stays incremental.
export function variantTasks(prefix, mode, release) {
  const variant = (mode === 'shared' ? 'Lite' : 'Standalone') + (release ? 'Release' : 'Developer');
  return [prefix + 'merge' + variant + 'Assets', '--rerun', prefix + 'assemble' + variant, prefix + 'lint' + variant];
}

export async function buildNative(directory, { runtime, release = false } = {}) {
  const modes = runtimeMatrix({ supported: ['embedded', 'shared'], purpose: release ? 'release' : 'development', runtime });
  const dir = resolve(directory);
  const releaseSigner = release ? process.env.MOKSHA_RUNTIME_RELEASE_SHA256 : undefined;
  if (release && (modes.includes('shared') || releaseSigner) && !/^[0-9a-f]{64}$/.test(releaseSigner ?? ''))
    throw Error('Set MOKSHA_RUNTIME_RELEASE_SHA256 to 64 lowercase hexadecimal digits without separators');
  const result = await prepareNative(dir, true);
  const gradlePath = result.target === 'react-native' ? 'android/app/build.gradle' : 'build.gradle.kts';
  const script = await readFile(join(dir, gradlePath), 'utf8');
  if (!/\bstandaloneRuntimeOnly\b/.test(script) || !/\bliteRuntimeOnly\b/.test(script)) {
    throw Error('Migrate ' + gradlePath + ' to the standalone and lite runtime flavors. Compare with a fresh ' +
      result.target + ' scaffold and keep your application ID and version.');
  }
  function run(command, args, capture = false) {
    const child = spawnSync(command, args, { cwd: dir, encoding: 'utf8',
      env: DISTRIBUTION ? process.env : { ...process.env, MOKSHA_HOME: root() }, stdio: ['ignore', capture ? 'pipe' : 2, 2] });
    if (child.error) throw child.error;
    if (child.status !== 0) throw Error(command + ' failed during Android applet build');
    return child.stdout;
  }
  const gradle = join(root(), 'android/gradlew');
  const flags = ['--max-workers=2'];
  const tasks = modes.map(mode => mode === 'shared' ? 'exportSharedSdk' : 'exportEmbeddedSdk');
  const service = DISTRIBUTION ? process.env.MOKSHA_RUNTIME_APK : join(root(), 'apps/moksha/build/outputs/apk/developer/app-developer.apk');
  let policy;
  if (modes.includes('shared') && !release) tasks.push(':app:assembleDeveloper');
  if (!DISTRIBUTION) run(gradle, ['-p', join(root(), 'android'), ...flags, ...tasks]);
  // Lite connects to one Moksha, and both builds take GeckoView from it. Standalone also runs without.
  const lite = modes.includes('shared');
  let signer = releaseSigner;
  let unnamed = 'set MOKSHA_RUNTIME_RELEASE_SHA256 to the certificate digest of the released Moksha';
  if (!release) {
    unnamed = !service || !existsSync(service) ? DISTRIBUTION ? 'set MOKSHA_RUNTIME_APK to the matching Moksha (Dev) APK'
      : 'build Moksha (Dev) with android/gradlew -p android :app:assembleDeveloper'
      : !process.env.ANDROID_HOME ? 'set ANDROID_HOME' : null;
    if (!unnamed) {
      const tools = join(process.env.ANDROID_HOME, 'build-tools');
      const version = (await readdir(tools)).filter(v => /^\d+\.\d+\.\d+$/.test(v))
        .sort((a, b) => b.localeCompare(a, 'en', { numeric: true }))
        .find(v => existsSync(join(tools, v, 'apksigner')));
      if (!version) unnamed = 'install Android SDK build-tools with apksigner';
      else signer = developerCertificate(run(join(tools, version, 'apksigner'),
        ['verify', '--print-certs', service], true));
    }
  }
  if (lite && !signer) throw Error('Lite needs its Moksha: ' + unnamed);
  if (signer) policy = (release ? 'release' : 'developer') + '\n' + signer + '\n';
  else result.warnings.push('This Standalone build cannot offer GeckoView. To allow it, ' + unnamed + '.');
  for (const mode of modes) {
    const variant = (mode === 'shared' ? 'lite' : 'standalone') + (release ? 'Release' : 'Developer') + 'Assets';
    const assets = join(dir, 'build/generated/moksha', variant);
    await mkdir(assets, { recursive: true });
    const trust = join(assets, 'moksha-runtime.txt');
    if (policy) await writeFile(trust, policy);
    else await rm(trust, { force: true });
  }
  const sdk = join(dir, '.moksha/sdk');
  const parent = dirname(sdk);
  await mkdir(parent, { recursive: true });
  if ((await lstat(parent)).isSymbolicLink()) throw Error('Unexpected SDK parent symlink');
  if (existsSync(sdk)) {
    if ((await lstat(sdk)).isSymbolicLink() || !existsSync(join(sdk, '.generated-by-moksha')))
      throw Error('Refusing to replace a non-generated .moksha/sdk directory');
    await rm(sdk, { recursive: true, force: true });
  }
  await mkdir(sdk);
  await writeFile(join(sdk, '.generated-by-moksha'), TOOLS_VERSION);
  const repository = DISTRIBUTION ? process.env.MOKSHA_MAVEN_REPOSITORY : join(root(), 'target/local/android');
  const group = 'computer/nirvana/moksha';
  if (repository) await cp(resolve(repository, group), join(sdk, 'android', group), {
    recursive: true, filter: async source => {
      if ((await lstat(source)).isSymbolicLink()) throw Error('Unexpected SDK symlink');
      return true;
    },
  });
  await cp(join(root(), DISTRIBUTION ? 'android/gradle/libs.versions.toml' : 'target/local/native/android/gradle/libs.versions.toml'), join(sdk, 'libs.versions.toml'));
  if (result.target === 'flutter') {
    const { engineRevision } = JSON.parse(run('flutter', ['--version', '--machine'], true));
    if (!/^[a-f0-9]{40}$/.test(engineRevision)) throw Error('Unsupported Flutter engine revision');
    run('flutter', ['pub', 'get']);
    run('flutter', ['assemble', '--output=build/generated/aot', '-dTargetFile=lib/main.dart',
      '-dTargetPlatform=android', '-dBuildMode=release', 'android_aot_bundle_release_android-arm64',
      'android_aot_bundle_release_android-x64']);
    flags.push('-PmokshaFlutterEngine=' + engineRevision);
  }
  const reactNative = result.target === 'react-native';
  if (reactNative) {
    run('npm', [existsSync(join(dir, 'package-lock.json')) ? 'ci' : 'install', '--ignore-scripts', '--no-audit', '--no-fund']);
  }
  const outputs = [];
  const project = reactNative ? join(dir, 'android') : dir;
  const wrapper = reactNative ? join(project, 'gradlew') : gradle;
  const prefix = reactNative ? ':app:' : '';
  const buildType = release ? 'release' : 'developer';
  for (const mode of modes) {
    const lite = mode === 'shared';
    const flavor = lite ? 'lite' : 'standalone';
    run(wrapper, ['-p', project, ...flags, ...variantTasks(prefix, mode, release)]);
    if (release || modes.length > 1) {
      for (const scope of ['compile', 'runtime']) {
        const name = flavor + (release ? 'Release' : 'Developer') + (scope === 'compile' ? 'Compile' : 'Runtime') + 'Classpath';
        const graph = run(wrapper, ['-p', project, ...flags, '--console=plain', prefix + 'dependencies',
          '--configuration', name], true);
        checkGraph(graph, mode, scope);
      }
    }
    const output = join(project, reactNative ? 'app' : '', 'build/outputs/apk', flavor, buildType);
    const metadata = JSON.parse(await readFile(join(output, 'output-metadata.json'), 'utf8'));
    const expected = 'app.moksha.a' + hash(result.appletId).slice(0, 20) + (lite ? '.lite' : '') + (release ? '' : '.dev');
    if (metadata.applicationId !== expected || metadata.elements.length !== 1) throw Error('Unexpected applet artifact');
    const apk = join(output, metadata.elements[0].outputFile);
    const runtimeLibraryBytes = checkProvider(apk, mode, policy);
    const named = namesMoksha(apk);
    if (policy && !named)
      result.warnings.push('Standalone cannot offer GeckoView, because ' + gradlePath + ' does not package build/generated/moksha/' +
        flavor + 'DeveloperAssets. Compare with a fresh ' + result.target + ' scaffold.');
    const artifact = await readFile(apk);
    outputs.push({ ...result, runtime: mode, applicationId: expected, apk, sha256: hash(artifact),
      bytes: artifact.length, runtimeLibraryBytes, sdkVersion: TOOLS_VERSION,
      versionCode: metadata.elements[0].versionCode, versionName: metadata.elements[0].versionName,
      requiredFeatures: lite ? ['request', 'browser', 'close'] : [],
      runtimeCertificateSha256: named ? policy.split('\n')[1] : null,
      buildType, abis: Object.keys(runtimeLibraryBytes), service: lite ? (release ? 'computer.nirvana.moksha' :
        'computer.nirvana.moksha.dev') : null });
  }
  return { ...(outputs.length === 1 ? outputs[0] : result), artifacts: outputs };
}
