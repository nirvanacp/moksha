In `lib/main.dart`, add a value to `_HomeState` and show it in `build` with `Text(_title)`.

```dart
String _title = '';
```

Then add this in `_connect`, just before `setState(() => _session = session)`.

```dart
session.observe(
  const sdk.Query(
    context: 'main',
    feed: 'page',
    arguments: {},
    ownerScope: 'memory',
    projection: ['title', 'body', 'link', 'linkLabel'],
    cache: 'memory',
  ),
  const sdk.Bounds(start: 0, end: 1),
  (json) => (json as Map<Object?, Object?>)['title'] as String,
).stream.listen((rows) {
  if (mounted && rows.items.isNotEmpty) {
    setState(() => _title = rows.items.first.value);
  }
}, onError: (Object _) {});
```
