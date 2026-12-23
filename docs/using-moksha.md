# Using Moksha

## Installing

Choose an APK from a developer you trust. Like any Android app, an applet can use the data you give it. Check its source, signer and requested permissions before installation.

**Standalone** runs on its own. Install the APK, open it from the app drawer and sign in on the original website when prompted.

**Lite** needs the Moksha app. Install Moksha first, then the Lite APK. Both builds have the same name. The Lite icon has a small Moksha badge in its bottom right corner. When you start the applet, review the access request. The browser runs in the applet. Moksha processes its renderer requests. Each applet keeps its own sign-in and files. To review or revoke access, open Moksha and go to Settings, then Runtime, then Applets that use Moksha. Turn off Show Moksha badge on icon there to hide the badge in your launcher. Android's App info still shows it. Your launcher may remove the applet from your home screen when you change it. You can add it again from the app drawer.

Standalone and Lite have separate app identities. Switching builds means a new sign-in. Keep the previous installation until you have saved any data you need.

## The Moksha app

Standalone applets do not need Moksha. Lite applets do. Use Projects to follow repositories and issues. Use Settings to manage Git accounts or change the theme. Previously installed hosted applets are archived. They cannot be launched or imported. Installing a native applet does not move local records. Uninstalling Moksha stops Lite applets until you install it again. It can also erase earlier records and sessions.

## Recovery

If Lite cannot connect, check that you have the Moksha version and signer recommended by the developer. Match development and production builds. After restoring access, reconnect from the applet. Check the website before repeating a submission whose outcome is uncertain.

If the applet offers debug recording, start it before reproducing a problem and stop it afterwards. Inspect the report before sharing. Never include passwords, account information or session data.

## Development installs

Use only the separate Dev applications for testing. See [the build guide](building.md) and [contributor instructions](../CONTRIBUTING.md).
