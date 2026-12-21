import { mkdtemp, rm, readFile, writeFile } from 'node:fs/promises';
import { execFileSync } from 'node:child_process';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { createApplet, buildApplet, installApplet } from '../../packages/cli/tools/applet/index.mjs';

export async function prepare(options) {
  const scratch = await mkdtemp(join(tmpdir(), 'hosted-consumer-'));
  try {
    for (const template of ['vanilla', 'react']) {
      const dir = join(scratch, template);
      await createApplet(dir, {
        origin: 'https://example.com', name: 'Factory ' + template, id: 'factory-' + template,
        template, language: 'javascript',
      });
      // Exercise the generated DOM reader with one controlled, same-origin
      // destination. No interaction with external links or third-party text.
      const adapter = join(dir, 'src/page/links.js');
      const source = await readFile(adapter, 'utf8');
      const marker = 'function readLinks(doc) {';
      if (!source.includes(marker)) throw Error('Generated link reader changed');
      await writeFile(adapter, source.replace(marker, marker + `
        const link = doc.createElement('a');
        link.textContent = new URL(doc.URL).searchParams.has('detail') ? 'Detail loaded' : 'Open detail';
        link.href = 'https://example.com/?detail=1';
        const fixture = doc.createElement('section');
        fixture.append(link);
        doc = fixture;`));
      execFileSync('npm', ['install', '--no-audit', '--no-fund'], { cwd: dir });
      await buildApplet(dir);
      const result = await installApplet(dir, options);
      if (result.status !== 'current') throw Error('Hosted consumer did not activate');
    }
  } finally {
    await rm(scratch, { recursive: true, force: true });
  }
}
