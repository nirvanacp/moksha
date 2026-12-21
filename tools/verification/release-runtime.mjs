import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { developerCertificate } from '../../packages/cli/tools/applet/provider.mjs';

const [runtime, manager] = process.argv.slice(2);
const sdk = process.env.ANDROID_HOME;
if (!sdk || !runtime || !manager) throw Error('Set ANDROID_HOME and supply the Runtime and manager APKs');
const manifest = (apk, field) => execFileSync(join(sdk, 'cmdline-tools/latest/bin/apkanalyzer'),
  ['manifest', field, apk], { encoding: 'utf8' }).trim();
const certificate = apk => developerCertificate(execFileSync(join(sdk, 'build-tools/36.0.0/apksigner'),
  ['verify', '--print-certs', apk], { encoding: 'utf8' }));
const version = JSON.parse(readFileSync(new URL('../../package.json', import.meta.url))).version;
for (const [apk, id] of [[manager, 'computer.nirvana.moksha'], [runtime, 'computer.nirvana.moksha.runtime']]) {
  if (manifest(apk, 'application-id') !== id || manifest(apk, 'version-name') !== version ||
      manifest(apk, 'debuggable') !== 'false') throw Error('Unexpected release identity or debuggable build for ' + id);
}
if (manifest(runtime, 'version-code') !== manifest(manager, 'version-code')) throw Error('Release version codes differ');
if (certificate(runtime) !== certificate(manager)) throw Error('Unexpected Runtime signer');
console.log('Direct distribution Runtime and manager identities verified.');
