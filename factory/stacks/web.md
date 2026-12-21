# web

**STACK-05** Start in an empty parent with `moksha applet create sample --target web --mode hosted --language javascript --origin https://example.com`. Enter sample. Run npm install in the generated project. Use connect once and pass the resulting session into createRouter. Render with DOM APIs, use textContent for site values and clean up listeners on unmount. Pass the generated router to this example.

Use applet.json and the page module. The [Help example](../examples/web.js) uses the scaffold origin. Replace it only with an approved destination. Handle navigation failure in the screen.

Run [project checks](../common/verification.md) before installation.

For a declared feed, get the owning context with client.context(id) and use feedStore from @moksha/web/data. Release subscriptions and close the store on disposal. A shared createScheduler batches changes to derived stores. Compare subscriber notifications and rendered frames separately.

For an account switch, hide private UI immediately and call context.forget({ current: true, retireSource: true }) on the old context. Navigate to a fresh document and re-establish ownership before rendering again. Use context.invoke for a declared page command and check [its outcome](../common/actions.md). Use the [data rules](../common/data.md) for private state.

The example's observeWindow uses a renderer returned by client.openRenderer() for a bounded projection over a declared memory feed. Await the returned cleanup function on disposal. Use feedStore for a page feed in the generated router. Pick one subscription path for each view.
