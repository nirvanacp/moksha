// Resource blocking for the Moksha bridge. The network tap itself lives in the content script
// (bridge.js), which copies the page's own fetch and XMLHttpRequest responses; nothing here reads a
// response. A document's bridge sends its block rule on a port named "net": `{ type: "block",
// types, urls }`, the rule in force for that document now (empty while the website is shown), and
// gets `{ type: "applied", blocking }` once the rule is in force.
// Requests of the tab whose webRequest type belongs to a blocked type, or whose URL matches one of
// the `*` globs, are cancelled; the main-frame document never is. Nothing else is issued, changed
// or held back.
//
// The blocking listener is registered only while some tab has a rule, so pages without one pay
// nothing for it. Logs (logcat tag GeckoConsole in a debuggable build) carry counts, never a URL
// or response content.
"use strict";

/** The webRequest resource types each blockable type cancels. */
const BLOCK_TYPES = { image: ["image", "imageset"], media: ["media"], font: ["font"] };

/** By tab id: { port, types: Set<webRequest type>, urls: RegExp[], cancelled: { [reason]: count } }. */
const tabs = new Map();

function log(message) {
  console.log("Moksha net: " + message);
}

/** A `*` glob on the whole URL: `*` stands for any run of characters, everything else is literal. */
function globPattern(glob) {
  const source = glob.split("*").map(part => part.replace(/[\\^$.|?+()[\]{}]/g, "\\$&")).join(".*");
  return new RegExp("^" + source + "$");
}

function hasRule(tab) {
  return tab.types.size > 0 || tab.urls.length > 0;
}

function countsOf(tab) {
  const entries = Object.entries(tab.cancelled);
  return entries.length ? entries.map(([reason, count]) => `${reason} ${count}`).join(", ") : "none";
}

function onBeforeRequest(details) {
  try {
    if (details.type === "main_frame") return {};
    const tab = tabs.get(details.tabId);
    if (!tab) return {};
    let reason = null;
    if (tab.types.has(details.type)) reason = details.type;
    else if (tab.urls.some(pattern => pattern.test(details.url))) reason = "url";
    if (!reason) return {};
    tab.cancelled[reason] = (tab.cancelled[reason] || 0) + 1;
    return { cancel: true };
  } catch (error) {
    log(`onBeforeRequest failed: ${error}`);
    return {};
  }
}

/** Registers the blocking listener while any tab has a rule, and removes it when none has. */
function listen() {
  const wanted = [...tabs.values()].some(hasRule);
  const listening = browser.webRequest.onBeforeRequest.hasListener(onBeforeRequest);
  if (wanted && !listening) browser.webRequest.onBeforeRequest.addListener(onBeforeRequest, { urls: ["<all_urls>"] }, ["blocking"]);
  else if (!wanted && listening) browser.webRequest.onBeforeRequest.removeListener(onBeforeRequest);
}

function setRule(tabId, tab, message) {
  const types = new Set();
  for (const type of Array.isArray(message.types) ? message.types : []) {
    if (Object.prototype.hasOwnProperty.call(BLOCK_TYPES, type)) for (const requestType of BLOCK_TYPES[type]) types.add(requestType);
  }
  const urls = [];
  for (const url of Array.isArray(message.urls) ? message.urls : []) {
    if (typeof url === "string" && url !== "") urls.push(globPattern(url));
  }
  tab.types = types;
  tab.urls = urls;
  log(`tab ${tabId} blocks types [${[...types].join(", ")}] and ${urls.length} URL patterns; cancelled so far: ${countsOf(tab)}`);
  listen();
  // The bridge reloads the images the rule broke once it knows the rule is gone.
  try { tab.port.postMessage({ type: "applied", blocking: hasRule(tab) }); } catch (error) { /* The document is gone. */ }
}

/** Forgets the tab's document: its rule ends with it. */
function release(tabId, tab) {
  if (hasRule(tab) || Object.keys(tab.cancelled).length) log(`tab ${tabId} document gone; cancelled: ${countsOf(tab)}`);
  tabs.delete(tabId);
  listen();
}

browser.tabs.onRemoved.addListener(tabId => {
  const tab = tabs.get(tabId);
  if (tab) release(tabId, tab);
});

// One port per top-level document, from bridge.js at document start. A new document of the tab
// replaces the last one's rule; its own rule arrives once its agent asks for one.
browser.runtime.onConnect.addListener(port => {
  if (port.name !== "net") return;
  const tabId = port.sender && port.sender.tab ? port.sender.tab.id : undefined;
  if (tabId === undefined || tabId < 0) {
    log("a bridge connected without a tab; its blocks do nothing");
    return;
  }
  const last = tabs.get(tabId);
  if (last) release(tabId, last);
  const tab = { port, types: new Set(), urls: [], cancelled: {} };
  tabs.set(tabId, tab);
  port.onMessage.addListener(message => {
    if (tabs.get(tabId) !== tab || !message || message.type !== "block") return;
    try { setRule(tabId, tab, message); } catch (error) { log(`tab ${tabId} block failed: ${error}`); }
  });
  port.onDisconnect.addListener(() => {
    if (tabs.get(tabId) === tab) release(tabId, tab);
  });
});
