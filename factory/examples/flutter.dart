import 'package:moksha/moksha.dart' as sdk;

Future<bool> canOpenSettings(sdk.MokshaSession session) =>
    session.verifyAccount('main');
