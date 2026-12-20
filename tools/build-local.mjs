import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root = fileURLToPath(new URL('../', import.meta.url));
const output = path.join(root, 'target/local');
mkdirSync(output, { recursive: true });
const packages = [];
const version = JSON.parse(readFileSync(path.join(root, 'package.json'))).version;
const sha = data => createHash('sha256').update(data).digest('hex');
for (const directory of ['contracts', 'packages/web', 'packages/page', 'packages/react', 'packages/cli']) {
  const cwd = path.join(root, directory);
  const [pkg] = JSON.parse(execFileSync('npm', ['pack', '--json', '--ignore-scripts', '--workspaces=false',
    '--pack-destination', output], { cwd, encoding: 'utf8' }));
  if (pkg.version !== version) throw new Error('Version mismatch in ' + directory);
  const content = createHash('sha256');
  for (const file of pkg.files.sort((a,b) => a.path.localeCompare(b.path))) {
    content.update(JSON.stringify([file.path, sha(readFileSync(path.join(cwd, file.path)))]));
  }
  packages.push({ name: pkg.name, version, target: directory, abi: 'js', file: pkg.filename,
    sha256: sha(readFileSync(path.join(output, pkg.filename))), contentHash: content.digest('hex') });
}
writeFileSync(path.join(output, 'manifest.json'), JSON.stringify({ version, packages }, null, 2) + '\n');
console.log('Local artifacts: ' + packages.map(pkg => pkg.name).join(', '));
