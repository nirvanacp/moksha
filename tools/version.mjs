// The Moksha version, kept in one place per build system: versionName and versionCode in
// android/app/build.gradle.kts, the [workspace.package] version of the crates in Cargo.toml and
// Cargo.lock, npm workspaces, their lock and web SDK metadata. app-release.yml releases versionName from main as
// the tag v<versionName>; main is the source of truth, and only a merge to main releases.
//
//   npm run app:version                      shows every version and whether they agree
//   npm run app:version -- check             checks Android, crates, SDKs and lockfiles
//   npm run app:version -- check --base <ref>
//                                        also checks a pull request into main against <ref>: when it
//                                        changes versionName, the tag v<versionName> must not exist
//                                        yet and versionCode must be higher than at <ref>
//   npm run app:version -- set <x.y.z>       for the developer: sets versionName, the crate versions and
//                                        workspace packages and lockfiles to <x.y.z> and raises versionCode by one
//
// Agents do not run set unless the user asks for that version: see Versions in AGENTS.md.
import { spawnSync } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const GRADLE = 'android/app/build.gradle.kts';
const CARGO = 'Cargo.toml';
const LOCK = 'Cargo.lock';
const PACKAGE = 'package.json';
const WORKSPACES = ['', 'contracts', 'packages/core', 'packages/web', 'packages/page', 'packages/cli', 'packages/react', 'packages/react-native', 'applets/example.com'];
const FLUTTER = 'flutter/moksha/pubspec.yaml';
const WEB_VERSION = 'packages/web/src/version.ts';
const NPM_LOCK = 'package-lock.json';
const manifest = dir => path.join(dir, PACKAGE);

function align(pkg, dir, version) {
  if (dir !== 'applets/example.com') pkg.version = version;
  for (const field of ['dependencies', 'devDependencies', 'peerDependencies', 'optionalDependencies']) {
    for (const key of Object.keys(pkg[field] ?? {})) {
      if (key.startsWith('@moksha/')) pkg[field][key] = version;
    }
  }
  return pkg;
}

const VERSION_NAME = /^(\s*versionName = ")([^"]*)(")$/m;
const VERSION_CODE = /^(\s*versionCode = )(\d+)$/m;
const CRATES_VERSION = /^(\[workspace\.package\][^[]*?\nversion = ")([^"]*)(")/m;
const SEMVER = /^\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?$/;

const read = file => readFileSync(path.join(root, file), 'utf8');
const write = (file, text) => writeFileSync(path.join(root, file), text);

function git(...args) {
  const result = spawnSync('git', ['-C', root, ...args], { encoding: 'utf8' });
  if (result.error) throw result.error;
  return result;
}

function match(text, pattern, file, what) {
  const found = pattern.exec(text);
  if (!found) fail(`Cannot read ${what} from ${file}.`);
  return found[2];
}

// The workspace members, read from Cargo.toml: their versions come from [workspace.package].
function members() {
  const list = /^members\s*=\s*\[([^\]]*)\]/m.exec(read(CARGO));
  if (!list) fail(`Cannot read the workspace members from ${CARGO}.`);
  return [...list[1].matchAll(/"([^"]+)"/g)].map(([, dir]) => {
    const manifest = read(path.join(dir, 'Cargo.toml'));
    return /^name\s*=\s*"([^"]+)"/m.exec(manifest)[1];
  });
}

// Each member's entry in Cargo.lock: a workspace member has no source line.
function lockVersions(lock) {
  const versions = {};
  for (const block of lock.split('\n[[package]]\n')) {
    const name = /^name = "([^"]+)"$/m.exec(block)?.[1];
    if (name && !/^source = /m.test(block)) versions[name] = /^version = "([^"]+)"$/m.exec(block)?.[1];
  }
  return versions;
}

function versions(at) {
  const file = at ? name => git('show', `${at}:${name}`).stdout : read;
  const gradle = file(GRADLE);
  return {
    name: match(gradle, VERSION_NAME, GRADLE, 'versionName'),
    code: Number(match(gradle, VERSION_CODE, GRADLE, 'versionCode')),
    ...(at ? {} : {
      crates: match(read(CARGO), CRATES_VERSION, CARGO, 'the [workspace.package] version'),
      lock: lockVersions(read(LOCK)),
      package: JSON.parse(read(PACKAGE)).version,
    }),
  };
}

function fail(message) {
  console.error(message);
  process.exit(1);
}

function problems(current) {
  const found = [];
  const lock = JSON.parse(read(NPM_LOCK));
  if (lock.version !== current.name) found.push('Unexpected npm lock version.');
  for (const dir of WORKSPACES) {
    const pkg = JSON.parse(read(manifest(dir)));
    const locked = lock.packages[dir];
    if (!locked || locked.version !== pkg.version) found.push(manifest(dir) + ' is out of sync with the lockfile.');
    for (const value of [pkg, locked].filter(Boolean)) {
      if (JSON.stringify(value) !== JSON.stringify(align(structuredClone(value), dir, current.name))) {
        found.push(manifest(dir) + ' or its locked dependencies differ from Android.');
      }
    }
  }
  if (!read(FLUTTER).split(/\r?\n/).includes('version: ' + current.name)) found.push('Flutter SDK version differs from Android.');
  if (!read(WEB_VERSION).includes('VERSION: string = "' + current.name + '"')) found.push('Web SDK version differs from Android.');
  if (!SEMVER.test(current.name)) found.push(`versionName ${current.name} is not x.y.z or x.y.z-suffix.`);
  if (current.crates !== current.name) found.push(`The crate version ${current.crates} in ${CARGO} differs from versionName ${current.name}.`);
  for (const crate of members()) {
    if (current.lock[crate] !== current.crates) found.push(`${LOCK} has ${crate} ${current.lock[crate] ?? '(missing)'}, not ${current.crates}; run cargo build to update it.`);
  }
  return found;
}

function tagExists(tag) {
  const result = git('ls-remote', '--tags', 'origin', `refs/tags/${tag}`);
  if (result.status !== 0) fail(`Cannot list the tags of origin: ${result.stderr.trim()}`);
  return result.stdout.trim() !== '';
}

function show() {
  const current = versions();
  console.log(`versionName  ${current.name}   (${GRADLE}; released as the tag v${current.name})`);
  console.log(`versionCode  ${current.code}`);
  console.log(`crates       ${current.crates}   (${CARGO} [workspace.package])`);
  console.log(`package.json ${current.package}`);
  const found = problems(current);
  for (const problem of found) console.log(`! ${problem}`);
  if (current.package !== current.name) console.log(`note: package.json ${current.package} differs from versionName; set aligns it.`);
  return found;
}

function check(base) {
  const current = versions();
  const found = problems(current);
  if (base) {
    const before = versions(base);
    if (before.name === current.name) {
      console.log(`versionName stays ${current.name}: merging releases nothing.`);
    } else {
      if (tagExists(`v${current.name}`)) found.push(`The tag v${current.name} exists already: raise versionName to a version that is not released.`);
      if (current.code <= before.code) found.push(`versionCode ${current.code} must be higher than ${before.code} at ${base}.`);
      if (!found.length) console.log(`Merging releases v${current.name} (versionCode ${current.code}), up from ${before.name}.`);
    }
  }
  if (found.length) fail(found.join('\n'));
  console.log(`Versions agree: ${current.name}.`);
}

function set(next) {
  if (!SEMVER.test(next ?? '')) fail('Usage: npm run app:version -- set <x.y.z>');
  const npm = JSON.parse(read(NPM_LOCK));
  npm.version = next;
  const outputs = new Map();
  for (const dir of WORKSPACES) {
    const file = manifest(dir);
    outputs.set(file, JSON.stringify(align(JSON.parse(read(file)), dir, next), null, 2) + '\n');
    align(npm.packages[dir], dir, next);
  }
  outputs.set(NPM_LOCK, JSON.stringify(npm, null, 2) + '\n');
  outputs.set(FLUTTER, read(FLUTTER).replace(/^version: .+$/m, 'version: ' + next));
  outputs.set(WEB_VERSION, read(WEB_VERSION).replace(/VERSION: string = "[^"]+"/, 'VERSION: string = "' + next + '"'));
  const gradle = read(GRADLE);
  const code = Number(match(gradle, VERSION_CODE, GRADLE, 'versionCode')) + 1;
  write(GRADLE, gradle.replace(VERSION_NAME, `$1${next}$3`).replace(VERSION_CODE, `$1${code}`));
  write(CARGO, read(CARGO).replace(CRATES_VERSION, `$1${next}$3`));
  let lock = read(LOCK);
  for (const crate of members()) {
    lock = lock.replace(new RegExp(`(\\nname = "${crate}"\\nversion = ")[^"]*(")`), `$1${next}$2`);
  }
  write(LOCK, lock);
  for (const [file, content] of outputs) write(file, content);
  console.log(`Set ${next} (versionCode ${code}). Commit it on a branch; merging it into main releases v${next}.`);
  show();
}

const [command = 'show', ...rest] = process.argv.slice(2);
if (command === 'show') process.exit(show().length ? 1 : 0);
else if (command === 'check') {
  const at = rest.indexOf('--base');
  check(at >= 0 ? rest[at + 1] : undefined);
} else if (command === 'set') set(rest[0]);
else fail(`Unknown command ${command}. Use show, check [--base <ref>] or set <x.y.z>.`);
