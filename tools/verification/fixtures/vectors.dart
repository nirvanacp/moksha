String step = 'handshake';
void check(bool ok) {
  if (!ok) throw StateError(step);
}

Future<void> until(FutureOr<bool> Function() ready) async {
  for (var i = 0; i < 300; i++) {
    if (await ready()) return;
    await Future<void>.delayed(const Duration(milliseconds: 20));
  }
  throw StateError(step);
}

Future<void> vectors() async {
  const channel = MethodChannel('moksha/session');
  Future<dynamic> raw(int contract) async => jsonDecode(
    (await channel.invokeMethod<String>(
      'open',
      jsonEncode({'contract': contract}),
    ))!,
  );
  check((await raw(999))['error']['code'] == 'incompatible');
  final route = (await raw(1))['value']['route']['name'];
  if (route == 'home') {
    step = 'recreate';
    final initial = await sdk.MokshaSession.open();
    await initial.navigate(const sdk.Route(name: 'notes', parameters: {}));
    await initial.pickFiles(
      const sdk.FilePicker(types: ['image/gif'], multiple: false),
    );
    throw StateError(step);
  }
  check(route == 'notes');
  step = 'reload';
  final client = await sdk.MokshaSession.open();
  step = 'diagnostic';
  await client.diagnostic('render', 90);
  try {
    await client.diagnostic('unregistered', 90);
    throw StateError(step);
  } on sdk.MokshaFailure catch (error) {
    check(error.fault.code == 'invalidInput');
  }
  final routes = <String>[],
      accounts = <sdk.Owner>[],
      websites = <bool>[],
      actions = <String>[];
  client.events.listen((event) {
    if (event is sdk.RouteChanged) routes.add(event.route.name);
    if (event is sdk.AccountChanged) accounts.add(event.owner);
    if (event is sdk.WebsiteChanged) websites.add(event.visible);
    if (event is sdk.ActionChanged) actions.add(event.receipt.status);
  });
  step = 'route';
  await client.navigate(const sdk.Route(name: 'notes', parameters: {}));
  check(await client.back());
  await until(() => routes.join(',') == 'notes,home');
  step = 'storage';
  const address = sdk.Storage(collection: 'notes', key: 'vectors');
  final before = await client.get(address);
  final write = await client.put(
    sdk.Write(
      collection: 'notes',
      key: 'vectors',
      expectedRevision: before.revision,
      value: [42],
    ),
  );
  final row = await client.get(address);
  check(
    row.revision == write.revision && (row.value!.value as List).first == 42,
  );
  try {
    await client.put(
      sdk.Write(
        collection: 'notes',
        key: 'vectors',
        expectedRevision: before.revision,
        value: [0],
      ),
    );
    check(false);
  } on sdk.MokshaFailure catch (error) {
    check(error.fault.code == 'conflict');
  }
  step = 'service';
  check(
    await client.service(
          const sdk.Service(
            service: 'summary',
            operation: 'count',
            arguments: 'abc',
          ),
        ) ==
        '3 characters saved',
  );
  step = 'feed';
  final batches = <sdk.Rows<String>>[];
  final watch = client.observe(
    const sdk.Query(
      context: 'main',
      feed: 'entries',
      arguments: {},
      ownerScope: 'memory',
      projection: ['title'],
      cache: 'memory',
    ),
    const sdk.Bounds(start: 0, end: 1),
    (raw) => (raw as Map)['title'] as String,
  );
  Object? fault;
  late StreamSubscription<sdk.Rows<String>> sub;
  sub = watch.stream.listen(
    (batch) {
      batches.add(batch);
      if (batches.length == 1) sub.pause();
    },
    onError: (Object error) {
      fault = error;
    },
  );
  await until(() => batches.isNotEmpty || fault != null);
  check(
    fault == null &&
        batches.first.total == 3 &&
        int.parse(batches.first.ageMs) >= 0,
  );
  step = 'range';
  for (final start in [1, 0, 2]) {
    await watch.setVisibleRange(sdk.Bounds(start: start, end: start + 1));
  }
  check(batches.length == 1);
  sub.resume();
  await until(() => batches.last.start == 1);
  check(batches.last.items.length == 2);
  await sub.cancel();
  step = 'proof';
  check(await client.verifyAccount('main'));
  step = 'cancel';
  final id = 'cancel${DateTime.now().microsecondsSinceEpoch}';
  final key = sdk.Submission(
    context: 'main',
    command: 'select',
    target: 'page',
    submissionId: id,
    attemptId: id,
    beforeRevision: await client.actionRevision('main', 'select', 'page'),
  );
  final op = client.perform(key, {});
  final result = op.outcome.then<String>(
    (value) => value!.status,
    onError: (Object e) => (e as sdk.MokshaFailure).fault.code,
  );
  await op.cancel();
  check(
    [
      'cancelled',
      'confirmed',
      'uncertainExecution',
      'uncertain',
    ].contains(await result),
  );
  await until(() => actions.isNotEmpty);
  step = 'picker';
  final file =
      (await client.pickFiles(
        const sdk.FilePicker(types: ['image/png'], multiple: false),
      )).single;
  check((await client.preview(file, 8, 8)).first == 137);
  await client.release(file);
  try {
    await client.preview(file, 8, 8);
    check(false);
  } on sdk.MokshaFailure catch (e) {
    check(e.fault.code == 'permissionDenied');
  }
  step = 'owner';
  // The old document loses proof before the replacement can answer.
  await until(() => accounts.length >= 2 && !accounts.last.verified);
  await until(() => client.verifyAccount('main'));
  await until(() => accounts.length >= 3 && accounts.last.verified);
  check(
    !accounts[accounts.length - 2].verified &&
        accounts.last.ownerEpoch != accounts.first.ownerEpoch,
  );
  step = 'website';
  check(!await client.loadPath('main', '//other.invalid/'));
  for (final visible in [true, false]) {
    await client.showWebsite('main', visible: visible);
  }
  await until(() => websites.join(',') == 'true,false');
  step = 'close';
  final ended = client.events.firstWhere(
    (event) =>
        event is sdk.LifecycleChanged && event.lifecycle.state == 'closed',
  );
  await client.close();
  await ended.timeout(const Duration(seconds: 2));
  try {
    await client.back();
    check(false);
  } on sdk.MokshaFailure catch (e) {
    check(e.fault.code == 'contextReplaced');
  }
}

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  try {
    await vectors();
    runApp(const MaterialApp(home: Reader()));
  } catch (e) {
    final code = e is sdk.MokshaFailure ? e.fault.code : '';
    runApp(
      MaterialApp(
        home: Scaffold(body: Center(child: Text('Failed $step $code'))),
      ),
    );
  }
}
