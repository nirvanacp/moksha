// Run before npm install in CI. Only inspect guidance delivered by these checkouts.
import { existsSync, globSync, readFileSync } from 'node:fs';
import { basename, dirname, join, resolve } from 'node:path';

const read = file => readFileSync(file, 'utf8');
const files = new Set([
  'AGENTS.md', 'android/app/AGENTS.md', 'applets/example.com/AGENTS.md',
  'hacklet/AGENTS.md', 'hacklet/factory/applets/AGENTS.md', 'hacklet/factory/servelets/AGENTS.md',
  ...globSync('.agents/**/*.md'), ...globSync('hacklet/factory/**/*.md'),
]);
let failures = 0;
function fail(file, message) {
  console.error(`${file}: ${message}`);
  failures++;
}

const root = read('AGENTS.md');
const skillTable = root.split('## Skills\n')[1]?.split('\n## ')[0] ?? '';
const skills = new Set([...skillTable.matchAll(/^\| `([\w-]+)` \|/gm)].map(match => match[1]));
for (const name of skills) {
  if (!existsSync(`.agents/skills/${name}/SKILL.md`)) fail('AGENTS.md', `missing skill ${name}`);
}
for (const file of globSync('.agents/skills/*/SKILL.md')) {
  const name = basename(dirname(file));
  const content = read(file);
  if (!skills.has(name)) fail(file, 'missing trigger in AGENTS.md');
  if (!content.startsWith(`---\nname: ${name}\n`) || !/^description: .+/m.test(content)) {
    fail(file, 'skill name or description missing from front matter');
  }
}

function checkCommand(file, command) {
  if (/^(?:\$?adb|"?\$adb"?|\S+\/adb)\s+(?!-s\s+\S|devices\b|version\b)/.test(command) ||
      (/\bgradlew\b.*:install\w+/.test(command) && !/ANDROID_SERIAL=\S+/.test(command)) ||
      (/\bhacklet applet dev (install|status|cookies)\b/.test(command) && !/--device\s+\S/.test(command))) {
    fail(file, `device command needs a serial: ${command}`);
  }
  const script = command.match(/^node ([\w./-]+\.mjs)\b/)?.[1];
  if (script === 'android/tools/bench.mjs' && !/--device\s+\S/.test(command)) fail(file, 'benchmark needs a device');
  if (script && !existsSync(script) && !existsSync(join('hacklet', script))) fail(file, `missing script ${script}`);
}

function hasHeading(file, fragment) {
  return [...read(file).matchAll(/^#{1,6} +(.+)$/gm)].some(([, heading]) =>
    heading.trim().toLowerCase().replace(/[^\p{L}\p{N} _-]/gu, '').replaceAll(' ', '-') === fragment);
}

for (const file of files) {
  if (!existsSync(file)) {
    fail(file, 'missing entry point');
    continue;
  }
  const raw = read(file);
  const source = raw.replace(/<!--[\s\S]*?-->/g, '');
  if (file.endsWith('AGENTS.md') && Buffer.byteLength(raw) > 20000) {
    fail(file, 'over 20,000 bytes, move detail to a skill or reference');
  }
  if (/\.developer\/(?:plans|research|reports|reviews|changelog|architecture|docs|notes|TODOS\.md)\b/.test(source)) {
    fail(file, 'public guidance references private records');
  }
  for (const [, target, fragment] of source.matchAll(/\]\(([^\s)#]*)(?:#([^)]*))?\)/g)) {
    if (/^[a-z]+:/i.test(target)) continue;
    // The reference applet gets this link target at kit export time.
    if (file === 'applets/example.com/AGENTS.md' && target === 'hacklet/AGENTS.md') continue;
    const destination = target ? resolve(dirname(file), target) : file;
    if (destination.split(/[\\/]/).includes('.developer')) fail(file, 'link to private records');
    else if (!existsSync(destination)) fail(file, `missing link target ${target}`);
    else if (fragment && destination.endsWith('.md') && !hasHeading(destination, fragment)) {
      fail(file, `missing heading ${target}#${fragment}`);
    }
  }
  for (const line of source.split('\n')) {
    for (const [, command] of line.matchAll(/`([^`]+)`/g)) checkCommand(file, command);
    if (/^\s*(?:adb |node |npx |android\/gradlew )/.test(line)) checkCommand(file, line.trim());
  }
}
if (failures) process.exitCode = 1;
else console.log(`Checked ${files.size} guidance files and ${skills.size} platform skills.`);
