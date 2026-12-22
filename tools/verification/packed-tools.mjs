import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { localArtifacts } from '../../packages/cli/tools/artifacts.mjs';

export async function installPackedTools(dir) {
  const home = resolve(import.meta.dirname, '../..');
  const version = JSON.parse(readFileSync(join(home, 'package.json'), 'utf8')).version;
  const artifacts = await localArtifacts(version, false);
  await artifacts.stage(dir);
  writeFileSync(join(dir, 'package.json'), JSON.stringify({ private: true, dependencies: artifacts.dependencies }));

  // A fresh consumer has no lockfile or registry metadata for third-party tools.
  execFileSync('npm', ['install', '--prefer-offline', '--ignore-scripts', '--no-audit', '--no-fund',
    '--package-lock=true'], { cwd: dir, stdio: 'inherit' });
  const { packages } = JSON.parse(readFileSync(join(dir, 'package-lock.json'), 'utf8'));
  const expected = new Set();
  for (const [name, source] of Object.entries(artifacts.dependencies)) {
    expected.add('node_modules/' + name);
    if (packages['node_modules/' + name]?.resolved !== source)
      throw Error('Expected local artifact for ' + name);
  }
  for (const path of Object.keys(packages)) {
    if (path.includes('node_modules/@moksha/') && !expected.has(path))
      throw Error('Unexpected Moksha package at ' + path);
  }
}
