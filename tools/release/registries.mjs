// CI only. Merging into main releases every version that its registry does not have yet.
// Never treat a registry outage as an unused version.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { appendFileSync, readFileSync } from 'node:fs';
import { setTimeout as wait } from 'node:timers/promises';
const { version } = JSON.parse(readFileSync('package.json'));
const group = 'computer/nirvana/moksha';
const modules = ['browser', 'browser-engine', 'client', 'diagnostics', 'runtime', 'runtime-api', 'runtime-ipc',
  'sdk-kotlin', 'sdk-java', 'provider-embedded', 'provider-shared'];
const maven = modules.map(name =>
  'https://repo.maven.apache.org/maven2/' + group + '/' + name + '/' + version + '/' + name + '-' + version + '.pom');
const creator = 'create-moksha-app';
const packages = ['moksha', 'cli', creator];
const npm = name => 'https://registry.npmjs.org/' + (name === creator ? '' : '@nirvanacp%2f') + name + '/' + version;
const flutter = 'https://pub.dev/api/packages/moksha';

// A busy registry answers 429 or 5xx for a while. Anything else is its real answer.
async function ask(url) {
  for (let attempt = 0; ; attempt++) {
    let response, failure;
    try { response = await fetch(url, {signal: AbortSignal.timeout(30000)}); }
    catch (error) { failure = error; }
    if (response && response.status !== 429 && response.status < 500) return response;
    if (attempt >= 5) { if (failure) throw failure; return response; }
    await response?.body?.cancel();
    const seconds = Number(response?.headers.get('retry-after'));
    await wait(1000 * (seconds > 0 ? Math.min(seconds, 120) : 5 * 2 ** attempt));
  }
}
async function check(url, expected) {
  const response = await ask(url);
  if (response.status !== expected) throw Error(url + ': expected HTTP ' + expected + ', got ' + response.status);
  await response.body?.cancel();
}
async function exists(url) {
  const response = await ask(url);
  await response.body?.cancel();
  if (![200, 404].includes(response.status)) throw Error(url + ': HTTP ' + response.status);
  return response.status === 200;
}
async function published(target) {
  if (target !== 'maven') return exists(npm(target));
  const found = await Promise.all(maven.map(exists));
  if (found.some(Boolean) && !found.every(Boolean))
    throw Error('Maven Central has only some modules of ' + version + '. Wait until it finishes, then re-run the failed jobs.');
  return found[0];
}
function tagged(tag) {
  return execFileSync('git', ['ls-remote', '--tags', 'origin', 'refs/tags/' + tag], {encoding: 'utf8'}).trim() !== '';
}
async function central(path, body) {
  const auth = Buffer.from(process.env.CENTRAL_USERNAME + ':' + process.env.CENTRAL_PASSWORD).toString('base64');
  const response = await fetch('https://central.sonatype.com/api/v1/publisher/' + path, {
    method: 'POST', headers: {Authorization: 'Bearer ' + auth}, body, signal: AbortSignal.timeout(120000),
  });
  if (!response.ok) throw Error('Central request failed: HTTP ' + response.status);
  return response;
}

const [operation, target, file] = process.argv.slice(2);
if (operation === 'plan') {
  const [central, sdk, cli, app, named, plugin, current] = await Promise.all([
    published('maven'), published('moksha'), published('cli'), published(creator), exists('https://registry.npmjs.org/' + creator),
    exists(flutter), exists(flutter + '/versions/' + version)]);
  const plan = { maven: !central, npm: !sdk || !cli || (named && !app), go: !tagged('sdk/servelet/go/v' + version), flutter: plugin && !current };
  const lines = ['## SDK ' + version, '',
    ...Object.entries(plan).map(([name, due]) => '- ' + name + ': ' + (due ? 'release' : 'nothing to do'))];
  if (!named) lines.push('', 'npm has no ' + creator + ' package yet. The first version is published by hand. See sdk/README.md.');
  if (!plugin) lines.push('', 'pub.dev has no moksha package yet. The first version is published by hand. See sdk/README.md.');
  console.log(lines.join('\n'));
  if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, lines.join('\n') + '\n');
  if (process.env.GITHUB_OUTPUT)
    appendFileSync(process.env.GITHUB_OUTPUT, Object.entries(plan).map(entry => entry.join('=') + '\n').join(''));
} else if (operation === 'state') {
  if (!['maven', ...packages].includes(target)) throw Error('Unknown target');
  if (await published(target)) console.log('published');
  else console.log(target !== creator || await exists('https://registry.npmjs.org/' + creator) ? 'missing' : 'new');
} else if (operation === 'confirm') {
  const expected = 'sha512-' + createHash('sha512').update(readFileSync(file)).digest('base64');
  // The registry can take a few minutes to serve a version it has accepted.
  for (let attempt = 0; ; attempt++) {
    const response = await fetch(npm(target), {signal: AbortSignal.timeout(30000)});
    if (response.ok) {
      if ((await response.json()).dist.integrity !== expected) throw Error('npm serves a different ' + target + ' archive');
      break;
    }
    await response.body?.cancel();
    if (attempt >= 39) throw Error(npm(target) + ': HTTP ' + response.status);
    await wait(15000);
  }
  console.log('Confirmed', target, version);
} else if (operation === 'preflight') {
  if (!['maven', 'flutter', ...packages].includes(target)) throw Error('Unknown target');
  for (const url of maven) await check(url, target === 'maven' ? 404 : 200);
  if (target === 'cli') await check(npm('moksha'), 200);
  // The starter installs the CLI of its own version, so that must be public first.
  if (target === creator) await check(npm('cli'), 200);
  if (packages.includes(target)) await check(npm(target), 404);
  if (target === 'flutter') await check(flutter + '/versions/' + version, 404);
} else if (operation === 'upload') {
  if (process.env.GITHUB_REF !== 'refs/heads/main' || !process.env.CENTRAL_USERNAME || !process.env.CENTRAL_PASSWORD)
    throw Error('Requires protected main release environment');
  const form = new FormData();
  form.append('bundle', new Blob([readFileSync('target/release/central.zip')]), 'central.zip');
  const id = (await (await central('upload?publishingType=AUTOMATIC&name=moksha-' + version, form)).text()).trim();
  if (!/^[a-f0-9-]{36}$/i.test(id)) throw Error('Unexpected deployment id');
  console.log('Central deployment', id);
  for (let attempt = 0; ; attempt++) {
    const { deploymentState } = await (await central('status?id=' + id)).json();
    console.log(deploymentState);
    if (deploymentState === 'PUBLISHED') break;
    if (deploymentState === 'FAILED' || attempt >= 119) throw Error('Inspect deployment before retrying');
    await wait(30000);
  }
  // Central may still be distributing a completed deployment. Never upload it twice.
  for (let attempt = 0; ; attempt++) {
    try {
      for (const url of maven) await check(url, 200);
      break;
    } catch (error) {
      if (attempt >= 59) throw error;
      await wait(30000);
    }
  }
  const { files } = JSON.parse(readFileSync('target/release/central.json'));
  for (const [path, expected] of Object.entries(files)) {
    const response = await fetch('https://repo.maven.apache.org/maven2/' + path,
      { signal: AbortSignal.timeout(30000) });
    if (!response.ok || createHash('sha256').update(new Uint8Array(await response.arrayBuffer())).digest('hex') !== expected) throw Error('Check published ' + path);
  }
} else throw Error('Unknown registry operation');
