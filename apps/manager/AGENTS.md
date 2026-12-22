# AGENTS.md

These rules add to the `AGENTS.md` in the Moksha root for the Kotlin shell in `apps/manager/`. They are for platform developers; applet and servelet builders never need them.

## Themes

The shell has four themes: Solarized (the default), Light, Dimmed and Dark. `settings/Brand.kt` holds the palette of each one and the Material style that goes with it.

- Every new or changed page, sheet, dialog or UI element must work in all four themes: Solarized, Light, Dimmed and Dark.
- Colour shell UI with `Brand` tokens (or the `ui/Tokens` built from them), never with literal colours, `Color.WHITE`/`Color.BLACK` or `@color` resources. Applet web content keeps the applet's own colours.
- Build dialogs, sheets, pickers and popups from the themed context: `Brand.themed(context)` or `Brand.dialog(context)`, never a bare activity or application context.
- Never add `values-night` resources for shell colours: the theme follows the app setting, not the system dark mode.
- A new token gets a value in all four palettes in `Brand.apply`, and a new Material colour goes into all four `Theme.Moksha.<Look>` styles in `res/values/themes.xml`.
- Before calling a UI change done, check it on your thread's emulator (see **Devices** in the root `AGENTS.md`) in all four themes (Settings > Appearance); Developer options > Previews shows pages that otherwise need an account.
