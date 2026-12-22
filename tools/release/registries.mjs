// Developer-triggered CI only. Never treat a registry outage as an unused version.
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { setTimeout as wait } from 'node:timers/promises';
const { version } = JSON.parse(readFileSync('package.json'));
const group = 'computer/nirvana/moksha';
const modules = ['browser', 'client', 'diagnostics', 'runtime', 'runtime-api', 'runtime-ipc',
  'sdk-kotlin', 'sdk-java', 'provider-embedded', 'provider-shared'];
const maven = modules.map(name =>
  'https://repo.maven.apache.org/maven2/' + group + '/' + name + '/' + version + '/' + name + '-' + version + '.pom');
const npm = name => 'https://registry.npmjs.org/@nirvanacp%2f' + name + '/' + version;

async function check(url, expected) {
  const response = await fetch(url, {signal: AbortSignal.timeout(30000)});
  if (response.status !== expected) throw Error(url + ': expected HTTP ' + expected + ', got ' + response.status);
  await response.body?.cancel();
}
async function central(path, body) {
  const auth = Buffer.from(process.env.CENTRAL_USERNAME + ':' + process.env.CENTRAL_PASSWORD).toString('base64');
  const response = await fetch('https://central.sonatype.com/api/v1/publisher/' + path, {
    method: 'POST', headers: {Authorization: 'Bearer ' + auth}, body, signal: AbortSignal.timeout(120000),
  });
  if (!response.ok) throw Error('Central request failed: HTTP ' + response.status);
  return response;
}

const [operation, target] = process.argv.slice(2);
if (operation === 'preflight') {
  if (!['maven', 'moksha', 'cli', 'flutter'].includes(target)) throw Error('Unknown target');
  for (const url of maven) await check(url, target === 'maven' ? 404 : 200);
  if (target === 'cli') await check(npm('moksha'), 200);
  if (['cli', 'moksha'].includes(target)) await check(npm(target), 404);
  if (target === 'flutter') await check('https://pub.dev/api/packages/moksha/versions/' + version, 404);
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
    if (deploymentState === 'FAILED' || attempt >= 59) throw Error('Inspect deployment before retrying');
    await wait(30000);
  }
  // Central may still be distributing a completed deployment. Never upload it twice.
  for (let attempt = 0; ; attempt++) {
    try {
      for (const url of maven) await check(url, 200);
      break;
    } catch (error) {
      if (attempt >= 29) throw error;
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
