import { frames, models } from '../../contracts/schema/runtime.mjs';

function sample(rule) {
  if ('$ref' in rule) return sample(models[rule.$ref.slice(8)]);
  if ('const' in rule) return rule.const;
  if (rule.enum) return rule.enum[0];
  if (rule.anyOf) return null;
  if (rule.properties) return Object.fromEntries(rule.required.map(key => [key, sample(rule.properties[key])]));
  if (rule.items) return [];
  if (rule.type === 'boolean') return false;
  if (rule.type === 'integer') return rule.minimum;
  if (rule.type === 'string') return rule.pattern?.includes('file_') ? 'file_' + 'a'.repeat(22) : rule.pattern ? '9007199254740993' : 'x';
  return {};
}

export function vectors() {
  const valid = frames.map(sample);
  const find = name => valid.find(f => f.kind === 'request' && f.operation === name);
  const raw = JSON.stringify;
  const close = find('close');
  const visible = find('setVisibleRange');
  const write = find('storagePut');
  const invalid = [
    ['duplicate', raw(close).replace('"id":', '"id":"a","id":')],
    ['escaped duplicate', raw(close).replace('"id":', '"\\u0069d":"a","id":')],
    ['nested duplicate', raw(close).replace('{}', '{"key":1,"key":2}')],
    ['major', raw({...close, contract: 99})],
    ['unknown method', raw({...close, operation: '__proto__'})],
    ['negative timeout', raw({...close, timeoutMs: -1})],
    ['expired', raw({...close, timeoutMs: 0})],
    ['fractional timeout', raw({...close, timeoutMs: 0.5})],
    ['no session', raw({...close, session: undefined})],
    ['extra field', raw({...close, grant: 'self'})],
    ['wrong context', raw({...close, body: {appletId: 'other'}})],
    ['reversed', raw({...visible, body: {...visible.body, range: {start: 3, end: 2}}})],
    ['negative', raw({...visible, body: {...visible.body, range: {start: -1, end: 2}}})],
    ['handle', raw({...find('releaseFile'), body: {handle: '../private'}})],
    ['missing nullable', raw({...write, body: {...write.body, expectedRevision: undefined}})],
    ['leading zero', raw({...write, body: {...write.body, expectedRevision: '01'}})],
    ['unsafe number', raw({...write, body: {...write.body, value: 2 ** 53}})],
    ['infinite', raw(write).replace('"value":{}', '"value":1e400')],
    ['depth', raw(write).replace('"value":{}', '"value":' + '['.repeat(35) + ']'.repeat(35))],
    ['trailing', raw(close) + ' true'],
    ['unpaired surrogate', raw({...close, id: String.fromCharCode(0xd800)})],
  ];
  return [
    ...valid.map(frame => ({ name: frame.kind + '.' + frame.operation, valid: true, wire: raw(frame) })),
    ...invalid.map(([name, wire]) => ({name, valid: false, wire})),
  ];
}
