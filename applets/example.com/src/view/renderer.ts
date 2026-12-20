import type { Hacklet } from "@moksha/web";
import type { Router } from "@moksha/web/router";
import type { AppData } from "../data";

/**
 * The renderer seam. A UI reads the applet only through `data` (the data layer's stores) and
 * `router` (which screen shows, and navigation), so another renderer can replace the shipped one
 * without touching the page module or the data layer.
 */
export interface RendererInput {
  hacklet: Hacklet;
  router: Router;
  data: AppData;
}

/**
 * Report readiness after the first meaningful layout, including a loading state.
 */
export type Renderer = (root: HTMLElement, input: RendererInput) => () => void;
