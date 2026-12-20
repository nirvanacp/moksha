# Moksha

Moksha is an Android app that lets you change how you use a website on your phone. You install an **applet** that gives the site new screens or adds a feature you wish it had.

For example, the Hacker News applet lets you save stories into folders on your phone. You can keep a reading list for the weekend and a separate folder for work. The stories and comments still come from Hacker News.

## Moksha in action

These screenshots show an earlier build. The development build now includes a local example. The release selection is empty by default.

<p align="center">
  <a href="docs/screenshots/04-factory.png"><img src="docs/screenshots/04-factory.png" width="23%" alt="Factory with options to browse GitHub and GitLab repositories"></a>
  <a href="docs/screenshots/02-applets-home.png"><img src="docs/screenshots/02-applets-home.png" width="23%" alt="Applets screen with Hacker News installed"></a>
  <a href="docs/screenshots/07-hacker-news.png"><img src="docs/screenshots/07-hacker-news.png" width="23%" alt="Hacker News top stories with Search and Saved tabs"></a>
  <a href="docs/screenshots/10-moksha-menu.png"><img src="docs/screenshots/10-moksha-menu.png" width="23%" alt="Moksha menu over a discussion with the View website option"></a>
</p>

Browse applet projects in **Factory**, open Hacker News from **Applets** and read the top stories. To see the original discussion, open the Moksha menu and tap **View website**. You keep your sign-in and browsing history when you switch.

## Try it on Android

[Download Moksha](https://github.com/nirvanacp/moksha/releases/latest) for Android 8.0 or later. Choose `moksha-<version>.apk`, install it and add a compatible applet. Moksha is in alpha, so expect changes.

[Build a hosted web applet](CONTRIBUTING.md#build-a-hosted-applet) or [create a standalone Android app](CONTRIBUTING.md#build-a-standalone-android-applet) in Kotlin or Java. Each standalone app includes its own runtime and browser profile. Sign in separately in each app.

[Installation guide](docs/using-moksha.md#installing) · [Contributing](CONTRIBUTING.md) · [Build and release guide](docs/building.md) · [MIT license](LICENSE)
