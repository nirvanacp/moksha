/** @param {import('@moksha/web/router').Router} router */
export function openHelp(router) {
  return router.navigate({ url: 'https://example.com/help' });
}

// Lower-level projection for an open renderer. Prefer feedStore for page feeds.
export async function observeWindow(renderer, query, commit, onError) {
  const watch = await renderer.observe({ query, range: { start: 0, end: 10 } }, commit, onError);
  return () => watch.close();
}
