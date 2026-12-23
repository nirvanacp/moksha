# How Moksha works in 0.8.0

Start with [the overview](../../README.md#how-it-works) if you are new to browser-backed Android apps. This guide follows the [0.8.0 source](https://github.com/nirvanacp/moksha/tree/757d06e988eaddd2cf60909f2ffb9b1adbca10bc). The code links stay on that revision as development continues.

## 1. Find the boundary between the app and the website

A generated project has two programs that run in different places. The Android code draws the screen. The page adapter runs in the browser alongside the website's JavaScript. The screen does not hold references to HTML elements. The two sides exchange data and named commands through a session.

Look at the [page adapter template](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/cli/templates/native/page.ts) beside the [Kotlin entry point](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/cli/templates/native/MainActivity.kt). Find `page.feed(...).publish` on one side and `session.observe` on the other. The feed name connects them. Java, React Native and Flutter provide their own ways of consuming the same kind of data.

At build time the CLI checks the declarations in `moksha.json` and prepares the page code and Android assets. The generated bindings include hashes, which are fingerprints of those assets. [Session.open](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/sdk/applet/kotlin/src/main/kotlin/computer/nirvana/moksha/sdk/Session.kt) loads the configured assets and opens a client. Mounting the browser places it in the Android view hierarchy so it can run underneath the foreground and be revealed when necessary.

## 2. Follow a read

A **query** describes the data the screen wants. **Bounds** specify the range of rows it needs. A **watch** keeps the request active so the screen can receive later changes.

| Step | What happens | Where to look |
| --- | --- | --- |
| Extract | The adapter reads the live DOM and publishes values with stable keys. A key lets a row keep its identity when its position changes. | [Page module](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/sdk/applet/page/src/module.ts) |
| Track | The browser connection associates a watch with the active document. A navigation can invalidate earlier work. | [WebsitePort](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/runtime/android/session/src/main/kotlin/computer/nirvana/moksha/runtime/WebsitePort.kt) |
| Deliver | The client keeps the requested window of rows and checks the subscription lifetime and revision. | [FeedClient](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/runtime/android/client/src/main/kotlin/computer/nirvana/moksha/client/FeedClient.kt) |
| Draw | Kotlin decodes the rows and exposes loading, data, failure or closed states. The screen decides what each state looks like. | [Kotlin session](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/sdk/applet/kotlin/src/main/kotlin/computer/nirvana/moksha/sdk/Session.kt) |

A snapshot is a complete result for the requested window. A patch describes changes since a previous result. If the client has revision 4 and a patch assumes revision 5, applying it could leave the screen inconsistent. The client can ask for another snapshot. Closing the subscription when the screen stops consuming it prevents a late result from becoming the next screen's data.

### Why data can appear before the page finishes loading

For queries that opt in, [LaunchCache](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/runtime/android/session/src/main/kotlin/computer/nirvana/moksha/runtime/LaunchCache.kt) can retain selected display fields. A cached result has an age and still needs a refresh. In this release public rows expire after one day and private rows after three days. [OwnerGate](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/runtime/android/session/src/main/kotlin/computer/nirvana/moksha/runtime/OwnerGate.kt) checks account ownership. A private result needs matching live proof even before it expires. Restoring navigation does not establish identity.

## 3. Follow a website action

A command describes what the user intended. The adapter determines which controls on the current page can carry it out. The browser delivers input and the website makes the network request. The adapter must also know what a successful result looks like.

For an account-bound, confirmed action, follow these Kotlin session methods in order.

1. `verifyAccount` checks the active website identity. `actionRevision` reads the starting state for the command and target.
2. Keep the submission identity so the attempt can be found again. `perform` returns a handle that lets the caller wait for a receipt.
3. Check evidence from the resulting page. A newer revision must correspond to the intended target and attempt. An unrelated page update cannot confirm success.
4. If the app stops while waiting, use `lookup` with the original identity. An unresolved result needs reconciliation. Cancelling the wait cannot undo input already sent to the website.

For a failed interaction, first distinguish a missing control, a rejected command, a validation message and a lost response. Each needs a different recovery path. Use a controlled page when testing writes.

## 4. Separate local operations from website actions

A screen can use `get` and `put` for local documents or `call` for a declared service. A **servelet** is an optional Go module compiled to WebAssembly, a portable format that the app can execute locally.

[PackagedServelet](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/runtime/android/session/src/main/kotlin/computer/nirvana/moksha/runtime/PackagedServelet.kt) loads the module from APK assets and checks its digest. The applet ID and service name determine the database filename inside the app's private directory. Identical modules installed in two apps do not share a SQLite database. Service calls do not automatically update the website.

## 5. Compare the two distributions

Standalone runs the renderer inside the app. Lite uses [SharedOpening](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/runtime/android/providers/shared/src/main/kotlin/computer/nirvana/moksha/runtime/SharedOpening.kt) to connect to [RendererService](https://github.com/nirvanacp/moksha/blob/757d06e988eaddd2cf60909f2ffb9b1adbca10bc/apps/manager/src/main/kotlin/computer/nirvana/moksha/service/RendererService.kt) in Moksha. Android Binder carries messages between the two processes. Lite checks the service identity, negotiates compatibility and requires consent.

The renderer processes structured requests. It does not draw the Android screen or take ownership of the browser. If Lite alone fails to open, check the installed Moksha build, signer, grant and connection before changing the page adapter. Reconnecting a service must never replay a website action.

## Where to make a change

- **Change the layout** in the app's foreground toolkit. The website can remain unchanged.
- **Repair missing data** by checking the live page, adapter reader and query in that order.
- **Investigate stale state** by comparing the current document, watch lifetime and revision before changing the UI.
- **Change shared behavior** only after reproducing the problem with a minimal consumer. Follow the [contributor checks](../../CONTRIBUTING.md#checks) for the affected layer.
