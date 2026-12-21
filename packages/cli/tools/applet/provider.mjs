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
  const result = spawnSync('unzip', args, { encoding: 'utf8', maxBuffer: args[0] === '-Z1' ? 8388608 : 4096 });
  if (result.error) throw Error('Could not inspect the APK provider with unzip: ' + result.error.message);
  if (result.status !== 0) throw Error('Cannot read the runtime provider from the APK. Check the runtimeOnly dependency.');
  return result.stdout;
}

export function checkProvider(apk, runtime = 'embedded', policy) {
  validateProvider(inspect(['-p', apk, descriptor]), runtime);
  const lite = runtime === 'shared';
  const names = inspect(['-Z1', apk]).split(/\r?\n/);
  const libs = names.filter(name => /\/libmoksha_(?:host|local)\.so$/.test(name));
  const required = ['arm64-v8a', 'x86_64'].map(abi => 'lib/' + abi + (lite ? '/libmoksha_local.so' : '/libmoksha_host.so'));
  if (libs.length !== required.length || required.some(name => !libs.includes(name)))
    throw Error('Unexpected native libraries for ' + runtime);
  const trust = 'assets/moksha-runtime.txt';
  if (names.filter(name => name === trust).length !== Number(lite))
    throw Error('Unexpected runtime trust configuration');
  if (lite && (!policy || inspect(['-p', apk, trust]) !== policy))
    throw Error('Lite certificate or runtime channel differs from build inputs');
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
