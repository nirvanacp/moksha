// The Moksha bridge for a website document in GeckoView. It runs in the content-script world of
// every top-level http(s) document, at document start, and connects a native port to the shell.
// The shell answers with `start` only on the context's declared origins; only then does the page
// agent (`page.js`) run, here, with `window.__hackletBridge` as WebView gives it. Website scripts
// never see the bridge or the agent, which live in this world.
//
// The agent also gets `window.__hackletNet`, here and only here, set just before it runs. Its
// contract is the same as the one WebView's document-start script gives:
//
//   window.__hackletNet = {
//     tap(patterns: string[], handler: (r: { url: string, method: string, status: number, body: string }) => void): () => void,
//     holdMedia(on: boolean): void,  // Pause audio and video only while covered.
//     block(rule: { types?: ("image" | "media" | "font")[], urls?: string[] }): void,
//   }
//
// - `tap`: `handler` gets a copy of each response of this document's own `fetch` and
//   `XMLHttpRequest` whose final URL contains one of `patterns` (plain substrings; empty ones are
//   dropped). `url` is the absolute final URL, `method` upper case, `body` the response text (an
//   XHR with responseType "json" is serialised again; one with "arraybuffer" or "blob" is decoded
//   as UTF-8 when its content type is text, JSON, JavaScript, XML or a form). A response without a
//   body, such as a 204, comes with `body: ""`. Each handler gets its own copy of the object.
//   Nothing is issued, replayed or changed: the wrappers call the page's originals unchanged and
//   copy what the page got, a fetch response from a clone read off the page's path. The returned
//   function ends the tap; a `handler` that is not a function, or no non-empty pattern, makes no
//   tap and returns a function that does nothing. Not delivered: bodies over 4 MiB, opaque
//   responses, event streams, image, video, audio, font and octet-stream content types, failed
//   and aborted requests, and other XHR responseTypes. A handler's error, thrown or rejected, is
//   logged here and never reaches the website.
// - Early responses: from document start until the agent's start has run (or 10 s), responses
//   are kept, up to 8 MiB; then each tap made by that time gets its matches, in arrival order.
// - `block`: the rule for this document; each call replaces the last. `types` cancel the page's
//   images, media or fonts; `urls` cancel any request whose whole URL matches a `*` glob (`*`
//   stands for any run of characters). The document's own load is never cancelled. The rule holds
//   only while the website is hidden: it is lifted while the shell shows the website (the shell
//   says so with `start` and with a `revealed` message whenever it changes), and images it broke
//   load again then. An array is taken as `{ types }`; unknown types and empty patterns are
//   ignored.
(() => {
  if (window.top !== window) return;
  let port;
  const listeners = [];
  let started = false;
  const net = connectNet();

  // The agent patches History.prototype in this world. Website calls go through the page world's
  // prototype, so its pushState and replaceState forward to this world's, where the agent sees them.
  // This must happen now, before website scripts take references to the originals.
  const page = window.wrappedJSObject;
  for (const name of ["pushState", "replaceState"]) {
    page.History.prototype[name] = exportFunction(function (...args) { return history[name](...args); }, page);
  }

  function receive(message) {
    switch (message.type) {
      case "ping":
        port.postMessage({ type: "pong", id: message.id });
        return;
      case "start":
        if (started) { net.setShown(message.revealed === true); return; }
        started = true;
        window.__hackletBridge = {
          postMessage(text) { port.postMessage({ type: "message", data: String(text) }); },
          addEventListener(type, listener) { if (type === "message") listeners.push(listener); },
        };
        window.__hackletNet = net.api;
        net.setShown(message.revealed === true);
        // page.js is the applet's built agent; the shell sends it only for the declared origins.
        try {
          (0, eval)(message.code);
        } finally {
          // The taps the agent made while it started get the responses kept for them; the rest go.
          net.settle();
        }
        return;
      case "revealed":
        net.setShown(message.revealed === true);
        return;
      case "message":
        for (const listener of [...listeners]) listener({ data: message.data });
        return;
      case "followLink":
        {
          const link = followLink(message.url);
          port.postMessage({ type: "followed", id: message.id, found: link > 0, taken: link === 2 });
        }
        return;
      case "route":
        route(message.url, message.replace, message.waitMs).then(result =>
          port.postMessage({ type: "routed", id: message.id, pushed: result.pushed, answered: result.answered }));
        return;
    }
  }

  // The history step of the shell's route ladder: pushes (or replaces) the entry, tells the site with
  // a popstate event, and answers whether the site changed the page: a node added or removed under
  // <html> within waitMs, with the document still on the target's origin. This world's history
  // reaches the session's, and the event crosses to the page's listeners; its state is null, so
  // nothing is cloned across worlds. `pushed` says the entry changed, so a fallback load replaces it.
  function route(target, replace, waitMs) {
    let url;
    try { url = new URL(target); } catch (error) { return Promise.resolve({ pushed: false, answered: false }); }
    if (url.origin !== location.origin) return Promise.resolve({ pushed: false, answered: false });
    if (url.href === location.href) return Promise.resolve({ pushed: false, answered: true });
    return new Promise(resolve => {
      let changed = false;
      let pushed = false;
      let done = false;
      let timer = 0;
      const observer = new MutationObserver(records => {
        if (changed || !records.some(r => r.addedNodes.length || r.removedNodes.length)) return;
        changed = true;
        requestAnimationFrame(finish);
      });
      function finish() {
        if (done) return;
        done = true;
        clearTimeout(timer);
        observer.disconnect();
        resolve({ pushed, answered: changed && location.origin === url.origin });
      }
      try {
        observer.observe(document.documentElement, { childList: true, subtree: true });
        history[replace ? "replaceState" : "pushState"](null, "", url.href);
        pushed = true;
        window.dispatchEvent(new PopStateEvent("popstate", { state: null }));
      } catch (error) {
        finish();
        return;
      }
      timer = setTimeout(finish, waitMs);
    });
  }

  // The same step as the shell's FOLLOW_LINK script for WebView: offers a navigation to the page as
  // a click on its own link to the URL. 2 when the page's script took the click, 1 when the page
  // has the link but did not take it, 0 when it has no such link.
  function followLink(target) {
    try {
      const url = new URL(target);
      if (url.origin !== location.origin) return 0;
      const fits = a => a.href === url.href && (!a.target || a.target === "_self") && !a.hasAttribute("download");
      // The links written as the URL's path or the whole URL first, then every link: a site's
      // own links usually take one of those forms, and the full scan costs a long page much more.
      let link;
      if (window.CSS && CSS.escape) {
        const local = url.pathname + url.search + url.hash;
        const exact = 'a[href="' + CSS.escape(local) + '"], a[href="' + CSS.escape(url.href) + '"]';
        link = Array.prototype.find.call(document.querySelectorAll(exact), fits);
      }
      if (!link) link = Array.prototype.find.call(document.querySelectorAll("a[href]"), fits);
      if (!link) return 0;
      let taken = false;
      let reached = false;
      const last = event => {
        reached = true;
        taken = event.defaultPrevented;
        if (!taken) event.preventDefault();
      };
      window.addEventListener("click", last);
      try {
        link.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true, view: window, button: 0 }));
      } finally {
        window.removeEventListener("click", last);
      }
      return !reached || taken ? 2 : 1;
    } catch (error) {
      return 0;
    }
  }

  // The network tap and blocking behind `window.__hackletNet` (contract at the top of this file).
  // The copies are taken in the page world: its XMLHttpRequest and fetch are wrapped now, at
  // document start, before website scripts hold references to them. The background only cancels
  // the requests the block rule names. Logs (GeckoConsole in a debuggable build) carry counts and
  // URL paths, never the query string or response content.
  function connectNet() {
    const BODY_MAX = 4 * 1024 * 1024;
    const EARLY_MS = 10000;
    const EARLY_MAX = 8 * 1024 * 1024;
    const BLOCKABLE = ["image", "media", "font"];
    const NO_RULE = JSON.stringify({ types: [], urls: [] });
    const taps = new Set();
    const counts = { delivered: 0, kept: 0, replayed: 0, large: 0, full: 0, skipped: 0, aborted: 0, failed: 0, handlerErrors: 0 };
    let early = { entries: [], bytes: 0 };
    const earlyTimer = setTimeout(() => endEarly("timeout"), EARLY_MS);
    let rule = { types: [], urls: [] };
    let shown = false;
    let posted = NO_RULE;
    let broke = false;

    const log = message => console.log("Moksha net: " + message);
    const summary = () => Object.entries(counts).map(([name, count]) => `${name} ${count}`).join(", ");
    const pathOf = url => { try { return new URL(url).pathname; } catch (error) { return "?"; } };

    let netPort = null;
    try {
      netPort = browser.runtime.connect({ name: "net" });
      netPort.onMessage.addListener(message => {
        // The background lifted the rule: the images it cancelled can load now.
        if (message && message.type === "applied" && !message.blocking && shown && broke) {
          broke = false;
          reloadImages();
        }
      });
    } catch (error) {
      console.error("Moksha net: no port to the background", error);
    }
    const post = message => {
      try { if (netPort) netPort.postMessage(message); } catch (error) { /* The background is gone. */ }
    };

    const matching = (tap, url) => tap.patterns.some(pattern => url.includes(pattern));
    const matches = url => {
      for (const tap of taps) if (matching(tap, url)) return true;
      return false;
    };
    const query = Document.prototype.querySelector;
    const protectedFields = 'input[type=password i],[autocomplete~="current-password" i],[autocomplete~="new-password" i],[autocomplete~="one-time-code" i],[autocomplete*="cc-" i]';
    const call = (fn, self, ...args) => Reflect.apply(fn, self, args);
    const NativeURL = URL;
    const NativeDecoder = TextDecoder;
    const decode = TextDecoder.prototype.decode;
    const headersGet = Headers.prototype.get;
    const getReader = ReadableStream.prototype.getReader;
    const readChunk = ReadableStreamDefaultReader.prototype.read;
    const cancelReader = ReadableStreamDefaultReader.prototype.cancel;
    const then = Promise.prototype.then;
    const safeDocument = () => !call(query, document, protectedFields);
    const pathname = Object.getOwnPropertyDescriptor(NativeURL.prototype, "pathname").get;
    const unescapePath = decodeURIComponent;
    const exec = RegExp.prototype.exec;
    const sensitive = /sign[-_]?in|sign[-_]?up|log[-_]?in|log[-_]?on|logout|onboarding|account|pass(word|code|key)|verif|auth|session|credential|recovery|challenge|security|token|otp|2fa|mfa|payment|billing|checkout|wallet|credit[-_]?card|card[-_]?details|subscription/i;
    const safePath = url => {
      const path = unescapePath(call(pathname, new NativeURL(url)));
      return !call(exec, sensitive, path) && !call(exec, /%[a-f0-9]{2}/i, path);
    };
    const encoder = new TextEncoder();
    const encode = TextEncoder.prototype.encode;
    const requestLimit = 65536;
    const requestClone = Request.prototype.clone;
    const requestGet = name => Object.getOwnPropertyDescriptor(Request.prototype, name).get;
    // Gecko can expose fetch without a readable Request body. String XHR bodies still work.
    const bodyOf = Object.getOwnPropertyDescriptor(Request.prototype, "body")?.get;
    const headersOf = requestGet("headers");
    const urlOf = requestGet("url");
    const methodOf = requestGet("method");
    const wantsBody = url => {
      for (const t of taps) if (t.requestBody && matching(t, url)) return true;
      return false;
    };
    // Check at send and again at delivery. Never carry a body across a redirect.
    function capture(url, body, input) {
      try {
        if (!wantsBody(url) || !safePath(url) || !safeDocument()) return;
        if (typeof body === "string") {
          if (body.length <= requestLimit && call(encode, encoder, body).length <= requestLimit) return { url, body };
          return;
        }
        if (!input || !bodyOf || !call(bodyOf, input)) return;
        const type = call(headersGet, call(headersOf, input), "content-type") || "";
        if (!call(exec, /^(text\/|application\/(json|x-www-form-urlencoded)\b)/i, type)) return;
        const reader = call(getReader, call(bodyOf, call(requestClone, input)));
        const slot = { url, body: undefined };
        void (async () => {
          try {
            const decoder = new NativeDecoder("utf-8", { fatal: true });
            let bytes = 0, text = "";
            while (true) {
              const result = await call(readChunk, reader);
              const chunk = result.wrappedJSObject || result;
              if (chunk.done) { slot.body = text + call(decode, decoder); break; }
              bytes += chunk.value.byteLength;
              if (bytes > requestLimit) { call(then, call(cancelReader, reader), undefined, () => {}); break; }
              text += call(decode, decoder, chunk.value, { stream: true });
            }
          } catch { /* An unreadable request gives no evidence. */ }
        })();
        return slot;
      } catch { /* Never interfere with the original request. */ }
    }
    const wanted = url => typeof url === "string" && url !== "" && (early !== null || matches(url));

    function handlerFailed(error) {
      counts.handlerErrors++;
      console.error("Moksha net: a tap handler failed", error);
    }
    function dispatch(response) {
      for (const tap of [...taps]) {
        if (!taps.has(tap) || !matching(tap, response.url)) continue;
        try {
          const { capture: request, ...copy } = response;
          if (tap.requestBody && request?.url === response.url && typeof request.body === "string" && safePath(response.url) && safeDocument()) {
            copy.requestBody = request.body;
          }
          const result = tap.handler(copy);
          if (result && typeof result.then === "function") result.then(undefined, handlerFailed);
        } catch (error) {
          handlerFailed(error);
        }
      }
    }
    function endEarly(why) {
      const kept = early;
      if (!kept) return;
      early = null;
      clearTimeout(earlyTimer);
      for (const response of kept.entries) {
        if (!matches(response.url)) continue;
        counts.replayed++;
        dispatch(response);
      }
      log(`early window ended (${why}): ${taps.size} taps; ${summary()}`);
    }
    const deliver = (url, method, status, body, sentAt, capture) => {
      if (typeof body !== "string") { counts.skipped++; return; }
      if (body.length > BODY_MAX) {
        counts.large++;
        log(`not copied ${method} ${pathOf(url)}: over ${BODY_MAX}B`);
        return;
      }
      const response = { url, method, status, body, sentAt, capture };
      if (early) {
        if (early.bytes + body.length > EARLY_MAX) {
          counts.full++;
          log(`dropped early ${method} ${pathOf(url)} ${body.length}B: early window full`);
          return;
        }
        early.bytes += body.length;
        early.entries.push(response);
        counts.kept++;
        return;
      }
      if (!matches(url)) return;
      counts.delivered++;
      log(`#${counts.delivered} delivered ${method} ${pathOf(url)} ${status} ${body.length}B, sent ${Date.now() - sentAt}ms ago`);
      dispatch(response);
    };
    wrapPage(wanted, deliver, counts, BODY_MAX, capture, urlOf, methodOf);

    // The rule in force: the agent's while the website is hidden, none while it is shown.
    function applyRule() {
      const effective = shown ? { types: [], urls: [] } : rule;
      const text = JSON.stringify(effective);
      if (text === posted) return;
      posted = text;
      if (text !== NO_RULE) broke = true;
      post({ type: "block", types: effective.types, urls: effective.urls });
    }
    // The shell says whether it shows the website: with `start`, and in a `revealed` message
    // whenever that changes.
    function setShown(value) {
      if (value === shown) return;
      shown = value;
      pausePlaying();
      if (posted !== NO_RULE || JSON.stringify(rule) !== NO_RULE) log(`website ${shown ? "shown: block lifted" : "hidden: block applies"}`);
      applyRule();
    }
    // An image whose load the rule cancelled loads again when its source is set again.
    function reloadImages() {
      let reloaded = 0;
      for (const image of Array.from(document.images)) {
        try {
          if (!image.complete || image.naturalWidth !== 0) continue;
          const name = image.hasAttribute("src") ? "src" : image.hasAttribute("srcset") ? "srcset" : null;
          if (!name) continue;
          image.setAttribute(name, image.getAttribute(name));
          reloaded++;
        } catch (error) { /* Left as it is. */ }
      }
      if (reloaded) log(`${reloaded} images loading again`);
    }
    window.addEventListener("pagehide", () => log(`document left: ${summary()}`));

    let hold = false;
    function pauseMedia(element) {
      if (element instanceof HTMLMediaElement && !element.paused) element.pause();
    }
    function pausePlaying() {
      if (!hold || shown || document.fullscreenElement) return;
      const media = document.querySelectorAll("video,audio");
      for (let i = 0; i < media.length; i++) pauseMedia(media[i]);
    }
    function onPlay(event) {
      if (hold && !shown && !document.fullscreenElement) pauseMedia(event.target);
    }
    const api = {
      holdMedia(on) {
        if (hold === on) return;
        hold = on;
        if (hold) {
          document.addEventListener("play", onPlay, true);
          document.addEventListener("fullscreenchange", pausePlaying, true);
          pausePlaying();
        } else {
          document.removeEventListener("play", onPlay, true);
          document.removeEventListener("fullscreenchange", pausePlaying, true);
        }
      },
      tap(patterns, handler, options) {
        const list = Array.isArray(patterns) ? patterns.filter(pattern => typeof pattern === "string" && pattern !== "") : [];
        if (typeof handler !== "function" || !list.length) return () => {};
        const tap = { patterns: list, handler, requestBody: options?.requestBody === true };
        taps.add(tap);
        return () => { taps.delete(tap); };
      },
      block(input) {
        const source = Array.isArray(input) ? { types: input } : input && typeof input === "object" ? input : {};
        const types = Array.isArray(source.types) ? BLOCKABLE.filter(type => source.types.includes(type)) : [];
        const urls = Array.isArray(source.urls) ? source.urls.filter(url => typeof url === "string" && url !== "") : [];
        rule = { types, urls };
        log(`block asked: types [${types.join(", ")}], ${urls.length} URL patterns; website ${shown ? "shown" : "hidden"}`);
        applyRule();
      },
    };
    return { api, settle: () => endEarly("settle"), setShown };
  }

  // Wraps the page world's XMLHttpRequest and fetch; `wanted(url)` says whether to copy a
  // response, `deliver(url, method, status, text, sentAt)` takes the copy. The wrappers call the
  // originals with the page's own arguments and `this`, so the page sees what the originals do,
  // their errors included; a failure of the copy never reaches the page. Exported functions are
  // native to the page: their `toString` reads as native code and they take the inner function's
  // name; their `length` is set to the original's.
  function wrapPage(wanted, deliver, counts, bodyMax, capture, urlOf, methodOf) {
    const page = window.wrappedJSObject;
    const stringify = page.JSON.stringify;
    const pageJSON = page.JSON;
    const absolute = url => { try { return new URL(String(url), location.href).href; } catch (error) { return ""; } };
    // A page object as seen through its Xray: calls on it skip anything the page replaced.
    const xray = value => (typeof XPCNativeWrapper === "function" ? XPCNativeWrapper(value) : value);
    // Media, fonts and binary downloads are never copied: they are not text, and while every
    // response is kept early they would crowd out the ones an agent wants.
    const binary = contentType => /^(image|video|audio|font)\/|^application\/octet-stream/.test(String(contentType || "").trim().toLowerCase());
    // The content types whose arraybuffer or blob XHR bodies are copied as text.
    const textual = contentType => /json|text\/|javascript|xml|x-www-form-urlencoded/.test(String(contentType || "").toLowerCase());
    const install = (target, name, wrapper, original) => {
      const exported = exportFunction(wrapper, page);
      try {
        page.Object.defineProperty(exported, "length", cloneInto({ value: original.length, writable: false, enumerable: false, configurable: true }, page));
      } catch (error) { /* Keeps the forwarder's length. */ }
      target[name] = exported;
    };
    const failed = (what, error) => {
      counts.failed++;
      console.error("Moksha net: " + what + " failed", error);
    };

    try {
      const proto = page.XMLHttpRequest.prototype;
      const originalOpen = proto.open;
      const originalSend = proto.send;
      // By request: { method, url, copy, sentAt }; `copy` is set when a send is to be copied.
      const opened = new WeakMap();
      const listening = new WeakSet();
      const copyXhr = xhr => {
        try {
          const request = opened.get(xhr);
          if (!request || !request.copy) return;
          request.copy = false;
          const url = xhr.responseURL || request.url;
          if (!wanted(url)) return;
          if (binary(xhr.getResponseHeader("content-type"))) { counts.skipped++; return; }
          const type = xhr.responseType;
          const status = xhr.status;
          let text;
          if (type === "" || type === "text") text = xhr.responseText;
          else if (type === "json") {
            const value = xhr.wrappedJSObject.response;
            if (value !== null) text = Reflect.apply(stringify, pageJSON, [value]);
          } else if ((type === "arraybuffer" || type === "blob") && textual(xhr.getResponseHeader("content-type"))) {
            // Binary types only when the server calls the body text, as WebView copies them.
            const value = xhr.response;
            if (!value) { counts.skipped++; return; }
            if ((type === "arraybuffer" ? value.byteLength : value.size) > bodyMax) { counts.large++; return; }
            if (type === "arraybuffer") text = new TextDecoder("utf-8").decode(value);
            else {
              value.text().then(
                body => deliver(url, request.method, status, body, request.sentAt, request.capture),
                error => failed("an XHR blob copy", error));
              return;
            }
          }
          deliver(url, request.method, status, text, request.sentAt, request.capture);
        } catch (error) {
          failed("an XHR copy", error);
        }
      };
      install(proto, "open", function open(method, url) {
        try { opened.set(this, { method: String(method).toUpperCase(), url: absolute(url), copy: false, sentAt: 0 }); } catch (error) { /* Not copied. */ }
        return Reflect.apply(originalOpen, this, arguments);
      }, originalOpen);
      install(proto, "send", function send() {
        try {
          const request = opened.get(this);
          if (request) {
            request.copy = wanted(request.url);
            request.capture = capture(request.url, arguments[0]);
            request.sentAt = Date.now();
            if (request.copy && !listening.has(this)) {
              // One listener per request object, for every send on it: it reads the current send.
              const xhr = this;
              listening.add(xhr);
              xhr.addEventListener("load", () => copyXhr(xhr));
            }
          }
        } catch (error) { /* Not copied. */ }
        return Reflect.apply(originalSend, this, arguments);
      }, originalSend);
    } catch (error) {
      console.error("Moksha net: XMLHttpRequest not wrapped", error);
    }

    // Reads a fetch response's clone, chunk by chunk, and gives up past `bodyMax` bytes, so a long
    // or endless body is never held whole.
    const readBody = (stream, done) => {
      const reader = stream.getReader();
      const decoder = new TextDecoder("utf-8");
      const parts = [];
      let bytes = 0;
      const next = () => {
        reader.read().then(result => {
          try {
            const chunk = result.wrappedJSObject || result;
            if (chunk.done) {
              parts.push(decoder.decode());
              done(parts.join(""));
              return;
            }
            bytes += chunk.value.byteLength;
            if (bytes > bodyMax) {
              parts.length = 0;
              done(null, true);
              reader.cancel().then(undefined, () => {});
              return;
            }
            parts.push(decoder.decode(chunk.value, { stream: true }));
            next();
          } catch (error) {
            failed("a fetch body copy", error);
            try { reader.cancel().then(undefined, () => {}); } catch (cancelError) { /* Already gone. */ }
          }
        }, () => { counts.aborted++; });
      };
      next();
    };
    const copyFetch = (response, method, requestUrl, sentAt, requestBody) => {
      try {
        const url = response.url || requestUrl;
        if (!wanted(url)) return;
        if (response.type === "opaque" || response.type === "opaqueredirect") { counts.skipped++; return; }
        const headers = response.headers;
        if (Number(headers.get("content-length")) > bodyMax) { counts.large++; return; }
        const contentType = headers.get("content-type");
        if (binary(contentType) || String(contentType || "").toLowerCase().includes("text/event-stream")) { counts.skipped++; return; }
        const status = response.status;
        const body = response.clone().body;
        if (!body) { deliver(url, method, status, "", sentAt, requestBody); return; }
        readBody(body, (text, tooLarge) => {
          if (tooLarge) counts.large++;
          else deliver(url, method, status, text, sentAt, requestBody);
        });
      } catch (error) {
        failed("a fetch copy", error);
      }
    };
    try {
      const originalFetch = page.fetch;
      const PageRequest = page.Request;
      const reject = page.Promise.reject;
      const PagePromise = page.Promise;
      install(page, "fetch", function fetch(input, init) {
        const sentAt = Date.now();
        // Construct in the page realm so Web IDL reads the real init dictionary once.
        let request;
        try { request = new PageRequest(input, init); }
        catch (error) { return Reflect.apply(reject, PagePromise, [error]); }
        const native = xray(request);
        const url = Reflect.apply(urlOf, native, []);
        const method = Reflect.apply(methodOf, native, []);
        const requestBody = capture(url, undefined, native);
        const result = Reflect.apply(originalFetch, page, [request]);
        try {
          if (wanted(url)) {
            const promise = xray(result);
            (typeof promise.then === "function" ? promise : result).then(
              response => copyFetch(response, method, url, sentAt, requestBody),
              () => { counts.aborted++; });
          }
        } catch (error) {
          failed("a fetch copy", error);
        }
        return result;
      }, originalFetch);
    } catch (error) {
      console.error("Moksha net: fetch not wrapped", error);
    }
  }

  // A tapped link that opens a new window goes to the shell instead, which decides where it opens,
  // as WebView's hit test does. Only the user's own click, after the website's handlers let it go.
  window.addEventListener("click", event => {
    if (event.defaultPrevented || !event.isTrusted || event.button !== 0) return;
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    const link = event.target instanceof Element ? event.target.closest("a[href], area[href]") : null;
    if (!link || link.hasAttribute("download") || typeof link.href !== "string") return;
    const base = document.querySelector("base[target]");
    const target = (link.getAttribute("target") ?? (base ? base.getAttribute("target") : "") ?? "").toLowerCase();
    if (!opensWindow(target)) return;
    let url;
    try { url = new URL(link.href); } catch (error) { return; }
    if (url.protocol !== "https:" && url.protocol !== "http:") return;
    event.preventDefault();
    port.postMessage({ type: "windowLink", url: url.href });
  });

  // A target names a new window unless it is this window, its parent or top, or one of its frames.
  function opensWindow(target) {
    if (!target || target === "_self" || target === "_parent" || target === "_top") return false;
    if (target === "_blank") return true;
    for (let i = 0; i < window.frames.length; i++) {
      try { if (window.frames[i].name === target) return false; } catch (error) { /* Another origin's frame. */ }
    }
    return true;
  }

  function connect() {
    const current = browser.runtime.connectNative("moksha");
    port = current;
    current.onMessage.addListener(message => { if (current === port) receive(message); });
    current.postMessage({ type: "hello", ping: true });
  }

  // A different document took the session's port while this one was in the back-forward
  // cache. Reconnect before the page agent's pageshow listener binds the document again.
  window.addEventListener("pageshow", event => {
    if (!event.isTrusted || !event.persisted) return;
    port.disconnect();
    connect();
  });
  connect();
})();
