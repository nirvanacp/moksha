/**
 * Splits off the global flags that come before a command: `--json`, `-h`/`--help` and
 * `-v`/`--version`. `unknown` is the first other flag there, which the caller refuses. `rest`
 * starts with the command.
 */
export function globalFlags(args) {
  const flags = { json: false, help: false, version: false, unknown: undefined };
  let i = 0;
  for (; i < args.length && args[i].startsWith('-'); i++) {
    const arg = args[i];
    if (arg === '--json') flags.json = true;
    else if (arg === '-h' || arg === '--help') flags.help = true;
    else if (arg === '-v' || arg === '--version') flags.version = true;
    else { flags.unknown = arg; break; }
  }
  return { flags, rest: args.slice(i) };
}

/** Runs a noun's `main` with its help, `--json` output and exit codes; shared by `moksha applet` and `moksha servelet`. */
export async function runNoun(args, help, main, { warnings = false } = {}) {
  const { flags, rest } = globalFlags(args);
  const json = flags.json || rest.includes('--json');
  if (flags.unknown || flags.version) {
    const message = `Unknown option ${flags.unknown ?? (args.find(arg => arg === '-v' || arg === '--version'))}\n${help}`;
    if (json) console.log(JSON.stringify({ ok: false, command: null, error: { code: 'USAGE', message } }));
    else console.error(message);
    process.exitCode = 2;
  } else if (flags.help || rest.length === 0 || rest[0] === 'help' || rest.includes('--help') || rest.includes('-h')) {
    console.log(json ? JSON.stringify({ ok: true, command: 'help', result: { help } }) : help);
  } else {
    try {
      const [command, result] = await main(flags.json && !rest.includes('--json') ? [...rest, '--json'] : rest);
      if (warnings && !json) for (const warning of result.warnings ?? []) console.error(`warning: ${warning}`);
      console.log(json ? JSON.stringify({ ok: true, command, result }) : `${command} passed\n${JSON.stringify(result, null, 2)}`);
    } catch (error) {
      if (json) console.log(JSON.stringify({ ok: false, command: rest[0], error: { code: error.code ?? 'FAILURE', message: error.message } }));
      else console.error(error.code && error.code !== 'USAGE' ? `${error.code}: ${error.message}` : error.message);
      process.exitCode = error.code === 'USAGE' ? 2 : 1;
    }
  }
}
