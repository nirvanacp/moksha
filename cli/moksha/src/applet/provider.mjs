import { spawnSync } from 'node:child_process';

const descriptor = 'META-INF/services/computer.nirvana.moksha.runtime.RuntimeProvider';
const providers = {
  embedded: 'computer.nirvana.moksha.runtime.EmbeddedProvider',
  shared: 'computer.nirvana.moksha.runtime.SharedProvider',
};

export function validateProvider(contents, runtime = 'embedded') {
  const entries = contents.split(/\r?\n/).map(line => line.split('#', 1)[0].trim()).filter(Boolean);
  if (!Object.hasOwn(providers, runtime) || entries.length !== 1 || entries[0] !== providers[runtime])
    throw Error('Expected exactly one ' + runtime + ' runtime provider. Check runtimeOnly in the app Gradle dependencies.');
}

function inspect(args) {
  const result = spawnSync('unzip', args, { encoding: 'utf8', maxBuffer: args[0] === '-p' ? 4096 : 8388608 });
  if (result.error) throw Error('Could not inspect the APK provider with unzip: ' + result.error.message);
  if (result.status !== 0) throw Error('Cannot read the runtime provider from the APK. Check the runtimeOnly dependency.');
  return result.stdout;
}

const trust = 'assets/moksha-runtime.txt';
export const namesMoksha = apk => inspect(['-Z1', apk]).split(/\r?\n/).includes(trust);

export function checkProvider(apk, runtime = 'embedded', policy) {
  validateProvider(inspect(['-p', apk, descriptor]), runtime);
  const lite = runtime === 'shared';
  const names = inspect(['-Z1', apk]).split(/\r?\n/);
  const libs = names.filter(name => /\/libmoksha_(?:host|local)\.so$/.test(name));
  const required = ['arm64-v8a', 'x86_64'].map(abi => 'lib/' + abi + (lite ? '/libmoksha_local.so' : '/libmoksha_host.so'));
  if (libs.length !== required.length || required.some(name => !libs.includes(name)))
    throw Error('Unexpected native libraries for ' + runtime);
  if (!names.includes('assets/moksha-webview/net.js')) throw Error('Missing page bridge in APK');
  if (names.some(name => name === 'assets/omni.ja' || name.startsWith('assets/moksha-gecko/') || name.endsWith('/libxul.so')))
    throw Error('GeckoView comes from the installed Moksha. Remove it from the applet.');
  // A Standalone applet that names no Moksha still runs in WebView. A release that was given one must name it.
  const trusts = names.filter(name => name === trust).length;
  if (lite ? trusts !== 1 : trusts > 1) throw Error('Unexpected runtime trust configuration');
  if (!trusts && policy?.startsWith('release\n'))
    throw Error('The release does not package its Moksha certificate. Copy the asset source sets from a fresh starter.');
  if (trusts && (!policy || inspect(['-p', apk, trust]) !== policy))
    throw Error('Moksha certificate or channel differs from build inputs');
  const libraries = inspect(['-l', apk, ...required]).split(/\r?\n/);
  return Object.fromEntries(required.map(path => {
    const line = libraries.find(row => row.trimEnd().endsWith(' ' + path));
    const bytes = Number(line?.trim().split(/\s+/)[0]);
    if (!Number.isSafeInteger(bytes) || bytes <= 0) throw Error('Cannot measure ' + path);
    return [path.split('/')[1], bytes];
  }));
}

// Catch literal configuration errors in generated projects. Plugins and catalogs
// can supply dependencies too, so the packaged descriptor remains authoritative.
export function validateProviderScope(source) {
  const code = source.replace(/\/\*[\s\S]*?\*\/|\/\/[^\n]*/g, ' ');
  const dependencies = code.matchAll(/\b\w*(?:implementation|api|compileOnly)\s*\(?\s*['"]([^'"]+)['"]/gi);
  const added = code.matchAll(/\badd\s*\(\s*['"]\w*(?:implementation|api|compileOnly)['"]\s*,\s*['"]([^'"]+)['"]/gi);
  for (const [, coordinate] of [...dependencies, ...added]) {
    if (coordinate.startsWith('computer.nirvana.moksha:provider-'))
      throw Error('Declare the runtime provider with runtimeOnly to keep it off the compile classpath.');
  }
}

// Use Gradle's resolved graph on distribution checks. The declaration scan
// alone cannot detect a transitive provider brought in by another SDK.
export function checkGraph(graph, mode, scope) {
  if (/\bFAILED\b/.test(graph)) throw Error('Unresolved Android dependency');
  const found = new Set(graph.split('computer.nirvana.moksha:provider-').slice(1)
    .map(item => item.split(':', 1)[0]));
  if (scope === 'compile' ? found.size !== 0 :
      found.size !== 1 || !found.has(mode === 'shared' ? 'shared' : 'embedded')) {
    throw Error('Unexpected provider in ' + mode + ' ' + scope + ' classpath');
  }
}

// Build-tools 36 numbers signers. Version 37 prefixes each signing scheme.
export function developerCertificate(output) {
  const digests = new Set([...output.matchAll(
    /^(?:Signer #\d+|V\d+(?:\.\d+)? Signer:) certificate SHA-256 digest: ([0-9a-f]{64})\r?$/gm
  )].map(match => match[1]));
  if (digests.size !== 1) throw Error('Expected one verified APK signing certificate');
  return [...digests][0];
}
