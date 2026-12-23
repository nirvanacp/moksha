import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/** The `name` of the Moksha repository's root package.json, which is private and never published. */
const REPOSITORY_NAME = 'moksha';

/**
 * The root of the Moksha repository checkout these tools run from, or null when they run from an
 * installed package. Two folders above the package is a checkout only when the tools are not under
 * node_modules and its package.json is the repository's own, so a project that installs this CLI
 * (for example from a workspace folder of its own) is never taken for the checkout.
 */
function findCheckout() {
  const root = fileURLToPath(new URL('../../../', import.meta.url));
  if (fileURLToPath(import.meta.url).split(path.sep).includes('node_modules')) return null;
  try { return JSON.parse(readFileSync(path.join(root, 'package.json'), 'utf8')).name === REPOSITORY_NAME ? root : null; }
  catch { return null; }
}

export const CHECKOUT = findCheckout();

// Local tarballs still verify workspace hashes. Only the registry CLI carries build tools.
export const DISTRIBUTION = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')).name === '@nirvanacp/cli';
