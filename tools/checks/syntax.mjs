import { readdir } from 'node:fs/promises';
import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
// The tools ship as plain JavaScript, so the type check does not see them: node --check each file.
const files = [fileURLToPath(new URL('../build/javascript.mjs', import.meta.url))];
for (const folder of ['../../cli/moksha/src/', '../../cli/create-moksha-app/bin/', '../../cli/create-moksha-app/src/']) {
  const directory = fileURLToPath(new URL(folder, import.meta.url));
  for (const name of await readdir(directory, { recursive: true })) if (name.endsWith('.mjs')) files.push(path.join(directory, name));
}
for (const name of files) {
  const result = spawnSync(process.execPath, ['--check', name], { stdio: 'inherit' });
  if (result.error || result.status !== 0) throw new Error(`Syntax check failed: ${name}`);
}
