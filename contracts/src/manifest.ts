import { isWebsiteRoute } from "./runtime.js";
import type { WebsiteRoute } from "./runtime.generated.js";
import { COMPAT } from "./compat.js";
import { isBundlePath } from "./bundle.js";

export const MANIFEST_SCHEMA_VERSION = COMPAT.manifestSchema;

/** The manifest inside a bundle: the source `applet.json` without its `build` section. */
export interface Manifest {
  schemaVersion: typeof MANIFEST_SCHEMA_VERSION;
  id: string;
  name: string;
  /** Exact `https://host` origins the applet adapts. Other origins open as website. */
  origins: string[];
  foreground: Foreground;
  /** One WebView each, with its own history. The first is active at launch. */
  contexts: Context[];
  screens?: string[];
  websiteRoutes?: WebsiteRoute[];
  /** Approved memory collection readers and the context that owns each one. */
  feeds?: Record<string, { context: string }>;
  capabilities: Capabilities;
  shell?: { accent?: string; icon?: string };
}

/** The applet's UI. `web` is the only kind: an HTML document inside the bundle. */
export interface Foreground {
  kind: "web";
  /** The UI's HTML file inside the bundle. */
  entry: string;
}

export interface Context {
  id: string;
  startUrl: string;
  /** `lazy`: the context's page starts the first time the applet uses it. The first context is always `eager`, the default. */
  start?: "eager" | "lazy";
}

/**
 * The `build` section of the source `applet.json`. The tool reads it and leaves it out of the
 * bundled manifest.
 */
export interface BuildConfig {
  /** A source file the tool bundles, or a command that writes the built UI into `dir`. */
  foreground: { entry: string } | { command: string; dir: string };
  /** The page module, bundled into `page.js` with the page agent. Without it `page.js` is the agent alone. */
  page?: string;
  /** The type check command, for a project without `tsconfig.json`. */
  check?: string;
}

/** A parsed source `applet.json`. */
export interface SourceManifest {
  manifest: Manifest;
  build: BuildConfig;
}

export interface Capabilities {
  mediaSave?: { origins: string[] };
  storage?: boolean;
  services?: { id: string; config: string }[];
  notifications?: NotificationCapability;
  secrets?: { names: string[] };
  outbound?: Array<{
    id: string; label: string; methods: ("GET" | "POST")[]; paths: string[];
    headers: Record<string, string>; stream?: boolean;
  } & ({ origin: string; userOrigin?: never } | { userOrigin: true; origin?: never })>;
}

/**
 * `{}` lets the foreground post notifications. `service` and `path` add a background poll of
 * that declared service every `intervalMinutes` (15 to 1440, default 60).
 */
export interface NotificationCapability {
  service?: string;
  path?: string;
  intervalMinutes?: number;
}

/** `path` is a JSON pointer into the manifest, such as `/contexts/0/startUrl`. */
export interface ManifestError {
  path: string;
  message: string;
}

export type ParseResult = { manifest: Manifest } | { errors: ManifestError[] };
export type SourceParseResult = SourceManifest | { errors: ManifestError[] };

/** Applet, context and service ids, as the host's `is_id`: at most 64 of `a-z`, `0-9` and `-`. */
const ID = /^[a-z0-9-]{1,64}$/;
const ORIGIN = /^https:\/\/[a-z0-9.-]+(:[0-9]+)?$/;
const ACCENT = /^#[0-9a-fA-F]{6}$/;
const ICON = /^assets\/[A-Za-z0-9._\/-]+\.png$/;

/** An `https://host[:port]` origin in its serialized form, as the host requires: no default port or malformed host. */
function isOrigin(value: string): boolean {
  if (!ORIGIN.test(value)) return false;
  try { return new URL(value).origin === value; } catch { return false; }
}

type Json = Record<string, unknown>;

function isObject(value: unknown): value is Json {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Fields of the layout before the open SDK, which `parseSourceManifest` reports together. */
const OLD_LAYOUT = "routes, foreground.screens and adapter are no longer manifest fields: routes and screens moved to code (the router helper of @moksha/web/router), and the page script moved to build.page";

/**
 * Validates a source `applet.json` and splits it into the bundled manifest and its `build`
 * section. `exists` reports whether a path relative to the applet directory exists, so the same
 * rules run in Node tooling and in tests.
 */
export function parseSourceManifest(json: unknown, exists: (relativePath: string) => boolean): SourceParseResult {
  if (!isObject(json)) return { errors: [{ path: "", message: "manifest must be an object" }] };
  if ("routes" in json || "adapter" in json || (isObject(json.foreground) && "screens" in json.foreground)) {
    return { errors: [{ path: "", message: OLD_LAYOUT }] };
  }
  const { build, ...rest } = json;
  const errors: ManifestError[] = [];
  const fail = (path: string, message: string) => { errors.push({ path, message }); };
  const parsed = parseManifest(rest, exists);
  if ("errors" in parsed) errors.push(...parsed.errors);

  if (!isObject(build)) fail("/build", "must be an object");
  else {
    allowKeys(build, "/build", ["foreground", "page", "check"], fail);
    const foreground = build.foreground;
    if (!isObject(foreground)) fail("/build/foreground", "must be { entry } or { command, dir }");
    else if ("entry" in foreground) {
      allowKeys(foreground, "/build/foreground", ["entry"], fail);
      filePath(foreground.entry, "/build/foreground/entry", exists, fail);
    } else {
      allowKeys(foreground, "/build/foreground", ["command", "dir"], fail);
      if (typeof foreground.command !== "string" || foreground.command.trim() === "") fail("/build/foreground/command", "must be a non-empty shell command");
      if (typeof foreground.dir !== "string" || !isBundlePath(foreground.dir)) fail("/build/foreground/dir", "must be a relative directory inside the applet directory");
    }
    if (build.page !== undefined) filePath(build.page, "/build/page", exists, fail);
    if (build.check !== undefined && (typeof build.check !== "string" || build.check.trim() === "")) fail("/build/check", "must be a non-empty shell command");
  }

  if (errors.length > 0 || "errors" in parsed) return { errors };
  return { manifest: parsed.manifest, build: build as unknown as BuildConfig };
}

/**
 * Validates a bundled manifest against schema 6. `exists` reports whether a path relative to
 * the applet directory exists, for the service configurations.
 */
export function parseManifest(json: unknown, exists: (relativePath: string) => boolean): ParseResult {
  const errors: ManifestError[] = [];
  const fail = (path: string, message: string) => { errors.push({ path, message }); };

  if (!isObject(json)) return { errors: [{ path: "", message: "manifest must be an object" }] };
  allowKeys(json, "", ["schemaVersion", "id", "name", "origins", "foreground", "contexts", "screens", "websiteRoutes", "feeds", "capabilities", "shell"], fail);

  if (json.schemaVersion !== MANIFEST_SCHEMA_VERSION) fail("/schemaVersion", `must be ${MANIFEST_SCHEMA_VERSION}`);
  if (typeof json.id !== "string" || !ID.test(json.id)) fail("/id", "must match [a-z0-9-]+, at most 64 characters");
  if (typeof json.name !== "string" || json.name.trim() === "") fail("/name", "must be a non-empty string");

  const origins = stringArray(json.origins, "/origins", fail);
  origins.forEach((origin, i) => { if (!isOrigin(origin)) fail(`/origins/${i}`, "must be an exact https://host origin, without a default port"); });
  if (origins.length === 0) fail("/origins", "must list at least one origin");

  if (!isObject(json.foreground)) fail("/foreground", "must be an object");
  else {
    allowKeys(json.foreground, "/foreground", ["kind", "entry"], fail);
    if (json.foreground.kind !== "web") fail("/foreground/kind", "must be \"web\"");
    if (typeof json.foreground.entry !== "string" || !isBundlePath(json.foreground.entry) || !json.foreground.entry.endsWith(".html")) {
      fail("/foreground/entry", "must be the path of an HTML file inside the bundle, such as index.html");
    }
  }

  if (json.screens !== undefined) {
    const screens = stringArray(json.screens, "/screens", fail);
    if (screens.length < 1 || screens.length > 256 || new Set(screens).size !== screens.length ||
        screens.some(s => s.length === 0 || [...s].length > 256)) {
      fail("/screens", "must list between 1 and 256 unique, nonempty screen names of up to 256 characters");
    }
  }
  const contextIds = new Set<string>();
  if (!Array.isArray(json.contexts)) fail("/contexts", "must be an array");
  else {
    if (json.contexts.length === 0) fail("/contexts", "must declare at least one context");
    json.contexts.forEach((context, i) => {
      const at = `/contexts/${i}`;
      if (!isObject(context)) return fail(at, "must be an object");
      allowKeys(context, at, ["id", "startUrl", "start"], fail);
      if (typeof context.id !== "string" || !ID.test(context.id)) fail(`${at}/id`, "must match [a-z0-9-]+, at most 64 characters");
      else if (contextIds.has(context.id)) fail(`${at}/id`, "is declared twice");
      else contextIds.add(context.id);
      if (typeof context.startUrl !== "string" || !origins.includes(originOf(context.startUrl))) {
        fail(`${at}/startUrl`, "must be an https URL on a declared origin");
      }
      if (context.start !== undefined && context.start !== "eager" && context.start !== "lazy") fail(`${at}/start`, "must be eager or lazy");
      else if (i === 0 && context.start === "lazy") fail(`${at}/start`, "the first context cannot be lazy");
    });
  }

  if (json.websiteRoutes !== undefined) {
    const ids = new Set<string>();
    const screens = new Set(Array.isArray(json.screens) ? json.screens : ["home"]);
    if (!Array.isArray(json.websiteRoutes) || json.websiteRoutes.length > 256) {
      fail("/websiteRoutes", "expected up to 256 website routes");
    } else json.websiteRoutes.forEach((route, i) => {
      if (!isWebsiteRoute(route) || !route.pattern.startsWith("/") || ids.has(route.id) ||
          !screens.has(route.screen) || (route.context !== undefined && !contextIds.has(route.context))) {
        fail(`/websiteRoutes/${i}`, "expected a unique route for a declared screen and context");
      } else ids.add(route.id);
    });
  }
  if (json.feeds !== undefined) {
    if (!isObject(json.feeds) || Object.keys(json.feeds).length > 256) fail("/feeds", "expected up to 256 named feeds");
    else for (const [name, declaration] of Object.entries(json.feeds)) {
      if (!/^[A-Za-z][A-Za-z0-9_.-]{0,63}$/.test(name) || !isObject(declaration) ||
          Object.keys(declaration).length !== 1 || typeof declaration.context !== "string" || !contextIds.has(declaration.context)) {
        fail("/feeds", "each feed needs a page reader name and one declared context");
      }
    }
  }

  if (!isObject(json.capabilities)) fail("/capabilities", "must be an object");
  else {
    allowKeys(json.capabilities, "/capabilities", ["storage", "services", "notifications", "secrets", "outbound", "mediaSave"], fail);
    if (json.capabilities.storage !== undefined && typeof json.capabilities.storage !== "boolean") fail("/capabilities/storage", "must be a boolean");
    const services = json.capabilities.services;
    if (services !== undefined) {
      if (!Array.isArray(services)) fail("/capabilities/services", "must be an array");
      else services.forEach((service, i) => {
        const at = `/capabilities/services/${i}`;
        if (!isObject(service)) return fail(at, "must be an object");
        allowKeys(service, at, ["id", "config"], fail);
        if (typeof service.id !== "string" || !ID.test(service.id)) fail(`${at}/id`, "must match [a-z0-9-]+, at most 64 characters");
        filePath(service.config, `${at}/config`, exists, fail);
      });
    }
    const media = json.capabilities.mediaSave;
    if (media !== undefined) {
      const at = "/capabilities/mediaSave";
      if (!isObject(media)) fail(at, "expected an object");
      else {
        allowKeys(media, at, ["origins"], fail);
        const hosts = stringArray(media.origins, at + "/origins", fail);
        if (!hosts.length || hosts.length > 8 || new Set(hosts).size !== hosts.length ||
            hosts.some(s => !isOrigin(s) || new URL(s).port === "0" || new URL(s).hostname.endsWith("."))) fail(at, "expected 1 to 8 distinct HTTPS origins");
      }
    }
    providers(json.capabilities, origins, fail);
    if (json.capabilities.notifications !== undefined) notifications(json.capabilities.notifications, services, fail);
  }

  if (json.shell !== undefined) {
    if (!isObject(json.shell)) fail("/shell", "must be an object");
    else {
      allowKeys(json.shell, "/shell", ["accent", "icon"], fail);
      if (json.shell.accent !== undefined && (typeof json.shell.accent !== "string" || !ACCENT.test(json.shell.accent))) {
        fail("/shell/accent", "must be a #rrggbb color");
      }
      const icon = json.shell.icon;
      if (icon !== undefined && (typeof icon !== "string" || !ICON.test(icon) || icon.split("/").includes(".."))) {
        fail("/shell/icon", "must be a PNG path under assets/");
      }
    }
  }

  return errors.length > 0 ? { errors } : { manifest: json as unknown as Manifest };
}

/** `capabilities.notifications`: its service must be declared, and polling needs both service and path. */
function notifications(value: unknown, services: unknown, fail: (path: string, message: string) => void): void {
  const at = "/capabilities/notifications";
  if (!isObject(value)) return fail(at, "must be an object");
  allowKeys(value, at, ["service", "path", "intervalMinutes"], fail);
  const declared = Array.isArray(services) ? services.filter(isObject).map((s) => s.id) : [];
  if (value.service !== undefined && (typeof value.service !== "string" || !declared.includes(value.service))) {
    fail(`${at}/service`, "must be the id of a service in capabilities.services");
  }
  if (value.path !== undefined && (typeof value.path !== "string" || !/^\/(?!\/)\S*$/.test(value.path))) {
    fail(`${at}/path`, "must be a path that starts with one /");
  }
  if ((value.service === undefined) !== (value.path === undefined)) fail(at, "service and path go together");
  const interval = value.intervalMinutes;
  if (interval !== undefined && (!Number.isInteger(interval) || (interval as number) < 15 || (interval as number) > 1440)) {
    fail(`${at}/intervalMinutes`, "must be an integer from 15 to 1440");
  }
}

function providers(caps: Json, sites: string[], fail: (path: string, message: string) => void) {
  const key = /^[a-z][a-z0-9-]{0,31}$/;
  const names = new Set<string>();
  if (caps.secrets !== undefined) {
    const at = "/capabilities/secrets";
    if (!isObject(caps.secrets)) return fail(at, "must be an object");
    allowKeys(caps.secrets, at, ["names"], fail);
    const list = stringArray(caps.secrets.names, at + "/names", fail);
    for (const name of list) if (!key.test(name) || names.has(name)) fail(at, "invalid or repeated secret name"); else names.add(name);
    if (names.size > 16) fail(at, "at most 16 names");
  }
  if (caps.outbound === undefined) return;
  if (!Array.isArray(caps.outbound)) return fail("/capabilities/outbound", "must be an array");
  const ids = new Set<string>();
  caps.outbound.forEach((p, i) => {
    const at = "/capabilities/outbound/" + i;
    if (!isObject(p)) return fail(at, "must be an object");
    allowKeys(p, at, ["id", "label", "origin", "userOrigin", "methods", "paths", "headers", "stream"], fail);
    if (typeof p.id !== "string" || !key.test(p.id) || ids.has(p.id)) fail(at, "invalid or repeated provider id");
    else ids.add(p.id);
    if (typeof p.label !== "string" || !/^[\x20-\x7e]{1,80}$/.test(p.label) || !p.label.trim()) fail(at, "invalid provider label");
    if (p.stream !== undefined && typeof p.stream !== "boolean") fail(at, "invalid stream flag");
    if (p.origin === undefined) {
      if (p.userOrigin !== true) fail(at, "missing destination");
    } else if (typeof p.origin !== "string" || !isOrigin(p.origin) || p.userOrigin !== undefined) fail(at, "invalid destination");
    else {
      const url = new URL(p.origin);
      if (url.port === "0" || url.hostname.endsWith(".") || sites.some(site => {
        if (!isOrigin(site)) return false;
        const host = new URL(site).hostname.replace(/\.$/, "");
        return url.hostname === host || url.hostname.endsWith("." + host);
      })) fail(at, "refused destination");
    }
    const methods = stringArray(p.methods, at + "/methods", fail);
    const paths = stringArray(p.paths, at + "/paths", fail);
    if (!methods.length || methods.some(m => m !== "POST" && m !== "GET")) fail(at, "expected GET or POST");
    if (!paths.length || paths.some(s => !/^\/[a-zA-Z0-9_./:~-]*$/.test(s) || s.includes("//") || /(^|\/)\.{1,2}(\/|$)/.test(s))) fail(at, "invalid path prefix");
    if (!isObject(p.headers)) return fail(at, "expected headers");
    const headers = new Set<string>();
    for (const [name, value] of Object.entries(p.headers)) {
      const lower = name.toLowerCase();
      if (!/^[a-z][a-z0-9-]{0,63}$/.test(lower) || headers.has(lower) ||
          /^(cookie2?|host|connection|keep-alive|te|trailer|transfer-encoding|upgrade|expect|accept(-encoding)?|content-.*|proxy-.*)$/.test(lower)) fail(at, "refused header");
      headers.add(lower);
      const template = typeof value === "string" && /^[\x20-\x7e]*$/.test(value) && /^[^{}]*(?:\{secret:([^{}]+)\}[^{}]*)?$/.exec(value);
      if (!template || (template[1] && !names.has(template[1]))) fail(at, "invalid header template");
    }
  });
}

function allowKeys(value: Json, at: string, keys: string[], fail: (path: string, message: string) => void) {
  for (const key of Object.keys(value)) if (!keys.includes(key)) fail(`${at}/${key}`, `is not a schema ${MANIFEST_SCHEMA_VERSION} field`);
}

function stringArray(value: unknown, at: string, fail: (path: string, message: string) => void): string[] {
  if (!Array.isArray(value)) { fail(at, "must be an array of strings"); return []; }
  value.forEach((item, i) => { if (typeof item !== "string") fail(`${at}/${i}`, "must be a string"); });
  return value.filter((item): item is string => typeof item === "string");
}

function filePath(value: unknown, at: string, exists: (relativePath: string) => boolean, fail: (path: string, message: string) => void) {
  if (typeof value !== "string" || value === "" || value.startsWith("/") || value.split("/").includes("..")) {
    fail(at, "must be a relative path inside the applet directory");
  } else if (!exists(value)) {
    fail(at, `file ${value} does not exist`);
  }
}

function originOf(url: string): string {
  try { return new URL(url).origin; } catch { return ""; }
}
