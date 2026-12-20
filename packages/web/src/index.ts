/**
 * `@moksha/web`: the client a UI document uses to drive an applet's contexts. It depends on no
 * UI framework; only the default transport needs the WebView bridge.
 */
export { projectedStore, type ProjectedRows, type ProjectedStore } from "./data/projected.js";
export { RendererError, openRenderer, type Renderer, type RendererWatch } from "./client/renderer.js";
export { VERSION } from "./version.js";
export { connect, openSession } from "./client/session.js";
export type { ConnectOptions, Hacklet, Session } from "./client/session.js";
export { webViewTransport } from "./client/transport.js";
export type { Transport } from "./client/transport.js";
export type {
  CallOptions,
  CommandOptions,
  CommandOutcome,
  CommandResult,
  ContextHandle,
  ContextState,
  Expect,
  InputCallOptions,
  PendingInput,
  Watch,
  WatchOptions,
} from "./client/context.js";
export { createWatchStore, emptyWatchValue, watchStatus } from "./client/watch.js";
export { createEntityStore, ENTITIES_MAX } from "./client/entities.js";
export type { EntitySpec, EntityStore } from "./client/entities.js";
export type { DataStatus, EmitResult, WatchStore, WatchValue } from "./client/watch.js";
export { css, field, record, role, text } from "./client/locator.js";
export type { Website, WebsiteState } from "./client/presentation.js";
export type { Services } from "./client/services.js";
export type { Notifications } from "./client/notifications.js";
export { previewUrl } from "./client/actions.js";
export type { OutboundInput, OutboundReason } from "./client/outbound.js";
export type { Secrets, Binding } from "./client/secrets.js";
export type { Downloads, Files, Links, PickedFile } from "./client/actions.js";
export type { SavedState } from "./client/state.js";
export { HackletError, ServiceError, serviceMessage } from "./types.js";
export type { ServiceResponse, Storage, StorageBatch, StorageChange, StorageKey, StoredDocument } from "./types.js";
export type {
  ActionOutcome,
  ActionResult,
  ActivityLevel,
  AttachVia,
  CallDetails,
  DownloadSave,
  ElementState,
  ErrorBody,
  ErrorCode,
  Evidence,
  Field,
  FileHandle,
  Fields,
  FilesPick,
  GrantEnded,
  GrantKind,
  GrantResult,
  InspectResult,
  Limits,
  LinkHint,
  ListValue,
  Locator,
  Manifest,
  NavigateMode,
  NotificationInput,
  NotificationResult,
  PageInfo,
  PageOp,
  Step,
  ReadSpec,
  ScrollPosition,
  ScrollTo,
  ShareInput,
  TargetPoint,
  UrlGuard,
  ViewId,
} from "@moksha/contracts";
