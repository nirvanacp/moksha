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
    ...pick('sdk/applet/page/dist/module.d.ts', /^export declare function .*$/gm),
    ...pick('sdk/applet/page/dist/module.d.ts', /^export interface (?:PageRuntime|PageModuleDefinition|CommandContext|FeedHandle)\b[^]*?^}/gm),
    ...pick('sdk/applet/page/dist/agent.d.ts', /^export declare function startAgent.*$/gm),
  ];
  const embedded = {
    mode: 'embedded', file: 'moksha.json', schema: 'definitions.Applet',
    layout: 'Use the selected Android target only. The CLI also validates reader.js, nonempty routes, declared HTTPS origins and a single account reader per context for commands and private feeds.',
  };
  const renderer = pick('sdk/applet/shared/core/dist/renderer.d.ts', /^export interface Renderer(?:Watch)?\s*\{[^]*?^}/gm);
  const rn = [
    ...pick('sdk/applet/react-native/src/index.ts', /^export (?:interface NativeRenderer[^]*?^}|interface WebsiteSheet .*}$|(?:async )?function (?:openNative|onAttachment).*?\s*\{$|\{.*\} from .*;$)/gm).map(line => line.replace(/ \{$/, '')),
    ...pick('sdk/applet/shared/react/dist/core.d.ts', /^export declare function use(?:Renderer|Row|Selection).*$/gm),
    ...pick('sdk/applet/shared/core/dist/data/projected.d.ts', /^export declare function projectedStore.*$/gm), ...renderer,
  ];
  function android(target, suffix) {
    const pkg = 'computer.nirvana.moksha.' + suffix;
    const file = 'sdk/applet/' + target + '/src/main/kotlin/' + pkg.replaceAll('.', '/') + '/Session.kt';
    const java = target === 'java';
    const source = read(file);
    const groups = {
      Session: 'mount observe verifyAccount perform lookup actionRevision markReviewed navigate back loadPath showWebsite openLink diagnostic get put call onSignal close',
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
    const client = 'runtime/android/client/src/main/kotlin/computer/nirvana/moksha/client/NativeSession.kt';
    declarations.SessionSignal = pick(client, /^sealed interface SessionSignal[^]*?^}/gm);
    declarations.values = pick(client, /^(?:data class (?:Document|Destination)|enum class Mode|fun interface Decoder|interface Codec).*$/gm);
    declarations.values.push(...pick('runtime/android/api/src/main/kotlin/computer/nirvana/moksha/runtime/RuntimeProvider.kt', /^data class WebsiteSheet[^]*?^\)$/gm));
    const motion = 'runtime/android/client/src/main/kotlin/computer/nirvana/moksha/client/Pages.kt';
    declarations.Pages = [
      ...pick(motion, /^(?:enum class PageMove[^]*?^}|class Pages\(.*?\))/gm), ...pick(motion, /^    fun turn\(.*?\)/gm),
    ];
    if (java) {
      declarations.values.push(...pick(file, /^(?:data class (?:Item|TypedValue).*|class Rows<T>[^]*?\)\s*$)/gm));
    } else {
      declarations.values.push(...pick(file, /^(?:data class Item.*|sealed interface (?:FeedState|ActionState)[^]*?^})/gm));
    }
    const entry = java ? 'Session.Builder.open' : 'Session.open';
    return { [pkg]: { entry, language: 'Kotlin SDK declarations', declarations } };
  }
  const dart = pick('sdk/applet/flutter/lib/moksha.dart',
    /^  (?:static )?(?:Future<[^ \n]+>|FeedSubscription<T>|ActionHandle) (?:open|observe<T>|verifyAccount|perform|lookup|actionRevision|markReviewed|navigate|back|loadPath|showWebsite|openLink|diagnostic|get|put|close)\([^]*?\)(?= (?:async|=>|\{))/gm);
  dart.push(...pick('sdk/applet/flutter/lib/moksha.dart', /^  const WebsiteSheet\([^;]*\);$/gm));
  const entry = (manifest, sdk) => ({ manifest, sdk: { '@moksha/page': page, ...sdk } });
  return {
    'react-native': entry(embedded, { '@moksha/react-native': rn }),
    flutter: entry(embedded, { 'package:moksha/moksha.dart': dart }),
    kotlin: entry(embedded, android('kotlin', 'sdk')),
    java: entry(embedded, android('java', 'javasdk')),
  };
}
