# Current specification

## Identity

Name Example, id `example-com`, origin https://example\.com. Created 2026-12-16T11:03:55+05:30. Template `react`, TypeScript: the UI is React, through `HackletProvider`, `ScreenStack` and `useStore` of `hacklet/sdk/react`.

| Version | Value |
| --- | --- |
| Manifest schema | 6 |
| Bundle format | 3 |
| Protocol | 3 |
| Page control API (`adapterApi`) | 1 |
| `hacklet` (SDK, tools and kit) | 0.0.4 (see `hacklet/kit.json`) |

## Product scope

Not established yet. Record the user's goals, preserved website workflows and exclusions here.

## Contexts

| Context | Start URL |
| --- | --- |
| primary | https://example\.com/ |

## Routes

The router table is in `src/routes.ts`.

| Route id | Pattern and example URL | Screen | Context | Ready reader | Loading, empty, sign-in and error | Back | Status | Evidence |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| home | `/`, https://example\.com/ | home | primary | none: the links feed's status | loading, empty and error notices; no sign-in | leaves the applet from the start page | implemented | none: scaffold, not verified |

Any other URL shows the website. Presentation is explicit (`src/data/presentation.ts`): the website shows only when the person chooses View website, a page needs sign-in, or a URL has no screen.

## Page module and data

`src/page.ts`: memory-only list feed `links` (at most 100 records), published by `start` from each parsed document through the normalizer `src/page/links.ts`, keyed by address. No commands. `src/data` holds it as a feed store; screen `home` reads it through the renderer seam `src/view/renderer.ts` and opens a link with `navigate({ url })`.

## Verification

Not run.
