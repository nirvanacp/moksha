import { runNoun } from '../args.mjs';
import { buildNative, createNative, isNative, prepareNative } from './native.mjs';
import { exportKit, verifyKit, api } from './kit.mjs';

class UsageError extends Error { constructor(message) { super(message); this.code = 'USAGE'; } }

const FLAGS = ['json', 'release'];
function parse(args, permitted) {
  const positional = [], options = {};
  for (let i = 0; i < args.length; i++) {
    if (!args[i].startsWith('--')) { positional.push(args[i]); continue; }
    const name = args[i].slice(2);
    if (!permitted.includes(name) || Object.hasOwn(options, name)) throw new UsageError(`Unknown or duplicate option --${name}`);
    if (FLAGS.includes(name)) options[name] = true;
    else if (!args[i + 1] || args[i + 1].startsWith('--')) throw new UsageError(`Missing --${name} value`);
    else options[name] = args[++i];
  }
  return { positional, options };
}

const help = [
  'moksha applet kit export --out <empty-directory> [--target <stack>|servelet] (default kotlin)',
  'moksha applet kit verify <directory> [--target <stack>|servelet]',
  'moksha applet kit api [--target <stack>] --json',
  'moksha applet create <directory> --target kotlin|java|flutter|react-native --mode embedded [--template reader|starter] [--runtime embedded|shared] [--origin <https://host>] [--id <id>] [--name <name>]',
  'moksha applet prepare <directory>     generate embedded Android assets and bindings',
  'moksha applet check <directory>',
  'moksha applet build <directory> [--runtime embedded|shared|all] [--release]',
  'Use --json for structured output.',
].join('\n');

async function main(args) {
  const [command, action] = args;
  const one = (positional, what) => {
    if (positional.length !== 1) throw new UsageError(`Expected one ${what}`);
    return positional[0];
  };
  switch (command) {
    case 'create': {
      const { positional, options } = parse(args.slice(1), ['json', 'origin', 'id', 'name', 'target', 'mode', 'template', 'runtime']);
      if (options.mode !== 'embedded') throw new UsageError('Hosted UI is retired. Use --mode embedded with kotlin, java, flutter or react-native.');
      return ['create', await createNative(one(positional, 'target directory'), options)];
    }
    case 'prepare':
    case 'check':
    case 'build': {
      const flags = command === 'build' ? ['json', 'runtime', 'release'] : ['json'];
      const { positional, options } = parse(args.slice(1), flags);
      const dir = one(positional, 'applet directory');
      if (!await isNative(dir)) throw new UsageError('Expected moksha.json. Hosted applet.json projects are no longer supported.');
      return [command, command === 'build' ? await buildNative(dir, options) : await prepareNative(dir, command === 'prepare')];
    }
    case 'dev':
    case 'service':
    case 'applets':
      throw new UsageError('Hosted bundles are retired. Use applet build and install the resulting Android APK.');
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
    default:
      throw new UsageError(command ? `Unknown command ${command}` : help);
  }
}

/** Runs `moksha <noun> <args>`; the top-level `moksha` command calls it with the arguments after the noun. */
export async function run(args) {
  await runNoun(args, help, main, { warnings: true });
}
