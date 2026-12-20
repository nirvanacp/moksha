import { readFile, mkdir, writeFile } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import path from 'node:path';
import { CHECKOUT } from './checkout.mjs';

export async function localArtifacts(version, react) {
  const home = process.env.MOKSHA_HOME || CHECKOUT;
  const hint = 'Set MOKSHA_HOME to the workspace and run npm run build:local there.';
  if (!home || !path.isAbsolute(home)) throw new Error(hint);
  const dir = path.join(home, 'target/local');
  const index = JSON.parse(await readFile(path.join(dir, 'manifest.json'), 'utf8').catch(() => { throw new Error(hint); }));
  const files = new Map();
  for (const target of ['contracts', 'web', 'page', 'cli', ...(react ? ['react'] : [])]) {
    const name = '@moksha/' + target;
    const item = index.packages.find(p => p.name === name);
    const file = 'moksha-' + target + '-' + version + '.tgz';
    if (index.version !== version || item?.version !== version || item.file !== file) throw new Error(hint);
    const data = await readFile(path.join(dir, file)).catch(() => { throw new Error(hint); });
    if (createHash('sha256').update(data).digest('hex') !== item.sha256) throw new Error('Artifact mismatch. ' + hint);
    files.set(name, { file, data });
  }
  return {
    dependencies: Object.fromEntries([...files].map(([name, item]) => [name, 'file:.moksha/' + item.file])),
    async stage(output) {
      const dest = path.join(output, '.moksha');
      await mkdir(dest);
      for (const {file, data} of files.values()) await writeFile(path.join(dest, file), data, {flag: 'wx'});
    },
  };
}
