import { spawnSync } from 'node:child_process';
import { appendFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, renameSync, rmSync } from 'node:fs';
import { basename, dirname, join, relative, resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { builds, checkDirectory, checkId, checkName, checkSite, cleanSite, defaults, idFrom, nameFrom, stacks } from './answers.mjs';
import { answered, Cancelled, cancelled, during, intro, openPrompts, outro, paint, section, warn } from './terminal.mjs';

const { version } = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8'));
const values = choices => choices.map(choice => choice.value).join('|');
const help = `Create an Android app with its own screen on top of a website.

Usage
  npm create moksha-app@latest
  npx create-moksha-app@latest [folder] [options]

It asks for anything you leave out. The first choice is the default.

Options
  --stack <${values(stacks)}>
  --build <${values(builds)}>
  --name <name>        The app's name on the phone
  --site <address>     The website the app reads (default ${defaults.site})
  --id <id>            The app's permanent ID (default: made from the folder name)
  --git                Commit the starter with MStack as a Git submodule
  --no-git             Skip app version control and clone MStack locally
  -y, --yes            Use the defaults instead of asking
  -h, --help           Show this help
  -v, --version        Show the version

With npm create, put -- before the options:
  npm create moksha-app@latest my-app -- --stack kotlin
`;

class UsageError extends Error {}

function read(args) {
  let parsed;
  try {
    parsed = parseArgs({ args, allowPositionals: true, allowNegative: true, tokens: true, options: {
      stack: { type: 'string' }, build: { type: 'string' }, name: { type: 'string' }, site: { type: 'string' },
      id: { type: 'string' }, git: { type: 'boolean' }, yes: { type: 'boolean', short: 'y' },
      help: { type: 'boolean', short: 'h' }, version: { type: 'boolean', short: 'v' },
    } });
  } catch (error) { throw new UsageError(error.message.split('\n')[0]); }
  const { values: given, positionals, tokens } = parsed;
  if (given.help || given.version) return given;
  const names = tokens.filter(token => token.kind === 'option').map(token => token.name);
  const twice = names.find((name, index) => names.indexOf(name) !== index);
  if (twice) throw new UsageError(`--${twice} is given twice.`);
  if (positionals.length > 1) throw new UsageError(`Expected one folder, got ${positionals.join(', ')}.`);
  const [directory] = positionals;
  const problems = [
    given.stack !== undefined && !stacks.some(stack => stack.value === given.stack) && `--stack must be one of ${stacks.map(stack => stack.value).join(', ')}.`,
    given.build !== undefined && !builds.some(build => build.value === given.build) && `--build must be ${builds.map(build => build.value).join(' or ')}.`,
    directory !== undefined && checkDirectory(directory),
    given.name !== undefined && prefix('--name', checkName(given.name)),
    given.site !== undefined && prefix('--site', checkSite(given.site)),
    given.id !== undefined && prefix('--id', checkId(given.id)),
  ].filter(Boolean);
  if (problems.length) throw new UsageError(problems.join('\n'));
  return { ...given, directory, site: given.site && cleanSite(given.site) };
}
const prefix = (option, problem) => problem && `${option}: ${problem}`;

const works = (command, args, options) => {
  const result = spawnSync(command, args, { encoding: 'utf8', timeout: 20000, ...options });
  return !result.error && result.status === 0 ? result.stdout + result.stderr : null;
};

/** False without git, and inside a repository, which already tracks the new folder. */
function canStartGit(directory) {
  let parent = resolve(directory);
  while (!existsSync(parent)) parent = dirname(parent);
  return works('git', ['--version']) !== null && works('git', ['rev-parse', '--is-inside-work-tree'], { cwd: parent }) === null;
}

/** Asks only what the options left open. */
async function ask(given) {
  const prompts = openPrompts();
  try {
    const directory = given.directory ?? await prompts.text({
      label: 'Where should we create your project?', initial: defaults.directory, check: checkDirectory });
    return {
      directory,
      name: given.name ?? await prompts.text({ label: 'What is your app called?', initial: nameFrom(directory), check: checkName }),
      site: given.site ?? await prompts.text({
        label: 'Which website is it built on?', initial: defaults.site, check: checkSite, clean: cleanSite }),
      stack: given.stack ?? await prompts.select({ label: 'Which stack do you want to use?', choices: stacks }),
      build: given.build ?? await prompts.select({ label: 'How should the app run?', choices: builds }),
      git: given.git ?? (canStartGit(directory) && await prompts.select({ label: 'Start a Git repository?', choices: [
        { value: true, title: 'Yes', hint: 'Commit the starter and pin MStack as a submodule' },
        { value: false, title: 'No', hint: 'Keep MStack as a local clone' },
      ] })),
    };
  } finally { prompts.close(); }
}

/** Lists what this computer still needs before the first build. */
function missing({ stack, build }) {
  const found = [];
  const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin/java') : 'java';
  const major = Number(/version "(\d+)/.exec(works(java, ['-version']) ?? '')?.[1] ?? 0);
  if (major < 17) found.push(['JDK 17', major ? `You have Java ${major}` : 'https://adoptium.net']);
  const android = process.env.ANDROID_HOME;
  if (!android || !existsSync(android)) found.push(['ANDROID_HOME', 'Install Android Studio, then set this to its SDK folder']);
  if (works('adb', ['version']) === null) found.push(['adb', 'Add the SDK\'s platform-tools folder to your PATH']);
  if (stack === 'flutter' && works('flutter', ['--version']) === null) found.push(['Flutter', 'https://docs.flutter.dev/get-started']);
  if (build === 'lite' && !existsSync(process.env.MOKSHA_RUNTIME_APK ?? ''))
    found.push(['MOKSHA_RUNTIME_APK', 'Set this to the path of a Moksha (Dev) APK']);
  return found;
}

const mstack = 'https://github.com/nirvanacp/mstack.git';

function setupGit(cwd, initialize) {
  // A caller running inside a Git hook can export pointers to a different repository.
  const env = { ...process.env, GIT_TERMINAL_PROMPT: '0' };
  for (const key of ['GIT_DIR', 'GIT_WORK_TREE', 'GIT_INDEX_FILE', 'GIT_COMMON_DIR', 'GIT_OBJECT_DIRECTORY',
    'GIT_ALTERNATE_OBJECT_DIRECTORIES', 'GIT_PREFIX']) delete env[key];
  const git = (...args) => works('git', args, { cwd, env }) !== null;
  const warnings = [];
  const tracked = initialize && git('init', '--quiet');
  if (initialize && !tracked) warnings.push('Git initialization failed. Install Git and run git init in the project.');
  if (!tracked) {
    appendFileSync(join(cwd, '.gitignore'), '/mstack/\n');
    if (!git('clone', '--depth', '1', mstack, 'mstack'))
      warnings.push(`MStack is missing. With Git and network access, run git clone ${mstack} mstack in the project.`);
    return warnings;
  }

  const staged = git('add', '--', '.');
  if (!git('submodule', 'add', mstack, 'mstack'))
    warnings.push(`MStack setup failed. Check network access and run git submodule add ${mstack} mstack in the project.`);
  if (!staged) warnings.push('Could not stage the starter. Review git status, then run git add . and git commit -m "Initial commit".');
  else if (!git('commit', '--quiet', '-m', 'Initial commit'))
    warnings.push('Initial commit failed. Check your Git identity and hooks, then run git commit -m "Initial commit" in the project.');
  return warnings;
}

async function create({ directory, name, site, stack, build, git, id }) {
  const target = resolve(directory);
  // Loaded here so that --help and the first question appear at once.
  const { createNative } = await import('@moksha/cli/tools/applet/native.mjs');
  const write = async folder => {
    await createNative(folder, { target: stack, name, id, origin: site, template: 'starter',
      runtime: builds.find(choice => choice.value === build).runtime });
    return setupGit(folder, git);
  };
  if (existsSync(target)) return write(target);
  // Another run may choose the same folder. Each writes its own copy, and only a finished one moves into
  // place, so a failure removes nothing but this run's files.
  mkdirSync(dirname(target), { recursive: true });
  const own = mkdtempSync(join(dirname(target), '.create-moksha-app-'));
  try {
    const copy = join(own, basename(target));
    const warnings = await write(copy);
    try { renameSync(copy, target); }
    catch (error) { throw new Error(checkDirectory(directory) ?? error.message); }
    return warnings;
  } finally { rmSync(own, { recursive: true, force: true }); }
}

async function main(args) {
  const given = read(args);
  if (given.help) { process.stdout.write(help); return; }
  if (given.version) { console.log(version); return; }

  const interactive = !given.yes && process.stdin.isTTY && process.stdout.isTTY;
  const base = { directory: given.directory ?? defaults.directory };
  const problem = !interactive && checkDirectory(base.directory);
  if (problem) throw new UsageError(problem);
  intro(`Create a Moksha app  ${paint('dim', 'v' + version)}`, 'An Android app with your own screen on top of a website.');
  const answers = interactive ? await ask(given) : {
    ...base, name: given.name ?? nameFrom(base.directory), site: given.site ?? defaults.site,
    stack: given.stack ?? defaults.stack, build: given.build ?? defaults.build,
    git: given.git ?? canStartGit(base.directory) };
  if (!interactive) {
    const title = (choices, value) => choices.find(choice => choice.value === value).title;
    answered(answers.name, [answers.site, title(stacks, answers.stack), title(builds, answers.build)].join(', '));
  }

  const warnings = await during(`Creating ${answers.name}`, () => create({ ...answers, id: given.id ?? idFrom(answers.directory) }));
  for (const warning of warnings) warn(warning);
  const folder = relative(process.cwd(), resolve(answers.directory));
  const needs = missing(answers);
  if (needs.length) section('Set these up before your first build', needs, true);
  section('Next steps', [
    ...folder ? [[`cd ${/^[\w./-]+$/.test(folder) ? folder : JSON.stringify(folder)}`, '']] : [],
    ['npm start', 'Build the app and open it on your connected device'],
    ['npm run build', 'Build the APK without a device'],
  ]);
  outro(`${answers.name} is ready.`, 'README.md says what to edit first.');
}

export async function run(args) {
  try { await main(args); }
  catch (error) {
    if (error instanceof Cancelled) { cancelled(); process.exitCode = 130; }
    else if (error instanceof UsageError) {
      console.error(`${error.message}\nRun npx create-moksha-app@latest --help to see every option.`);
      process.exitCode = 2;
    } else {
      console.error(`\nCould not create the project. ${error.message}`);
      process.exitCode = 1;
    }
  }
}
