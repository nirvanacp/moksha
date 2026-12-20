import { mkdir, cp, readdir, writeFile, lstat } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { COMPAT } from '@moksha/contracts';
import { toolError as creatorError } from './manifest.mjs';
import { TOOLS_VERSION } from './compat.mjs';
import { CHECKOUT } from '../checkout.mjs';

/** `kit.json`: the `hacklet` version the kit comes from, with the SDK and the tools, and the contract numbers they build against. */
export const VERSIONS = Object.freeze({ sdk: TOOLS_VERSION, format: 1, compat: COMPAT });
export async function emptyDirectory(directory) {
  const target = path.resolve(directory);
  try {
    const info = await lstat(target);
    if (!info.isDirectory() || info.isSymbolicLink() || (await readdir(target)).length) throw creatorError('TARGET_NOT_EMPTY', 'Choose a new or empty ordinary directory');
  } catch (error) { if (error.code !== 'ENOENT') throw error; await mkdir(target, { recursive: true }); }
  return target;
}
export async function exportKit() {
  throw creatorError('NOT_IMPLEMENTED', 'Factory export is unavailable in this build');
}
