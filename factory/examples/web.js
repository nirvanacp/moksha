/** @param {import('@moksha/web/router').Router} router */
export function openHelp(router) {
  return router.navigate({ url: 'https://example.com/help' });
}

// Supply a declared memory feed and release the watch on unmount.
export async function observeWindow(renderer, query, commit, onError) {
  const watch = await renderer.observe({ query, range: { start: 0, end: 10 } }, commit, onError);
  return () => watch.close();
}
