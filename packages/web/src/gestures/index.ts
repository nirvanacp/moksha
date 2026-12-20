/** Snap paging with no per-frame JavaScript. Resizing keeps the selected page. */
export function pager(element: HTMLElement, initial: number, change: (page: number) => void) {
  let page = initial;
  let timer = 0;
  const place = () => { element.scrollLeft = page * element.clientWidth; };
  const settle = () => {
    if (!element.clientWidth) return;
    const next = Math.max(0, Math.min(element.children.length - 1, Math.round(element.scrollLeft / element.clientWidth)));
    if (next !== page) change(page = next);
  };
  const quiet = () => {
    clearTimeout(timer);
    timer = window.setTimeout(settle, 120);
  };
  const resize = new ResizeObserver(place);
  resize.observe(element);
  place();
  const native = "onscrollend" in element;
  element.addEventListener(native ? "scrollend" : "scroll", native ? settle : quiet, { passive: true });
  return {
    go(index: number) {
      element.scrollTo({ left: element.clientWidth * index, behavior: matchMedia("(prefers-reduced-motion: reduce)").matches ? "instant" : "smooth" });
    },
    dispose() {
      resize.disconnect();
      clearTimeout(timer);
      element.removeEventListener(native ? "scrollend" : "scroll", native ? settle : quiet);
    },
  };
}

/** Movement is owned by the browser. A pull can only begin at rest at the top. */
export function pullDistance(x: number, y: number, dx: number, dy: number) {
  const down = dy - y;
  if (down < -4 || Math.abs(dx - x) > Math.max(10, down)) return null;
  return Math.max(0, Math.min(112, down / 2));
}
