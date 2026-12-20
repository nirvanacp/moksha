import { mkdtemp, rm } from 'node:fs/promises';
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
      execFileSync('npm', ['install', '--no-audit', '--no-fund'], { cwd: dir });
      await buildApplet(dir);
      const result = await installApplet(dir, options);
      if (result.status !== 'current') throw Error('Hosted consumer did not activate');
    }
  } finally {
    await rm(scratch, { recursive: true, force: true });
  }
}
