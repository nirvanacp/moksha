import type { Link } from "../shared/types";

/** Query parameters that often carry a session or form token. A feed never carries those out of the page. */
const SECRET = /auth|token|csrf|xsrf|sig|session|key|nonce/i;

/** The link's address without its fragment and token-like query parameters, or null for a link that is not to a web page. */
function linkUrl(link: HTMLAnchorElement): string | null {
  let url: URL;
  try {
    url = new URL(link.href);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" && url.protocol !== "http:") return null;
  // GeckoView can hide the iterator. Deleting during forEach would skip adjacent names.
  const remove: string[] = [];
  url.searchParams.forEach((_, name) => {
    if (SECRET.test(name)) remove.push(name);
  });
  for (const name of remove) url.searchParams.delete(name);
  url.hash = "";
  return url.href;
}

/**
 * The normalizer of the links feed: one parsed document in, feed records out, keyed by address
 * (the first link to each address wins, so keys are unique). Pure: it reads and changes nothing else.
 */
export function readLinks(doc: Document): { key: string; value: Link }[] {
  const records: { key: string; value: Link }[] = [];
  const seen = new Set<string>();
  const links = doc.querySelectorAll<HTMLAnchorElement>("a[href]");
  for (let i = 0; i < links.length; i++) {
    const link = links[i];
    const url = linkUrl(link);
    if (url === null || seen.has(url)) continue;
    seen.add(url);
    const around = link.closest("li, p")?.textContent?.trim().slice(0, 200) ?? "";
    records.push({ key: url, value: { text: link.textContent?.trim() ?? "", url, around } });
  }
  return records;
}
