# Moksha for Flutter

Use a Dart screen to display website feeds and send actions through an Android applet. The browser, sign-in and local data stay in the applet. Android API 26 or newer is required.

## Start a project

After [workspace setup](https://github.com/nirvanacp/moksha/blob/develop/CONTRIBUTING.md), run these commands from the workspace root.

```sh
node cli/moksha/bin/moksha.mjs applet create ../reader --mode embedded --target flutter
node cli/moksha/bin/moksha.mjs applet build ../reader
```

The CLI stages the matching plugin and Android libraries, page adapter and Gradle project. Use one renderer provider per build. Standalone includes the renderer. Lite requires a compatible Moksha installation and consent.

Open a session once the Android host is attached. Listen to MokshaSession.attachments for reconnection, cancel subscriptions when the screen retires and close the session. The plugin needs a configured Moksha applet host and a matching Android client. Adding the Dart import alone does not configure a browser.

See [the complete Flutter screen template](https://github.com/nirvanacp/moksha/blob/develop/cli/moksha/templates/native/flutter/main.dart).
