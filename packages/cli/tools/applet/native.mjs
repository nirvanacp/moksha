import { build } from 'esbuild';
import { createHash } from 'node:crypto';
import { readFile, writeFile, mkdir, access } from 'node:fs/promises';
import { spawnSync } from 'node:child_process';
import { dirname, resolve, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { decodeApplet } from '@moksha/contracts';
import { emptyDirectory } from './kit.mjs';
import { existsSync } from 'node:fs';
import { CHECKOUT } from '../checkout.mjs';

const templates = fileURLToPath(new URL('../../templates/native/', import.meta.url));
const hash = value => createHash('sha256').update(value).digest('hex');
const native = ['kotlin', 'java'];
const validName = /^[A-Za-z][A-Za-z0-9_]{0,79}$/;
const root = () => {
  const path = process.env.MOKSHA_HOME || CHECKOUT;
  if (!path || !existsSync(join(path, 'android/gradlew')) || !existsSync(join(path, 'packages/page/dist/index.js')))
    throw Error('Set MOKSHA_HOME to the workspace and run npm run build:local there.');
  return resolve(path);
};
export async function isNative(directory) {
  try { await access(resolve(directory, 'moksha.json')); return true; }
  catch (error) { if (error.code === 'ENOENT') return false; throw error; }
}

export async function createNative(directory, options) {
  const { target, origin = 'https://example.com', name = 'Reading room', id = 'example.reader.' + target } = options;
  if (!native.includes(target) || (options.language && options.language !== target)) throw Error('Use kotlin or java with --mode embedded');
  if (!/^[a-z][a-z0-9_.-]{2,99}$/.test(id) || !name.trim() || name.length > 80 || /[<>&@?%\\'"\x00-\x1f]/.test(name))
    throw Error('Choose a lowercase applet ID and a plain display name');
  const url = new URL(origin);
  if (url.origin !== origin || url.protocol !== 'https:') throw Error('Use an HTTPS origin without a path');
  const dir = await emptyDirectory(directory);
  const app = {
    appletId: id, revision: '1', target, entry: 'MainActivity', origins: [origin],
    contexts: [{ id: 'main', startUrl: url.href, lazy: false }], routes: ['home', 'notes'],
    pageModule: 'reader.js', capabilities: ['storage', 'services', 'files', 'media'],
    feeds: { entries: { context: 'main', fields: { title: 'string' } } },
    commands: { select: { context: 'main', actionClass: 'once', accountReader: 'principal', evidenceReader: 'receipt' } },
    services: ['summary'], classification: 'memory',
  };
  async function template(source, destination = source) {
    const path = join(dir, destination);
    await mkdir(dirname(path), { recursive: true });
    const content = await readFile(join(templates, source), 'utf8');
    await writeFile(path, content.replaceAll('__TARGET__', target).replaceAll('__LABEL__', () => name)
      .replaceAll('__APP__', 'app.moksha.a' + hash(id).slice(0, 20))
      .replaceAll('__TARGET_IS_KOTLIN__', String(target === 'kotlin'))
      .replaceAll('__COMPOSE__', target === 'kotlin' ? 'alias(libs.plugins.compose)' : '')
      .replaceAll('__FOUNDATION__', target === 'kotlin' ? 'implementation(libs.compose.foundation)' : ''));
  }
  await writeFile(join(dir, 'moksha.json'), JSON.stringify(app, null, 2) + '\n');
  await writeFile(join(dir, '.gitignore'), '.gradle/\n.kotlin/\nbuild/\nlocal.properties\n');
  for (const file of ['build.gradle.kts', 'settings.gradle.kts', 'gradle.properties', 'page.ts']) await template(file);
  await template('AndroidManifest.xml', 'src/main/AndroidManifest.xml');
  const activity = 'MainActivity.' + (target === 'kotlin' ? 'kt' : 'java');
  await template(activity, 'src/main/java/applet/' + activity);
  return { directory: dir, target, appletId: id, mode: 'embedded' };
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
  const packed = await build({ entryPoints: [join(dir, 'page.ts')], nodePaths: [join(root(), 'node_modules')],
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
  return { appletId: app.appletId, target: app.target, configHash, moduleHash };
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

export async function buildNative(directory) {
  const dir = resolve(directory);
  const result = await prepareNative(dir);
  const build = spawnSync(join(root(), 'android/gradlew'), ['-p', dir, '--max-workers=2', 'assembleDeveloper', 'lintDeveloper'],
    { env: { ...process.env, MOKSHA_HOME: root() }, stdio: ['ignore', 2, 2] });
  if (build.error) throw build.error;
  if (build.status !== 0) throw Error('Android applet build failed');
  const output = join(dir, 'build/outputs/apk/developer');
  const metadata = JSON.parse(await readFile(join(output, 'output-metadata.json'), 'utf8'));
  if (!metadata.applicationId.endsWith('.dev') || metadata.elements.length !== 1) throw Error('Unexpected developer variant');
  return { ...result, applicationId: metadata.applicationId, apk: join(output, metadata.elements[0].outputFile) };
}
