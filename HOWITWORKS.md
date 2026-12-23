# How Moksha works

An Android screen can show information from a website without looking like the website. The key is that two things run inside the app. The screen is the interface you build. A browser tab underneath it loads the website and communicates with the site's servers.

Moksha connects the two. This guide follows one value in both directions. For implementation details, see the [0.8.0 source walkthrough](docs/HOWITWORKS.0.8.0.md).

## The two paths

```mermaid
flowchart LR
    UI["Android screen"] -->|User command| S["Moksha session"]
    S -->|Structured data| UI
    S -->|Run command| A["Page adapter"]
    A -->|Page updates| S
    subgraph Tab["Browser tab inside the app"]
        A -->|Find controls| P["Website page"]
        P -->|Read current values| A
    end
    P <-->|Website requests and responses| B["Website servers"]
```

The arrows describe responsibilities. The adapter identifies controls and the browser carries out input. A screen can also read local data without contacting the website.

## First, open the website

When the app opens a **session**, it connects its screen to Moksha's browser and data services. The project declares which website origins it uses. An origin includes the protocol, host and port, such as `https://example.org` on its default port.

A **context** is like a browser tab. It has a current page and can navigate to another one. Most of the time the user sees your screen. The app can reveal the real page so the user can sign in directly or complete a step that needs the website. The website handles those requests using its usual session.

## How the screen gets its initial values

Imagine a page that displays a label and an editable value. The browser downloads the page, runs its scripts and builds a tree of elements called the **Document Object Model**, or **DOM**. It represents the page as it exists now. A value added by JavaScript after loading can appear in the DOM even if it was absent from the original HTML.

Suppose the current page contains this element.

```html
<span data-field="status">Ready</span>
```

A page adapter can read it with ordinary JavaScript.

```js
const status = document.querySelector('[data-field="status"]')?.textContent?.trim()
```

That line extracts text. It does not update the Android screen on its own.

1. The adapter publishes the value through a **feed**, a named stream of data that the app defines.
2. The screen **subscribes** to the feed. That means it asks for the current data and future changes.
3. The first complete result, called a **snapshot**, gives the screen the values to display. The UI decides whether `Ready` appears as text, an icon or something else.
4. When the page changes, the adapter can publish another result. Moksha checks that it belongs to the current page and subscription before delivering it.

If the element is missing, the page might still be loading, the user might need to sign in, or the website might have changed. The adapter needs to distinguish these cases before telling the UI that there is no data.

## How a tap reaches the server

Suppose the user edits a value and taps **Submit** in your Android screen.

1. The screen sends a named command with the intended value and target. For account-bound work the app verifies the current website account.
2. The adapter checks the current page and locates the input and submit control. The browser performs the requested interaction.
3. The website's own form or JavaScript sends the request to its backend. The server can accept the change, reject it or require another step.
4. The adapter reads the resulting page for evidence of the outcome. The screen can now show the confirmed value, a validation error or a request to continue on the website.

**A delivered tap does not prove the server accepted a change.** If the connection drops after submission, the website may already have processed it. Moksha records what it knows about the attempt in an action receipt. Check the receipt and the website before repeating a potentially irreversible action.

## Why page identity matters

A tab can outlive the page it displays. Imagine navigating from page A to page B while A is still loading. A delayed update from A could otherwise overwrite B. Moksha tracks the current document and subscription so the client can discard stale updates. If an update is missing, it can request a fresh snapshot.

Account identity is a separate check. After a sign-out or account switch, cached private data must stay hidden until the app verifies the correct account. A previous login alone is insufficient.

## What stays on the device

The app can store its own settings and data. More involved local operations can run in an optional **servelet**, a Go module packaged with the app and compiled to WebAssembly. It can use a local SQLite database. A local operation changes the app's own data. Changing the website still requires a website interaction.

## Where the Moksha app fits

The **renderer** handles structured requests. Your chosen UI toolkit draws the screen. Standalone packages the renderer with the app. Lite connects to a renderer in the Moksha app through Android's interprocess communication system, Binder, after consent.

In both builds the browser, website session, input and private files stay inside the app you built. Granting Lite access does not share website logins. If access is revoked, the app needs to reestablish the connection before resuming work.

## Try it yourself

[Generate a project](README.md#quick-start). Start in [the template adapter](cli/templates/native/page.ts) and find the call to `publish`. Follow the feed name into [the Kotlin screen](cli/templates/native/MainActivity.kt). Then trace the command back to the adapter. The template uses a local demonstration control so you can study the flow without changing an account.

For the underlying implementation, continue to [the versioned architecture guide](docs/HOWITWORKS.0.8.0.md).
