import { mkdir, readFile, writeFile, mkdtemp, rm } from 'node:fs/promises';
import { join } from 'node:path';
import { buildApplet, installApplet } from '../../packages/cli/tools/applet/index.mjs';

// Use the frozen extractor and read-only action with the current renderer.
// Keep generated applets under the workspace so the SDK resolves locally.
export async function prepare(root, options) {
  const dir = await mkdtemp(join(root, 'target/renderer-'));
  try {
    const fixture = path => readFile(new URL('./reference/' + path, import.meta.url), 'utf8');
    const manifest = JSON.parse(await fixture('applet.json'));
    manifest.schemaVersion = 7;
    manifest.feeds = { rows: { context: 'primary' } };
    await mkdir(join(dir, 'src'));
    await writeFile(join(dir, 'applet.json'), JSON.stringify(manifest));
    await writeFile(join(dir, 'src/page.ts'), (await fixture('src/page.ts')).replace('hacklet/sdk/page', '@moksha/page'));
    await writeFile(join(dir, 'src/main.ts'), await readFile(new URL(options.picker ? './picker-main.ts' : './candidate-main.ts', import.meta.url)));
    if (!options.picker && process.env.MOKSHA_MEASURE_WORK === '1') await (await import('./measure.mjs')).instrument(dir, true);
    await buildApplet(dir);
    const installed = await installApplet(dir, options);
    if (installed.status !== 'current') throw Error('Candidate import failed');
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
}
