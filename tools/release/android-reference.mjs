import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { generateReference } from '../../cli/moksha/src/applet/reference.mjs';

const root = resolve(import.meta.dirname, '../..');
const [target, output] = process.argv.slice(2);
if (!['java', 'kotlin'].includes(target) || !output) throw Error('Expected a language and output directory');
const { sdk } = generateReference(root)[target];
const [name, api] = Object.entries(sdk).find(([key]) => key.startsWith('computer.'));
const escape = text => text.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');
const sections = Object.entries(api.declarations).map(([type, signatures]) =>
  '<h2>' + escape(type) + '</h2><pre>' + escape(signatures.join('\n')) + '</pre>');
const example = readFileSync(join(root, 'cli/moksha/templates/examples', target === 'java' ? 'java.java' : 'kotlin.kt'), 'utf8');
mkdirSync(output, {recursive: true});
writeFileSync(join(output, 'index.html'), [
  '<!doctype html><meta charset="utf-8"><title>Moksha ' + target + ' SDK</title>',
  '<h1>' + escape(name) + '</h1><p>Start with ' + escape(api.entry) + '. Close the session when the screen retires.</p>',
  '<h2>Example</h2><pre>' + escape(example) + '</pre>',
  '<p>The library exposes the following ' + escape(api.language) + '.</p>', ...sections,
].join('\n'));
