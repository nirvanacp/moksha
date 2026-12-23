# Chakra logo

The files in [chakra](chakra) are the only source for the Moksha chakra logo, also called the wheel. Copy or convert them. Never redraw the logo, trace an old copy or generate a new variant.

| File | Drawing | Colors |
| --- | --- | --- |
| [chakra-outline-white-on-maroon.svg](chakra/chakra-outline-white-on-maroon.svg) | Outlined | Main |
| [chakra-outline-maroon-on-beige.svg](chakra/chakra-outline-maroon-on-beige.svg) | Outlined | Inverted |
| [chakra-solid-white-on-maroon.svg](chakra/chakra-solid-white-on-maroon.svg) | Solid | Main |
| [chakra-solid-maroon-on-beige.svg](chakra/chakra-solid-maroon-on-beige.svg) | Solid | Inverted |

## Choose by size

- **Outlined** (hollow rim, hub and dots) is for large logos, where the wheel is more than 48 px or dp across.
- **Solid** (filled rim, hub and dots) is for very small logos, 48 px or dp and under: favicons, toolbar buttons, list rows, notification icons and badges. The outlined wheel blurs at these sizes. App launcher icons also use it.

Judge by the size on screen, not the size of the file.

## Colors

Maroon is `#5e1a14`, white is `#ffffff` and beige is `#f7f1e6`. On a maroon background the wheel is white. On a light background the wheel is maroon and the background is beige. A single-color wheel may take the color of its surroundings, as tinted app icons do. Android notification icons must be white on transparent.

## Convert

- For a transparent logo remove the `<rect>` background. Crop the `viewBox` to `-368 -368 736 736` when the wheel should fill the canvas.
- The eight small circles touch the rim at a single point. They never overlap it or leave a gap.
- Keep the shapes and stroke widths in proportion. Scale the whole wheel, never one part.
- Name `brand/README.md` or `brand/chakra/` in a comment in the converted file.

## Android copies

These copies still show the previous version, with small circles that overlap the rim and beige as the light color. Convert them from the current SVGs when they are next updated.

| Resource | Drawing |
| --- | --- |
| `apps/manager/src/main/res/drawable/ic_moksha_mark_large.xml` | Outlined, tinted |
| `apps/manager/src/main/res/drawable/ic_moksha_mark.xml` | Solid, tinted |
| `apps/manager/src/main/res/drawable/ic_launcher_foreground.xml` | Solid, colored by `values/launcher.xml` |
| `apps/manager/src/main/res/drawable/ic_stat_moksha.xml` | Solid, white |
| `cli/moksha/templates/starter/res/main/drawable/moksha_logo.xml` | Outlined, tinted |
| `cli/moksha/templates/starter/res/main/drawable/launcher_foreground.xml` | Solid, beige |
| `runtime/android/providers/shared/src/main/res/drawable/moksha_badge.xml` | Solid, colored by `values/moksha_badge.xml` |

The starter also draws the outlined logo in code, in `cli/moksha/templates/starter/flutter/main.dart` and `cli/moksha/templates/starter/react-native/index.js`.

When the logo changes, update the SVGs first and then every copy listed here.
