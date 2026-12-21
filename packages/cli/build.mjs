import { execFileSync } from 'node:child_process';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root = fileURLToPath(new URL('../../', import.meta.url));
const require = createRequire(import.meta.url);
export const SDK_OPTIONS = {
  absWorkingDir: root, bundle: true, format: 'esm', platform: 'browser', target: 'es2022',
  entryPoints: ['@moksha/web', '@moksha/page', '@moksha/react', '@moksha/web/router', '@moksha/web/data', '@moksha/web/gestures'],
  external: ['react', 'react-dom/client', 'react/jsx-runtime'], outdir: 'target/browser-check',
};

export function buildPackage() {
  const compiler = path.join(path.dirname(require.resolve('typescript/package.json')), 'lib/tsc.js');
  for (const project of ['contracts', 'packages/core', 'packages/web', 'packages/page', 'packages/react']) {
    execFileSync(process.execPath, [compiler, '-p', project], { cwd: root, stdio: 'inherit' });
  }
}
if (process.argv[1] === fileURLToPath(import.meta.url)) buildPackage();
