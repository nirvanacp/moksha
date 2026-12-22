// Check the published graph consumed by external builds, including runtime-only edges.
import { androidSource } from '../../packages/cli/tools/artifacts.mjs';
import { readFileSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { execFileSync } from 'node:child_process';

const root = resolve(import.meta.dirname, '../..');
const { version } = JSON.parse(readFileSync(join(root, 'package.json'), 'utf8'));
const group = 'computer.nirvana.moksha';
const wire = readFileSync(join(root, 'runtime/android/ipc/src/main/kotlin/computer/nirvana/moksha/ipc/Wire.kt'), 'utf8');
const cli = readFileSync(join(root, 'packages/cli/tools/applet/native.mjs'), 'utf8');
const required = wire.match(/val required = setOf\(([^)]+)\)/)?.[1];
const advertised = cli.match(/requiredFeatures: lite \? \[([^\]]+)\]/)?.[1];
if (!required || !advertised || required !== advertised.replaceAll("'", '"'))
  throw Error('Lite build metadata must match the required Binder features');
const modules = new Set(['sdk-kotlin', 'sdk-java', 'client', 'runtime-api']);
for (const name of modules) {
  const artifact = join(root, 'target/local/android/computer/nirvana/moksha', name, version, name + '-' + version);
  const metadata = JSON.parse(readFileSync(artifact + '.module', 'utf8'));
  if (!metadata.variants.some(v => v.attributes['org.gradle.usage'] === 'java-runtime'))
    throw Error('Missing runtime publication for ' + name);
  for (const variant of metadata.variants) {
    for (const dep of variant.dependencies ?? []) {
      if (dep.group === group && (!modules.has(dep.module) || dep.version.requires !== version))
        throw Error(name + ' depends on ' + dep.module + ' outside the neutral SDK graph');
    }
  }
  const entries = execFileSync('unzip', ['-Z1', artifact + '.aar'], { encoding: 'utf8' });
  if (/^jni\/|\.so$/m.test(entries)) throw Error('Native code in ' + name);
  const source = join(root, androidSource(name), 'src/main');
  for (const path of readdirSync(source, { recursive: true })) {
    if (!/\.(kt|java)$/.test(path)) continue;
    if (/\b(Embedded[A-Z]\w*|RendererBridge|NativeBridge|System\.loadLibrary)\b/.test(readFileSync(join(source, path), 'utf8')))
      throw Error('Implementation reference in ' + name + '/' + path);
  }
}
for (const folder of ['packages/cli/templates/native', 'factory/examples', 'sdk/applet/flutter/android/src/main',
  'sdk/applet/react-native/android/src/main']) {
  const base = join(root, folder);
  for (const path of readdirSync(base, { recursive: true })) {
    if (!/\.(kt|java|gradle|kts)$/.test(path)) continue;
    const text = readFileSync(join(base, path), 'utf8');
    if (/\b(Embedded[A-Z]\w*|RendererBridge|NativeBridge|System\.loadLibrary)\b/.test(text) ||
        text.split('\n').some(line => line.includes('moksha:provider-') && !/^\s*add\("(?:standalone|lite)RuntimeOnly",/.test(line)))
      throw Error('Implementation reference in ' + folder + '/' + path);
  }
}
console.log('Verified provider-neutral SDKs, templates and toolkit bindings');
