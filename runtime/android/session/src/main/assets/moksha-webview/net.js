// The network tap and resource blocking for a website context in Android WebView. `WebViewPage` in
// the Moksha app and `EmbeddedAssets` in a native applet put this script in front of the applet's
// page agent in one document-start script, on the context's declared origins only, so it runs in
// every top-level document there before the agent and before any website script.
//
// Contract, the same as GeckoView's `bridge.js` gives:
//
//   window.__mokshaNet = {
//     tap(patterns: string[], handler: (r: { url, method, status, body: string }) => void): () => void,
//     tapSocket(patterns: string[], handler: (e: { url, event: "open" | "message" | "close", data? }) => void): () => void,
//     holdMedia(on: boolean): void,  // Pause audio and video only while covered.
//     block(rule: { types?: ("image" | "media" | "font")[], urls?: string[] }): void,
//   }
//
// - `tap`: `handler` gets a copy of each response of this document's own `fetch` and
//   `XMLHttpRequest` whose final URL contains one of `patterns` (plain substrings; empty ones are
//   dropped). `body` is the response text (an XHR with responseType "json" is serialised again; one
//   with "arraybuffer" or "blob" is decoded as UTF-8 when its content type is text, JSON,
//   JavaScript, XML or a form). A response without a body, such as a 204, comes with `body: ""`.
//   Each handler gets its own copy of the object. Nothing is issued, replayed or changed: each
//   wrapper calls the page's original unchanged and copies the response the page got (a clone of a
//   fetch response, read off the page's path). The returned function ends the tap; a `handler` that
//   is not a function, or no non-empty pattern, makes no tap and returns a function that does
//   nothing. Bodies over 4 MiB, unreadable (opaque) responses, event streams, media and binary
//   content types, failed and aborted requests are not delivered. A handler's error, thrown or
//   rejected, is logged here and never reaches the website.
// - Early responses: from document start responses are kept, up to 8 MiB. The early window ends
//   when the agent script has run, or after 10 s; then each tap made by that time gets its
//   matches, in arrival order.
// - `tapSocket`: `handler` gets a copy of what this document's own WebSockets receive, in order for
//   each socket, when the address without its query contains one of `patterns`. `data` is a string
//   or an ArrayBuffer of its own. What the page sends is never copied. A tap sees sockets made
//   before and after it, from then on; nothing is kept for later. A message over 4 MiB, or one that
//   arrives or would be handed over while the page shows a protected field, is dropped. While reading
//   blobs, each socket queues up to 1,024 messages and 16 MiB. WebView only.
// - `block`: sends the rule to the shell, which answers matching requests of this hidden page with
//   an empty response (`types` image through WebView's image switch, media and font by request;
//   `urls` as `*` globs on the whole URL). The rule replaces the last one, holds for this document,
//   and is lifted while the website is shown. An array is taken as `{ types }`. While films are
//   blocked and the website is covered, the page's own `fetch` for a film file learns of it BLOCKED_MS
//   late, or as soon as the page gives up, the website is shown or the rule goes. Some players ask again the moment they get nothing, and would never rest.
//
// The page agent reads `window.__mokshaNet` once at document start (`startAgent` in the SDK's
// page agent) and deletes it. The property is non-enumerable and removes itself on that first read,
// so website scripts, which run later, never find it; the tap state lives in this closure only.
// The wrappers are proxies of the originals: they keep `name` and `length`, and
// `Function.prototype.toString` answers the original's native source for them.
(() => {
  if (window.top !== window) return;
  const bridge = window.__mokshaBridge;
  if (!bridge || typeof bridge.postMessage !== "function") return;

  const BODY_MAX = 4 * 1024 * 1024;
  /** Socket messages of one socket that wait for a blob to be read. */
  const QUEUED_MAX = 4 * BODY_MAX;
  const QUEUED_MESSAGES_MAX = 1024;
  const EARLY_MS = 10000;
  const BLOCKED_MS = 10000;
  const EARLY_MAX = 8 * 1024 * 1024;
  const BLOCK_MESSAGE = "moksha.net.block";
  const DOCUMENT_MESSAGE = "moksha.net.document";
  const BLOCKABLE = ["image", "media", "font"];

  // Built-ins are taken now, before website scripts can replace them; later calls go to these.
  const apply = Reflect.apply;
  const call = (fn, self, ...args) => apply(fn, self, args);
  const post = bridge.postMessage;
  const stringify = JSON.stringify;
  const now = Date.now;
  const later = window.setTimeout;
  const cancelLater = window.clearTimeout;
  const microtask = window.queueMicrotask;
  const logError = console.error;
  const then = Promise.prototype.then;
  const includes = String.prototype.includes;
  const toLowerCase = String.prototype.toLowerCase;
  const toUpperCase = String.prototype.toUpperCase;
  const split = String.prototype.split;
  const NativeURL = URL;
  const NativeRequest = window.Request;
  const NativePromise = Promise;
  const reject = Promise.reject.bind(Promise);
  // Whether films are blocked, and the answers about them that wait for their turn.
  let blocksMedia = false;
  const FILM = /^[^?#]*\.(?:mp4|m4v|m4s|m4a|mov|webm|mkv|ogg|ogv|oga|opus|mp3|aac|wav|flac|ts)(?:[?#]|$)/i;
  const isMatch = RegExp.prototype.test;
  const resting = new Set();
  const NativeProxy = Proxy;
  const NativeWeakMap = WeakMap;
  const mapGet = WeakMap.prototype.get;
  const mapSet = WeakMap.prototype.set;
  const addListener = EventTarget.prototype.addEventListener;
  const removeListener = EventTarget.prototype.removeEventListener;
  const xhrProto = XMLHttpRequest.prototype;
  const xhrOpen = xhrProto.open;
  const xhrSend = xhrProto.send;
  const xhrHeader = xhrProto.getResponseHeader;
  const xhrGet = name => Object.getOwnPropertyDescriptor(xhrProto, name).get;
  const xhrStatus = xhrGet("status");
  const xhrType = xhrGet("responseType");
  const xhrText = xhrGet("responseText");
  const xhrResponse = xhrGet("response");
  const xhrUrl = xhrGet("responseURL");
  const xhrState = xhrGet("readyState");
  const responseProto = Response.prototype;
  const responseGet = name => Object.getOwnPropertyDescriptor(responseProto, name).get;
  const responseUrl = responseGet("url");
  const responseStatus = responseGet("status");
  const responseType = responseGet("type");
  const responseHeaders = responseGet("headers");
  const responseBody = responseGet("body");
  const responseClone = responseProto.clone;
  const headersGet = Headers.prototype.get;
  const getReader = ReadableStream.prototype.getReader;
  const readChunk = ReadableStreamDefaultReader.prototype.read;
  const cancelReader = ReadableStreamDefaultReader.prototype.cancel;
  const NativeDecoder = TextDecoder;
  const decode = TextDecoder.prototype.decode;
  const blobSize = Object.getOwnPropertyDescriptor(Blob.prototype, "size").get;
  const blobText = Blob.prototype.text;
  const byteLength = Object.getOwnPropertyDescriptor(ArrayBuffer.prototype, "byteLength").get;

  // Errors can include a response body. Only log the fixed operation label.
  const fail = what => { try { call(logError, console, "Moksha net: " + what); } catch { /* Nothing to log to. */ } };
  const absolute = url => { try { return new NativeURL(String(url), location.href).href; } catch { return ""; } };
  const has = (text, part) => call(includes, text, part);

  // Masks the wrappers: Function.prototype.toString answers each original's source for its proxy.
  const masks = new NativeWeakMap();
  const toString = Function.prototype.toString;
  const maskedToString = new NativeProxy(toString, {
    apply(target, self, args) { return apply(target, call(mapGet, masks, self) || self, args); },
  });
  call(mapSet, masks, maskedToString, toString);
  Function.prototype.toString = maskedToString;
  const wrap = (original, trap) => {
    const proxy = new NativeProxy(original, { apply: trap });
    call(mapSet, masks, proxy, original);
    return proxy;
  };

  // Taps and the early window.
  const taps = [];
  let early = { until: now() + EARLY_MS, entries: [], bytes: 0 };
  const earlyTimer = later(() => endEarly(), EARLY_MS);
  const matches = (url, patterns) => {
    for (let i = 0; i < patterns.length; i++) if (has(url, patterns[i])) return true;
    return false;
  };
  const tapped = url => {
    for (let i = 0; i < taps.length; i++) if (matches(url, taps[i].patterns)) return true;
    return false;
  };
  const earlyActive = () => {
    if (early && now() > early.until) endEarly();
    return early !== null;
  };
  const query = Document.prototype.querySelector;
  const protectedFields = 'input[type=password i],[autocomplete~="current-password" i],[autocomplete~="new-password" i],[autocomplete~="one-time-code" i],[autocomplete*="cc-" i]';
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
  const bodyOf = requestGet("body");
  const headersOf = requestGet("headers");
  const urlOf = requestGet("url");
  const methodOf = requestGet("method");
  const signalOf = requestGet("signal");
  const abortedOf = Object.getOwnPropertyDescriptor(AbortSignal.prototype, "aborted").get;
  const reasonOf = Object.getOwnPropertyDescriptor(AbortSignal.prototype, "reason").get;
  const wantsBody = url => {
    for (let i = 0; i < taps.length; i++) if (taps[i].requestBody && matches(url, taps[i].patterns)) return true;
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
      if (!input || !call(bodyOf, input)) return;
      const type = call(headersGet, call(headersOf, input), "content-type") || "";
      if (!call(exec, /^(text\/|application\/(json|x-www-form-urlencoded)\b)/i, type)) return;
      const reader = call(getReader, call(bodyOf, call(requestClone, input)));
      const slot = { url, body: undefined };
      void (async () => {
        try {
          const decoder = new NativeDecoder("utf-8", { fatal: true });
          let bytes = 0, text = "";
          while (true) {
            const chunk = await call(readChunk, reader);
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
  const wanted = url => typeof url === "string" && url !== "" && (earlyActive() || tapped(url));
  const dispatch = response => {
    for (const tap of taps.slice()) {
      if (!matches(response.url, tap.patterns)) continue;
      try {
        const { capture: request, ...copy } = response;
        if (tap.requestBody && request?.url === response.url && typeof request.body === "string" && safePath(response.url) && safeDocument()) {
          copy.requestBody = request.body;
        }
        const result = tap.handler(copy);
        if (result && typeof result.then === "function") call(then, result, undefined, () => fail("a tap handler failed"));
      } catch { fail("a tap handler failed"); }
    }
  };
  function endEarly() {
    const kept = early;
    if (!kept) return;
    early = null;
    cancelLater(earlyTimer);
    for (const response of kept.entries) if (tapped(response.url)) dispatch(response);
  }
  const deliver = (url, method, status, body, sentAt, capture) => {
    if (typeof body !== "string" || body.length > BODY_MAX) return;
    const response = { url, method, status, body, sentAt, capture };
    if (earlyActive()) {
      if (early.bytes + body.length > EARLY_MAX) return;
      early.bytes += body.length;
      early.entries.push(response);
      return;
    }
    dispatch(response);
  };

  // Only bodies that can be text, and not too big to copy. A stream without an end (an event
  // stream) or a media body is never copied: its clone would buffer for as long as it runs.
  const copyable = (contentType, contentLength) => {
    const type = call(toLowerCase, String(contentType || ""));
    if (has(type, "event-stream") || has(type, "video/") || has(type, "audio/") || has(type, "image/") || has(type, "font/")
      || has(type, "octet-stream")) return false;
    const length = Number(contentLength);
    return !(length > BODY_MAX);
  };
  const textual = contentType => {
    const type = call(toLowerCase, String(contentType || ""));
    return has(type, "json") || has(type, "text/") || has(type, "javascript") || has(type, "xml") || has(type, "x-www-form-urlencoded");
  };

  // XMLHttpRequest: open remembers the request; send copies the response once it loaded. The copy
  // is taken in this send's loadend, only when it is still this object's latest send (an open
  // during a send ends it without events) and the request did not fail or abort (status 0).
  const opened = new NativeWeakMap();
  try {
    xhrProto.open = wrap(xhrOpen, (target, self, args) => {
      try { call(mapSet, opened, self, { method: call(toUpperCase, String(args[0])), url: absolute(args[1]), send: 0 }); } catch { /* Not copied. */ }
      return apply(target, self, args);
    });
    xhrProto.send = wrap(xhrSend, (target, self, args) => {
      try {
        const request = call(mapGet, opened, self);
        if (request && wanted(request.url)) {
          const send = ++request.send;
          const sentAt = now();
          const requestBody = capture(request.url, args[0]);
          call(addListener, self, "loadend", () => {
            try {
              if (request.send !== send || call(xhrState, self) !== 4) return;
              const status = call(xhrStatus, self);
              if (status === 0) return;
              const url = call(xhrUrl, self) || request.url;
              if (!wanted(url)) return;
              const body = xhrBody(self);
              if (typeof body === "string") later(() => { try { deliver(url, request.method, status, body, sentAt, requestBody); } catch { fail("an XHR copy failed"); } }, 0);
              else if (body) call(then, body, text => deliver(url, request.method, status, text, sentAt, requestBody), () => { /* Not copied. */ });
            } catch { fail("an XHR copy failed"); }
          }, { once: true });
        }
      } catch { /* Not copied. */ }
      return apply(target, self, args);
    });
  } catch { fail("XMLHttpRequest not wrapped"); }

  // The response as text, a promise of it for a blob, or null. Binary types only when the server
  // calls the body text; a document response is not copied.
  function xhrBody(xhr) {
    const type = call(xhrType, xhr);
    if (type === "" || type === "text") return call(xhrText, xhr);
    const value = call(xhrResponse, xhr);
    if (type === "json") return value === null ? null : stringify(value);
    if (!textual(call(xhrHeader, xhr, "content-type"))) return null;
    if (type === "arraybuffer" && value) return call(byteLength, value) > BODY_MAX ? null : call(decode, new NativeDecoder(), value);
    if (type === "blob" && value) return call(blobSize, value) > BODY_MAX ? null : call(blobText, value);
    return null;
  }

  // fetch: the page's promise is returned as it is. A clone of the response is read on its own
  // branch of the body, so the page reads its body as it would, streamed or not; the clone's
  // reading stops (cancelling only that branch) once it passes BODY_MAX.
  try {
    window.fetch = wrap(window.fetch, (target, self, args) => {
      const sentAt = now();
      let request;
      try { request = new NativeRequest(args[0], args[1]); }
      catch (error) { return reject(error); }
      const url = call(urlOf, request);
      const method = call(methodOf, request);
      const requestBody = capture(url, undefined, request);
      const result = apply(target, self, [request]);
      try {
        if (wanted(url)) call(then, result, response => copyFetch(response, url, method, sentAt, requestBody), () => { /* The page sees the same failure. */ });
      } catch { fail("a fetch copy failed"); }
      if (!blocksMedia || method !== "GET" || !call(isMatch, FILM, url)) return result;
      return call(then, result, response => call(responseStatus, response) === 204 ? rest(request, () => response) : response,
        error => rest(request, () => { throw error; }));
    });
  } catch { fail("fetch not wrapped"); }

  // A blocked film: the page gets `outcome` only after a rest. To a page of another origin than the film's, it is a failure.
  function rest(request, outcome) {
    if (!pacing()) return outcome();
    const signal = call(signalOf, request);
    return call(then, new NativePromise(resolve => {
      if (call(abortedOf, signal)) return resolve();
      const wake = () => {
        cancelLater(timer);
        resting.delete(wake);
        call(removeListener, signal, "abort", wake);
        resolve();
      };
      const timer = later(wake, BLOCKED_MS);
      resting.add(wake);
      call(addListener, signal, "abort", wake);
    }), () => { if (call(abortedOf, signal)) throw call(reasonOf, signal); return outcome(); });
  }

  function copyFetch(response, url, method, sentAt, requestBody) {
    try {
      const type = call(responseType, response);
      if (type === "opaque" || type === "opaqueredirect") return;
      const finalUrl = call(responseUrl, response) || url;
      if (!wanted(finalUrl)) return;
      const headers = call(responseHeaders, response);
      if (!copyable(call(headersGet, headers, "content-type"), call(headersGet, headers, "content-length"))) return;
      const status = call(responseStatus, response);
      if (call(responseBody, response) === null) { deliver(finalUrl, method, status, "", sentAt, requestBody); return; }
      const copy = call(responseClone, response);
      readCapped(call(responseBody, copy), text => deliver(finalUrl, method, status, text, sentAt, requestBody));
    } catch { fail("a fetch copy failed"); }
  }

  // WebSocket: the page gets the browser's own socket, with one listener added. Its binaryType is
  // read from each message and never set.
  const socketTaps = [];
  try {
    const NativeSocket = window.WebSocket;
    const construct = Reflect.construct;
    const socketUrl = Object.getOwnPropertyDescriptor(NativeSocket.prototype, "url").get;
    const messageData = Object.getOwnPropertyDescriptor(MessageEvent.prototype, "data").get;
    const bufferSlice = ArrayBuffer.prototype.slice;
    const blobBuffer = Blob.prototype.arrayBuffer;
    const charCodeAt = String.prototype.charCodeAt;
    const tell = (url, event, data, taps) => {
      if (event === "message" && !safeDocument()) return;
      for (const tap of taps) {
        if (!socketTaps.includes(tap)) continue;
        try {
          const result = tap.handler(event === "message" ? { url, event, data: typeof data === "string" ? data : call(bufferSlice, data, 0) } : { url, event });
          if (result && typeof result.then === "function") call(then, result, undefined, () => fail("a socket tap handler failed"));
        }
        catch { fail("a socket tap handler failed"); }
      }
    };
    // The length of a text in UTF-8, counted no further than needed to know whether it is too long.
    const textBytes = (text, exact = false) => {
      if (text.length > BODY_MAX || !exact && text.length * 3 <= BODY_MAX) return text.length;
      let bytes = text.length;
      for (let i = 0; i < text.length && bytes <= BODY_MAX; i++) {
        const unit = call(charCodeAt, text, i);
        // Half of a pair is two of the four bytes the pair takes.
        if (unit > 0x7f) bytes += unit > 0x7ff && (unit < 0xd800 || unit > 0xdfff) ? 2 : 1;
      }
      return bytes;
    };
    const watchSocket = socket => {
      const url = call(split, call(socketUrl, socket), "?")[0];
      // Reading a blob takes a moment, so whatever comes after it waits its turn.
      let last = null;
      let queued = 0;
      let messages = 0;
      let warned = false;
      const listening = () => socketTaps.filter(tap => matches(url, tap.patterns));
      const next = (event, data, taps = listening(), size = 0) => {
        const blob = data instanceof Blob;
        if (!last && !blob) return tell(url, event, data, taps);
        if (event === "message") {
          if (messages >= QUEUED_MESSAGES_MAX || queued + size > QUEUED_MAX) {
            if (!warned) fail("socket queue full, dropping copies");
            warned = true;
            return;
          }
          // Only delayed deliveries need a snapshot before the site can change its buffer.
          if (data instanceof ArrayBuffer) data = call(bufferSlice, data, 0);
          messages++;
          queued += size;
        }
        const before = last;
        const turn = last = (async () => {
          try {
            await before;
            tell(url, event, blob ? await call(blobBuffer, data) : data, taps);
          } catch { fail("a socket copy failed"); }
          finally {
            if (event === "message") {
              queued -= size;
              messages--;
            }
            if (last === turn) {
              last = null;
              warned = false;
            }
          }
        })();
      };
      call(addListener, socket, "open", () => next("open"));
      call(addListener, socket, "close", () => next("close"));
      call(addListener, socket, "message", event => {
        try {
          // Who may have a message, and whether, is settled as it arrives. It may wait its turn after that.
          const taps = listening();
          if (taps.length === 0 || !safeDocument()) return;
          const data = call(messageData, event);
          const buffer = data instanceof ArrayBuffer;
          const waits = last || !(typeof data === "string" || buffer);
          const size = typeof data === "string" ? textBytes(data, waits) : buffer ? call(byteLength, data) : call(blobSize, data);
          if (size > BODY_MAX) return;
          next("message", data, taps, size);
        } catch { fail("a socket copy failed"); }
      });
    };
    const Socket = new NativeProxy(NativeSocket, {
      construct(target, args, newTarget) {
        const socket = construct(target, args, newTarget === Socket ? target : newTarget);
        try { watchSocket(socket); } catch { fail("a socket is not copied"); }
        return socket;
      },
    });
    call(mapSet, masks, Socket, NativeSocket);
    window.WebSocket = Socket;
    NativeSocket.prototype.constructor = Socket;
  } catch { fail("WebSocket not wrapped"); }

  function readCapped(stream, done) {
    const reader = call(getReader, stream);
    const decoder = new NativeDecoder();
    let text = "";
    let bytes = 0;
    const next = () => call(then, call(readChunk, reader), chunk => {
      if (chunk.done) { text += call(decode, decoder); done(text); return; }
      bytes += chunk.value.byteLength;
      if (bytes > BODY_MAX) { call(then, call(cancelReader, reader), undefined, () => {}); return; }
      text += call(decode, decoder, chunk.value, { stream: true });
      next();
    }, () => { /* The body did not arrive; the page sees the same. */ });
    next();
  }

  // Blocking goes to the shell on the bridge, as the page agent's own messages do.
  const send = message => { try { call(post, bridge, stringify(message)); } catch { fail("the shell is not reachable"); } };
  send({ type: DOCUMENT_MESSAGE });

  // Subscribe only for documents that opt in. Wait for the shell's first answer: a
  // navigation may have replaced a document while the website was already revealed.
  const pause = HTMLMediaElement.prototype.pause;
  const select = Document.prototype.querySelectorAll;
  let hold = false;
  let covered = false;
  let listening = false;
  const pausedByHold = () => hold && covered && !document.fullscreenElement;
  function pauseMedia(element) {
    if (element instanceof HTMLMediaElement && !element.paused) call(pause, element);
  }
  function pausePlaying() {
    if (!pausedByHold()) return;
    const media = call(select, document, "video,audio");
    for (let i = 0; i < media.length; i++) pauseMedia(media[i]);
  }
  function onPlay(event) {
    if (pausedByHold()) pauseMedia(event.target);
  }
  function visibility(event) {
    if (event.data === '{"type":"moksha.media.shown"}') {
      covered = false;
      wakeAll();
    }
    if (event.data === '{"type":"moksha.media.covered"}') {
      covered = true;
      pausePlaying();
    }
  }
  // A blocked film is answered late only while nobody sees the page.
  function pacing() { return blocksMedia && covered; }
  function wakeAll() { for (const wake of [...resting]) wake(); }
  function subscribe() {
    send({ type: "moksha.net.holdMedia", on: listening });
  }
  function restored(event) { if (event.persisted) subscribe(); }
  // Both the hold and the rest need to know whether the website is covered.
  function listen() {
    const on = hold || blocksMedia;
    if (on === listening) return;
    listening = on;
    covered = false;
    call(on ? addListener : removeListener, window, "pageshow", restored);
    if (on) bridge.addEventListener("message", visibility);
    else bridge.removeEventListener("message", visibility);
    subscribe();
  }

  const api = {
    holdMedia(on) {
      if (hold === on) return;
      hold = on;
      const change = hold ? addListener : removeListener;
      call(change, document, "play", onPlay, true);
      call(change, document, "fullscreenchange", pausePlaying, true);
      listen();
      pausePlaying();
    },
    tap(patterns, handler, options) {
      if (typeof handler !== "function" || !Array.isArray(patterns)) return () => {};
      const list = patterns.filter(pattern => typeof pattern === "string" && pattern !== "");
      if (list.length === 0) return () => {};
      const tap = { patterns: list, handler, requestBody: options?.requestBody === true };
      taps.push(tap);
      return () => {
        const at = taps.indexOf(tap);
        if (at >= 0) taps.splice(at, 1);
      };
    },
    tapSocket(patterns, handler) {
      if (typeof handler !== "function" || !Array.isArray(patterns)) return () => {};
      const list = patterns.filter(pattern => typeof pattern === "string" && pattern !== "");
      if (list.length === 0) return () => {};
      const tap = { patterns: list, handler };
      socketTaps.push(tap);
      return () => {
        const at = socketTaps.indexOf(tap);
        if (at >= 0) socketTaps.splice(at, 1);
      };
    },
    block(rule) {
      const given = Array.isArray(rule) ? { types: rule } : rule || {};
      const types = Array.from(given.types || [], String).filter(type => BLOCKABLE.includes(type));
      const urls = Array.from(given.urls || [], String).filter(Boolean);
      if (urls.length > 64 || urls.some(url => url.length > 512 || url.split("*").length > 9))
        throw new RangeError("net.block takes at most 64 URL patterns of 512 characters, with 8 wildcards each");
      blocksMedia = types.includes("media");
      send({ type: BLOCK_MESSAGE, types, urls });
      if (!blocksMedia) wakeAll();
      listen();
    },
  };

  // Read once by the page agent, which runs right after this script and calls its start at once.
  // The early window ends once that script has run: the taps made by then get the kept responses.
  Object.defineProperty(window, "__mokshaNet", {
    configurable: true,
    enumerable: false,
    get() {
      delete window.__mokshaNet;
      microtask(() => endEarly());
      return api;
    },
  });
})();
