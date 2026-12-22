# How Moksha works

An applet is an Android app with a native screen and a browser. Imagine a reading list that shows only titles and a Save button. The website runs in the applet's browser. The applet decides which information to show and how to lay it out.

## How a title reaches the screen

1. The applet opens a session and loads the website in a browser context. A context is a window with a particular job, such as viewing a story or searching. The user can reveal the real website to sign in.
2. A [page adapter](sdk/applet/page/) reads the DOM, the browser's tree of page elements. It can read a title from a heading, assign the story a stable key and publish a row in a feed. A feed is a named collection of values that a screen can subscribe to.
3. The [session code](runtime/android/session/) checks which document and subscription sent the update. If part of the sequence is missing, it asks for a fresh snapshot. A late response from a previous visit must not replace the current page.
4. The [client](runtime/android/client/) delivers the rows to the chosen UI toolkit. A screen can show permitted cached rows while it waits for fresh data. Private rows require the correct account.

## What a tap does

A local bookmark can stay on the phone. An applet can call a [Go servelet](sdk/servelet/go/) compiled to WebAssembly. The [servelet runtime](runtime/servelet/) provides a local SQLite database.

A website action needs a different path. Suppose the user chooses to save a story on the website. The applet checks the active account and submits a command for that story. The adapter finds the intended control in the current document. The applet performs the interaction through the browser. The website handles its own network request.

A click alone proves little. The adapter checks the resulting page for evidence that the story was saved. The applet uses the action receipt to reconcile the result. If the process stopped after a click, check the receipt before retrying. A second click could undo the first.

## What runs where

- Standalone includes the [host](runtime/host/) in the applet. It runs without Moksha.
- Lite checks the identity of [Moksha](apps/manager/), requests consent and uses Android Binder to send structured requests to the renderer. The applet still owns the browser, account checks, input, files and local database. Losing the service requires recovery. It does not authorize a second write.
- [Moksha](apps/manager/) hosts the renderer that Lite applets share. It also handles accounts, repositories, settings and archived applet records. It cannot run former hosted bundles.

Standalone and Lite have separate Android identities. Installing both gives you separate sign-ins and local libraries.

## Where to start

Generate a [sample](examples/) and compare its page adapter with the native screen. See the [SDK guide](sdk/) for local dependencies and the [workspace map](.agents/references/workspace.md) for implementation paths.
