import { definePageModule, feed, startAgent, value } from '@moksha/page';

// This demo owns a local-only button. It never submits a form or clicks a site control.
let selected = false;
let request: { submissionId: string; attemptId: string; target: string } | undefined;
let result: object | null = null;
let revision = 1;
startAgent(definePageModule({
  readers: {
    entries: feed({ max: 12 }),
    // A public demo has no signed-in account. Replace this reader for account-bound actions.
    principal: value(doc => doc.querySelector('#moksha-sample') ? 'public-demo' : null),
    receipt: value(() => result ?? { revision: String(revision) }),
  },
  commands: {
    select: (_context, args) => {
      request = { submissionId: args.submissionId, attemptId: args.attemptId, target: args.target };
      result = null;
      return { steps: [{ op: 'click', input: 'trusted', target: { css: '#moksha-sample' } }] };
    },
  },
  start(page) {
    page.onDocument(doc => {
      if (!doc.body || doc.getElementById('moksha-sample')) return;
      const button = doc.createElement('button');
      button.id = 'moksha-sample';
      button.style.cssText = 'position:fixed;bottom:24px;left:24px;min-height:48px;z-index:2147483647';
      const publish = () => {
        button.textContent = selected ? 'Remove bookmark' : 'Bookmark this page';
        const heading = doc.querySelector('h1')?.textContent?.trim() || doc.title || 'Untitled';
        page.feed('entries').publish([
          { key: 'heading', value: { title: heading.slice(0, 160) } },
          { key: 'bookmark', value: { title: selected ? 'Bookmarked' : 'Not bookmarked' } },
        ], { complete: true });
      };
      button.addEventListener('click', event => {
        if (!event.isTrusted) return;
        selected = !selected;
        revision++;
        if (request) result = { ...request, revision: String(revision), accepted: true };
        request = undefined;
        publish();
      });
      doc.body.appendChild(button);
      publish();
    });
  },
}));
