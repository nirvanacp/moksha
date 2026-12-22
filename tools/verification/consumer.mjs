import { execFileSync } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { installPackedTools } from './packed-tools.mjs';

const home = resolve(import.meta.dirname, '../..');
const dir = mkdtempSync(join(tmpdir(), 'moksha-check-'));
try {
  await installPackedTools(dir);
  const run = (cmd, args, env) => execFileSync(cmd, args, { cwd: dir, env, stdio: 'inherit' });
  const local = { ...process.env, MOKSHA_HOME: home, npm_config_offline: 'true', GOPROXY: 'off' };
  const cli = join(dir, 'node_modules/@moksha/cli/bin/moksha.mjs');
  for (const target of ['java', 'kotlin']) {
    run(process.execPath, [cli, 'applet', 'create', target, '--mode', 'embedded', '--target', target], local);
    run(process.execPath, [cli, 'applet', 'prepare', target], local);
  }
  for (const name of ['linked', 'packed']) {
    const env = { ...local };
    if (name === 'packed') delete env.MOKSHA_HOME;
    run(process.execPath, [cli, 'servelet', 'create', name], env);
    run(process.execPath, [cli, 'servelet', 'check', name], env);
  }
} finally {
  rmSync(dir, { recursive: true, force: true });
}
