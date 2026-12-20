import { localArtifacts } from '../artifacts.mjs';
import { mkdir, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { transform } from 'esbuild';
import { APPLET_CHOICES, COMPAT, requireImplemented } from '@moksha/contracts';
import { emptyDirectory } from './kit.mjs';
import { toolError } from './manifest.mjs';
import { TOOLS_VERSION } from './compat.mjs';

/** Escapes user-supplied text so it cannot add Markdown structure to generated records. */
function markdownValue(value) {
  return value.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/[\\`*_{}\[\]()#+.!|~-]/g, c => '\\' + c);
}

function localStamp(date) {
  const offsetMinutes = -date.getTimezoneOffset();
  const sign = offsetMinutes >= 0 ? '+' : '-';
  const offset = sign + String(Math.floor(Math.abs(offsetMinutes) / 60)).padStart(2, '0') + ':' + String(Math.abs(offsetMinutes) % 60).padStart(2, '0');
  const local = new Date(date.getTime() + offsetMinutes * 60000).toISOString().slice(0, 19) + offset;
  return { local, file: local.slice(0, 10) + '-' + local.slice(11, 19).replaceAll(':', '') };
}

/*
 * The template sources. Both templates share the page module, the data layer and the router
 * table, laid out as the guides describe: `src/page.ts` (the module), `src/page/` (normalizers),
 * `src/shared/` (types and feed names), `src/data/` (stores and presentation),
 * `src/view/renderer.ts` (the renderer seam), and the UI under `src/ui/` and `src/screens/`.
 */

const SHARED_TYPES = `/** The page module's feed names, shared by the page module and the data layer. */
export const FEEDS = { links: "links" } as const;

/** One link on the website's current page. Replace it with the records your applet needs. */
export interface Link {
  text: string;
  url: string;
  /** Text of the list item or paragraph around the link. */
  around: string;
}
`;

const PAGE_LINKS = `import type { Link } from "../shared/types";

/** Query parameters that often carry a session or form token. A feed never carries those out of the page. */
const SECRET = /auth|token|csrf|xsrf|sig|session|key|nonce/i;

/** The link's address without its fragment and token-like query parameters, or null for a link that is not to a web page. */
function linkUrl(link: HTMLAnchorElement): string | null {
  let url: URL;
  try {
    url = new URL(link.href);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" && url.protocol !== "http:") return null;
  for (const name of [...url.searchParams.keys()]) if (SECRET.test(name)) url.searchParams.delete(name);
  url.hash = "";
  return url.href;
}

/**
 * The normalizer of the links feed: one parsed document in, feed records out, keyed by address
 * (the first link to each address wins, so keys are unique). Pure: it reads and changes nothing else.
 */
export function readLinks(doc: Document): { key: string; value: Link }[] {
  const records: { key: string; value: Link }[] = [];
  const seen = new Set<string>();
  for (const link of doc.querySelectorAll<HTMLAnchorElement>("a[href]")) {
    const url = linkUrl(link);
    if (url === null || seen.has(url)) continue;
    seen.add(url);
    const around = link.closest("li, p")?.textContent?.trim().slice(0, 200) ?? "";
    records.push({ key: url, value: { text: link.textContent?.trim() ?? "", url, around } });
  }
  return records;
}
`;

const PAGE = `import { definePageModule, feed } from "@moksha/page";
import { readLinks } from "./page/links";
import { FEEDS } from "./shared/types";

/**
 * The page module runs inside every website page the applet opens. It does not read lists from
 * the DOM on request: \`start\` publishes feeds, and the UI watches them through the data layer.
 * Read the site's own document. For changing lists, batch mutations and
 * publish only recognized rows. Never send your own site requests.
 */
export default definePageModule({
  readers: {
    // Keep rows in memory until a feed is proven safe to replay across accounts.
    [FEEDS.links]: feed({ max: 100 }),
  },
  start(page) {
    page.onDocument(doc => page.feed(FEEDS.links).publish(readLinks(doc), { complete: true }));
  },
});
`;

const DATA_INDEX = `import type { Hacklet } from "@moksha/web";
import { createScheduler, feedStore, type FeedStore } from "@moksha/web/data";
import { FEEDS, type Link } from "../shared/types";

/**
 * The data layer: stores with \`subscribe\` and \`getSnapshot\`, and no UI framework, so any
 * renderer reads the same data (see \`src/view/renderer.ts\`).
 */
export interface AppData {
  /** The links of the page the \`primary\` context shows, kept while the next page loads. */
  links: FeedStore<Link>;
  close(): void;
}

export function createAppData(hacklet: Hacklet): AppData {
  // Stores sharing a scheduler change together, once per frame.
  const scheduler = createScheduler();
  const links = feedStore<Link>(hacklet.context("primary"), FEEDS.links, { scheduler });
  return {
    links,
    close() {
      links.close();
    },
  };
}

`;

const DATA_PRESENTATION = `import type { RouterOptions } from "@moksha/web/router";

/**
 * When the website shows instead of the applet, decided here and nowhere else: the person chose
 * View website (or the router sent them to sign in), the page needs an account it does not have,
 * or the URL has no applet screen. A slow or failed page never shows the website; the screen
 * shows its own loading and error states, and no timer decides.
 */
export const decide: NonNullable<RouterOptions["decide"]> = (context, route) => {
  if (context.pin !== "none") return "website";
  if (context.url === null) return "custom";
  if (route === null || route.website) return "website";
  return context.page.status === "auth" ? "website" : "custom";
};
`;

const RENDERER = `import type { Hacklet } from "@moksha/web";
import type { Router } from "@moksha/web/router";
import type { AppData } from "../data";

/**
 * The renderer seam. A UI reads the applet only through \`data\` (the data layer's stores) and
 * \`router\` (which screen shows, and navigation), so another renderer can replace the shipped one
 * without touching the page module or the data layer.
 */
export interface RendererInput {
  hacklet: Hacklet;
  router: Router;
  data: AppData;
}

/**
 * Report readiness after the first meaningful layout, including a loading state.
 */
export type Renderer = (root: HTMLElement, input: RendererInput) => () => void;
`;

/** The router's table, shared by both templates: one route; any other URL shows the website. */
const ROUTES = `import type { RouterRoute } from "@moksha/web/router";

/**
 * Routes in match order. A URL without a route shows the website itself in the same session, and
 * the applet screen comes back when the page becomes one the applet knows.
 */
export const ROUTES: RouterRoute[] = [
  { id: "home", pattern: "/", screen: "home", context: "primary" },
];
`;

/** The entry of both templates; `options` adds router options, such as the vanilla template's cross-fade. */
const main = (renderer, options = '') => `import { connect } from "@moksha/web";
import { createRouter } from "@moksha/web/router";
import { createAppData } from "./data";
import { decide } from "./data/presentation";
import { ROUTES } from "./routes";
import { render } from "./ui/${renderer}";
import "./theme.css";

async function start() {
  const hacklet = await connect();
  const router = createRouter(hacklet, { routes: ROUTES, decide${options} });
  const data = createAppData(hacklet);
  const root = document.getElementById("root") ?? document.body.appendChild(document.createElement("div"));
  const unmount = render(root, { hacklet, router, data });
  hacklet.onRetired(() => {
    unmount();
    data.close();
    router.destroy();
  });
}

void start();
`;

const REACT_DATA = `import { createContext, useContext } from "react";
import type { AppData } from "../data";

export const DataContext = createContext<AppData | null>(null);

/** The data layer, for screens. */
export function useData(): AppData {
  const data = useContext(DataContext);
  if (!data) throw new Error("useData needs the app's DataContext");
  return data;
}
`;

const REACT_APP = `import { useLayoutEffect } from "react";
import { createRoot } from "react-dom/client";
import type { Hacklet } from "@moksha/web";
import { HackletProvider, ScreenStack } from "@moksha/react";
import type { Renderer } from "../view/renderer";
import { Home } from "../screens/home";
import { DataContext } from "./data";

/** Each screen id's component. A URL without a route shows the website itself, so only routed screens render. */
const SCREENS = { home: Home };

/** Report the first painted frame without waiting for a network response. */
function Ready({ hacklet }: { hacklet: Hacklet }) {
  useLayoutEffect(() => {
    let frame = requestAnimationFrame(() => { frame = requestAnimationFrame(() => hacklet.ready()); });
    return () => cancelAnimationFrame(frame);
  }, [hacklet]);
  return null;
}

/** The React renderer. The stack keeps the screens under the front one mounted and animates push, pop and tab changes. */
export const render: Renderer = (root, { hacklet, router, data }) => {
  const app = createRoot(root);
  app.render(
    <HackletProvider hacklet={hacklet} router={router}>
      <DataContext.Provider value={data}>
        <ScreenStack screens={SCREENS} />
        <Ready hacklet={hacklet} />
      </DataContext.Provider>
    </HackletProvider>,
  );
  return () => app.unmount();
};
`;

const REACT_HOME = `import { memo } from "react";
import { ScrollMemory, useRouter, useStore } from "@moksha/react";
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

export function Home() {
  const links = useStore(useData().links);
  const { navigate } = useRouter();
  // The destination's route decides what shows: a URL without a screen shows the website.
  const open = (url: string) => navigate({ url });
  if (links.items.length === 0) {
    if (links.status === "error") return <p role="alert" className="notice">This page couldn't be read. {links.error?.message}</p>;
    return <p role="status" className="notice">{links.status === "ready" ? "No links on this page." : "Loading…"}</p>;
  }
  return (
    <ScrollMemory className="screen">
      <h1>Links</h1>
      <ul className="links">
        {links.items.map((link, i) => <LinkRow key={links.keys[i]} link={link} open={open} />)}
      </ul>
    </ScrollMemory>
  );
}
`;

const VANILLA_APP = `import type { FeedSnapshot } from "@moksha/web/data";
import type { Link } from "../shared/types";
import type { Renderer } from "../view/renderer";

function notice(text: string, role: "status" | "alert") {
  const p = document.createElement("p");
  p.className = "notice";
  p.setAttribute("role", role);
  p.textContent = text;
  return p;
}

/** Loading, empty and failure each read differently; kept links show while the next page loads. */
function home(links: FeedSnapshot<Link>, open: (url: string) => void): HTMLElement {
  if (links.items.length === 0) {
    if (links.status === "error") return notice(\`This page couldn't be read. \${links.error?.message ?? ""}\`.trim(), "alert");
    return notice(links.status === "ready" ? "No links on this page." : "Loading…", "status");
  }
  const screen = document.createElement("div");
  screen.className = "screen";
  const title = document.createElement("h1");
  title.textContent = "Links";
  const list = document.createElement("ul");
  list.className = "links";
  for (const link of links.items) {
    const button = document.createElement("button");
    button.type = "button";
    button.textContent = link.text || link.url;
    button.onclick = () => open(link.url);
    const item = document.createElement("li");
    item.append(button);
    list.append(item);
  }
  screen.append(title, list);
  return screen;
}

/** The plain DOM renderer: it draws the routed screen again whenever the router or a store changes. */
export const render: Renderer = (root, { hacklet, router, data }) => {
  // The destination's route decides what shows: a URL without a screen shows the website.
  const open = (url: string) => router.navigate({ url });
  const draw = () => {
    const screen = router.screen();
    root.replaceChildren(...(screen?.id === "home" ? [home(data.links.getSnapshot(), open)] : []));
  };
  const stops = [router.subscribe(draw), data.links.subscribe(draw)];
  draw();
  const frame = requestAnimationFrame(() => hacklet.ready());
  return () => {
    cancelAnimationFrame(frame);
    for (const stop of stops) stop();
    root.replaceChildren();
  };
};
`;

const THEME = `:root { color-scheme: light dark; --paper: #ffffff; --ink: #182026; --line: #e6e9ec; }
@media (prefers-color-scheme: dark) { :root { --paper: #171a1c; --ink: #e7e9ea; --line: #303438; } }
html, body { margin: 0; height: 100%; background: var(--paper); color: var(--ink); font: 16px/1.5 system-ui, sans-serif; }
#root { position: relative; height: 100%; }
.screen { height: 100%; flex: 1; min-height: 0; overflow-y: auto; padding: 16px; box-sizing: border-box; }
/* The shell's floating menu button covers the top-right corner. */
.screen::before { content: ""; float: right; width: 44px; height: 44px; }
.notice { padding: 16px; }
.links { list-style: none; margin: 0; padding: 0; }
.links li { border-bottom: 1px solid var(--line); }
.links button { all: unset; display: block; width: 100%; padding: 12px 0; cursor: pointer; }
/* No double-tap zoom delay on controls. Pressed states change only transform and opacity, which skip layout and paint. */
button, a, [role="button"] { touch-action: manipulation; -webkit-tap-highlight-color: transparent; }
.links button { transition: opacity .15s; }
.links button:active:not(:disabled) { opacity: .55; transition-duration: 0s; }
button:focus-visible { outline: 2px solid var(--hacklet-accent, #2f6fde); }
/* Images reserve their box from width and height, so a late load never shifts the list. */
img { max-width: 100%; height: auto; }
/* Without React, screen changes cross-fade briefly (the router's viewTransitions option); with React, the ScreenStack animates them. */
::view-transition-old(root), ::view-transition-new(root) { animation-duration: .18s; }
@media (prefers-reduced-motion: reduce) { *, *::before, *::after { animation-duration: 0s !important; transition-duration: 0s !important; } }
`;

/** Each template's UI files; the page module, data layer, seam and router table are shared. */
const TEMPLATES = {
  react: {
    entry: 'src/main.ts',
    ui: { 'src/main.ts': main('app'), 'src/ui/app.tsx': REACT_APP, 'src/ui/data.ts': REACT_DATA, 'src/screens/home.tsx': REACT_HOME },
    dependencies: { react: '19.3.1', 'react-dom': '19.3.1' },
    devDependencies: { '@types/react': '19.3.0', '@types/react-dom': '19.3.0' },
    compilerOptions: { jsx: 'react-jsx' },
    describe: 'React, through `HackletProvider`, `ScreenStack` and `useStore` of `@moksha/react`',
  },
  vanilla: {
    entry: 'src/main.ts',
    ui: { 'src/main.ts': main('app', ', viewTransitions: true'), 'src/ui/app.ts': VANILLA_APP },
    dependencies: {},
    devDependencies: {},
    compilerOptions: {},
    describe: 'TypeScript without a framework, drawing the stores of `@moksha/web/data` and the screen of `createRouter` from `@moksha/web/router`',
  },
};

/** The sources every template shares. */
const SHARED_SOURCES = {
  'src/page.ts': PAGE,
  'src/page/links.ts': PAGE_LINKS,
  'src/shared/types.ts': SHARED_TYPES,
  'src/data/index.ts': DATA_INDEX,
  'src/data/presentation.ts': DATA_PRESENTATION,
  'src/view/renderer.ts': RENDERER,
  'src/routes.ts': ROUTES,
};

/** The versions the applet is built against, as the Identity section lists them. */
function compatTable() {
  return '| Version | Value |\n| --- | --- |\n'
    + `| Manifest schema | ${COMPAT.manifestSchema} |\n| Bundle format | ${COMPAT.bundleFormat} |\n`
    + `| Protocol | ${COMPAT.protocol} |\n| Page control API (\`adapterApi\`) | ${COMPAT.adapterApi} |\n`
    + `| \`Moksha\` (SDK and tools) | ${TOOLS_VERSION} (see \`package.json\`) |`;
}

/** Removes the types from a TypeScript source and keeps its JSX, for the JavaScript variant. */
async function stripTypes(source, file) {
  const { code } = await transform(source, { loader: file.endsWith('x') ? 'tsx' : 'ts', jsx: 'preserve', format: 'esm', target: 'es2022' });
  return code;
}

/** `src/main.tsx` becomes `src/main.jsx`, `src/page.ts` becomes `src/page.js`. */
function javascriptName(file) {
  return file.replace(/\.ts(x?)$/, '.js$1');
}

/**
 * Scaffolds a schema 7 applet from a template (`react` by default, or `vanilla`): one context, a
 * page module that publishes one feed, a framework-free data layer with that feed's store, the
 * renderer seam, explicit presentation and one routed screen.
 * `--language javascript` writes the same sources with the types removed and no tsconfig.json.
 */
export async function createApplet(directory, options) {
  let origin;
  try { origin = new URL(options.origin ?? ''); } catch { throw toolError('USAGE', 'create requires --origin <https://host>'); }
  if (origin.protocol !== 'https:' || origin.origin !== options.origin.replace(/\/$/, '')) throw toolError('USAGE', '--origin must be an exact https://host origin');
  const kind = options.kind ?? 'web', language = options.language ?? 'typescript';
  try { requireImplemented(APPLET_CHOICES, [kind, language]); } catch (error) { throw toolError('NOT_IMPLEMENTED', error.message); }
  const javascript = language === 'javascript';
  const templateName = options.template ?? 'react';
  const template = Object.hasOwn(TEMPLATES, templateName) ? TEMPLATES[templateName] : null;
  if (!template) throw toolError('USAGE', `--template must be one of ${Object.keys(TEMPLATES).join(', ')}`);
  const id = options.id ?? path.basename(path.resolve(directory)).toLowerCase().replace(/[^a-z0-9-]+/g, '-').replace(/^-+|-+$/g, '');
  if (!/^[a-z0-9-]+$/.test(id)) throw toolError('USAGE', 'Pass --id <id> matching [a-z0-9-]+');
  const name = (options.name ?? origin.hostname).trim();
  const manifest = {
    schemaVersion: COMPAT.manifestSchema, id, name, origins: [origin.origin],
    foreground: { kind: 'web', entry: 'index.html' },
    contexts: [{ id: 'primary', startUrl: origin.origin + '/' }],
    capabilities: {},
    build: { foreground: { entry: javascript ? javascriptName(template.entry) : template.entry }, page: javascript ? 'src/page.js' : 'src/page.ts' },
  };
  const artifacts = await localArtifacts(TOOLS_VERSION, templateName === 'react');
  const output = await emptyDirectory(directory);
  await artifacts.stage(output);
  const { local, file: stamp } = localStamp(new Date());
  const label = markdownValue(name), site = markdownValue(origin.origin);
  const packageJson = {
    name: id, version: '0.1.0', private: true, type: 'module', engines: { node: '>=24.15.0' },
    scripts: { check: 'moksha applet check .', build: 'moksha applet build .' },
    dependencies: { ...artifacts.dependencies, ...template.dependencies },
    devDependencies: { ...template.devDependencies },
  };
  const tsconfig = { compilerOptions: { strict: true, noEmit: true, target: 'ES2022', module: 'ESNext', moduleResolution: 'Bundler', lib: ['ES2022', 'DOM', 'DOM.Iterable'], ...template.compilerOptions, skipLibCheck: true }, include: ['src'] };
  const files = {
    'applet.json': JSON.stringify(manifest, null, 2) + '\n',
    'package.json': JSON.stringify(packageJson, null, 2) + '\n',
    '.gitignore': '/AGENTS.local.md\n.moksha/\nnode_modules/\ndist/\n.env\n.env.*\n*.sqlite3\n*.sqlite3-*\n*.pem\n',
    'src/theme.css': THEME,
    'README.md': '# Local Moksha applet\n\nUse npm install, npm run check and npm run build. The .moksha folder holds local SDK packages.\n',
    '.specs/current.md': `# Current specification\n\n## Identity\n\nName ${label}, id \`${id}\`, origin ${site}. Created ${local}. Template \`${templateName}\`, ${javascript ? 'JavaScript' : 'TypeScript'}: the UI is ${template.describe}.\n\n${compatTable()}\n\n## Product scope\n\nNot established yet. Record the user's goals, preserved website workflows and exclusions here.\n\n## Contexts\n\n| Context | Start URL |\n| --- | --- |\n| primary | ${site}/ |\n\n## Routes\n\nThe router table is in \`src/routes.ts\`.\n\n| Route id | Pattern and example URL | Screen | Context | Ready reader | Loading, empty, sign-in and error | Back | Status | Evidence |\n| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n| home | \`/\`, ${site}/ | home | primary | none: the links feed's status | loading, empty and error notices; no sign-in | leaves the applet from the start page | implemented | none: scaffold, not verified |\n\nAny other URL shows the website. Presentation is explicit (\`src/data/presentation.ts\`): the website shows only when the person chooses View website, a page needs sign-in, or a URL has no screen.\n\n## Page module and data\n\n\`src/page.ts\`: memory-only list feed \`links\` (at most 100 records), published by \`start\` from each parsed document through the normalizer \`src/page/links.ts\`, keyed by address. No commands. \`src/data\` holds it as a feed store; screen \`home\` reads it through the renderer seam \`src/view/renderer.ts\` and opens a link with \`navigate({ url })\`.\n\n## Verification\n\nNot run.\n`,
    '.specs/decisions.md': `# Decisions\n\n## decision-0001: Scaffold\n\n- Date: ${local}.\n- Choice: template \`${templateName}\`, one context \`primary\`, one feed \`links\` published by the page module, one route \`home\` to screen \`home\`, explicit presentation, no storage or services.\n- Evidence: generated by \`moksha applet create\`; nothing verified yet.\n`,
    [`.changelog/${stamp}-scaffold.md`]: `# Scaffold\n\n- Goal: start applet \`${id}\` for ${site}.\n- Changes: manifest, page module with one feed, data layer, renderer seam, router table, one screen, records, from the \`${templateName}\` template.\n- Verification: not run.\n`,
  };
  const sources = { ...SHARED_SOURCES, ...template.ui };
  if (javascript) {
    for (const [name, content] of Object.entries(sources)) files[javascriptName(name)] = await stripTypes(content, name);
  } else {
    Object.assign(files, sources, { 'tsconfig.json': JSON.stringify(tsconfig, null, 2) + '\n', 'src/css.d.ts': 'declare module "*.css";\n' });
  }
  for (const [name, content] of Object.entries(files)) {
    await mkdir(path.dirname(path.join(output, name)), { recursive: true });
    await writeFile(path.join(output, name), content, { flag: 'wx' });
  }
  return { output, appletId: id };
}
