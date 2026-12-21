# Using Moksha

## Installing

Choose an APK from a developer you trust. Like any Android app, an applet can use the data you give it. Check its source, signer and requested permissions before installation.

**Standalone** runs on its own. Install the APK, open it from the app drawer and sign in on the original website when prompted.

**Lite** needs a compatible Moksha Runtime installation. Install Runtime first, then the Lite APK. When you start the applet, review the access request. The browser runs in the applet. The shared service processes renderer requests. Each applet keeps its own sign-in and files. Use Runtime to review and revoke access.

Standalone and Lite have separate app identities. Switching builds means a new sign-in. Keep the previous installation until you have saved any data you need.

## The manager

Moksha is optional. Use Factory to follow repositories and issues. Use Settings to manage Git accounts or change the theme. Previously installed hosted applets are archived. They cannot be launched or imported. Installing a native applet does not move local records. Uninstalling the manager can erase earlier records and sessions.

## Recovery

If Lite cannot connect, check that you have the Runtime version and signer recommended by the developer. Match development and production builds. After restoring access, reconnect from the applet. Check the website before repeating a submission whose outcome is uncertain.

If the applet offers debug recording, start it before reproducing a problem and stop it afterwards. Inspect the report before sharing. Never include passwords, account information or session data.

## Development installs

Use only the separate Dev applications for testing. See [the build guide](building.md) and [contributor instructions](../CONTRIBUTING.md).
