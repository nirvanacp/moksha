/**
 * `@moksha/page`: what an applet's page module imports. The module runs in the website page
 * next to the page agent; the generated page script calls `startAgent` with it. Importing this
 * entry does not touch the DOM.
 */
export { definePageModule, feed, list, one, value, FEED_KEYS_MAX, FEED_PUBLISH_BYTES_MAX, FEED_RECORD_BYTES_MAX, FEED_RECORDS_MAX, NET_BODY_MAX } from "./module.js";
export type {
  BlockRule,
  BlockType,
  Command,
  CommandContext,
  CommandSteps,
  Control,
  FeedHandle,
  FeedLoad,
  FeedOptions,
  FeedReader,
  ListOptions,
  ListReader,
  NetResponse,
  SocketEvent,
  OneOptions,
  OneReader,
  PageModule,
  PageModuleDefinition,
  PageRecordInput,
  PageRuntime,
  PublishOptions,
  Reader,
  ValueOptions,
  ValueReader,
} from "./module.js";
export { startAgent } from "./agent.js";
export type { Evidence, Locator, Step, ReadSpec, UrlGuard } from "@moksha/contracts";
export { readBatch } from "./engine/readBatch.js";
export { dialogAction } from "./dialog.js";
export { formAction } from "./form.js";
