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
    ...pick('sdk/page/dist/module.d.ts', /^export declare function .*$/gm),
    ...pick('sdk/page/dist/module.d.ts', /^export interface (?:PageRuntime|PageModuleDefinition|CommandContext|FeedHandle|FeedOptions|BlockRule|NetResponse|SocketEvent)\b[^]*?^}/gm),
    ...pick('sdk/page/dist/module.d.ts', /^export type (?:BlockType|Control|FeedLoad)\b.*$/gm),
    ...pick('sdk/page/dist/module.d.ts', /^export declare const (?:FEED_\w+|NET_BODY_MAX)\b.*$/gm),
    ...pick('contracts/typescript/dist/protocol.d.ts', /^export type Step = [^]*?^};$/gm),
    // The page entry exports Step. Its helper type belongs to the contracts package.
    ...pick('contracts/typescript/dist/protocol.d.ts', /^export type AttachVia = .*$/gm).map(line => line.slice('export '.length)),
    ...pick('sdk/page/dist/agent.d.ts', /^export declare function startAgent.*$/gm),
  ];
  const embedded = {
    mode: 'embedded', file: 'moksha.json', schema: 'definitions.Applet',
    layout: 'Use the selected Android target only. The CLI also validates reader.js, nonempty routes, declared HTTPS origins and a single account reader per context for commands and private feeds.',
  };
  const renderer = pick('sdk/core/dist/renderer.d.ts', /^export interface Renderer(?:Watch)?\s*\{[^]*?^}/gm);
  const rn = [
    ...pick('sdk/react-native/src/index.ts', /^export (?:interface NativeRenderer[^]*?^}|interface WebsiteSheet .*}$|(?:async )?function (?:openNative|onAttachment).*?\s*\{$|\{.*\} from .*;$)/gm).map(line => line.replace(/ \{$/, '')),
    ...pick('sdk/react/dist/core.d.ts', /^export declare function use(?:Renderer|Row|Selection).*$/gm),
    ...pick('sdk/core/dist/data/projected.d.ts', /^export declare function projectedStore.*$/gm), ...renderer,
  ];
  function android(target, suffix) {
    const pkg = 'computer.nirvana.moksha.' + suffix;
    const file = 'sdk/' + target + '/src/main/kotlin/' + pkg.replaceAll('.', '/') + '/Session.kt';
    const java = target === 'java';
    const source = read(file);
    const groups = {
      Session: 'mount unmount place setAudioMuted control observe verifyAccount perform lookup actionRevision markReviewed navigate back loadPath openPath showWebsite openLink diagnostic get put call onSignal close',
      Subscription: 'refresh setVisibleRange close',
      ActionHandle: java ? 'cancel' : 'await cancel',
    };
    if (java) {
      groups.Builder = 'slot profile restore service open';
      groups.Session += ' accountScope flushProfile';
      groups.Files = 'pick preview offer release';
      groups.Feed = 'argument field publicCache privateCache';
    } else groups.Session += ' observeObjects open removeProfile accountScope flushProfile pickFiles preview offerFiles release';

    const declarations = {};
    for (const [owner, methods] of Object.entries(groups)) {
      const block = source.match(new RegExp('^( *)class ' + owner + '\\b[^]*?^\\1}', 'm'))?.[0];
      if (!block) throw Error('Missing ' + target + ' SDK type ' + owner);
      const signatures = block.match(/^ +(?:@JvmOverloads )?(?:override |suspend )?fun (?:<[^>]+> )?\w+\((?:.*,\n)*.*?\): [^={\n]+/gm)?.map(compact) ?? [];
      declarations[owner] = methods.split(' ').flatMap(name => {
        const overloads = signatures.filter(line => line.includes(' ' + name + '('));
        if (!overloads.length) throw Error('Missing ' + target + ' declaration ' + owner + '.' + name);
        return overloads;
      });
      for (const property of block.matchAll(/^    val \w+: [^=\n]+?(?= get\(\)| =)/gm)) {
        declarations[owner].push(compact(property[0]));
      }
    }
    const client = 'runtime/android/client/src/main/kotlin/computer/nirvana/moksha/client/NativeSession.kt';
    declarations.SessionSignal = pick(client, /^sealed interface SessionSignal[^]*?^}/gm);
    declarations.values = pick(client, /^(?:data class (?:Document|Destination)|enum class Mode|fun interface Decoder|interface Codec).*$/gm);
    declarations.values.push(...pick('runtime/android/api/src/main/kotlin/computer/nirvana/moksha/runtime/RuntimeProvider.kt', /^(?:data class (?:WebsiteSheet|SiteOptions)[^]*?^\)|enum class PagePlace[^]*?^}|interface (?:LinkPanel|ExpandableLinkPanel : LinkPanel) \{[^]*?^}|data class DesktopPage.*(?= \{$))/gm));
    declarations.values.push(...pick('runtime/android/api/src/main/kotlin/computer/nirvana/moksha/runtime/RuntimeTypes.kt',
      /^data class (?:FileGrant\(.*\)$|Submission\([^]*?^\))/gm));
    const motion = 'runtime/android/client/src/main/kotlin/computer/nirvana/moksha/client/Pages.kt';
    declarations.Pages = [
      ...pick(motion, /^(?:enum class PageMove[^]*?^}|class Pages\(.*?\))/gm), ...pick(motion, /^    fun turn\(.*?\)/gm),
    ];
    if (java) {
      declarations.values.push(...pick(file, /^(?:data class (?:Item|TypedValue).*|class Rows<T>[^]*?\)\s*$)/gm));
      declarations.LatestRead = pick(file.replace(/Session\.kt$/, 'LatestRead.kt'),
        /^(?:class LatestRead<T> : Closeable|    (?:override )?fun (?:submit|withdraw|close)\([^]*?\)(?= \{))/gm);
    } else {
      declarations.values.push(...pick(file, /^(?:data class Item.*|sealed interface (?:FeedState|ActionState)[^]*?^})/gm));
      // Keep the installed kit searchable without including implementation bodies.
      const sdk = name => file.replace(/Session\.kt$/, name + '.kt');
      const header = lines => lines.map(line => line.replaceAll('private val ', ''));
      declarations.reconcileLatest = pick(sdk('Reactive'), /^suspend fun .*\.reconcileLatest\([^]*?^\)(?= =)/gm);
      declarations.EntityTable = header(pick(sdk('Reactive'), /^(?:class EntityTable.*|    (?:operator )?fun (?:<T> )?(?:values|get|put|observe|retain|clear)\(.*?)(?= [={]$| = | \{$)/gm));
      declarations.bindPages = pick(sdk('Projection'), /^(?:data class PageDemand.*|suspend fun .*\.bindPages\([^]*?^\)(?= \{))/gm);
      declarations.RowWindow = pick(sdk('Projection'), /^(?:class RowWindow<.*?>|    constructor\(\)|    val rows: .*|    fun reconcile\(.*(?= \{$))/gm);
      declarations.PlaybackChoice = header(pick(sdk('Projection'), /^(?:class PlaybackChoice[^]*?^\)|    fun choose\(.*(?= \{$))/gm));
      declarations.BrowserLane = pick(sdk('BrowserLane'), /^(?:class BrowserLane|    enum class Priority .*|    val isLocked: Boolean|    suspend inline fun .*withLock\(.*(?= \{$))/gm);
      declarations.PreviewReader = header(pick(sdk('PreviewReader'), /^(?:class PreviewReader\([^]*?^\)|    enum class Stage .*|    suspend fun read\([^]*?^    \): .*?(?= = withContext))/gm));
      declarations.BatchReader = header(pick(sdk('BatchReader'), /^(?:class BatchReader\([^]*?\)(?= \{)|    suspend fun .*read\([^]*?^    \): .*?(?= = coroutineScope))/gm));
      declarations['computer.nirvana.moksha.client.WorkLedger'] = pick(client.replace('NativeSession.kt', 'WorkLedger.kt'),
        /^(?:class WorkLedger|    enum class .*|    inner class Ticket|        fun advance\(.*?(?= \{)|    fun (?:admission|register|release|invalidate|resume|retire|gate)\(.*?(?= \{| = when))/gm);
    }
    const entry = java ? 'Session.Builder.open' : 'Session.open';
    return { [pkg]: { entry, language: 'Kotlin SDK declarations', declarations } };
  }
  const dart = pick('sdk/flutter/lib/moksha.dart',
    /^  (?:static )?(?:Future<[^ \n]+>|FeedSubscription<T>|ActionHandle) (?:open|observe<T>|verifyAccount|perform|lookup|actionRevision|markReviewed|navigate|back|loadPath|openPath|pickFiles|preview|release|showWebsite|openLink|diagnostic|get|put|close)\([^]*?\)(?= (?:async|=>|\{))/gm);
  dart.push(...pick('sdk/flutter/lib/moksha.dart', /^  const WebsiteSheet\([^;]*\);$/gm));
  dart.push(...pick('sdk/flutter/lib/moksha.dart', /^  const Submission\([^]*?\);$/gm));
  dart.push(...pick('sdk/flutter/lib/src/runtime_models.dart', /^final class (?:File|FilePicker) \{[^]*?^}/gm));
  const entry = (manifest, sdk) => ({ manifest, sdk: { '@moksha/page': page, ...sdk } });
  return {
    'react-native': entry(embedded, { '@moksha/react-native': rn }),
    flutter: entry(embedded, { 'package:moksha/moksha.dart': dart }),
    kotlin: entry(embedded, android('kotlin', 'sdk')),
    java: entry(embedded, android('java', 'javasdk')),
  };
}
