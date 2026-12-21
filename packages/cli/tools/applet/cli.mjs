import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { runNoun } from '../args.mjs';
import { checkApplet } from './check.mjs';
import { buildApplet } from './build.mjs';
import { deviceStatus, installApplet } from './device.mjs';
import { importCookies } from './cookies.mjs';
import { manageService } from './services.mjs';
import { buildNative, createNative, isNative, prepareNative } from './native.mjs';
import { createApplet } from './create.mjs';
import { exportKit, verifyKit, api } from './kit.mjs';
import { listRepository } from './release.mjs';

class UsageError extends Error { constructor(message) { super(message); this.code = 'USAGE'; } }

const FLAGS = ['json', 'local', 'debug', 'release'];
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
  'moksha applet kit export --out <empty-directory> [--target <stack>|servelet] (default web)',
  'moksha applet kit verify <directory> [--target <stack>|servelet]',
  'moksha applet kit api [--target <stack>] --json',
  'moksha applet create <directory> --target web|react-web --mode hosted [--origin <https://host>] [--id <id>] [--name <name>] [--language javascript|typescript]',
  'moksha applet create <directory> --target kotlin|java|flutter|react-native --mode embedded [--origin <https://host>] [--id <id>] [--name <name>]',
  'moksha applet prepare <directory>     generate embedded Android assets and bindings',
  'moksha applet check <directory> [--servelets <directory>]',
  'moksha applet build <directory> [--runtime embedded|shared|all] [--release] [--out <directory>] [--debug] [--servelets <directory>]',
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
      if (options.mode === 'embedded') return ['create', await createNative(one(positional, 'target directory'), options)];
      if (options.mode !== 'hosted' || !['web', 'react-web'].includes(options.target)) {
        throw new UsageError('Available targets are web and react-web with --mode hosted');
      }
      options.origin ??= 'https://example.com';
      options.template = options.target === 'web' ? 'vanilla' : 'react';
      return ['create', await createApplet(one(positional, 'target directory'), options)];
    }
    case 'prepare': {
      const { positional } = parse(args.slice(1), ['json']);
      return ['prepare', await prepareNative(one(positional, 'applet directory'), true)];
    }
    case 'check': {
      const { positional, options } = parse(args.slice(1), ['json', 'servelets']);
      const dir = one(positional, 'applet directory');
      if (await isNative(dir)) return ['check', await prepareNative(dir)];
      const { manifest, module, warnings, compat, local } = await checkApplet(one(positional, 'applet directory'), { servelets: options.servelets });
      const servelets = local.map(({ serviceId, serveletId, bytes, sha256, checks }) => ({ serviceId, serveletId, bytes, sha256, checks }));
      return ['check', { appletId: manifest.id, compat, module, servelets, warnings }];
    }
    case 'build': {
      const { positional, options } = parse(args.slice(1), ['json', 'out', 'debug', 'servelets', 'runtime', 'release']);
      const dir = one(positional, 'applet directory');
      if (await isNative(dir)) {
        if (options.out || options.debug || options.servelets) throw new UsageError('Native builds use Gradle output directories. Select --runtime and optionally --release.');
        return ['build', await buildNative(dir, options)];
      }
      if (options.runtime || options.release) throw new UsageError('Runtime options require an Android applet');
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
      if (action === 'api') {
        const { positional, options } = parse(args.slice(2), ['json', 'target']);
        if (positional.length) throw new UsageError('Use kit api [--target <stack>]');
        return ['kit api', api(options.target)];
      }
      if (action === 'verify') {
        const { positional, options } = parse(args.slice(2), ['json', 'target']);
        return ['kit verify', await verifyKit(one(positional, 'kit directory'), options.target)];
      }
      const { positional, options } = parse(args.slice(2), ['json', 'out', 'target']);
      if (action !== 'export' || positional.length || !options.out) throw new UsageError('Use kit export --out <directory>');
      return ['kit export', await exportKit(options.out, options.target)];
    }
    case 'applets': {
      const { positional } = parse(args.slice(1), ['json']);
      if (positional.length > 1) throw new UsageError('applets takes at most one repository directory');
      return ['applets', await listRepository(positional[0] ?? '.')];
    }
    default:
      throw new UsageError(command ? `Unknown command ${command}` : help);
  }
}

/** Runs `moksha <noun> <args>`; the top-level `moksha` command calls it with the arguments after the noun. */
export async function run(args) {
  await runNoun(args, help, main, { warnings: true });
}
