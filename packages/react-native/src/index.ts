import Native from './NativeMoksha';
import { RendererError, type Renderer, type RendererWatch } from '@moksha/web';
import { runtime } from '@moksha/contracts';
export { MokshaProvider, useRenderer, useRow, useSelection } from '@moksha/react/core';
export { projectedStore } from '@moksha/web/data';

type Submission = Pick<runtime.Perform, 'context' | 'command' | 'target' | 'attemptId' | 'submissionId' | 'beforeRevision'>;
type Scope = Pick<Submission, 'context' | 'command' | 'target'>;
export interface NativeRenderer extends Renderer {
  /** PNG data URI for a live grant, up to 256 pixels per edge. */
  preview(file: runtime.File, width: number, height: number): Promise<string>;
  verifyAccount(context: string): Promise<boolean>;
  actionRevision(target: Scope): Promise<string>;
  lookup(key: Submission): Promise<runtime.LookupResult>;
  markReviewed(key: Submission): Promise<runtime.LookupResult>;
  perform(key: Submission, args: runtime.Perform['arguments']): {
    outcome: Promise<runtime.Receipt>;
    cancel(): Promise<boolean>;
  };
}
function failure(code: runtime.Fault['code']): RendererError {
  return new RendererError({ code, recovery: 'none' });
}
export function onAttachment(listener: (attached: boolean) => void) {
  const events = Native.onEvent(message => {
    if (message === 'attached' || message === 'detached') listener(message === 'attached');
  });
  return () => events.remove();
}
let current: (() => void) | undefined;
let serial = 0;
export async function openNative(): Promise<NativeRenderer> {
  current?.();
  const token = Date.now() + '-' + ++serial;
  let closed = false;
  let next = 0;
  const watchers = new Map<string, {
    apply(batch: runtime.Feed, sequence: string): Promise<void>;
    error(error: RendererError): void;
  }>();
  const listeners = new Map<string, Set<(body: never) => void>>();
  const submissions = new Map<string, Submission>();
  function signal(name: string, value: unknown) {
    for (const listener of listeners.get(name) ?? []) listener(value as never);
  }
  const events = Native.onEvent(message => {
    if (closed) return;
    if (message === 'detached') return retire();
    if (!message.startsWith(token + '\n')) return;
    const input = JSON.parse(message.slice(token.length + 1));
    const event = input.delivery ?? input;
    const watch = watchers.get(event.id);
    switch (event.type) {
      case 'rows': void watch?.apply(event.value, input.sequence); break;
      case 'error': watch?.error(new RendererError(event.value)); break;
      case 'lifecycle': signal('lifecycle', { state: event.value }); break;
      case 'browser': signal('status', { code: event.value.code, recovery: 'website' }); break;
      case 'retired': retire(); break;
    }
  });
  function retire() {
    if (closed) return;
    closed = true;
    if (current === retire) current = undefined;
    events.remove();
    for (const watch of watchers.values()) watch.error(failure('contextReplaced'));
    watchers.clear();
    listeners.clear();
    submissions.clear();
  }
  current = retire;
  async function call<T>(operation: string, input: unknown): Promise<T> {
    if (closed) throw failure('contextReplaced');
    const raw = await Native.request(token, operation, JSON.stringify(input));
    if (closed) throw failure('contextReplaced');
    const answer = JSON.parse(raw);
    if (answer.error) throw new RendererError(answer.error);
    return answer.value;
  }
  async function close() {
    if (closed) return;
    retire();
    await Native.request(token, 'close', '{}');
  }
  let ready: runtime.Ready;
  try { ready = await call('open', { contract: runtime.CONTRACT }); }
  catch (e) { await close().catch(() => {}); throw e; }

  const observe: Renderer['observe'] = async (input, apply, onError) => {
    const id = String(++next);
    const stop = async () => {
      if (watchers.delete(id) && !closed) await call('unsubscribe', { id });
    };
    function error(reason: unknown) {
      if (!watchers.has(id)) return;
      void stop().catch(() => {});
      onError(reason instanceof RendererError ? reason : failure('unavailable'));
    }
    watchers.set(id, {
      error,
      async apply(batch, sequence) {
        try {
          const feed: runtime.Feed = { ...batch, subscriptionId: id, lifetime: token, sequence,
            kind: 'snapshot', context: input.query.context, offset: 0, truncated: false,
            removals: [] };
          await apply(feed);
          if (watchers.has(id)) await call('acknowledge', { id, sequence });
        } catch (e) { error(e); }
      },
    });
    try { await call('observe', { ...input, id }); }
    catch (e) { watchers.delete(id); throw e; }
    const watch: RendererWatch = {
      refresh: () => call('refresh', { id }),
      setVisibleRange: async range => { await call('setVisibleRange', { id, range }); },
      close: stop,
    };
    return watch;
  };
  function perform(key: Submission, args: runtime.Perform['arguments']) {
    if (submissions.size >= 256 && !submissions.has(key.submissionId)) throw failure('overload');
    const existing = submissions.get(key.submissionId);
    if (existing && existing.attemptId !== key.attemptId) throw failure('conflict');
    submissions.set(key.submissionId, key);
    const outcome = call<runtime.LookupResult>('perform', { ...key, arguments: args }).then(result => {
      if (!result.receipt) throw failure('uncertainExecution');
      signal('action', result.receipt);
      return result.receipt;
    });
    return { outcome, cancel: async () => (await call<{cancelled:boolean}>('cancel', key)).cancelled };
  }
  const renderer: NativeRenderer = {
    ready, observe, close, perform,
    async preview(file, width, height) {
      const image = await call<{png: string}>('preview', { handle: file.handle, width, height });
      return 'data:image/png;base64,' + image.png;
    },
    async verifyAccount(context) { return (await call<{verified:boolean}>('verifyAccount', { context })).verified; },
    async actionRevision(target) { return (await call<runtime.Revision>('actionRevision', target)).revision; },
    lookup: key => call('lookup', key),
    async markReviewed(key) {
      const result = await call<runtime.LookupResult>('markReviewed', key);
      submissions.delete(key.submissionId);
      return result;
    },
    on(name, callback) {
      if (closed) throw failure('contextReplaced');
      const group = listeners.get(name) ?? new Set();
      listeners.set(name, group);
      group.add(callback);
      return () => group.delete(callback);
    },
    async navigate(input) {
      const route = await call<runtime.Route>('navigate', input);
      signal('route', route);
      return route;
    },
    back: async () => (await call<runtime.Handled>('back', {})).handled,
    async invoke(operation, body) {
      if (!Object.hasOwn(runtime.operations, operation) ||
          ['open', 'close', 'observe', 'refresh', 'unsubscribe', 'acknowledge', 'setVisibleRange'].includes(operation))
        throw failure('invalidInput');
      if (operation === 'perform') {
        const input = body as runtime.Perform;
        return perform(input, input.arguments).outcome as never;
      }
      if (operation === 'lookup' || operation === 'cancel') {
        const attempt = body as runtime.Attempt;
        const key = submissions.get(attempt.submissionId);
        if (!key || (operation === 'cancel' && key.attemptId !== attempt.attemptId)) throw failure('missingTarget');
        if (operation === 'lookup') return renderer.lookup(key) as never;
        await call('cancel', key);
        const result = await renderer.lookup(key);
        if (!result.receipt) throw failure('uncertainExecution');
        return result.receipt as never;
      }
      return call(operation, body);
    },
  };
  return renderer;
}
