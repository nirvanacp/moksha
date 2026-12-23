import { definePageModule, list, startAgent } from '@moksha/page';

/**
 * This file runs inside the website, in a browser tab the user does not see. It turns the page
 * into plain data that the app's screen can show. README.md has an example.
 *
 * Moksha calls `read` again whenever the page changes, so the data always matches the site.
 * To show more, add a field here and to `feeds.page.fields` in moksha.json.
 */
startAgent(definePageModule({
  readers: {
    // The whole page is one row. For a list of posts, `items` would match each post instead.
    page: list({
      root: 'html',
      items: 'body',
      key: () => 'page',
      dependsOn: ['head'],
      read: body => {
        const link = body.querySelector<HTMLAnchorElement>('a[href]');
        return {
          title: text(body.querySelector('h1')) || body.ownerDocument.title,
          body: text(body.querySelector('p')),
          link: link?.href ?? '',
          linkLabel: text(link),
        };
      },
    }),
  },
}));

function text(element: Element | null): string {
  return element?.textContent?.replace(/\s+/g, ' ').trim().slice(0, 1000) ?? '';
}
