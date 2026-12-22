import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { cpSync, mkdtempSync, rmSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { contentHash } from '../packages/cli/tools/artifacts.mjs';

const root = fileURLToPath(new URL('../', import.meta.url));
execFileSync(process.execPath, ['tools/codegen/generate.mjs', '--check'], { cwd: root, stdio: 'inherit' });
const output = path.join(root, 'target/local');
mkdirSync(output, { recursive: true });
// Retire any SDK archive left by a pre-migration local build.
rmSync(path.join(output, 'moksha-web-' + JSON.parse(readFileSync(path.join(root, 'package.json'))).version + '.tgz'), { force: true });
// Keep the generated native SDK independent of the platform checkout.
const native = path.join(output, 'native');
rmSync(native, { recursive: true, force: true });
for (const item of ['android/gradle/libs.versions.toml', 'sdk/applet/flutter/pubspec.yaml', 'sdk/applet/flutter/lib',
  'sdk/applet/flutter/android/build.gradle', 'sdk/applet/flutter/android/src/main']) {
  cpSync(path.join(root, item), path.join(native, item), { recursive: true });
}
const { api, contents, targets } = await import('../packages/cli/tools/applet/kit.mjs');
const packages = [];
const version = JSON.parse(readFileSync(path.join(root, 'package.json'))).version;
const sha = data => createHash('sha256').update(data).digest('hex');
for (const directory of ['contracts/typescript', 'sdk/applet/shared/core', 'sdk/applet/page', 'sdk/applet/shared/react', 'sdk/applet/react-native', 'packages/cli']) {
  const source = path.join(root, directory);
  const cli = directory === 'packages/cli';
  const cwd = cli ? mkdtempSync(path.join(output, 'cli-')) : source;
  let pkg;
  try {
    if (cli) {
      for (const file of ['package.json', 'LICENSE', 'bin', 'tools', 'templates']) {
        cpSync(path.join(source, file), path.join(cwd, file), { recursive: true });
      }
      writeFileSync(path.join(cwd, 'tools/applet/reference.json'), JSON.stringify(api().targets));
      cpSync(path.join(root, 'sdk/servelet/go'), path.join(cwd, 'sdk/servelet/go'), { recursive: true });
      for (const target of targets) {
        for (const [name, data] of await contents(target)) {
          if (name === 'kit.json') continue;
          const outputName = target === 'servelet' && name === 'AGENTS.md' ? 'service-entry.md' : name;
          const file = path.join(cwd, 'factory', outputName);
          mkdirSync(path.dirname(file), { recursive: true });
          writeFileSync(file, data);
        }
      }
      cpSync(path.join(root, 'factory/servelets/templates'), path.join(cwd, 'templates'), { recursive: true });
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
