import { execFileSync } from 'node:child_process';
import { mkdirSync } from 'node:fs';
import { readWorkspace, root } from './workspace.mjs';

mkdirSync(readWorkspace().appletsDirectory, { recursive: true });
for (const [command, ...args] of [['npm', 'ci'], ['npm', 'run', 'build:local'], ['sh', 'tools/git-hooks/install.sh']]) {
  execFileSync(command, args, { cwd: root, stdio: 'inherit' });
}
