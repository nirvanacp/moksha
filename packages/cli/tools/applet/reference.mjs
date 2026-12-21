import { readFileSync } from 'node:fs';
import { join } from 'node:path';

// Extract selected public declarations. Fail packaging if the SDK drops one.
export function generateReference(root) {
  const read = name => readFileSync(join(root, name), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '').trim();
  const compact = text => text.replace(/\s+/g, ' ').trim();
  function pick(file, pattern) {
    const found = read(file).match(pattern);
    if (!found) throw Error('Missing public declaration in ' + file + ' for ' + pattern);
    return found.map(compact);
  }
  const page = [
    ...pick('packages/page/dist/module.d.ts', /^export declare function .*$/gm),
    ...pick('packages/page/dist/module.d.ts', /^export interface (?:PageRuntime|PageModuleDefinition|CommandContext|FeedHandle)\b[^]*?^}/gm),
    ...pick('packages/page/dist/agent.d.ts', /^export declare function startAgent.*$/gm),
  ];
  const host = {
    mode: 'hosted', file: 'applet.json',
    layout: 'Use the Manifest properties at the root alongside build: BuildConfig. SourceManifest is the parsed result.',
    declarations: pick('contracts/dist/manifest.d.ts',
      /^export (?:declare const MANIFEST_SCHEMA_VERSION: .*|interface (?:Manifest|Foreground|Context|BuildConfig|Capabilities|NotificationCapability)\b[^]*?^})/gm),
  };
  const embedded = {
    mode: 'embedded', file: 'moksha.json', schema: 'definitions.Applet',
    layout: 'Use the selected Android target only. The CLI also validates reader.js, nonempty routes, declared HTTPS origins and a single account reader per context for commands and private feeds.',
  };
  const renderer = pick('packages/web/dist/client/renderer.d.ts', /^export interface Renderer(?:Watch)?\s*\{[^]*?^}/gm);
  const web = {
    '@moksha/web': [...pick('packages/web/dist/client/session.d.ts',
      /^export (?:declare function connect\(.*|interface Hacklet\b[^]*?^})/gm),
      ...pick('packages/web/dist/client/context.d.ts',
        /^export interface (?:ContextHandle|WatchOptions|CommandOptions|CommandResult)\b[^]*?^}/gm), ...renderer],
    '@moksha/web/router': pick('packages/web/dist/router/router.d.ts', /^export declare function createRouter.*$/gm),
    '@moksha/web/data': [
      ...pick('packages/web/dist/data/projected.d.ts', /^export declare function projectedStore.*$/gm),
      ...pick('packages/web/dist/data/feed.d.ts', /^export (?:declare function feedStore.*|interface FeedStore(?:Options)?\b[^]*?^})/gm),
      ...pick('packages/web/dist/data/store.d.ts', /^export (?:declare function (?:createScheduler|derived).*|interface Scheduler\b[^]*?^})/gm),
    ],
  };
  const react = [
    ...pick('packages/react/dist/react/store.d.ts', /^export declare function useStore.*$/gm),
    ...pick('packages/react/dist/react.d.ts', /^export declare function (?:useRouter|HackletProvider)\b[^]*?\): .*;$/gm),
  ];
  react.push(...pick('packages/react/dist/react/stack.d.ts', /^export declare function ScreenStack.*$/gm));
  const rn = [
    ...pick('packages/react-native/src/index.ts', /^export (?:interface NativeRenderer[^]*?^}|(?:async )?function (?:openNative|onAttachment).*?\s*\{$|\{.*\} from .*;$)/gm).map(line => line.replace(/ \{$/, '')),
    ...pick('packages/react/dist/core.d.ts', /^export declare function use(?:Renderer|Row|Selection).*$/gm),
    web['@moksha/web/data'][0], ...renderer,
  ];
  function android(target, suffix) {
    const pkg = 'computer.nirvana.moksha.' + suffix;
    const file = 'android/sdk-' + target + '/src/main/kotlin/' + pkg.replaceAll('.', '/') + '/Session.kt';
    const java = target === 'java';
    const source = read(file);
    const groups = {
      Session: 'mount observe verifyAccount perform lookup actionRevision markReviewed navigate back loadPath showWebsite diagnostic get put call onSignal close',
      Subscription: 'refresh setVisibleRange close',
      ActionHandle: java ? 'cancel' : 'await cancel',
    };
    if (java) {
      groups.Builder = 'slot restore service open';
      groups.Files = 'pick preview release';
      groups.Feed = 'argument field publicCache privateCache';
    } else groups.Session += ' open pickFiles preview release';

    const declarations = {};
    for (const [owner, methods] of Object.entries(groups)) {
      const block = source.match(new RegExp('^( *)class ' + owner + '\\b[^]*?^\\1}', 'm'))?.[0];
      if (!block) throw Error('Missing ' + target + ' SDK type ' + owner);
      const signatures = block.match(/^ +(?:@JvmOverloads )?(?:override |suspend )?fun (?:<[^>]+> )?\w+\((?:.*,\n)*.*?\): [^={\n]+/gm)?.map(compact) ?? [];
      declarations[owner] = methods.split(' ').map(name => {
        const signature = signatures.find(line => line.includes(' ' + name + '('));
        if (!signature) throw Error('Missing ' + target + ' declaration ' + owner + '.' + name);
        return signature;
      });
      for (const property of block.matchAll(/^    val \w+: [^=\n]+?(?= get\(\)| =)/gm)) {
        declarations[owner].push(compact(property[0]));
      }
    }
    const client = 'android/client/src/main/kotlin/computer/nirvana/moksha/client/NativeSession.kt';
    declarations.SessionSignal = pick(client, /^sealed interface SessionSignal[^]*?^}/gm);
    declarations.values = pick(client, /^(?:data class (?:Document|Destination)|enum class Mode|fun interface Decoder|interface Codec).*$/gm);
    if (java) {
      declarations.values.push(...pick(file, /^(?:data class (?:Item|TypedValue).*|class Rows<T>[^]*?\)\s*$)/gm));
    } else {
      declarations.values.push(...pick(file, /^(?:data class Item.*|sealed interface (?:FeedState|ActionState)[^]*?^})/gm));
    }
    const entry = java ? 'Session.Builder.open' : 'Session.open';
    return { [pkg]: { entry, language: 'Kotlin SDK declarations', declarations } };
  }
  const dart = pick('flutter/moksha/lib/moksha.dart',
    /^  (?:static )?(?:Future<[^ \n]+>|FeedSubscription<T>|ActionHandle) (?:open|observe<T>|verifyAccount|perform|lookup|actionRevision|markReviewed|navigate|back|loadPath|showWebsite|diagnostic|get|put|close)\([^]*?\)(?= (?:async|=>|\{))/gm);
  const entry = (manifest, sdk) => ({ manifest, sdk: { '@moksha/page': page, ...sdk } });
  return {
    web: entry(host, web),
    'react-web': entry(host, { ...web, '@moksha/react': react }),
    'react-native': entry(embedded, { '@moksha/react-native': rn }),
    flutter: entry(embedded, { 'package:moksha/moksha.dart': dart }),
    kotlin: entry(embedded, android('kotlin', 'sdk')),
    java: entry(embedded, android('java', 'javasdk')),
  };
}
