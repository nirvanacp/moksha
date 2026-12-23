# flutter

**STACK-03** Start in an empty parent with `moksha applet create sample --target flutter --mode embedded --origin https://example.com`. Enter sample. Use the Flutter SDK on PATH. Open MokshaSession on attachment, discard late opens after detach and cancel StreamSubscriptions in dispose. Check mounted and generation before setState. Keep controller and focus state outside rebuilds.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/flutter.dart) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

Run [project checks](../common/verification.md) before installation.

Listen to session.events and handle AccountChanged. Inspect context, owner.ownerEpoch and owner.verified. Cancel the subscription when the widget is disposed. Follow [DATA-03](../common/data.md) for proof loss and delayed results.

For [website handoff](../common/navigation.md), use `session.showWebsite(context, sheet: sheet)` for the site and `session.openLink(context, url, sheet: sheet)` for an outside link. Await `session.showWebsite(context, visible: false)` to hide. Listen for `WebsiteChanged` on `session.events`. Dropping the Future does not cancel the open.

Test system Back separately from Close. Moksha's Back callback needs an AndroidX `OnBackPressedDispatcherOwner`. Plain `FlutterActivity` lacks one. The generated `FlutterFragmentActivity` can forward Back to Flutter. Do not assume it always reaches Moksha. Keep the platform close control accessible.
