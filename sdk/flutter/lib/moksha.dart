import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';
import 'package:flutter/services.dart'
    show MethodChannel, MethodCall, PlatformException;
import 'src/runtime_models.dart';
export 'src/runtime_models.dart';

/// Opens the applet's local settings, even before a website session exists.
Future<void> showMokshaSettings() =>
    const MethodChannel('moksha/session').invokeMethod<void>('showSettings');

typedef _Map = Map<String, dynamic>;

final class MokshaFailure implements Exception {
  final Fault fault;
  MokshaFailure(String code, [String recovery = 'none', String? revision])
      : fault = Fault(
            code: code,
            recovery: recovery,
            currentRevision: revision == null ? null : Present(revision));
  @override
  String toString() => fault.code;
}

final class Submission {
  final String context,
      command,
      target,
      submissionId,
      attemptId,
      beforeRevision;
  const Submission(
      {required this.context,
      required this.command,
      required this.target,
      required this.submissionId,
      required this.attemptId,
      required this.beforeRevision});
  _Map _body() => {
        'context': context,
        'command': command,
        'target': target,
        'submissionId': submissionId,
        'attemptId': attemptId,
        'beforeRevision': beforeRevision
      };
}

final class ActionHandle {
  final Future<Receipt?> outcome;
  final Future<bool> Function() cancel;
  ActionHandle._(this.outcome, this.cancel);
}

final class Rows<T> {
  final List<({String id, T value})> items;
  final String revision, ownerEpoch, ageMs;
  final int start, total;
  final bool complete, cached;
  Rows._(this.items, this.revision, this.ownerEpoch, this.ageMs, this.start,
      this.total, this.complete, this.cached);
}

final class FeedSubscription<T> {
  final MokshaSession _session;
  final String _id;
  final T Function(Object?) _decode;
  late final StreamController<Rows<T>> _rows;
  final Completer<void> _opened = Completer();
  bool _closed = false;
  String? _credit;
  FeedSubscription._(
      this._session, this._id, this._decode, Query query, Bounds range) {
    _rows = StreamController<Rows<T>>(
        onListen: () {
          unawaited(_start(query, range));
        },
        onCancel: close,
        onResume: _ack);
  }

  /// Listening starts the observation. Cancel the subscription to release its native watch.
  Stream<Rows<T>> get stream => _rows.stream;
  Future<void> _start(Query query, Bounds range) async {
    if (_closed) return;
    _session._feeds[_id] = this;
    try {
      await _session._call('observe', {
        'id': _id,
        'query': {
          'context': query.context,
          'feed': query.feed,
          'arguments': query.arguments,
          'ownerScope': query.ownerScope,
          'projection': query.projection,
          'cache': query.cache
        },
        'range': {'start': range.start, 'end': range.end}
      });
    } catch (e) {
      _fail(e);
    } finally {
      if (!_opened.isCompleted) _opened.complete();
    }
  }

  void _fail(Object error) {
    if (_closed) return;
    _rows.addError(error);
    unawaited(close());
  }

  void _accept(_Map value, String sequence) {
    if (_closed) return;
    try {
      final items = (value['orderedIds'] as List)
          .cast<String>()
          .map((id) => (id: id, value: _decode(value['upserts'][id])))
          .toList(growable: false);
      _rows.add(Rows<T>._(
          List.unmodifiable(items),
          value['revision'],
          value['ownerEpoch'],
          value['ageMs'],
          value['start'],
          value['total'],
          value['complete'],
          value['cached'] == true));
      _credit = sequence;
      scheduleMicrotask(_ack);
    } catch (_) {
      _fail(MokshaFailure('invalidInput'));
    }
  }

  Future<void> _ack() async {
    final credit = _credit;
    if (_closed || _rows.isPaused || credit == null) return;
    _credit = null;
    try {
      await _session._call('acknowledge', {'id': _id, 'sequence': credit});
    } catch (e) {
      _fail(e);
    }
  }

  Future<_Map> _request(String method, [_Map extra = const {}]) async {
    if (!_rows.hasListener) throw MokshaFailure('contextReplaced');
    await _opened.future;
    if (_closed) throw MokshaFailure('contextReplaced');
    return _session._call(method, {'id': _id, ...extra});
  }

  Future<Revision> refresh() async =>
      Revision(revision: (await _request('refresh'))['revision']);
  Future<void> setVisibleRange(Bounds range) async {
    await _request('setVisibleRange', {
      'range': {'start': range.start, 'end': range.end}
    });
  }

  Future<void> close() async {
    if (_closed) return;
    _closed = true;
    if (!_opened.isCompleted) _opened.complete();
    final registered = _session._feeds.remove(_id) != null;
    unawaited(_rows.close());
    if (registered && !_session.closed) {
      try {
        await _session._call('unsubscribe', {'id': _id});
      } on MokshaFailure {/* retired */}
    }
  }
}

Route _route(_Map data) => Route(
    name: data['name'],
    parameters: Map.unmodifiable(data['parameters'] as Map));

/// The applet's header while a page is in front of it. Colours are ARGB values
/// from the applet's theme.
final class WebsiteSheet {
  final String title;
  final String detail;
  final int? color;
  final int? accent;

  /// The path that ends the visit, such as where the site goes after sign-in.
  final String until;
  const WebsiteSheet(this.title,
      {this.detail = '', this.color, this.accent, this.until = ''});
  Map<String, Object?> get _json =>
      {'title': title, 'detail': detail, 'color': color, 'accent': accent, 'until': until};
}

sealed class SessionEvent {
  const SessionEvent();
}

final class AccountChanged extends SessionEvent {
  final String context;
  final Owner owner;
  const AccountChanged(this.context, this.owner);
}

final class WebsiteChanged extends SessionEvent {
  final String context;
  final bool visible;
  const WebsiteChanged(this.context, this.visible);
}

final class RouteChanged extends SessionEvent {
  final Route route;
  const RouteChanged(this.route);
}

final class ActionChanged extends SessionEvent {
  final Receipt receipt;
  const ActionChanged(this.receipt);
}

final class StatusChanged extends SessionEvent {
  final Fault fault;
  const StatusChanged(this.fault);
}

final class LifecycleChanged extends SessionEvent {
  final Lifecycle lifecycle;
  const LifecycleChanged(this.lifecycle);
}

Receipt _receipt(_Map value) => Receipt(
    submissionId: value['submissionId'],
    attemptId: value['attemptId'],
    status: value['status']);

final class MokshaSession {
  static const _channel = MethodChannel('moksha/session');
  static final _attachments = StreamController<bool>.broadcast();
  static Stream<bool> get attachments => _attachments.stream;
  static MokshaSession? _active;
  final _events = StreamController<SessionEvent>.broadcast();
  Stream<SessionEvent> get events => _events.stream;
  late final Ready ready;
  final _feeds = <String, FeedSubscription<dynamic>>{};
  int _serial = 0;
  bool get closed => _active != this;
  MokshaSession._();

  static Future<void> _receive(MethodCall call) async {
    final session = _active;
    if (call.method == 'detached') {
      session?._retire();
      _attachments.add(false);
    } else if (call.method == 'attached') {
      _attachments.add(true);
    } else if (session != null && call.method == 'event') {
      final raw = jsonDecode(call.arguments as String) as _Map;
      final data = (raw['delivery'] ?? raw) as _Map;
      final subscription = session._feeds[data['id']];
      final value = data['value'];
      switch (data['type']) {
        case 'rows':
          subscription?._accept(data['value'], raw['sequence']);
        case 'error':
          subscription?._fail(_error(data['value']));
        case 'retired':
          session._retire();
        case 'account':
          session._events.add(AccountChanged(
              value['context'],
              Owner(
                  ownerEpoch: value['ownerEpoch'],
                  verified: value['verified'])));
        case 'website':
          session._events
              .add(WebsiteChanged(value['context'], value['visible']));
        case 'route':
          session._events.add(RouteChanged(_route(value)));
        case 'action':
          session._events.add(ActionChanged(_receipt(value)));
        case 'lifecycle':
          session._events.add(LifecycleChanged(Lifecycle(state: value)));
        case 'browser':
          session._events.add(
              StatusChanged(Fault(code: value['code'], recovery: 'website')));
        case 'status':
          session._events.add(StatusChanged(_error(value).fault));
      }
    }
  }

  static Future<MokshaSession> open() async {
    if (_active != null) throw MokshaFailure('conflict');
    final session = MokshaSession._();
    _active = session;
    _channel.setMethodCallHandler(_receive);
    try {
      final data = await session._call('open', {'contract': sdkContract});
      session.ready = Ready(
          session: data['session'],
          capabilities: List<String>.unmodifiable(data['capabilities']),
          contexts: List<String>.unmodifiable(data['contexts']),
          route: _route(data['route']),
          limits: Map<String, int>.unmodifiable(data['limits'] as Map),
          clockMs: data['clockMs']);
      return session;
    } catch (_) {
      await session.close();
      rethrow;
    }
  }

  static MokshaFailure _error(_Map error) => MokshaFailure(
      error['code'], error['recovery'] ?? 'none', error['currentRevision']);
  Future<_Map> _call(String method, _Map body) async {
    if (closed) throw MokshaFailure('contextReplaced');
    try {
      final reply =
          await _channel.invokeMethod<String>(method, jsonEncode(body));
      if (closed) throw MokshaFailure('contextReplaced');
      final value = jsonDecode(reply!) as _Map;
      if (value['error'] != null) throw _error(value['error']);
      return value['value'] as _Map;
    } on PlatformException catch (e) {
      throw MokshaFailure(e.code);
    }
  }

  FeedSubscription<T> observe<T>(
          Query query, Bounds range, T Function(Object?) decode) =>
      FeedSubscription<T>._(this, (++_serial).toString(), decode, query, range);

  Future<Route> navigate(Route destination, {String mode = 'push'}) async =>
      _route(await _call('navigate', {
        'mode': mode,
        'destination': {
          'name': destination.name,
          'parameters': destination.parameters
        }
      }));
  Future<void> diagnostic(String category, int elapsedMs) async {
    await _call('diagnostic', {'category': category, 'elapsedMs': elapsedMs});
  }

  Future<bool> back() async => (await _call('back', {}))['handled'];
  Future<bool> loadPath(String context, String path) async =>
      (await _call('loadPath', {'context': context, 'path': path}))['handled'];

  /// Moves the site to [path] within its document and completes with true once
  /// the account is proven there. With [back], supply the previous address.
  /// A newer move can end this one. On false use [loadPath] only if this
  /// destination is still wanted, then verify again.
  Future<bool> openPath(String context, String path,
          {bool back = false}) async =>
      (await _call('openPath', {
        'context': context,
        'path': path,
        'back': back
      }))['handled'];

  /// Completes with true once the page has painted and is in front. Call it
  /// right after [loadPath].
  Future<bool> showWebsite(String context,
          {bool visible = true, WebsiteSheet? sheet}) async =>
      (await _call('showWebsite', {
        'context': context,
        'visible': visible,
        if (sheet != null) 'sheet': sheet._json
      }))['handled'];

  /// Opens any web address over the applet, in a browser that shares no
  /// session with its site.
  Future<bool> openLink(String context, String url,
          {WebsiteSheet? sheet}) async =>
      (await _call('openLink', {
        'context': context,
        'url': url,
        if (sheet != null) 'sheet': sheet._json
      }))['handled'];
  Future<bool> verifyAccount(String context) async =>
      (await _call('verifyAccount', {'context': context}))['verified'];
  Future<String> actionRevision(
          String context, String command, String target) async =>
      (await _call('actionRevision', {
        'context': context,
        'command': command,
        'target': target
      }))['revision'];
  Future<Receipt?> _action(String method, Submission key,
      [_Map? arguments]) async {
    final result = (await _call(method, {
      ...key._body(),
      if (arguments != null) 'arguments': arguments
    }))['receipt'];
    if (result == null && method == 'perform')
      throw MokshaFailure('uncertainExecution', 'reconcile');
    return result == null ? null : _receipt(result);
  }

  ActionHandle perform(Submission key, Map<String, Object?> arguments) =>
      ActionHandle._(_action('perform', key, arguments),
          () async => (await _call('cancel', key._body()))['cancelled']);
  Future<Receipt?> lookup(Submission key) => _action('lookup', key);
  Future<Receipt?> markReviewed(Submission key) => _action('markReviewed', key);
  Future<Stored> get(Storage address) async {
    final row = await _call(
        'storageGet', {'collection': address.collection, 'key': address.key});
    return Stored(
        revision: row['revision'],
        value: row.containsKey('value') ? Present(row['value']) : null);
  }

  Future<Revision> put(Write write) async => Revision(
          revision: (await _call('storagePut', {
        'collection': write.collection,
        'key': write.key,
        'value': write.value,
        'expectedRevision': write.expectedRevision
      }))['revision']);
  Future<Object?> service(Service request) async => (await _call('service', {
        'service': request.service,
        'operation': request.operation,
        'arguments': request.arguments
      }))['value'];
  Future<List<File>> pickFiles(FilePicker options) async {
    final data = await _call(
        'pickFiles', {'types': options.types, 'multiple': options.multiple});
    return (data['files'] as List)
        .map((file) =>
            File(handle: file['handle'], expiresMs: file['expiresMs']))
        .toList(growable: false);
  }

  /// Returns PNG bytes for a live grant. Each edge is limited to 256 pixels.
  Future<Uint8List> preview(File file, int width, int height) async =>
      base64Decode((await _call('preview',
          {'handle': file.handle, 'width': width, 'height': height}))['png']);

  Future<void> release(File file) async {
    await _call('releaseFile', {'handle': file.handle});
  }

  void _retire() {
    if (closed) return;
    _active = null;
    _events.add(const LifecycleChanged(Lifecycle(state: 'closed')));
    for (final feed in _feeds.values.toList()) {
      unawaited(feed.close());
    }
    unawaited(_events.close());
  }

  Future<void> close() async {
    if (closed) return;
    _retire();
    await _channel.invokeMethod<void>('close');
  }
}
