// Assemble the public packages from the same allowlisted archives used by local consumers.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { cpSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { contentHash } from '../../cli/moksha/src/artifacts.mjs';

const root = resolve(import.meta.dirname, '../..');
const local = join(root, 'target/local');
const read = file => JSON.parse(readFileSync(file, 'utf8'));
const { version } = read(join(root, 'package.json'));
const inputs = read(join(local, 'manifest.json'));
const sha = path => createHash('sha256').update(readFileSync(path)).digest('hex');
const release = join(root, 'target/release');
mkdirSync(release, {recursive: true});
const out = mkdtempSync(join(release, 'npm-'));
const manifest = { version, commit: execFileSync('git', ['rev-parse', 'HEAD'], {cwd: root, encoding: 'utf8'}).trim(), packages: [] };
const sdk = '@nirvanacp/moksha';
// npm create moksha-app runs the package with this unscoped name.
const creator = 'create-moksha-app';
const repository = { type: 'git', url: 'git+https://github.com/nirvanacp/moksha.git' };

async function unpack(name) {
  const input = inputs.packages.find(p => p.name.split('/').at(-1) === name);
  const file = join(local, (name === creator ? '' : 'moksha-') + name + '-' + version + '.tgz');
  if (input?.version !== version || input.sha256 !== sha(file) || input.contentHash !== await contentHash(root, name))
    throw Error('Rebuild local package ' + name);
  const target = join(out, name);
  mkdirSync(target);
  execFileSync('tar', ['-xzf', file, '--strip-components=1', '-C', target]);
  return target;
}

function pack(cwd, pkg, description) {
  const metadata = { ...pkg, version, description, repository, license: 'MIT',
    publishConfig: { access: 'public' }, engines: { node: '>=24.15.0' } };
  writeFileSync(join(cwd, 'package.json'), JSON.stringify(metadata, null, 2) + '\n');
  for (const name of readdirSync(cwd, {recursive: true})) {
    if (!/\.(mjs|js|ts|tsx|json|md)$/.test(name)) continue;
    const file = join(cwd, name);
    const source = readFileSync(file, 'utf8');
    const text = source.replaceAll('@moksha/', sdk + '/');
    if (text !== source) writeFileSync(file, text);
  }
  const [item] = JSON.parse(execFileSync('npm', ['pack', '--json', '--ignore-scripts', '--workspaces=false',
    '--pack-destination', out], {cwd, encoding: 'utf8'}));
  for (const {path} of item.files) {
    if (/(^|\/)(node_modules|\.env|\.git|\.developer)(\/|$)|\.(jks|keystore|pem|apk|aab)$/.test(path))
      throw Error('Unexpected distribution input: ' + path);
  }
  manifest.packages.push({name: item.name, file: item.filename, sha256: sha(join(out, item.filename)),
    dependencies: pkg.dependencies ?? {}});
}

const dir = join(out, 'moksha');
mkdirSync(dir);
const exports = { '.': './core/index.js', './package.json': './package.json' };
for (const name of ['contracts', 'core', 'page', 'react']) {
  const source = await unpack(name);
  const pkg = read(join(source, 'package.json'));
  cpSync(join(source, 'dist'), join(dir, name), {recursive: true});
  for (const [key, value] of Object.entries(pkg.exports)) {
    if (key === './package.json') continue;
    exports['./' + name + key.slice(1)] = value.replace('./dist/', './' + name + '/');
  }
}
const rn = await unpack('react-native');
const bindings = read(join(rn, 'package.json'));
for (const folder of ['android', 'src']) cpSync(join(rn, folder), join(dir, folder), {recursive: true});
cpSync(join(rn, 'LICENSE'), join(dir, 'LICENSE'));
exports['./react-native'] = { types: './src/index.ts', 'react-native': './src/index.ts', default: './src/index.ts' };
writeFileSync(join(dir, 'README.md'), '# Moksha\n\nUse @nirvanacp/moksha/page for page adapters, /core for messaging, /contracts for shared types, /react for hooks and /react-native for Android bindings. Install @nirvanacp/cli to create a project.\n');
pack(dir, {name: sdk, type: 'module', exports, codegenConfig: bindings.codegenConfig,
  peerDependencies: bindings.peerDependencies, peerDependenciesMeta: {react: {optional: true}, 'react-native': {optional: true}}},
  'Moksha page adapters, messaging, contracts and React Native bindings');

const cli = await unpack('cli');
const {bin, dependencies, files} = read(join(cli, 'package.json'));
delete dependencies['@moksha/contracts'];
dependencies[sdk] = version;
for (const path of ['android/gradlew', 'android/gradle/wrapper', 'android/gradle/libs.versions.toml'])
  cpSync(join(root, path), join(cli, path), {recursive: true});
cpSync(join(root, 'android/gradle/licenses'), join(cli, 'licenses/gradle'), {recursive: true});
cpSync(join(local, 'native/sdk/flutter'), join(cli, 'sdk/applet/flutter'), {recursive: true});
writeFileSync(join(cli, 'README.md'), '# Moksha CLI\n\nRun moksha doctor and moksha --help. Android builds need JDK 17 and the Android SDK. Use MOKSHA_RUNTIME_APK for Lite development builds.\n');
pack(cli, {name: '@nirvanacp/cli', type: 'module', bin, dependencies, files: [...files, 'licenses/gradle', 'android', 'sdk/applet/flutter']},
  'Create and build Moksha applets and Go servelets');
const create = await unpack(creator);
const starter = read(join(create, 'package.json'));
for (const name of readdirSync(join(create, 'src'))) {
  const file = join(create, 'src', name);
  writeFileSync(file, readFileSync(file, 'utf8').replaceAll('@moksha/cli', '@nirvanacp/cli'));
}
pack(create, {name: creator, type: 'module', bin: starter.bin, dependencies: {'@nirvanacp/cli': version}, files: starter.files},
  'Create an Android app with its own screen on top of a website');
writeFileSync(join(out, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
console.log(out);
