import { readFile } from 'node:fs/promises';

const own = JSON.parse(await readFile(new URL('../../package.json', import.meta.url), 'utf8'));
export const TOOLS_VERSION = own.version;
