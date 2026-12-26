import Native from '@moksha/react-native/src/NativeMoksha';

let step = 'handshake';
function check(ok) { if (!ok) throw Error(step); }
async function until(test) {
  for (let i = 0; i < 300; i++) {
    if (await test()) return;
    await new Promise(resolve => setTimeout(resolve, 20));
  }
  throw Error(step);
}
async function vectors() {
  const raw = async contract => JSON.parse(await Native.request('previous', 'open', JSON.stringify({ contract })));
  check((await raw(999)).error.code === 'incompatible');
  const route = (await raw(1)).value.route.name;
  if (route === 'home') {
    step = 'recreate';
    const initial = await openNative();
    await initial.navigate({ mode: 'push', destination: { name: 'notes', parameters: {} } });
    await initial.invoke('pickFiles', { types: ['image/gif'], multiple: false });
    throw Error(step);
  }
  check(route === 'notes');
  step = 'reload';
  const client = await openNative();
  step = 'diagnostic';
  await client.diagnostic('render', 90);
  const badMetric = await client.diagnostic('unregistered', 90).then(() => null, error => error.fault.code);
  check(badMetric === 'invalidInput');
  const routes = [], accounts = [], websites = [], actions = [];
  client.on('route', event => routes.push(event.name));
  client.on('account', event => accounts.push(event));
  client.onWebsite(event => websites.push(event.visible));
  client.on('action', event => actions.push(event.status));
  step = 'route';
  await client.navigate({ mode: 'push', destination: { name: 'notes', parameters: {} } });
  check(await client.back());
  await until(() => routes.join() === 'notes,home');
  step = 'storage';
  const address = { collection: 'notes', key: 'vectors' };
  const before = await client.invoke('storageGet', address);
  const write = await client.invoke('storagePut', { ...address, expectedRevision: before.revision, value: [42] });
  const row = await client.invoke('storageGet', address);
  check(row.revision === write.revision && row.value[0] === 42);
  const stale = await client.invoke('storagePut', { ...address, expectedRevision: before.revision, value: [0] })
    .then(() => null, error => error.fault.code);
  check(stale === 'conflict');
  step = 'service';
  check((await client.invoke('service', { service: 'summary', operation: 'count', arguments: 'abc' })).value === '3 characters saved');
  step = 'feed';
  const batches = [];
  let release, fault;
  const credit = new Promise(resolve => { release = resolve; });
  const watch = await client.observe({
    query: { context: 'main', feed: 'entries', arguments: {}, ownerScope: 'memory', projection: ['title'], cache: 'memory' },
    range: { start: 0, end: 1 },
  }, async batch => { batches.push(batch); await credit; }, error => { fault = error; });
  await until(() => batches.length || fault);
  check(!fault && batches[0].total === 3 && Number(batches[0].ageMs) >= 0);
  step = 'range';
  for (const start of [1, 0, 2]) await watch.setVisibleRange({ start, end: start + 1 });
  check(batches.length === 1);
  release();
  await until(() => batches.at(-1).start === 1);
  check(batches.at(-1).orderedIds.length === 2);
  await watch.close();
  step = 'proof';
  check(await client.verifyAccount('main'));
  const target = { context: 'main', command: 'select', target: 'page' };
  step = 'action capacity';
  for (let i = 0; i < 260; i++) {
    const id = 'invalid' + i;
    const action = client.perform({ ...target, command: 'undeclared', submissionId: id, attemptId: id, beforeRevision: '1' }, {});
    const code = await action.outcome.then(() => null, e => e.fault.code);
    check(['permissionDenied', 'invalidInput', 'missingTarget'].includes(code));
  }
  step = 'cancel';
  const id = 'cancel' + Date.now();
  const key = { ...target, submissionId: id, attemptId: id, beforeRevision: await client.actionRevision(target) };
  const op = client.perform(key, {});
  const result = op.outcome.then(receipt => receipt.status, e => e.fault.code);
  await op.cancel();
  check(['cancelled', 'confirmed', 'uncertainExecution', 'uncertain'].includes(await result));
  await until(() => actions.length >= 1);
  step = 'picker';
  const { files: [file] } = await client.invoke('pickFiles', { types: ['image/png'], multiple: false });
  check((await client.preview(file, 8, 8)).startsWith('data:image/png;base64,iVBOR'));
  await client.invoke('releaseFile', { handle: file.handle });
  check(await client.preview(file, 8, 8).then(() => false, e => e.fault.code === 'permissionDenied'));
  step = 'owner';
  // The old document loses proof before the replacement can answer.
  await until(() => accounts.length >= 2 && !accounts.at(-1).verified);
  await until(() => client.verifyAccount('main'));
  await until(() => accounts.length >= 3 && accounts.at(-1).verified);
  check(!accounts.at(-2).verified && accounts.at(-1).ownerEpoch !== accounts[0].ownerEpoch);
  step = 'website';
  check(!await client.loadPath('main', '//other.invalid/'));
  for (const visible of [true, false]) await client.invoke('showWebsite', { context: 'main', visible });
  await until(() => websites.join() === 'true,false');
  step = 'close';
  let ended = false;
  client.on('lifecycle', event => { ended = event.state === 'closed'; });
  await client.close();
  check(ended);
  check(await client.back().then(() => false, e => e.fault.code === 'contextReplaced'));
}

function Probe() {
  const [state, set] = useState('');
  useEffect(() => { vectors().then(() => set('passed'), error => set('Failed ' + step + ' ' + (error.fault?.code ?? ''))); }, []);
  return state === 'passed' ? <App /> : <Text style={{ margin: 60 }}>{state || 'Checking SDK'}</Text>;
}
AppRegistry.registerComponent('Reader', () => Probe);
