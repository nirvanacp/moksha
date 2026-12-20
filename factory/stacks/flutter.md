# flutter

**STACK-03** Start in an empty parent with `moksha applet create sample --target flutter --mode embedded --origin https://example.com`. Enter sample. Use the Flutter SDK on PATH. Open MokshaSession on attachment, discard late opens after detach and cancel StreamSubscriptions in dispose. Check mounted and generation before setState. Keep controller and focus state outside rebuilds.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/flutter.dart) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

Run [project checks](../common/verification.md) before installation.
