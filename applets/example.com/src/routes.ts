import type { RouterRoute } from "hacklet/sdk/router";

/**
 * Routes in match order. A URL without a route shows the website itself in the same session, and
 * the applet screen comes back when the page becomes one the applet knows.
 */
export const ROUTES: RouterRoute[] = [
  { id: "home", pattern: "/", screen: "home", context: "primary" },
];
