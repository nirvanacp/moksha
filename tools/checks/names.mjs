// Fails when a tracked or untracked (not ignored) file names the app's former names or the company outside the few places
// that must: the GitHub organization (nirvanacp), the applets organization (nirvana-applets), the
// website (nirvana.computer) and the app ID computer.nirvana.moksha in its path and JNI spellings
// (computer/nirvana/moksha, computer_nirvana_moksha), the copyright holder in LICENSE files and the welcome credit, and
// the legacy release-record key genesisCommit, which published records keep. This file names them
// and is not searched. The retired framework's name, hacklet, may appear only in files that say so in their path: a legacy
// file or folder, the archive, the attribution and the frozen reference build.
import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const PATTERN = 'genesis|nirvana|hacklet';
// Allowed spellings, removed from each line before it is checked again.
const ALLOWED = [/nirvanacp/gi, /nirvana-applets/gi, /nirvana\.computer/gi, /computer[./_]nirvana[./_]moksha/gi, /\bgenesisCommit\b/g];
// Allowed only in these files.
const ALLOWED_IN = [
  [/(^|\/)legacy(\/|\.(kt|rs|ts)$)/, /hacklet/gi],
  [/^docs\/(archive|attribution)\//, /hacklet/gi],
  [/^tools\/verification\/reference(\/|\.md$)/, /hacklet/gi],
  // The applet search skips the kit copies of retired builders. The fixture holds one.
  [/^tools\/workspace\.mjs$/, /'hacklet'/g],
  [/^tests\/fixtures\/layouts\.json$/, /hacklet/g],
  [/^docs\/attribution\/framework-MIT\.txt$/, /Nirvana Computers/g],
  [/(^|\/)LICENSE$/, /Nirvana Computers/g],
  [/^apps\/moksha\/src\/main\/res\/values\/strings\.xml$/, /Nirvana Computers/g],
];
// Dated history records name what was true on their date and never change.
const HISTORY = [/(^|\/)\.changelog\//];
// The framework repository's former name, let in the nirvanacp organization, now hacklet. The npm
// scope of the old packages, @nirvanacp/let among them, stays. Besides the history above, published
// records, legacy files, lockfiles and dated specs may name the former repository.
const FORMER_REPOSITORY = /(?<![@\w])nirvanacp\/let(?![\w-])/;
const FORMER_REPOSITORY_HISTORY = [...HISTORY, /(^|\/)published\//, /(^|\/)legacy\//, /(^|\/)package-lock\.json$/, /(^|\/)\.specs\/(?!current\.md$)/];

// Older clones can still set submodule.recurse, which git grep --untracked refuses.
const result = spawnSync('git', ['-C', root, '-c', 'submodule.recurse=false', 'grep', '--untracked', '-n', '-I', '-i', '-E', PATTERN, '--', '.', ':(exclude)tools/checks/names.mjs'], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
if (result.error || result.status > 1) {
  console.error(`git grep failed: ${result.error?.message ?? result.stderr}`);
  process.exit(2);
}
const found = [];
for (const line of result.stdout.split('\n').filter(Boolean)) {
  const match = /^(.*?):(\d+):(.*)$/.exec(line);
  if (!match) continue;
  const [, file, number, text] = match;
  if (FORMER_REPOSITORY.test(text) && !FORMER_REPOSITORY_HISTORY.some(pattern => pattern.test(file))) {
    found.push(`${file}:${number}: ${text.trim()}`);
    continue;
  }
  if (HISTORY.some(pattern => pattern.test(file))) continue;
  let rest = text;
  for (const pattern of ALLOWED) rest = rest.replace(pattern, '');
  for (const [where, pattern] of ALLOWED_IN) if (where.test(file)) rest = rest.replace(pattern, '');
  if (new RegExp(PATTERN, 'i').test(rest)) found.push(`${file}:${number}: ${text.trim()}`);
}
if (found.length > 0) {
  console.error(`These lines use a name this repository no longer uses:\n${found.join('\n')}`);
  process.exit(1);
}
console.log('Names check passed.');
