import { readFile, mkdir, writeFile, readdir } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import path from 'node:path';
import { CHECKOUT } from './checkout.mjs';

// Hash build inputs separately from archive bytes so source edits invalidate local consumers.
export async function contentHash(home, target) {
  const hash = createHash('sha256');
  const dir = {
    contracts: 'contracts/typescript', cli: 'cli/moksha', core: 'sdk/core',
    page: 'sdk/page', react: 'sdk/react', 'react-native': 'sdk/react-native',
    'create-moksha-app': 'cli/create-moksha-app',
  }[target];
  async function add(file) {
    const data = await readFile(path.join(home, file));
    hash.update(JSON.stringify([file, data.length])).update(data);
  }
  async function tree(base) {
    for (const entry of (await readdir(path.join(home, base), { withFileTypes: true })).sort((a,b) => a.name < b.name ? -1 : 1)) {
      const file = base + '/' + entry.name;
      if (entry.isDirectory()) await tree(file);
      else if (entry.isFile()) await add(file);
    }
  }
  for (const file of ['package-lock.json', 'tsconfig.base.json', 'tools/build/local.mjs', dir + '/package.json', dir + '/LICENSE']) await add(file);
  if (target === 'cli') {
    for (const sub of ['contracts/typescript/src', 'sdk/core/src', 'sdk/page/src', 'sdk/react/src',
      'sdk/react-native/src', 'sdk/flutter/lib']) await tree(sub);
    for (const input of ['android/build.gradle.kts', 'android/settings.gradle.kts', 'android/gradle/libs.versions.toml',
      'runtime/android/api/consumer-rules.pro', 'runtime/android/session/consumer-rules.pro', 'runtime/android/providers/embedded/consumer-rules.pro'])
      await add(input);
    await add('runtime/android/providers/shared/consumer-rules.pro');
    await add('runtime/android/browser/engine/consumer-rules.pro');
    for (const sub of ['runtime/android/providers/common/src/main', 'runtime/android/bindings/host/src', 'runtime/android/bindings/local/src']) await tree(sub);
    for (const file of ['Cargo.lock', 'Cargo.toml', 'runtime/android/bindings/host/Cargo.toml', 'runtime/android/bindings/local/Cargo.toml', 'tools/build/android.mjs']) await add(file);
    for (const module of ['runtime-api', 'diagnostics', 'runtime', 'provider-embedded', 'provider-shared', 'runtime-ipc', 'browser', 'browser-engine', 'client', 'sdk-java', 'sdk-kotlin']) {
      const source = androidSource(module);
      await tree(source + '/src/main');
      await add(source + '/build.gradle.kts');
    }
    for (const sub of ['cli/moksha/bin', 'cli/moksha/src', 'cli/moksha/templates', 'sdk/servelet/go']) await tree(sub);
  } else if (target === 'react-native') {
    await tree(dir + '/src');
    await tree(dir + '/android/src/main');
    await add(dir + '/android/build.gradle');
  } else if (target === 'create-moksha-app') {
    for (const sub of ['bin', 'src']) await tree(dir + '/' + sub);
    await add(dir + '/README.md');
  } else {
    await add(dir + '/tsconfig.json');
    await add('tools/build/javascript.mjs');
    await tree(dir + '/src');
    if (target === 'contracts') await tree('contracts/schema');
  }
  return hash.digest('hex');
}

export async function localArtifacts(version, react, native = false) {
  const home = process.env.MOKSHA_HOME || CHECKOUT;
  const hint = 'Set MOKSHA_HOME to the workspace and run npm run build:local there.';
  if (!home || !path.isAbsolute(home)) throw new Error(hint);
  const dir = path.join(home, 'target/local');
  const index = JSON.parse(await readFile(path.join(dir, 'manifest.json'), 'utf8').catch(() => { throw new Error(hint); }));
  const files = new Map();
  for (const target of ['contracts', 'core', 'page', 'cli', ...(react || native ? ['react'] : []), ...(native ? ['react-native'] : [])]) {
    const name = '@moksha/' + target;
    const item = index.packages.find(p => p.name === name);
    const file = 'moksha-' + target + '-' + version + '.tgz';
    if (index.version !== version || item?.version !== version || item.file !== file) throw new Error(hint);
    const current = await contentHash(home, target).catch(() => { throw new Error(hint); });
    if (current !== item.contentHash) throw new Error('Stale ' + name + '. ' + hint);
    const data = await readFile(path.join(dir, file)).catch(() => { throw new Error(hint); });
    if (createHash('sha256').update(data).digest('hex') !== item.sha256) throw new Error('Artifact mismatch. ' + hint);
    files.set(name, { file, data });
  }
  return {
    dependencies: Object.fromEntries([...files].map(([name, item]) => [name, 'file:.moksha/' + item.file])),
    async stage(output) {
      const dest = path.join(output, '.moksha');
      await mkdir(dest);
      for (const {file, data} of files.values()) await writeFile(path.join(dest, file), data, {flag: 'wx'});
    },
  };
}

export function androidSource(module) {
  return {
    'runtime-api': 'runtime/android/api',
    'runtime': 'runtime/android/session',
    'browser': 'runtime/android/browser/webview',
    'browser-engine': 'runtime/android/browser/engine',
    'runtime-ipc': 'runtime/android/ipc',
    'client': 'runtime/android/client',
    'diagnostics': 'runtime/android/diagnostics',
    'provider-embedded': 'runtime/android/providers/embedded',
    'provider-shared': 'runtime/android/providers/shared',
    'sdk-java': 'sdk/java',
    'sdk-kotlin': 'sdk/kotlin',
  }[module];
}
