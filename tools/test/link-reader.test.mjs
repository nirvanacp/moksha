import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';

const script = await readFile(new URL('../../runtime/android/browser/webview/src/main/res/raw/moksha_reader.js', import.meta.url), 'utf8');
const prose = 'The lantern swung over a stone staircase. '.repeat(6);

// A small DOM for the actual WebView script. The source has no bridge, network or HTML parser.
function element(localName, ...children) {
  const node = {
    nodeType: 1, localName, children: [], style: {}, visibility: 'visible',
    matches(selectors) { return selectors.split(',').includes(localName); },
    append(child) {
      if (this.children.length) this.children.at(-1).nextSibling = child;
      else this.firstChild = child;
      this.children.push(child);
      child.parent = this;
      child.isConnected = true;
    },
    remove() {
      this.isConnected = false;
      this.parent.children.splice(this.parent.children.indexOf(this), 1);
      this.parent.children.at(-1).nextSibling = null;
    },
    addEventListener() {},
    attachShadow({ mode }) {
      assert.equal(mode, 'closed');
      return this.shadow = element('shadow');
    },
    set innerHTML(_) { assert.fail('HTML must never be parsed'); },
  };
  if (localName === 'dialog') {
    node.showModal = () => { node.open = true; };
    node.close = () => { node.open = false; };
  }
  for (const child of children) node.append(typeof child === 'string' ? { nodeType: 3, data: child } : child);
  return node;
}

function page(...children) {
  const body = element('body', ...children);
  const events = new Map();
  const context = {
    document: { body, title: 'Page title', contentType: 'text/html', createElement: element },
    window: {
      visualViewport: { scale: 0.5 },
      addEventListener: (name, fn) => events.set(name, fn),
      removeEventListener: name => events.delete(name),
    },
    getComputedStyle: el => el,
  };
  return {
    body, events,
    read: (size = 20) => runInNewContext(script + '(' + size + ', false)', context),
    dialog: () => body.children.at(-1).shadow.children[0],
  };
}

test('Reader keeps a single article and formats only plain text', () => {
  const literal = '<img src="ignored"> & more';
  const hidden = element('p', 'Hidden copy');
  hidden.visibility = 'hidden';
  const article = element('article', element('h1', 'Title'), hidden, element('nav', element('p', prose)),
    element('form', element('p', 'Input')), element('p', prose, element('strong', literal)),
    element('h3', 'Example'), element('li', 'A point'), element('pre', 'a\n  b'));
  const p = page(element('main', element('p', 'Other content'), article), element('article', element('p', 'Preview')));
  assert.equal(p.read(), true);
  assert.deepEqual(p.dialog().firstChild.children.map(el => [el.localName, el.textContent]), [
    ['h1', 'Title'], ['p', prose + literal], ['h2', 'Example'], ['p', '• A point'], ['pre', 'a\n  b'],
  ]);
});

test('Text sizing reuses the open dialog. Exit and pagehide restore the original tree', () => {
  const original = element('p', prose);
  const p = page(original);
  assert.equal(p.read(), true);
  const dialog = p.dialog();
  assert.equal(dialog.style.fontSize, '40px');
  assert.equal(p.read(24), true);
  assert.equal(p.dialog(), dialog);
  assert.equal(dialog.style.fontSize, '48px');
  assert.equal(p.read(0), false);
  assert.equal(dialog.open, false);
  assert.deepEqual(p.body.children, [original]);
  assert.equal(p.events.size, 0);
  assert.equal(p.read(), true);
  p.events.get('pagehide')();
  assert.deepEqual(p.body.children, [original]);
});

test('Decline navigation, teaser feeds and over-budget pages without altering them', () => {
  const card = () => element('article', element('p', prose.slice(0, 120)));
  for (const source of [
    element('main', element('p', element('a', prose))),
    element('main', card(), card(), card()),
    element('p', 'x'.repeat(160001)),
    element('div', element('p', prose), ...Array.from({ length: 801 }, () => element('p', 'x'))),
  ]) {
    const p = page(source);
    assert.equal(p.read(), false);
    assert.deepEqual(p.body.children, [source]);
    assert.equal(p.events.size, 0);
  }
});
