#!/usr/bin/env node
// Loads the rest only after this check, so an old Node.js prints a sentence instead of a syntax error.
const [major, minor] = process.versions.node.split('.').map(Number);
if (major > 24 || (major === 24 && minor >= 15)) {
  import('../src/main.mjs').then(({ run }) => run(process.argv.slice(2)));
} else {
  console.error('create-moksha-app needs Node.js 24.15 or later. You have ' + process.versions.node + '.');
  console.error('Install a newer version from https://nodejs.org, then run the command again.');
  process.exitCode = 1;
}
