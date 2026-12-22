import { readdir } from 'node:fs/promises';
import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
// The tools ship as plain JavaScript, so the type check does not see them: node --check each file.
const tools = fileURLToPath(new URL('./tools/', import.meta.url));
const files = (await readdir(tools, { recursive: true })).filter(name => name.endsWith('.mjs'));
for (const name of [...files.map(name => path.join(tools, name)), fileURLToPath(new URL('./build.mjs', import.meta.url))]) {
  const result = spawnSync(process.execPath, ['--check', name], { stdio: 'inherit' });
  if (result.error || result.status !== 0) throw new Error(`Syntax check failed: ${name}`);
}
