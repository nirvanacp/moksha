import { memo } from "react";
import { ScrollMemory, useRouter, useStore } from "hacklet/sdk/react";
import type { Link } from "../shared/types";
import { useData } from "../ui/data";

/** One row; the feed keeps a record's identity while it is unchanged, so a row re-renders only when its link does. */
const LinkRow = memo(function LinkRow({ link, open }: { link: Link; open: (url: string) => void }) {
  return (
    <li>
      <button type="button" onClick={() => open(link.url)}>{link.text || link.url}</button>
    </li>
  );
});

export function Home() {
  const links = useStore(useData().links);
  const { navigate } = useRouter();
  // The destination's route decides what shows: a URL without a screen shows the website.
  const open = (url: string) => navigate({ url });
  if (links.items.length === 0) {
    if (links.status === "error") return <p role="alert" className="notice">This page couldn't be read. {links.error?.message}</p>;
    return <p role="status" className="notice">{links.status === "ready" ? "No links on this page." : "Loading…"}</p>;
  }
  return (
    <ScrollMemory className="screen">
      <h1>Links</h1>
      <ul className="links">
        {links.items.map((link, i) => <LinkRow key={links.keys[i]} link={link} open={open} />)}
      </ul>
    </ScrollMemory>
  );
}
