import { readFile, writeFile, mkdtemp, rm } from 'node:fs/promises';
import { join, isAbsolute } from 'node:path';
import { randomUUID } from 'node:crypto';
import { Device, buildApplet, deviceStatus, installApplet } from '../../packages/cli/tools/applet/index.mjs';
import { createServelet } from '../../packages/cli/tools/servelet/create.mjs';

// Disposable test device only. Use a new namespace so a rerun never updates an existing applet.
export async function prepare(root, options) {
  const dir = await mkdtemp(join(root, 'target/notes-'));
  try {
    return await installFixture(dir, options);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
}

async function installFixture(dir, options) {
  const id = 'probe-' + randomUUID();
  const name = 'Notes ' + id.slice(6, 14);
  await createServelet(join(dir, 'servelets', id));
  // Optional owner-supplied checks run on a disposable emulator with an empty service DB.
  const extra = process.env.MOKSHA_TEST_SERVELET;
  if (extra && !/^[a-z][a-z0-9-]*$/.test(extra)) throw Error('Invalid test servelet ID');
  if (extra && !isAbsolute(process.env.MOKSHA_SERVELETS_DIR ?? '')) {
    throw Error('Set MOKSHA_SERVELETS_DIR to the absolute directory of the test services');
  }
  const checks = extra ? JSON.parse(await readFile(join(process.env.MOKSHA_SERVELETS_DIR, extra, 'checks.json'), 'utf8')) : [];
  if (extra && (!Array.isArray(checks) || !checks.length)) throw Error('Expected service checks');
  const history = JSON.parse(await readFile(new URL('../../contracts/test/traces/history.json', import.meta.url), 'utf8'));
  const recovery = JSON.parse(await readFile(new URL('../../contracts/test/traces/lost-confirmation.json', import.meta.url), 'utf8'));
  const manifest = {
    feeds: { rows: { context: 'primary' } },
    websiteRoutes: [{ id: 'root', pattern: '/', screen: 'home', context: 'primary', onError: 'website' }],
    screens: ['home', 'edit', 'preview', 'details'],
    schemaVersion: 7, id, name, origins: ['https://example.com'],
    contexts: [{ id: 'primary', startUrl: 'https://example.com/' }],
    foreground: { kind: 'web', entry: 'index.html' },
    capabilities: { storage: true, services: [{ id: 'notes', config: 'service.json' }] },
    build: { foreground: { entry: 'main.js' } },
  };
  if (extra) {
    manifest.capabilities.services.push({ id: 'external', config: 'external.json' });
    await writeFile(join(dir, 'external.json'), JSON.stringify({ serviceId: 'external', runtime: 'local', servelet: extra }));
  }
  await writeFile(join(dir, 'applet.json'), JSON.stringify(manifest));
  await writeFile(join(dir, 'service.json'), JSON.stringify({ serviceId: 'notes', runtime: 'local', servelet: id }));
  await writeFile(join(dir, 'main.js'), `
    import { connect } from '@moksha/web';
    async function run() {
      const status = document.createElement('h1');
      document.body.append(status);
      status.textContent = 'Connecting';
      const client = await connect();
      client.ready();
      const renderer = await client.openRenderer();
      if (renderer.ready.route.name !== 'home') throw Error('Incorrect initial route');
      for (const [mode, name, expected] of ${JSON.stringify(history)}) {
        const route = await renderer.navigate(name === null ? { mode } : { mode, destination: { name, parameters: {} } });
        if (route.name !== expected) throw Error('Wrong screen after ' + mode);
      }
      if (await renderer.back()) throw Error('Unexpected root history');
      const watch = await renderer.observe({
        query: { context: 'primary', feed: 'rows', arguments: {}, ownerScope: 'memory',
          projection: ['label'], cache: 'memory' }, range: { start: 0, end: 10 }
      }, () => {}, () => {});
      await watch.setVisibleRange({ start: 5, end: 10 });
      await watch.close();
      await renderer.close();
      status.textContent = 'Reading';
      const recovery = ${JSON.stringify(recovery)};
      const path = '/v1/notes';
      const get = () => client.services.request('notes', path + '/${id}');
      const first = await get();
      if (first.status === 200 && first.body.title === 'Test') {
        // The process died after committing the effect and before confirming it.
        // A second tap must offer review without executing the supplied closure.
        let effects = 0;
        const pending = await client.actions.perform('notes', 'create', true, () => true,
          async () => { effects++; }, () => 'confirm');
        if (Number(first.status === 200) !== recovery.effects || effects !== recovery.retryEffects || pending.state !== 'unknown' || !pending.checked) throw Error('Duplicate action');
        const receipts = await client.actions.lookup('notes', 'create');
        if (receipts.length !== recovery.unresolved || receipts[0].state !== 'unknown') throw Error('Missing receipt');
        await pending.checked();
        if ((await client.actions.lookup('notes', 'create')).length !== recovery.remainingAfterReview) throw Error('Receipt remained');
        status.textContent = 'Recovered note';
        return;
      }
      if (first.status !== 404) throw Error('unexpected state ' + first.status);
      for (const [index, test] of ${JSON.stringify(checks)}.entries()) {
        const result = await client.services.request('external', test.path, { method: test.method, body: test.body });
        if (result.status !== test.expectStatus) throw Error('Service check ' + (index + 1) + ' returned ' + result.status);
      }
      status.textContent = 'Writing';
      const grant = await client.actions.begin('notes', 'create', true);
      if (Number(Boolean(grant.submission)) !== recovery.grants) throw Error('Missing grant');
      const created = await client.services.request('notes', path, {
        method: 'POST', body: { id: '${id}', title: 'Test', body: 'Local' }
      });
      if (created.status !== 201 || (await get()).body.title !== 'Test') throw Error('write failed ' + created.status);
      status.textContent = 'Created note';
    }
    run().catch(error => {
      const kind = /too long to start/.test(error.message) ? 'Startup deadline'
        : /failed to start/.test(error.message) ? 'Startup trap'
        : /^Service check /.test(error.message) ? 'Check mismatch'
        : /unexpected state/.test(error.message) ? 'Read mismatch' : 'Service error';
      document.body.innerHTML = '<h1>' + kind + '</h1>';
    });
  `);
  const built = await buildApplet(dir);
  const legacy = JSON.parse(await readFile(built.importFile, 'utf8'));
  const oldId = id + '-old';
  legacy.envelope = 1;
  legacy.bundle.manifest.id = oldId;
  legacy.bundle.manifest.name = 'Previous ' + name;
  legacy.bundle.manifest.schemaVersion = 6;
  legacy.bundle.format = 3;
  Object.assign(legacy.bundle.compat, { manifestSchema: 6, bundleFormat: 3, protocol: 3, adapterApi: 1 });
  const result = await new Device(options).submit('applet-' + oldId + '.bundle.json', JSON.stringify(legacy));
  if (result.status !== 'incompatible' || result.appletId !== oldId) throw Error('Legacy import was not classified as incompatible');
  await writeFile(join(dir, 'applet.json'), JSON.stringify({ ...manifest, name: 'Initial ' + name }));
  await buildApplet(dir);
  const initial = await installApplet(dir, options);
  await writeFile(join(dir, 'applet.json'), JSON.stringify(manifest));
  await buildApplet(dir);
  const current = await installApplet(dir, options);
  if (!initial.revision || !current.revision || current.revision === initial.revision)
    throw Error('A valid update must replace the previous revision');
  const { installed } = deviceStatus(id, options);
  if (current.status !== 'current' || !installed.some(entry => entry.appletId === id && entry.status === 'current')) {
    throw Error('New web applet not activated');
  }
  // Submit bad replacements under the live ID. The instrumentation then cold-starts that exact revision.
  const original = JSON.parse(await readFile(built.importFile, 'utf8'));
  const damaged = structuredClone(original);
  damaged.bundle.files[0].sha256 = '0'.repeat(64);
  const duplicate = structuredClone(original);
  duplicate.entries.push(duplicate.entries[0]);
  legacy.bundle.manifest.id = id;
  const device = new Device(options);
  for (const [payload, code] of [[damaged, 'ENVELOPE_INVALID'], [duplicate, 'ENVELOPE_INVALID'], [legacy, 'APPLET_INCOMPATIBLE']]) {
    const rejected = await device.submit('applet-' + id + '.bundle.json', JSON.stringify(payload));
    if (rejected.ok !== false || rejected.code !== code) throw Error('Unexpected replacement receipt for ' + code);
    const active = deviceStatus(id, options).installed.find(entry => entry.appletId === id);
    if (active?.status !== 'current' || active.revision !== current.revision || active.name !== name) {
      throw Error('Rejected bundle changed the installed applet');
    }
  }
  return name;
}
