// Checks and builds applets/example.com, the reference applet, against the framework submodule:
// installs this checkout's hacklet package into the applet, writes the guidance kit into its
// hacklet/ folder (ignored there, as the kit comes from the framework), then runs the applet check
// and build. The build goes to applets/example.com/dist, also ignored.
//   npm run check:example
import { spawnSync } from 'node:child_process';
import { rmSync } from 'node:fs';
import path from 'node:path';
import { checkLayout, ensureFramework, root } from './workspace.mjs';

const example = path.join(root, 'applets', 'example.com');

function hacklet(hackletDirectory, args) {
  console.log(`$ hacklet ${args.join(' ')}`);
  const result = spawnSync(process.execPath, [path.join(hackletDirectory, 'packages/hacklet/tools/cli.mjs'), ...args], { cwd: example, stdio: 'inherit', shell: false });
  if (result.error || result.status !== 0) throw new Error(`hacklet ${args.join(' ')} failed in ${example}`);
}

try {
  const { hackletDirectory } = checkLayout({ requireApplets: false });
  await ensureFramework(example);
  // The kit is written fresh on every run; export refuses a folder that holds the last one.
  rmSync(path.join(example, 'hacklet'), { recursive: true, force: true });
  hacklet(hackletDirectory, ['applet', 'kit', 'export', '--out', 'hacklet']);
  hacklet(hackletDirectory, ['applet', 'check', '.']);
  hacklet(hackletDirectory, ['applet', 'build', '.']);
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
