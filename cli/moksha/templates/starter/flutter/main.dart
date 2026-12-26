import 'dart:async';
import 'dart:math';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:moksha/moksha.dart' as sdk;

// The app's one screen. It opens a session, which loads the website behind it.
//
// page.ts already reads the website's title and text. README.md shows how to put them on this screen.

const site = '__HOST__';
const moksha = '@nirvanacp/moksha';

void main() => runApp(const App());

class App extends StatelessWidget {
  const App({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
        title: '__LABEL__',
        debugShowCheckedModeBanner: false,
        theme: _theme(Brightness.light),
        darkTheme: _theme(Brightness.dark),
        home: const Home(),
      );
}

/// Change these colours to give the app its own look.
ThemeData _theme(Brightness brightness) {
  final dark = brightness == Brightness.dark;
  final colors = ColorScheme.fromSeed(
    seedColor: const Color(0xff5e1a14),
    brightness: brightness,
  ).copyWith(
    primary: Color(dark ? 0xffefa37f : 0xff5e1a14),
    onPrimary: Color(dark ? 0xff2a120a : 0xffffffff),
    surface: Color(dark ? 0xff15181d : 0xfffbf7ef),
    onSurface: Color(dark ? 0xffe9eaed : 0xff1e1419),
    onSurfaceVariant: Color(dark ? 0xff9da3ae : 0xff5e5157),
  );
  final button = FilledButton.styleFrom(
    minimumSize: const Size(48, 48),
    padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 12),
    textStyle: const TextStyle(fontSize: 15, fontWeight: FontWeight.w500),
    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
  );
  return ThemeData(
    colorScheme: colors,
    filledButtonTheme: FilledButtonThemeData(style: button),
  );
}

class Home extends StatefulWidget {
  const Home({super.key});

  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> {
  late final StreamSubscription<bool> _attachments;
  StreamSubscription<Object?>? _events;
  sdk.MokshaSession? _session;
  bool _opening = false;
  bool _disconnected = false;

  /// Counts sessions, so an answer from an old one never reaches the screen.
  int _generation = 0;

  @override
  void initState() {
    super.initState();
    _attachments = sdk.MokshaSession.attachments.listen((attached) {
      if (!mounted) return;
      if (attached) {
        if (_session == null && !_opening) _connect();
      } else {
        _release();
      }
    });
    _connect();
  }

  /// Opens a session with the hidden website. Moksha shows its own "Try again" bar when the website does not load.
  Future<void> _connect() async {
    _release();
    final generation = _generation;
    setState(() {
      _opening = true;
      _disconnected = false;
    });
    try {
      final session = await sdk.MokshaSession.open();
      if (!mounted || generation != _generation) return session.close();
      _events = session.events.listen((event) {
        if (event is sdk.LifecycleChanged &&
            event.lifecycle.state == 'closed') {
          _disconnect(generation);
        }
      });
      setState(() => _session = session);
    } catch (_) {
      _disconnect(generation);
    } finally {
      if (generation == _generation) _opening = false;
    }
  }

  void _disconnect(int generation) {
    if (!mounted || generation != _generation) return;
    _release();
    setState(() => _disconnected = true);
  }

  void _release() {
    _generation++;
    _opening = false;
    unawaited(_events?.cancel());
    unawaited(_session?.close().catchError((Object _) {}));
    _events = null;
    _session = null;
  }

  /// Runs one request, such as opening the website. A failed one leaves the screen as it is.
  Future<void> _run(Future<bool> Function(sdk.MokshaSession) work) async {
    final session = _session;
    if (session == null) return;
    try {
      await work(session);
    } catch (_) {}
  }

  /// Another website opens in a browser over the app, without this site's session.
  void _openMoksha() => _run((session) =>
      session.openLink('main', 'https://github.com/nirvanacp/moksha',
          sheet: _sheet(moksha)));

  void _openSite() =>
      _run((session) => session.showWebsite('main', sheet: _sheet(site)));

  /// The website opens in a sheet with this title and the app's own background.
  sdk.WebsiteSheet _sheet(String title) => sdk.WebsiteSheet(title,
      color: Theme.of(context).colorScheme.surface.toARGB32());

  @override
  void dispose() {
    unawaited(_attachments.cancel());
    _release();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: Column(
              children: [
                const _Logo(size: 200),
                const SizedBox(height: 32),
                Semantics(
                  header: true,
                  child: const Text(
                    'Build Yourself\nSomething Personal',
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      fontSize: 28,
                      height: 1.35,
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                ),
                const SizedBox(height: 4),
                TextButton(
                  onPressed: _session == null ? null : _openMoksha,
                  style: TextButton.styleFrom(minimumSize: const Size(48, 48)),
                  child: Text.rich(
                    TextSpan(
                      text: 'Built with ',
                      children: [
                        TextSpan(
                          text: moksha,
                          style: TextStyle(color: colors.primary),
                        ),
                      ],
                    ),
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      fontSize: 16,
                      fontWeight: FontWeight.normal,
                      color: colors.onSurfaceVariant,
                    ),
                  ),
                ),
                const SizedBox(height: 12),
                _disconnected
                    ? FilledButton(
                        onPressed: _connect,
                        child: const Text('Reconnect'),
                      )
                    : FilledButton(
                        onPressed: _session == null ? null : _openSite,
                        child: const Text('Visit $site'),
                      ),
                TextButton(
                  onPressed: () => const MethodChannel('applet/settings').invokeMethod<void>('accessibility'),
                  child: const Text('Accessibility settings'),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// The Moksha logo, turning once every 12 seconds. Put your own image here.
class _Logo extends StatefulWidget {
  const _Logo({required this.size});
  final double size;

  @override
  State<_Logo> createState() => _LogoState();
}

class _LogoState extends State<_Logo> with SingleTickerProviderStateMixin {
  late final _turn = AnimationController(
    vsync: this,
    duration: const Duration(seconds: 12),
  );

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    // Stays still when the phone is set to remove animations.
    if (MediaQuery.disableAnimationsOf(context)) {
      _turn.stop();
    } else if (!_turn.isAnimating) {
      _turn.repeat();
    }
  }

  @override
  void dispose() {
    _turn.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => RotationTransition(
        turns: _turn,
        child: CustomPaint(
          size: Size.square(widget.size),
          painter: _Wheel(Theme.of(context).colorScheme.primary),
        ),
      );
}

/// The outlined Moksha logo, for sizes above 48 pixels. The numbers come from
/// brand/chakra/ in github.com/nirvanacp/moksha, on a 736 by 736 grid.
class _Wheel extends CustomPainter {
  const _Wheel(this.color);
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    canvas.scale(size.width / 736);
    canvas.translate(368, 368);
    final line = Paint()
      ..color = color
      ..style = PaintingStyle.stroke
      ..strokeWidth = 32;
    for (final radius in [256.0, 200.0, 56.0]) {
      canvas.drawCircle(Offset.zero, radius, line);
    }
    for (var spoke = 0; spoke < 8; spoke++) {
      canvas.drawLine(const Offset(0, -56), const Offset(0, -200), line);
      canvas.drawCircle(const Offset(0, -320), 32, line);
      canvas.rotate(pi / 4);
    }
  }

  @override
  bool shouldRepaint(_Wheel old) => old.color != color;
}
