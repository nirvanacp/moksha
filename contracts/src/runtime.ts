import { CONTRACT, MAX_BYTES, definitions, signatures, type Frame } from './runtime.generated.js';

type Rule = {
  const?: number | string; $ref?: string; type?: string; enum?: readonly string[]; anyOf?: readonly Rule[];
  pattern?: string; minLength?: number; maxLength?: number; minimum?: number; maximum?: number;
  items?: Rule; properties?: Record<string, Rule>; required?: readonly string[];
  additionalProperties?: Rule | false; 'x-halfOpen'?: boolean;
};
type Fields = Record<string, unknown>;
const rules: Record<string, Rule> = definitions;
function invalid(): never { throw new Error('invalidInput'); }
function record(value: unknown): value is Fields {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

// JSON.parse silently keeps the last duplicate key. Check the encoded keys first,
// including equivalent escapes. The JSON parser still owns syntax validation.
function preflight(input: string) {
  if (input.length > MAX_BYTES) invalid();
  let bytes = 0;
  for (const char of input) {
    const n = char.codePointAt(0)!;
    bytes += n < 128 ? 1 : n < 2048 ? 2 : n < 65536 ? 3 : 4;
    if (bytes > MAX_BYTES || (n >= 0xd800 && n <= 0xdfff)) invalid();
  }
  const scopes: Set<string>[] = [];
  for (let i = 0; i < input.length; i++) {
    const c = input[i];
    if (c === '[' || c === '{') {
      if (scopes.length >= 32) invalid();
      scopes.push(new Set());
    } else if (c === ']' || c === '}') {
      if (!scopes.pop()) invalid();
    } else if (c === '"') {
      const start = i;
      while (++i < input.length && input[i] !== '"') if (input[i] === '\\') i++;
      if (i >= input.length) invalid();
      const decoded: string = JSON.parse(input.slice(start, i + 1));
      if (/[\uD800-\uDFFF]/u.test(decoded)) invalid();
      let next = i + 1;
      while (next < input.length && /\s/.test(input[next])) next++;
      if (input[next] === ':') {
        const keys = scopes.at(-1);
        if (!keys || keys.has(decoded)) invalid();
        keys.add(decoded);
      }
    }
  }
  if (scopes.length) invalid();
}

function matches(rule: Rule, value: unknown): boolean {
  if ('const' in rule) return rule.const === value;
  if (rule.$ref) return matches(rules[rule.$ref.slice(8)], value);
  if (rule.anyOf) return rule.anyOf.some(item => matches(item, value));
  switch (rule.type) {
    case 'null': return value === null;
    case 'integer': return typeof value === 'number' && Number.isInteger(value)
      && value >= rule.minimum! && value <= rule.maximum!;
    case 'string': return typeof value === 'string'
      && (!rule.enum || rule.enum.includes(value))
      && (!rule.minLength || value.length >= rule.minLength)
      && (!rule.maxLength || [...value].length <= rule.maxLength)
      && (!rule.pattern || new RegExp(rule.pattern, 'u').test(value));
    case 'boolean': return typeof value === 'boolean';
    case 'array': return Array.isArray(value) && value.every(v => matches(rule.items!, v));
    case 'object': {
      if (!record(value)) return false;
      if (rule.additionalProperties) {
        const inner = rule.additionalProperties;
        return Object.values(value).every(v => matches(inner, v));
      }
      const fields = rule.properties!;
      return rule.required!.every(key => Object.hasOwn(value, key))
        && Object.keys(value).every(key => Object.hasOwn(fields, key) && matches(fields[key], value[key]))
        && (!rule['x-halfOpen'] || Number(value.start) <= Number(value.end));
    }
    default: return Object.keys(rule).length === 0;
  }
}

export function isWebsiteRoute(value: unknown): value is import('./runtime.generated.js').WebsiteRoute {
  return matches(definitions.WebsiteRoute, value);
}

function parse(input: string): Fields {
  let message: unknown;
  try {
    preflight(input);
    message = JSON.parse(input, (_key, value) => {
      if (typeof value === 'number' && (!Number.isFinite(value) ||
        (Number.isInteger(value) && !Number.isSafeInteger(value)))) invalid();
      return value;
    });
  } catch { return invalid(); }
  if (!record(message)) invalid();
  return message;
}

export function decodeApplet(input: string): import('./runtime.generated.js').Applet {
  const config = parse(input);
  if (!matches(definitions.Applet, config)) invalid();
  return config as unknown as import('./runtime.generated.js').Applet;
}

export function decodeFrame(input: string): Frame {
  const message = parse(input);
  if (message.contract !== CONTRACT) throw new Error('incompatible');
  const { kind, operation } = message;
  if (typeof kind !== 'string' || typeof operation !== 'string') invalid();
  const key = kind + '.' + operation;
  if (!Object.hasOwn(signatures, key) || !matches(signatures[key as keyof typeof signatures], message)) invalid();
  return message as Frame;
}
