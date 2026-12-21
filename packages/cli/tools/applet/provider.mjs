import { spawnSync } from 'node:child_process';

const descriptor = 'META-INF/services/computer.nirvana.moksha.runtime.RuntimeProvider';
const expected = 'computer.nirvana.moksha.runtime.EmbeddedProvider';

export function validateProvider(contents) {
  const entries = contents.split(/\r?\n/).map(line => line.split('#', 1)[0].trim()).filter(Boolean);
  if (entries.length !== 1 || entries[0] !== expected)
    throw Error('Expected exactly one embedded runtime provider. Check runtimeOnly in the app Gradle dependencies.');
}

export function checkProvider(apk) {
  const result = spawnSync('unzip', ['-p', apk, descriptor], { encoding: 'utf8', maxBuffer: 4096 });
  if (result.error) throw Error('Could not inspect the APK provider with unzip: ' + result.error.message);
  if (result.status !== 0) throw Error('Cannot read the runtime provider from the APK. Check the runtimeOnly dependency.');
  validateProvider(result.stdout);
}
