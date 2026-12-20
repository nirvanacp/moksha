#!/usr/bin/env node
import { readFileSync } from 'node:fs';
import { globalFlags } from './args.mjs';

const { version } = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8'));
const NOUNS = { applet: './applet/cli.mjs', servelet: './servelet/cli.mjs' };

const help = `moksha ${version}
  moksha applet <command>     create, check and build applets
  moksha servelet <command>   create, build, check and run servelets
  moksha doctor                verify the local workspace\n  moksha -v, --version
  moksha -h, --help
--json, before or after the command, prints one JSON object.
Run moksha applet --help or moksha servelet --help for the commands of each.`;

const { flags, rest: [noun, ...rest] } = globalFlags(process.argv.slice(2));
const json = flags.json || rest.includes('--json');
const usage = (message, command) => {
  console.error(json ? JSON.stringify({ ok: false, command, error: { code: 'USAGE', message: `${message}\n${help}` } }) : `${message}\n${help}`);
  process.exitCode = 2;
};
if (flags.unknown) {
  usage(`Unknown option ${flags.unknown}`, null);
} else if (flags.version || noun === 'version') {
  console.log(json ? JSON.stringify({ ok: true, command: 'version', result: { version } }) : version);
 } else if (noun === 'doctor') {
  try {
    const { localArtifacts } = await import('./artifacts.mjs');
    await localArtifacts(version, true);
    console.log(JSON.stringify({ ok: true, version, node: process.versions.node, targets: ['web', 'react-web', 'kotlin', 'java'] }));
  } catch (error) {
    console.error(JSON.stringify({ ok: false, error: { code: 'LOCAL_BUILD', message: error.message } }));
    process.exitCode = 1;
  }
} else if (Object.hasOwn(NOUNS, noun ?? '')) {
  const { run } = await import(NOUNS[noun]);
  // The global flags go to the noun, which reads them wherever they stand.
  await run([...(flags.help ? ['--help'] : []), ...rest, ...(flags.json && !rest.includes('--json') ? ['--json'] : [])]);
} else if (noun === undefined || noun === 'help' || flags.help) {
  console.log(json ? JSON.stringify({ ok: true, command: 'help', result: { help } }) : help);
} else {
  usage(`Unknown command ${noun}`, noun);
}
