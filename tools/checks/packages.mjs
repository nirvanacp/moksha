import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkLayout, root } from '../workspace.mjs';

import { requireValue } from '../../cli/moksha/src/applet/manifest.mjs';
const COMPAT_SOURCE = 'contracts/typescript/src/compat.ts';

/** `COMPAT` as written in the framework's `contracts/typescript/src/compat.ts`. */
async function typescriptTable() {
  const source = await readFile(path.join(root, COMPAT_SOURCE), 'utf8');
  const body = source.match(/export const COMPAT = \{([^}]*)\}/)?.[1];
  requireValue(body, `The framework's ${COMPAT_SOURCE} must define COMPAT`);
  const table = {};
  for (const [, name, value] of body.matchAll(/^\s*([A-Za-z]+):\s*(\d+),/gm)) table[name] = Number(value);
  return table;
}

/** The constants of `pub mod compat` in `contracts/rust/src/generated.rs`, keyed in camelCase. */
async function rustTable() {
  const source = await readFile(path.join(root, 'contracts/rust/src/generated.rs'), 'utf8');
  const body = source.match(/pub mod compat \{([^}]*)\}/)?.[1];
  requireValue(body, 'contracts/rust/src/generated.rs must define pub mod compat');
  const table = {};
  for (const [, name, value] of body.matchAll(/pub const ([A-Z_]+): u32 = (\d+);/g)) {
    table[name.toLowerCase().replace(/_([a-z])/g, (_, c) => c.toUpperCase())] = Number(value);
  }
  return table;
}

/** Fails unless the TypeScript and Rust tables hold the same nine versions. Returns the TypeScript table. */
export async function checkCompatMirror() {
  const table = await typescriptTable();
  const rust = await rustTable();
  const names = [...new Set([...Object.keys(table), ...Object.keys(rust)])].sort();
  const differences = names.filter(name => table[name] !== rust[name])
    .map(name => `  ${name}: compat.ts ${table[name] ?? 'missing'}, contracts ${rust[name] ?? 'missing'}`);
  requireValue(differences.length === 0, `The compat tables differ:\n${differences.join('\n')}`);
  requireValue(names.length === 9, `Expected 9 compat versions, found ${names.length}: ${names.join(', ')}`);
  return table;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  checkLayout({ requireApplets: false });
  await checkCompatMirror();
  console.log('Workspace and compatibility tables agree.');
}
