import { memo, useState } from "react";
import { ScrollMemory, useHacklet, useRouter, useStore } from "@moksha/react";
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

function Diagnostics() {
  const hacklet = useHacklet();
  const [checking, setChecking] = useState(false);
  const [message, setMessage] = useState("");
  // With logging enabled, exercise the debuggable host before it advertises bar support.
  const showBars = hacklet.limits.bars || hacklet.limits.debugLog;
  if (!hacklet.limits.contextRestart && !showBars) return null;

  async function setBars(light: boolean) {
    try {
      const result = await hacklet.shell.setBars(light
        ? { status: "#fff3c4", navigation: "#c6f5ff", darkIcons: true }
        : { status: "#112236", navigation: "#3d1d4a", darkIcons: false });
      setMessage(result ? "System bars unavailable." : light ? "Light bars requested." : "Dark bars requested.");
    } catch {
      setMessage("Couldn't change the system bars.");
    }
  }

  async function restart() {
    setChecking(true);
    setMessage("Checking website…");
    try {
      const result = await hacklet.context("primary").restart();
      if (result.ok) setMessage(result.restarted ? "Restart requested." : "Reload requested.");
      else setMessage(result.reason === "rate-limited" ? "Wait 30 seconds between retries." : "Restart unavailable.");
    } catch {
      setMessage("Couldn't restart the website.");
    } finally {
      setChecking(false);
    }
  }

  return (
    <details className="diagnostics">
      <summary>Diagnostics</summary>
      {hacklet.limits.contextRestart && (
        <button type="button" disabled={checking} onClick={restart}>Restart website</button>
      )}
      {showBars && (
        <>
          <button type="button" onClick={() => setBars(true)}>Light bars</button>
          <button type="button" onClick={() => setBars(false)}>Dark bars</button>
        </>
      )}
      <div role="status">{message}</div>
    </details>
  );
}

export function Home() {
  const store = useData().links;
  const links = useStore(store);
  const [refresh, setRefresh] = useState<"idle" | "checking" | "done" | "failed">("idle");
  async function checkLinks() {
    setRefresh("checking");
    try {
      await store.refresh();
      setRefresh("done");
    } catch { setRefresh("failed"); }
  }
  const { navigate } = useRouter();
  // The destination's route decides what shows: a URL without a screen shows the website.
  const open = (url: string) => navigate({ url });
  return (
    <ScrollMemory className="screen">
      <h1>Links</h1>
      {links.items.length > 0 ? (
        <ul className="links">
          {links.items.map((link, i) => <LinkRow key={links.keys[i]} link={link} open={open} />)}
        </ul>
      ) : links.status === "error" ? (
        <p role="alert" className="notice">This page couldn't be read. {links.error?.message}</p>
      ) : (
        <p role="status" className="notice">{links.status === "ready" ? "No links on this page." : "Loading…"}</p>
      )}
      {links.status !== "loading" && (
        <div className="check-links">
          <button type="button" onClick={checkLinks} disabled={refresh === "checking"}>Check links</button>
          <span role="status">{refresh === "checking" ? "Checking…" : refresh === "done" ? "Links checked" :
            refresh === "failed" ? "Couldn’t check links. Try again." : ""}</span>
        </div>
      )}
      <Diagnostics />
    </ScrollMemory>
  );
}
