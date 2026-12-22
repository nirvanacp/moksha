import 'package:moksha/moksha.dart';

// Call after the generated applet host attaches. The caller owns the session.
Future<void> checkAccount(MokshaSession session) async {
  final signedIn = await session.verifyAccount('main');
  if (!signedIn) await session.showWebsite('main');
}
