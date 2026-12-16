// Prepares a clone of the Moksha repository for development: checks out the hacklet/ submodule at
// its pin, makes git keep submodules in step on checkout and pull, creates the untracked applets/
// folder, installs the framework's dependencies and links the branch name hooks. Run once per clone,
// and again in a new worktree:
//   npm run setup
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync } from 'node:fs';
import path from 'node:path';
import { readWorkspace, root } from './workspace.mjs';

function run(command, args, cwd = root) {
  console.log(`$ ${[command, ...args].join(' ')}${cwd === root ? '' : `   (in ${path.relative(root, cwd)})`}`);
  const result = spawnSync(command, args, { cwd, stdio: 'inherit', shell: false });
  if (result.error || result.status !== 0) throw new Error(`${command} ${args.join(' ')} failed in ${cwd}`);
}

try {
  run('git', ['submodule', 'update', '--init', '--recursive']);
  run('git', ['config', 'submodule.recurse', 'true']);
  const { hackletDirectory, appletsDirectory } = readWorkspace();
  if (!existsSync(appletsDirectory)) mkdirSync(appletsDirectory, { recursive: true });
  run('npm', ['ci'], hackletDirectory);
  run('sh', [path.join(root, 'tools/git-hooks/install.sh')]);
  console.log(`\nReady. Clone applet repositories into ${appletsDirectory} as <owner>/<repository> (see applets/README.md), then npm run setup again to link their hooks.`);
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
