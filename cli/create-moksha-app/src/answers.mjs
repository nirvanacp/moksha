// What a project needs to know, with the checks and defaults that questions and options share.
import { randomBytes } from 'node:crypto';
import { readdirSync, statSync } from 'node:fs';
import { basename, resolve } from 'node:path';

// The first choice in each list is the default.
export const stacks = [
  { value: 'java', title: 'Java', hint: 'Android Views' },
  { value: 'kotlin', title: 'Kotlin', hint: 'Jetpack Compose' },
  { value: 'react-native', title: 'React Native', hint: 'JavaScript and React' },
  { value: 'flutter', title: 'Flutter', hint: 'Dart' },
];
export const builds = [
  { value: 'standalone', title: 'Standalone', hint: 'Nothing else to install', runtime: 'embedded' },
  { value: 'lite', title: 'Lite', hint: 'Smaller, but needs the Moksha app', runtime: 'shared' },
];
export const defaults = { directory: 'my-moksha-app', site: 'https://example.com', stack: stacks[0].value, build: builds[0].value };

export function checkDirectory(value) {
  try {
    if (!statSync(resolve(value)).isDirectory()) return `${value} is a file. Choose another name.`;
    if (readdirSync(resolve(value)).length) return `${value} already has files in it. Choose another name.`;
  } catch (error) {
    if (error.code === 'ENOTDIR') return `${value} is inside a file. Choose another name.`;
    if (error.code !== 'ENOENT') return `Cannot use ${value}: ${error.message}`;
  }
  return undefined;
}

export function checkName(value) {
  if (!value.trim()) return 'Enter a name.';
  if (value.length > 80) return 'Use 80 characters or fewer.';
  if (/[<>&@?%\\'"\x00-\x1f]/.test(value)) return 'Leave out quotes, backslashes and < > & @ ? %.';
  return undefined;
}

/** Accepts what people paste, such as `example.com` or a full page address. */
function parseSite(value) {
  try { return new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(value) ? value : 'https://' + value); }
  catch { return null; }
}
export function checkSite(value) {
  const url = parseSite(value);
  if (!url || !url.hostname.includes('.') || url.username || url.password) return 'Enter a website address, such as https://example.com.';
  if (url.protocol !== 'https:') return 'Use a website that starts with https://.';
  return undefined;
}
export const cleanSite = value => parseSite(value).origin;

export function checkId(value) {
  return /^[a-z][a-z0-9_.-]{2,99}$/.test(value) ? undefined
    : 'Use 3 to 100 lowercase letters, digits, dots, hyphens or underscores, starting with a letter.';
}

/** `my-first_app` becomes `My first app`, and `my-moksha-app` becomes `My Moksha app`. */
export function nameFrom(directory) {
  const words = basename(resolve(directory)).replace(/[^\p{L}\p{N}]+/gu, ' ').trim().slice(0, 80);
  return words ? (words[0].toUpperCase() + words.slice(1)).replace(/\bmoksha\b/g, 'Moksha') : 'My Moksha app';
}

/** Android tells apps apart by this ID, so the random part keeps two projects called my-app separate. */
export function idFrom(directory) {
  const slug = basename(resolve(directory)).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^[^a-z]+|-+$/g, '').slice(0, 60);
  return `${slug || 'app'}.${randomBytes(3).toString('hex')}`;
}
