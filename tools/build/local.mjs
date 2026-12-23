import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { cpSync, mkdtempSync, rmSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { contentHash } from '../../cli/moksha/src/artifacts.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
execFileSync(process.execPath, ['tools/codegen/generate.mjs', '--check'], { cwd: root, stdio: 'inherit' });
const output = path.join(root, 'target/local');
mkdirSync(output, { recursive: true });
// Retire any SDK archive left by a pre-migration local build.
rmSync(path.join(output, 'moksha-web-' + JSON.parse(readFileSync(path.join(root, 'package.json'))).version + '.tgz'), { force: true });
// Keep the generated native SDK independent of the platform checkout.
const native = path.join(output, 'native');
rmSync(native, { recursive: true, force: true });
for (const item of ['android/gradle/libs.versions.toml', 'sdk/flutter/pubspec.yaml', 'sdk/flutter/lib',
  'sdk/flutter/android/build.gradle', 'sdk/flutter/android/src/main']) {
  cpSync(path.join(root, item), path.join(native, item), { recursive: true });
}
const { api } = await import('../../cli/moksha/src/applet/kit.mjs');
const packages = [];
const version = JSON.parse(readFileSync(path.join(root, 'package.json'))).version;
const sha = data => createHash('sha256').update(data).digest('hex');
for (const directory of ['contracts/typescript', 'sdk/core', 'sdk/page', 'sdk/react', 'sdk/react-native', 'cli/moksha', 'cli/create-moksha-app']) {
  const source = path.join(root, directory);
  const cli = directory === 'cli/moksha';
  const cwd = cli ? mkdtempSync(path.join(output, 'cli-')) : source;
  let pkg;
  try {
    if (cli) {
      for (const file of ['package.json', 'LICENSE', 'bin', 'src', 'templates']) {
        cpSync(path.join(source, file), path.join(cwd, file), { recursive: true });
      }
      writeFileSync(path.join(cwd, 'src/applet/reference.json'), JSON.stringify(api().targets));
      cpSync(path.join(root, 'sdk/servelet/go'), path.join(cwd, 'sdk/servelet/go'), { recursive: true });
    }
    [pkg] = JSON.parse(execFileSync('npm', ['pack', '--json', '--ignore-scripts', '--workspaces=false',
      '--pack-destination', output], { cwd, encoding: 'utf8' }));
  } finally {
    if (cli) rmSync(cwd, { recursive: true, force: true });
  }
  if (pkg.version !== version) throw new Error('Version mismatch in ' + directory);
  packages.push({ name: pkg.name, version, target: directory, abi: 'js', file: pkg.filename,
    sha256: sha(readFileSync(path.join(output, pkg.filename))), contentHash: await contentHash(root, pkg.name.split('/').at(-1)) });
}
writeFileSync(path.join(output, 'manifest.json'), JSON.stringify({ version, packages }, null, 2) + '\n');
console.log('Local artifacts: ' + packages.map(pkg => pkg.name).join(', '));
