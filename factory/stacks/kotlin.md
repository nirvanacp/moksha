# kotlin

**STACK-01** Start in an empty parent with `moksha applet create sample --target kotlin --mode embedded --origin https://example.com`. Enter sample. Use Session.open with generated Bindings and mount each context once per activity. Collect bounded observations in a lifecycle scope, close the observation when leaving and close the session on destruction. Keep Compose state local and use stable keys in LazyColumn. Use suspending calls and propagate cancellation.

Use moksha.json, the page module and the generated bindings. Run `moksha applet prepare .` after changing the manifest. The [settings example](../examples/kotlin.kt) checks the scaffold's main context when invoked. Keep private UI hidden on failure or false. Invalidate the result when ownership changes. A positive answer alone cannot authorize a later write.

For the example's selectOnce use the scaffold's Empty codec and a new Submission for a new gesture. Save its identity before dispatch. On an interrupted attempt use lookup and the [evidence rules](../common/actions.md). Never call selectOnce again as an automatic retry. Mark a receipt reviewed only after applying the result or explicit acknowledgement.

Run [project checks](../common/verification.md) before installation.

Register session.onSignal and handle SessionSignal.Account on the main thread. Track its context, epoch and verified flag. Close the registration at disposal. Follow [DATA-03](../common/data.md) for proof loss and delayed results.

## Compose in the Kotlin starter

Extend the project's `Kit.kt` for [shared controls](../common/design.md). It comes with the Kotlin starter only. Use `Themed` with `Light` or `Dark`, `Gutter`, `Label`, `Group` and `Action` with `Tone.MAIN`, `Tone.SOFT` or `Tone.PLAIN`. Use `Loading` with `Bone` and `BoneShape` for missing rows, `Working` for refresh and `Blank` for empty results. Use `Notice` for feedback and `Sheet` for applet menus. Use `Motion.quick()` and `Motion.page()` for local animation. Launch animated scrolls in a Compose scope with a frame clock.

For [cold starts](../common/design.md), adapt `Loading` to skip its fade-in and attach the first `ComposeView` before `Session.open`. Set `ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed` before attaching it so removal for `mount` preserves the composition and scroll position.

Follow the starter's `OnBackPressedCallback` and [Pages setup](../common/navigation.md). For the platform sheet import `computer.nirvana.moksha.runtime.WebsiteSheet`. Call `session.showWebsite(context, sheet)` for the site and `session.openLink(context, url, sheet)` for an outside link. Await `session.showWebsite(context, false)` to hide. Observe `SessionSignal.Website` through `onSignal`. Cancel the calling coroutine to abandon a pending open. Propagate `CancellationException`.
