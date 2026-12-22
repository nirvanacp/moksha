# Move between screens and websites

**NAV-01** Map supported destinations to declared screens. Treat parameters as untrusted. Check scheme, exact origin, path segments, allowed query keys and owning context before interception. Keep one applet history. Back dismisses a transient control, returns to the previous visit, then exits at the root. Restore only explicitly safe screens after process death.

**NAV-02** Slide detail over its parent and reverse on Back. Cross-fade peers such as tabs. Use short eased transitions, about 300 ms for a page and 150 to 200 ms for small changes. Skip motion when system animations are off. Never delay the state change for animation or a browser read. Keep the outgoing content until the exit finishes. Prevent a second tap from reaching the arriving page.

Kotlin and Java alone have `Pages` and `PageMove` in `computer.nirvana.moksha.client`. Add an empty `FrameLayout` per context inside `Pages`. Pass that child to `mount` because `Pages` already contains views. Call `pages.turn(PageMove.FORWARD, showing)` immediately before changing screen state. Supply the opaque foreground view still drawing the old page. The helper captures it and animates against the live new page. Use `BACK` for return and `SWAP` for peers. Flutter and React Native use their toolkit's transitions.

**NAV-03** Remember each visit's stable row key, offset and focus. On Back show the [permitted preview](data.md) at that position immediately and refresh quietly. If the list was at the top, keep it there. Otherwise anchor the same row as data changes. Start a new result set at the top. Reject late results for an older visit.

## The platform sheet in all four toolkits

**NAV-04** Use `showWebsite` for the current site, including sign-in, challenges and unsupported pages. To open a different path, first call `loadPath(context, path)` on the mounted context. Use a validated root-relative GET on its start origin. Reject action links, absolute URLs, network paths, fragments and backslashes. Stop on `false` or you could expose the previous page. On `true` the request has started. Call `showWebsite` immediately for a website visit. For applet content wait for the matching feed instead.

Use `openLink` for a validated outside web link after a deliberate tap. It opens a separate page without the site's session or adapter. Leave file offers and the choice to open another app to the platform. Keep drawing the originating applet screen even when another context supplies the website. The platform lowers the applet into a sheet and reveals the page after paint. Never add a loading page, timer, browser bar or second close control.

**NAV-05** Use `WebsiteSheet` to name the return destination in `title`. Optional `detail`, `color` and `accent` describe it and match the applet's theme. Colors are ARGB integers. For automatic return after sign-in, set `until` to the exact root-relative site path including its query. The visit ends when the visible site reaches it. Outside links ignore `until`.

A successful open means the page is in front. It proves nothing about sign-in. Hide private content when requesting the site. Account checks must wait until the site is fully covered. On the site's visibility change to false or after awaiting an explicit hide, [verify the account again](data.md) before resuming private work. Outside links do not emit site visibility changes.

**NAV-06** Clear pending feedback on every exit. An open can return `false` after Back, a superseding address or a load failure. Stay on the originating screen. Do not retry automatically or duplicate a browser notice. Handle session errors separately. Cancel obsolete opens where supported and ignore stale completions. Cancelling a wait cannot close a page already shown. Use the stack page's hide call for that.

When the host dispatches Android Back to Moksha, it cancels an opening page or dismisses the top layer first, such as fullscreen or a file offer. Back on the page closes it directly, regardless of website history. Let the platform handle it before applet history.
