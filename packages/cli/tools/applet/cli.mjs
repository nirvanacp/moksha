import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { runNoun } from '../args.mjs';
import { checkApplet } from './check.mjs';
import { buildApplet } from './build.mjs';
import { deviceStatus, installApplet } from './device.mjs';
import { importCookies } from './cookies.mjs';
import { manageService } from './services.mjs';
import { createApplet } from './create.mjs';
import { exportKit } from './kit.mjs';
import { publishApplet } from './publish.mjs';
import { listRepository, releaseApplet } from './release.mjs';
import { ciAssets, ciPlan, ciVerify } from './ci.mjs';

class UsageError extends Error { constructor(message) { super(message); this.code = 'USAGE'; } }

const FLAGS = ['json', 'local', 'debug', 'verify', 'dry-run', 'ci'];
function parse(args, permitted) {
  const positional = [], options = {};
  for (let i = 0; i < args.length; i++) {
    if (!args[i].startsWith('--')) { positional.push(args[i]); continue; }
    const name = args[i].slice(2);
    if (!permitted.includes(name) || (name !== 'servelets' && Object.hasOwn(options, name))) throw new UsageError(`Unknown or duplicate option --${name}`);
    if (FLAGS.includes(name)) options[name] = true;
    else if (!args[i + 1] || args[i + 1].startsWith('--')) throw new UsageError(`Missing --${name} value`);
    else if (name === 'servelets') (options.servelets ??= []).push(args[++i]);
    else options[name] = args[++i];
  }
  return { positional, options };
}

const help = [
  'moksha applet create <directory> --target web|react-web --mode hosted [--origin <https://host>] [--id <id>] [--name <name>] [--language javascript|typescript]',
  'moksha applet check <directory> [--servelets <directory>]',
  'moksha applet build <directory> [--out <directory>] [--debug] [--servelets <directory>]',
  'moksha applet dev install|status <directory> --device <serial> --application computer.nirvana.moksha.dev',
  'Use --json for structured output.',
].join('\n');

const DEVICE = ['device', 'adb', 'application'];

async function main(args) {
  const [command, action] = args;
  const one = (positional, what) => {
    if (positional.length !== 1) throw new UsageError(`Expected one ${what}`);
    return positional[0];
  };
  switch (command) {
    case 'create': {
      const { positional, options } = parse(args.slice(1), ['json', 'origin', 'id', 'name', 'target', 'mode', 'language']);
      if (options.mode !== 'hosted' || !['web', 'react-web'].includes(options.target)) {
        throw new UsageError('Available targets are web and react-web with --mode hosted');
      }
      options.origin ??= 'https://example.com';
      options.template = options.target === 'web' ? 'vanilla' : 'react';
      return ['create', await createApplet(one(positional, 'target directory'), options)];
    }
    case 'check': {
      const { positional, options } = parse(args.slice(1), ['json', 'servelets']);
      const { manifest, module, warnings, compat, local } = await checkApplet(one(positional, 'applet directory'), { servelets: options.servelets });
      const servelets = local.map(({ serviceId, serveletId, bytes, sha256, checks }) => ({ serviceId, serveletId, bytes, sha256, checks }));
      return ['check', { appletId: manifest.id, compat, module, servelets, warnings }];
    }
    case 'build': {
      const { positional, options } = parse(args.slice(1), ['json', 'out', 'debug', 'servelets']);
      return ['build', await buildApplet(one(positional, 'applet directory'), options.out, { debug: !!options.debug, servelets: options.servelets })];
    }
    case 'dev': {
      const { positional, options } = parse(args.slice(2), ['json', ...DEVICE, ...(action === 'cookies' ? ['port'] : [])]);
      if (action === 'install') return ['dev install', await installApplet(one(positional, 'directory'), options)];
      if (action === 'status') {
        const base = one(positional, 'directory');
        const { id } = JSON.parse(await readFile(path.resolve(base, 'applet.json'), 'utf8'));
        return ['dev status', deviceStatus(id, options)];
      }
      if (action === 'cookies') return ['dev cookies', await importCookies(one(positional, 'applet directory'), options)];
      throw new UsageError('Use dev install|status|cookies');
    }
    case 'service': {
      const { positional, options } = parse(args.slice(2), ['json', 'local', 'service-file', ...DEVICE]);
      if (!['start', 'status', 'stop', 'provision'].includes(action)) throw new UsageError('Use service start|status|stop|provision');
      if (!!options.local === !!options.device) throw new UsageError('Choose --local or --device <serial>');
      return [`service ${action}`, await manageService(action, one(positional, 'applet directory'), options)];
    }
    case 'kit': {
      const { positional, options } = parse(args.slice(2), ['json', 'out']);
      if (action !== 'export' || positional.length || !options.out) throw new UsageError('Use kit export --out <directory>');
      return ['kit export', await exportKit(options.out)];
    }
    case 'applets': {
      const { positional } = parse(args.slice(1), ['json']);
      if (positional.length > 1) throw new UsageError('applets takes at most one repository directory');
      return ['applets', await listRepository(positional[0] ?? '.')];
    }
    case 'publish': {
      const { positional, options } = parse(args.slice(1), ['json', 'verify', 'servelets']);
      return [options.verify ? 'publish --verify' : 'publish', await publishApplet(one(positional, 'applet directory'), { verify: !!options.verify, servelets: options.servelets })];
    }
    case 'release': {
      const { positional, options } = parse(args.slice(1), ['json', 'dry-run', 'servelets']);
      return [options['dry-run'] ? 'release --dry-run' : 'release', await releaseApplet(one(positional, 'applet directory'), { dryRun: !!options['dry-run'], servelets: options.servelets })];
    }
    case 'ci': {
      const required = {
        plan: [],
        verify: ['path'],
        assets: ['path', 'out', 'repository-id', 'repository', 'commit', 'tag', 'run'],
      };
      const optional = { plan: ['source', 'tag'], verify: ['source', 'servelets'], assets: ['source'] };
      if (!Object.hasOwn(required, action)) throw new UsageError('Use ci plan|verify|assets');
      const { positional, options } = parse(args.slice(2), ['json', ...required[action], ...optional[action]]);
      if (positional.length) throw new UsageError(`ci ${action} takes no positional arguments`);
      const missing = required[action].filter(name => !options[name]);
      if (missing.length) throw new UsageError(`ci ${action} needs ${missing.map(name => `--${name}`).join(', ')}`);
      const run = { plan: ciPlan, verify: ciVerify, assets: ciAssets }[action];
      return [`ci ${action}`, await run(options)];
    }
    default:
      throw new UsageError(command ? `Unknown command ${command}` : help);
  }
}

/** Runs `hacklet <noun> <args>`; the top-level `hacklet` command calls it with the arguments after the noun. */
export async function run(args) {
  await runNoun(args, help, main, { warnings: true });
}
