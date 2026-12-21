# react-web

**STACK-06** Start in an empty parent with `moksha applet create sample --target react-web --mode hosted --language javascript --origin https://example.com`. Enter sample. Run npm install inside the scaffold. Keep the generated provider and ScreenStack. Call useRouter inside the provider, subscribe to the smallest useful slice with useStore and clean up effects. Use real buttons and preserve focus across renders.

Use applet.json and the page module. The [Help example](../examples/react-web.jsx) uses the scaffold origin. Replace it only with an approved destination. Handle navigation failure in the screen.

Run [project checks](../common/verification.md) before installation.

For a declared feed, get the owning context with client.context(id) and use feedStore from @moksha/web/data. Release subscriptions and close the store on disposal. A shared createScheduler batches changes to derived stores. Compare subscriber notifications and rendered frames separately.

For an account switch, hide private UI immediately and call context.forget({ current: true, retireSource: true }) on the old context. Navigate to a fresh document and re-establish ownership before rendering again. Use context.invoke for a declared page command and check [its outcome](../common/actions.md). Use the [data rules](../common/data.md) for private state.
