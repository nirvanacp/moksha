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
    <input aria-label="Form field" value="Submit with Enter">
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
  client.ready();
  if (!await denied()) throw Error("Unexpected automatic picker result");
  const primary = client.context("primary");
  await primary.info();
  const key = await primary.press("Enter", { input: "trusted" });
  status.textContent = key.outcome === "observed" && await denied() ? "Hidden key blocked" : "Unexpected hidden key";
  let count = 0;
  const run = async (name: string) => {
    const index = ++count;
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
  const [redirect, other] = form.querySelectorAll<HTMLButtonElement>("button[type=button]");
  other.onclick = () => { status.textContent = "Wrong target"; };
  redirect.onfocus = () => other.focus();
  redirect.onclick = () => run("Redirect focus");
}

void start();
