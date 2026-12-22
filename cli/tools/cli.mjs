#!/usr/bin/env node
import { readFileSync } from 'node:fs';
import { DISTRIBUTION } from './checkout.mjs';
import { globalFlags } from './args.mjs';

const { version } = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8'));
const NOUNS = { applet: './applet/cli.mjs', servelet: './servelet/cli.mjs' };

const help = `moksha ${version}
  moksha applet <command>     create, check and build applets
  moksha servelet <command>   create, build, check and run servelets
  moksha report <zip>         inspect local applet diagnostics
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
 } else if (noun === 'report' && !flags.help && !rest.includes('--help')) {
  const paths = rest.filter(arg => arg !== '--json');
  if (paths.length !== 1) usage('Provide one report ZIP', 'report');
  else try {
    const { readReport } = await import('./report.mjs');
    const result = readReport(paths[0]);
    if (json) console.log(JSON.stringify({ ok: true, command: 'report', result }));
    else {
      const point = e => [e.ms + 'ms', e.layer, e.stage, e.code, e.duration == null ? '' : e.duration + 'ms'].filter(Boolean).join(' ');
      console.log(result.events + ' events · ' + result.missing + ' missing · ' + result.dropped + ' dropped');
      if (result.interrupted) console.log('Recording interrupted');
      for (const group of result.groups) {
        console.log('Operation ' + group.op + (group.parent ? ' under ' + group.parent : ''));
        group.events.forEach(e => console.log('  ' + point(e)));
      }
      for (const op of result.incomplete) console.log('Missing parent or reply for operation ' + op);
      for (const key of ['slow', 'errors', 'uncertain']) {
        for (const event of result[key]) console.log(key + ' · ' + point(event));
      }
    }
  } catch {
    console.error(json ? JSON.stringify({ ok: false, command: 'report', error: { code: 'INVALID_REPORT' } }) :
      'Cannot read this diagnostic report.');
    process.exitCode = 1;
  }
} else if (noun === 'doctor') {
  try {
    const { localArtifacts } = await import('./artifacts.mjs');
    if (DISTRIBUTION) {
      const sdk = JSON.parse(readFileSync(new URL(import.meta.resolve('@nirvanacp/moksha/package.json')), 'utf8'));
      if (sdk.version !== version) throw Error('Install the matching Moksha SDK');
    } else await localArtifacts(version, true);
    console.log(JSON.stringify({ ok: true, version, node: process.versions.node, targets: (await import('./applet/kit.mjs')).targets.filter(name => name !== 'servelet') }));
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
