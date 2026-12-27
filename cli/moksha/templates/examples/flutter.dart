import 'package:moksha/moksha.dart' as sdk;

Future<bool> canOpenWebsiteSettings(sdk.MokshaSession session) =>
    session.verifyAccount('main');
