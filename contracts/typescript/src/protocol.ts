import type { Compat } from "./compat.js";
import type { ErrorCode } from "./errors.js";
import type { Locator } from "./locator.js";
import type { Manifest } from "./manifest.js";
import type { ReadSpec, UrlGuard } from "./readspec.js";

/**
 * Messages between a document (the foreground or a context page) and the host, version
 * `COMPAT.protocol`. The host checks envelopes, sizes and generations; it parses no page data.
 */

export type Role = "foreground" | "context";

/** Limits the host enforces and sends in `bound`. The Rust `Limits` struct has the same fields. */
export interface Limits {
  rpcDeadlineMs: number;
  messageMaxBytes: number;
  pageMaxBytes: number;
  patchMaxBytes: number;
  patchRecordsMax: number;
  storedDocumentMaxBytes: number;
  pendingRequestsMax: number;
  documentReadyMs: number;
  navigationJoinMs: number;
  publishQuietMs: number;
  publishMaxDelayMs: number;
  actionTimeoutMs: number;
  backAnswerMs: number;
  historyEntriesMax: number;
  /** Open watches per context document, enforced by the page agent. */
  watchesMax: number;
  /** The shell can send real input to a hidden context (`page.input`). Absent in an older Moksha. */
  trustedInput?: boolean;
  /**
   * The foreground can pick files, save, share, open links in apps and turn on notifications
   * after a tap, and attach picked files to a page (`attachFiles`). Absent in an older Moksha.
   */
  userActions?: boolean;
  /** A command can attach picked files to its page (`attachFiles`), without the other user actions. */
  pageFiles?: boolean;
  /** The value reader that names the account of the page. The page watches it and reports `page.account`. Absent without account proof. */
  accountReader?: string;
  /** The foreground can let a hidden page use one website feature once (`context.grant`). Absent in an older Moksha. */
  grants?: boolean;
  /** The host rests covered contexts and takes `context.hold`. Absent in an older Moksha. */
  activity?: boolean;
  /** Input page calls one context takes at once before `RATE_LIMITED`. Absent in an older Moksha, which has no limit. */
  inputBurst?: number;
  /** Milliseconds for one input call of the burst to come back. */
  inputRefillMs?: number;
  /** The user turned this applet's debug log on: the document sends its events with `debug.log`. Absent in an older Moksha. */
  debugLog?: boolean;
  /** The shell routes a `context.navigate` with `sameDocument` inside the page. Absent in an older Moksha. */
  inPageNavigation?: boolean;
  /**
   * The host may discard an idle covered context's page, and takes `context.active`. It discards
   * only for a foreground whose hello declared `client.discard`. Absent in an older Moksha.
   */
  discard?: boolean;
  secrets?: boolean;
  outbound?: boolean;
  mediaSave?: boolean;
  fileTransfer?: boolean;
  clipboard?: boolean;
  contextRestart?: boolean;
  haptics?: boolean;
  bars?: boolean;
  browser?: boolean;
}

/**
 * One debug log event. `t` is milliseconds since the epoch, `ev` names the event and `d` holds
 * its fields: names, counts, durations and error codes, never page text, stored data, typed
 * text, cookies or query strings.
 */
export interface LogEntry {
  t: number;
  ev: string;
  d?: Record<string, unknown>;
}

/** The first message a document sends. */
export interface Hello {
  type: "hello";
  protocol: number;
  url: string;
  /** What this client understands; absent in an older SDK. */
  client?: {
    /** It follows `context.discarded`, so the host may discard its idle contexts' pages. */
    discard?: boolean;
  };
}

/** The host's answer to `hello`. Neither runtime receives a route; both match routes themselves. */
export interface Bound {
  clockMs?: number;
  features?: { orderedWatches?: boolean; watchRanges?: boolean; idleRest?: boolean; actionJournal?: boolean };
  type: "bound";
  protocol: number;
  compat: Compat;
  documentId: string;
  appletId: string;
  revision: number;
  /** The context this document runs in; null for the foreground. */
  contextId: string | null;
  role: Role;
  /** Increments each time a new document binds in the context; 0 for the foreground. */
  generation: number;
  /** The address the host saw this document at when it bound it. Absent in an older Moksha. */
  url?: string;
  manifest: Manifest;
  limits: Limits;
  /** The foreground's last `session.save`, or null. Always null for a context document. */
  session: SavedSession | null;
}

export interface SavedSession {
  /** `COMPAT.sessionState` when it was saved. */
  version: number;
  state: unknown;
}

export interface Request {
  type: "request";
  documentId: string;
  requestId: number;
  method: Method;
  params: unknown;
}

export interface Response {
  type: "response";
  documentId: string;
  requestId: number;
  result?: unknown;
  error?: ErrorBody;
}

/** An error the host or a page agent reports. */
export interface ErrorBody {
  code: ErrorCode;
  message: string;
  /** On a failed page call: how far it got. */
  details?: CallDetails;
}

/** How far a page call got before it failed. */
export interface CallDetails {
  /** Input left the page agent. */
  dispatched?: boolean;
  /** The input started a navigation. */
  navigating?: boolean;
  completedSteps?: number;
  /** A short reason, such as `hidden`, `covered` or `cross-origin-frame`. */
  reason?: string;
}

/** The host's answer to a `hello` in another protocol version. No `bound` follows. */
export interface Refused {
  type: "refused";
  error: { code: ErrorCode; message: string };
}

export interface Event {
  type: "event";
  documentId: string;
  name: EventName;
  data: unknown;
}

export type ForegroundMethod =
  | "runtime.request"
  | "ui.ready"
  | "action.record" | "storage.get" | "storage.list" | "storage.commit"
  | "services.request"
  | "notifications.post"
  | "context.navigate" | "context.back" | "context.forward" | "context.reload" | "context.restart"
  | "context.reveal" | "context.cover"
  | "session.save"
  | "back.handled" | "back.leave"
  | "page.call" | "page.cancel"
  | "watch.range" | "watch.ack" | "watch.subscribe" | "watch.unsubscribe" | "store.forget"
  | "context.grant" | "context.idle" | "context.hold" | "context.active"
  | "secrets.set" | "secrets.has" | "secrets.delete"
  | "outbound.confirmOrigin" | "outbound.request" | "outbound.cancel"
  | "browser.open"
  | "files.begin" | "files.chunk" | "files.cancel" | "files.save" | "files.share"
  | "media.save" | "media.cancel"
  | "haptics.tick"
  | "shell.setBars"
  | "files.pick" | "files.release" | "downloads.save" | "share.open" | "links.openExternal" | "notifications.enable"
  | "debug.log";
export type ContextMethod = "page.result" | "page.progress" | "page.emit" | "page.input" | "page.files" | "page.account" | "page.share" | "debug.log";
export type Method = ForegroundMethod | ContextMethod;

export type ForegroundEventName =
  | "media.progress" | "media.saved" | "media.failed"
  | "outbound.chunk" | "outbound.done" | "outbound.error"
  | "resumed" | "suspended" | "storage.changed"
  | "context.navigated" | "context.started" | "context.gone" | "context.discarded"
  | "user.viewWebsite" | "user.showContext" | "user.done"
  | "back" | "retired"
  | "context.bound" | "page.emit" | "page.progress"
  | "context.grantEnded";
export type ContextEventName = "retired" | "call" | "cancel" | "reset";
export type EventName = ForegroundEventName | ContextEventName;

/**
 * Params of `notifications.post`. `id` is 1 to 64 of `[A-Za-z0-9._-]` and replaces an earlier
 * notification with the same id; `title` is at most 120 characters and `body` 500; `url` is
 * https on one of the applet's origins and opens in the applet when the user taps it.
 */
export interface NotificationInput {
  id: string;
  title: string;
  body?: string;
  url?: string;
}

/** `posted` is true when Moksha accepted it; the user decides in Applet info whether it shows. */
export interface NotificationResult {
  posted: boolean;
}

/** How long the shell has for a user action, which can wait on the user in a picker or a prompt. */
export const USER_ACTION_DEADLINE_MS = 600_000;
/** The most `accept` entries of `files.pick`. */
export const ACCEPT_MAX = 16;
/** The most files one `files.pick` returns and one `attachFiles` attaches. */
export const FILES_MAX = 16;
/** The largest picked file, in bytes. */
export const FILE_BYTES_MAX = 64 * 1024 * 1024;
/** The most bytes one `attachFiles` sends. */
export const FILES_BYTES_MAX = 128 * 1024 * 1024;
/** The longest `data:` URL `downloads.save` takes: one 256 KiB message, less 16 KiB for the rest of it. */
export const SAVE_DATA_URL_MAX = 256 * 1024 - 16 * 1024;

/**
 * Params of `files.pick`. `accept` holds up to 16 MIME types (`image/*`) or `.ext` suffixes;
 * empty accepts any file.
 */
export interface FilesPick {
  accept?: string[];
  multiple?: boolean;
}

/** One picked file. `id` is 32 hex characters and stays valid until released, for at most 30 minutes. */
export interface FileHandle {
  id: string;
  name: string;
  type: string;
  size: number;
}

/** Result of `files.pick`: empty when the user cancelled. At most 16 files of 64 MiB each. */
export interface FilesPicked {
  files: FileHandle[];
}

/**
 * Params of `downloads.save`: `url` is https, or a `data:` URL up to 240 KiB, without credentials;
 * the https download carries the cookies of `context`. `filename` is 1 to 128 characters without `/`.
 */
export interface DownloadSave {
  context: string;
  url: string;
  filename?: string;
}

/** Params of `share.open`: at least one field; `title` up to 200 characters, `text` 4000, `url` http or https. */
export interface ShareInput {
  title?: string;
  text?: string;
  url?: string;
}

/**
 * Params of `page.files`, sent by the page agent for an open call. Answers `{count}` after posting
 * the bytes. An embedded session wants `describe` first, which reads the files, keeps them for the
 * call and answers `PageFileDetails`; it posts them only once the step has been allowed.
 */
export interface PageFiles {
  callId: string;
  ids: string[];
  describe?: boolean;
}

/** The answer to `page.files` with `describe`: what the page would receive, without any bytes. */
export interface PageFileDetails {
  files: { name: string; type: string; size: number }[];
}

/**
 * Params of `page.share`, the website's own `navigator.share` on a revealed context. `active` is
 * the page's `navigator.userActivation.isActive`. Answers `{shown: true}`.
 */
export interface PageShare extends ShareInput {
  active: boolean;
}

/** How long a one-time grant lasts unused, in milliseconds. */
export const GRANT_MS = 5_000;

/**
 * A website feature a hidden page may use once after the user's tap: `fullscreen` a video,
 * `download` a file, open a `window`, `handoff` a link to another app, or ask for `location`.
 */
export type GrantKind = "fullscreen" | "download" | "window" | "handoff" | "location";

/** Params of `context.grant`. */
export interface ContextGrant {
  id: string;
  grant: GrantKind;
}

/** How much of a covered website an applet's hold keeps going: scripts and media, or everything. */
export type ActivityLevel = "running" | "awake";

/** Params of `context.hold`. `level` null releases the hold. */
export interface ContextHoldParams {
  id: string;
  level: ActivityLevel | null;
}

/** Result of `context.grant`. `expiresInMs` is 0 for a revealed context, which needs no grant. */
export interface GrantResult {
  granted: true;
  expiresInMs: number;
}

/**
 * Data of the foreground event `context.grantEnded`: `used` when the page used the grant,
 * otherwise it expired or a navigation, reveal, cover or popup cleared it.
 */
export interface GrantEnded {
  id: string;
  grant: GrantKind;
  used: boolean;
}

/** `push` adds a history entry; `replace` replaces the current one. */
export type NavigateMode = "push" | "replace";

/**
 * Whether the page a `context.navigate` leaves shows a link to the URL, as the applet knows it:
 * `"absent"` lets the shell skip looking for the link and navigate at once. Omitted, the shell
 * looks as before; an older Moksha ignores the field.
 */
export type LinkHint = "absent" | "present";

/** Data of the foreground event `context.navigated`, sent for every committed navigation. */
export interface ContextNavigated {
  id: string;
  url: string;
  generation: number;
  /** Position in the context's back-forward list, and its length. */
  index: number;
  size: number;
  /** `index > 0` and `index < size - 1`. */
  canGoBack: boolean;
  canGoForward: boolean;
  sameDocument: boolean;
  reload: boolean;
}

/**
 * A logical page inside a document. `n` increments at each same-document navigation that
 * changes `entryKey(url)`; records belong to one view.
 */
export interface ViewId {
  generation: number;
  n: number;
  url: string;
}

export type PageStatus = "loading" | "ready" | "error" | "auth" | "unsupported";

/** How an input operation ended. */
export type ActionOutcome = "observed" | "failed" | "cancelled" | "unknown";

export interface ActionResult {
  outcome: ActionOutcome;
  code?: ErrorCode;
  message?: string;
  completedSteps?: number;
  partial?: boolean;
  /** Why a target could not take input, such as `hidden`, `covered` or `editor-needs-trusted-input`. */
  reason?: string;
  /** The desired state already held. */
  noop?: boolean;
  /** A load-more action found the end of the collection. */
  exhausted?: boolean;
}

// ---------------------------------------------------------------------------------------------
// Page control: the foreground asks a context's page agent to run operations (`page.call`), and
// the agent streams watches back (`page.emit`). The host relays both and reads neither.

/** Params of the foreground method `page.call`. The result is the operation's value. */
export interface PageCallParams {
  context: string;
  generation: number;
  op: PageOp;
  args: Record<string, unknown>;
  timeoutMs?: number;
}

/** Params of the foreground method `page.cancel`. Without `callId`, cancels every call of the asking document in the context. */
export interface PageCancelParams {
  context: string;
  callId?: string;
}

export interface ActionRecordParams {
  scope: string;
  key: string;
  desired: boolean;
  sequence: number;
  submission: string;
  transition: "begin" | "confirm" | "reject" | "unknown" | "consume" | "lookup";
}

export interface ActionReceipt {
  id: string;
  state: "dispatching" | "confirmed" | "rejected" | "unknown" | "superseded";
  execute: boolean;
}

export type ActionLookup = {
  receipts: Array<Omit<ActionReceipt, "execute"> & Pick<ActionRecordParams, "submission" | "sequence" | "desired">>;
};

export interface WatchAckParams { context: string; id: string; incarnation: number; generation: number; turn: number; seq: number }

/**
 * Params of the foreground method `watch.subscribe`. The host opens the watch (`watch.open`) in
 * every document of the context that binds while the subscription lasts, and reports an open that
 * failed as a `status` emit with `status: "error"`. Answers `{}` at once; the same `id` with
 * another `spec` or `when` answers `CONFLICT`. A subscription ends with `watch.unsubscribe`, a new
 * foreground document or the applet's retirement. `watch.open` and `watch.close` are not
 * `page.call` operations of the foreground.
 */
export interface WatchRangeParams {
  context: string;
  id: string;
  incarnation: number;
  generation: number;
  turn: number;
  seq: number;
  start: number;
  end: number;
}

export interface WatchSubscribeParams {
  windowed?: boolean;
  ordered?: boolean;
  context: string;
  id: string;
  spec: ReadSpec;
  when?: UrlGuard[];
  /** The host also keeps the watch's last value on the phone, for the next start of the applet. */
  persist?: boolean;
}

/**
 * Params of the foreground method `store.forget`: the host forgets the watch values it kept, in
 * memory and on the phone, of `context` or of every context. Answers `{}`.
 */
export interface StoreForgetParams {
  context?: string;
}

/** Params of the foreground method `watch.unsubscribe`: the host closes the page's watch. */
export interface WatchUnsubscribeParams {
  context: string;
  id: string;
}

/** Data of the context event `call`. `deadlineMs` is the time the call has, in milliseconds. */
export interface PageCallEvent {
  callId: string;
  op: PageOp;
  args: Record<string, unknown>;
  deadlineMs: number;
}

/** Data of the context event `cancel`. */
export interface PageCancelEvent {
  callId?: string;
}

/** Params of the context method `page.progress`. Forwarded to the foreground with `context` added. */
export interface PageProgressParams {
  callId: string;
  state: "dispatched" | "navigating";
  completedSteps?: number;
}

/** Data of the foreground event `page.progress`. */
export interface PageProgressEvent extends PageProgressParams {
  context: string;
}

/**
 * One real input event. `x` and `y` are CSS pixels of the visual viewport at scale 1: the
 * element's client position minus `visualViewport.offsetLeft`/`offsetTop`, times `visualViewport.scale`.
 */
export type InputEvent =
  | { type: "tap"; x: number; y: number }
  | { type: "hover"; x: number; y: number }
  | { type: "hoverExit" }
  | { type: "key"; key: string; modifiers?: string[] }
  | { type: "text"; text: string };

/**
 * Params of the context method `page.input`: real input for one of the document's open calls,
 * dispatched by the shell to the hidden context's WebView. The result is `{}` once the shell has
 * dispatched the events; `INPUT_UNAVAILABLE` when it could not.
 */
export interface PageInputParams {
  callId: string;
  events: InputEvent[];
}

/** Params of the context method `page.result`: the answer to one call. */
export interface PageResultParams {
  callId: string;
  ok: boolean;
  value?: unknown;
  error?: ErrorBody;
}

export type EmitKind = "snapshot" | "patch" | "status";

/** Params of the context method `page.emit`: one message of a watch stream. */
export interface PageEmitParams {
  incarnation?: number;
  stream: string;
  kind: EmitKind;
  /** Counts up per stream; a gap means a lost message. */
  seq: number;
  view: ViewId;
  url: string;
  data: unknown;
}

/** Data of the foreground event `page.emit`. */
export interface PageEmitEvent extends PageEmitParams {
  windowed?: boolean;
  /** Host timeout outside the page sequence. */
  deliveryFailed?: boolean;
  context: string;
  generation: number;
  /**
   * A snapshot the host kept from an earlier visit, sent before the page's own: it carries no
   * stream position, and `view` and `url` name the context's current URL.
   */
  cached?: boolean;
  /** Epoch milliseconds when the cached value last changed. */
  at?: number;
}

/** Data of the foreground event `context.bound`: a page agent in the context accepts calls. */
export interface ContextBound {
  id: string;
  generation: number;
  url: string;
}

/** The operations of the page agent. */
export type PageOp =
  | "info" | "read" | "inspect"
  | "watch.open" | "watch.close" | "watch.resync"
  | "click" | "longPress" | "hover" | "unhover" | "focus" | "blur"
  | "fill" | "type" | "press" | "select" | "check" | "scroll" | "submit" | "attachFiles"
  | "wait" | "run" | "invoke" | "visit";

/** Evidence that an input took effect: an element state, or a read whose value must be truthy. */
export type Evidence =
  | { target: Locator; state: ElementState }
  | { read: ReadSpec };

export type ElementState = "attached" | "visible" | "hidden" | "detached";

/** Options every input operation takes. */
export interface InputOptions {
  /** How long to wait for the target to exist and be actionable (default 0). */
  timeoutMs?: number;
  /** Skips the actionability check. */
  force?: boolean;
  /**
   * Fidelity. `trusted` has the shell send real Android input to the hidden page: events are
   * trusted, CSS `:hover` applies, and a tap or key gives user activation. It is accepted by
   * `click` (a touch tap), `hover`, `unhover`, `type` and `press`, and answers `INPUT_UNAVAILABLE`
   * where the shell cannot inject real input or the context is revealed.
   */
  input?: "synthetic" | "trusted";
  until?: Evidence;
}

/**
 * One step of `run`: an input operation written as `{ op, ...args }`, a wait, or a navigation.
 * `navigate` and `submit` may only be the last step.
 */
export type Step =
  | ({ op: "click"; target: Locator; gesture?: "click" | "tap" | "mouse"; count?: 1 | 2; at?: TargetPoint } & InputOptions)
  | ({ op: "longPress"; target: Locator; ms?: number; at?: TargetPoint } & InputOptions)
  | ({ op: "hover"; target: Locator } & InputOptions)
  | { op: "unhover" }
  | ({ op: "focus" | "blur"; target: Locator } & InputOptions)
  | ({ op: "fill"; target: Locator; value: string } & InputOptions)
  | ({ op: "type"; target: Locator; text: string } & InputOptions)
  | ({ op: "press"; key: string; modifiers?: string[]; target?: Locator } & InputOptions)
  | ({ op: "select"; target: Locator; values?: string[]; labels?: string[] } & InputOptions)
  | ({ op: "check"; target: Locator; checked: boolean } & InputOptions)
  | ({ op: "attachFiles"; target: Locator; files: string[]; via?: AttachVia } & InputOptions)
  | { op: "scroll"; target?: Locator; to: ScrollTo }
  | { op: "submit"; target: Locator }
  | { op: "wait"; for: WaitFor; timeoutMs: number }
  | { op: "navigate"; url: string };

/**
 * A point inside the target, as fractions of its box from its left and top edges: `{ x: 0.3 }` is
 * 30 percent across and halfway down. Each is 0 to 1 and defaults to 0.5, the centre. `click` takes
 * it with `gesture: "tap"`, `gesture: "mouse"` or `input: "trusted"`, and `longPress` always; the
 * events carry the point's coordinates.
 */
export interface TargetPoint {
  x?: number;
  y?: number;
}

/**
 * How `attachFiles` hands picked files to the page: `input` sets a file input's files (default);
 * `drop` and `paste` dispatch those events with the files on the target.
 */
export type AttachVia = "input" | "drop" | "paste";

export type ScrollTo = "start" | "end" | "intoView" | { x?: number; y?: number } | { by: { x?: number; y?: number } };

export type WaitFor = { target: Locator; state: ElementState } | { url: UrlGuard } | { read: ReadSpec };

/** The value of `scroll`. */
export interface ScrollPosition {
  x: number;
  y: number;
  maxX: number;
  maxY: number;
  atEnd: boolean;
}

/** The value of `info`. */
export interface PageInfo {
  url: string;
  title: string;
  readyState: string;
  view: ViewId;
  scroll: { x: number; y: number; maxX: number; maxY: number };
  viewport: { width: number; height: number };
}

/** The value of `inspect`. */
export interface InspectResult {
  count: number;
  first?: {
    tag: string;
    text: string;
    visible: boolean;
    enabled: boolean;
    checked?: boolean;
    focused: boolean;
    rect: { x: number; y: number; width: number; height: number };
  };
}

/** A list read: keys in page order and the records by key. */
export interface ListValue<R = unknown> {
  order: string[];
  records: Record<string, R>;
  truncated?: boolean;
}

/** Data of a watch `snapshot`. */
export interface WatchSnapshot {
  status: "ready" | "error";
  value?: unknown;
  order?: string[];
  records?: Record<string, unknown>;
  error?: ErrorBody;
  truncated?: boolean;
  /** A list whose reader names a "more" link: false while the page offers more items. */
  complete?: boolean;
}

/** Data of a list watch `patch`. */
export interface WatchPatch {
  upsert?: Record<string, unknown>;
  remove?: string[];
  order?: string[];
  complete?: boolean;
}

/** Data of a watch `status`. */
export interface WatchStatus {
  idle?: boolean;
  status?: "ready" | "error";
  error?: ErrorBody;
}
