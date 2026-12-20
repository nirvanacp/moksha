import { connect } from "@moksha/web";

async function start() {
  const client = await connect();
  const status = document.createElement("h2");
  const button = document.createElement("button");
  const pick = () => client.files.pick({ accept: ["text/plain"] });
  async function denied() {
    try {
      await pick();
      return false;
    } catch (error) {
      return (error as { code?: string }).code === "USER_ACTION_REQUIRED";
    }
  }
  const form = document.createElement("form");
  form.innerHTML = `
    <input aria-label="Form field" enterkeyhint="go" value="Submit with Enter">
    <button type="submit" hidden>Submit</button>
    <a href="#">Document link</a>
    <input type="checkbox" aria-label="Document checkbox">
    <div role="tab" tabindex="0">Document tab</div>
    <div role="button" tabindex="0">Custom document</div>
    <div role="menuitem" tabindex="0">Document menu item</div>
    <button type="button">Redirect focus</button>
    <button type="button">Other target</button>
  `;
  button.textContent = "Choose document";
  document.getElementById("root")!.append(status, button, form);
  const cover = document.createElement("button");
  cover.textContent = "Show website";
  document.getElementById("root")!.append(cover);
  cover.onclick = async () => {
    client.website.show("primary");
    status.textContent = await denied() ? "Covered request blocked" : "Unexpected result";
  };
  if (!await denied()) throw Error("Unexpected startup picker result");
  const extra = document.createElement("div");
  extra.innerHTML = `
    <select aria-label="Choose type"><option>Current type</option><option>New type</option></select>
    <div>Plain handler</div>
  `;
  const plain = extra.querySelector("div")!;
  plain.onclick = () => { plain.textContent = "Plain activated"; };
  extra.querySelector("select")!.onchange = () => { status.textContent = "Type changed"; };
  document.getElementById("root")!.append(extra);
  const cases = document.createElement("section");
  cases.innerHTML = `
    <div style="position:relative;width:220px">
      <button style="width:100%;height:28px">Blocked row</button>
      <button style="position:absolute;inset:0;width:100%;height:100%">Blocked overlay</button>
    </div>
    <div style="position:relative;width:220px">
      <button style="height:60px;width:100%">Covered row</button>
      <button style="position:absolute;top:0;left:0;width:100%;height:40px">Overlapping bar</button>
    </div>
    <div style="width:10em;text-align:right">Prefix here <a href="#">Wrapped link</a></div>
    <div style="height:48px;overflow:auto">
      <div style="height:48px"></div>
      <button style="height:48px">Scrolled row</button>
      <button style="height:48px">Wrong row</button>
    </div>
  `;
  document.getElementById("root")!.append(cases);
  const [blocked, overlay, row, bar, moving, wrong] = cases.querySelectorAll("button");
  const wrapped = cases.querySelector("a")!;
  row.onclick = () => run("Covered row");
  blocked.onclick = overlay.onclick = bar.onclick = wrong.onclick = () => { status.textContent = "Wrong target"; };
  wrapped.onclick = e => {
    e.preventDefault();
    if (wrapped.getClientRects().length > 1) void run("Wrapped link");
    else status.textContent = "Link did not wrap";
  };
  moving.onclick = () => run("Scrolled row");
  moving.parentElement!.scrollTop = 48;
  client.ready();
  if (!await denied()) throw Error("Unexpected automatic picker result");
  const primary = client.context("primary");
  await primary.info();
  const key = await primary.press("Enter", { input: "trusted" });
  status.textContent = key.outcome === "observed" && await denied() ? "Hidden key blocked" : "Unexpected hidden key";
  let count = 0;
  const run = async (name: string) => {
    const index = ++count;
    if (name === "Wrapped link") {
      moving.parentElement!.scrollTop = 0;
      setTimeout(() => { moving.parentElement!.scrollTop = 48; }, 50);
    }
    status.textContent = "Choosing " + name;
    try {
      const files = await pick();
      status.textContent = files.length === 0 && await denied() ? "Reuse blocked " + index + " " + name : "Unexpected result";
    } catch (error) {
      status.textContent = (error as {code?: string}).code || "Picker failed";
    }
  };
  button.onclick = () => run("Choose document");
  form.onsubmit = e => { e.preventDefault(); void run("Submit with Enter"); };
  for (const node of form.querySelectorAll<HTMLElement>("a,input[type=checkbox],div")) {
    node.onclick = e => {
      if (node.tagName === "A") e.preventDefault();
      void run(node.getAttribute("aria-label") || node.textContent!);
    };
  }
  // Probe within the three-second grant window. A wrong click or grant fails the case.
  setTimeout(async () => {
    if (status.textContent === "Hidden key blocked" && await denied() &&
        status.textContent === "Hidden key blocked") status.textContent = "No activation";
  }, 1800);
  const [redirect, other] = form.querySelectorAll<HTMLButtonElement>("button[type=button]");
  other.onclick = () => { status.textContent = "Wrong target"; };
  redirect.onfocus = () => other.focus();
  redirect.onclick = () => run("Redirect focus");
}

void start();
