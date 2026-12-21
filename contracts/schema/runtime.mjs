// The wire vocabulary is a closed subset of JSON Schema. All object properties
// are required unless marked optional. A nullable property may be explicitly null.
export const contract = 1;
export const maxBytes = 65536;
export const targets = ['kotlin', 'java', 'react-native', 'flutter', 'react-web', 'web'];
export const failures = [
  'unavailable', 'incompatible', 'permissionDenied', 'invalidInput', 'missingTarget',
  'ownerChanged', 'contextReplaced', 'cancelled', 'deadline', 'overload', 'outOfSync',
  'serviceFailure', 'uncertainExecution', 'conflict',
];

const ref = name => ({ $ref: '#/$defs/' + name });
const optional = field => ({ optional: true, field });
const nullable = field => ({ anyOf: [field, { type: 'null' }] });
const list = items => ({ type: 'array', items });
const map = additionalProperties => ({ type: 'object', additionalProperties });
const object = fields => ({
  type: 'object', additionalProperties: false,
  properties: Object.fromEntries(Object.entries(fields).map(([k, v]) => [k, v.optional ? v.field : v])),
  required: Object.keys(fields).filter(k => !fields[k].optional),
});
const choice = (...values) => ({ type: 'string', enum: values });
const text = { type: 'string' };
const id = { type: 'string', minLength: 1, maxLength: 256 };
const decimal = { type: 'string', pattern: '^(0|[1-9][0-9]{0,19})$' };
const index = { type: 'integer', minimum: 0, maximum: 2147483647 };
const timeout = { type: 'integer', minimum: 1, maximum: 120000 };
const bool = { type: 'boolean' };
const data = {}; // Opaque application JSON, still subject to depth, number and byte limits.
const handle = { type: 'string', pattern: '^file_[A-Za-z0-9_-]{22,128}$' };
const context = { context: id };
const attempt = { submissionId: id, attemptId: id };
const subscription = { subscriptionId: id, lifetime: id };
const scope = { ...context, generation: decimal, turn: decimal, ownerEpoch: decimal };
const policy = choice('public', 'private', 'memory');
const actionStatus = choice('pending', 'dispatched', 'confirmed', 'rejected', 'cancelled', 'uncertain');
const navigation = choice('open', 'push', 'replace', 'select', 'back', 'reveal', 'done',
  'observed', 'redirect', 'restore', 'rendererLost');
export const models = {
  Bounds: { ...object({ start: index, end: index }), 'x-halfOpen': true },
  Query: object({ ...context, feed: id, arguments: map(data), ownerScope: id,
    projection: list(id), cache: policy }),
  Launch: object({ query: ref('Query'), range: ref('Bounds') }),
  Context: object({ id, startUrl: id, lazy: bool }),
  Route: object({ name: id, parameters: map(data) }),
  WebsiteRoute: object({ id, pattern: id, screen: id, query: optional(list(id)), context: optional(id),
    website: optional(bool), onError: optional(choice('applet', 'website')) }),
  Applet: object({ appletId: id, revision: decimal, target: choice(...targets), entry: id,
    origins: list(id), contexts: list(ref('Context')), capabilities: list(id), pageModule: optional(id),
    routes: list(id), websiteRoutes: optional(list(ref('WebsiteRoute'))), feeds: map(data), commands: map(data), services: list(id),
    classification: policy, launch: optional(ref('Launch')) }),
  Open: object({ contracts: list(index), appletId: id, route: optional(ref('Route')), lifetime: id, features: list(id) }),
  Ready: object({ session: id, capabilities: list(id), contexts: list(id), route: ref('Route'),
    limits: map(index), clockMs: decimal }),
  Fault: object({ code: choice(...failures), recovery: choice('retry', 'reconcile', 'login', 'website', 'none'),
    currentRevision: optional(decimal) }),
  Revision: object({ revision: decimal }),
  Subscription: object(subscription),
  Observe: object({ query: ref('Query'), range: ref('Bounds') }),
  VisibleRange: object({ ...subscription, range: ref('Bounds') }),
  DeliveryAck: object({ ...subscription, sequence: decimal, revision: decimal }),
  Feed: object({ ...subscription, ...scope, kind: choice('status', 'snapshot', 'patch'), sequence: decimal,
    revision: decimal, baseRevision: optional(decimal), ageMs: decimal, cached: optional(bool), complete: bool, truncated: bool,
    start: optional(index), total: optional(index), offset: optional(index),
    orderedIds: list(id), upserts: map(data), removals: list(id), continuation: optional(id) }),
  Perform: object({ ...scope, ...attempt, command: id, target: id, arguments: map(data),
    actionClass: choice('toggle', 'once', 'local'), desired: optional(data), beforeRevision: decimal }),
  Attempt: object(attempt),
  Lookup: object({ submissionId: id }),
  Receipt: object({ ...attempt, status: actionStatus, fault: optional(ref('Fault')) }),
  LookupResult: object({ receipt: nullable(ref('Receipt')) }),
  Navigate: object({ mode: navigation, destination: optional(ref('Route')), context: optional(id) }),
  Website: object({ ...context, purpose: id }),
  Handled: object({ handled: bool }),
  Service: object({ service: id, operation: id, arguments: data }),
  Value: object({ value: data }),
  Storage: object({ collection: id, key: id }),
  Write: object({ collection: id, key: id, value: data, expectedRevision: nullable(decimal) }),
  Stored: object({ revision: nullable(decimal), value: optional(data) }),
  File: object({ handle, expiresMs: decimal }),
  FileRequest: object({ handle }),
  FilePicker: object({ types: list(id), multiple: bool }),
  FileList: object({ files: list(ref('File')) }),
  Media: object({ resource: id, width: index, height: index, priority: choice('visible', 'nearby', 'background') }),
  Permission: object({ capability: id }),
  Notification: object({ title: text, body: text, route: optional(ref('Route')) }),
  Share: object({ text, files: list(handle) }),
  Haptic: object({ pattern: id }),
  Appearance: object({ theme: id }),
  External: object({ url: text }),
  Diagnostic: object({ category: id, elapsedMs: index }),
  Lifecycle: object({ state: choice('active', 'hidden', 'suspended', 'closed') }),
  Owner: object({ ownerEpoch: decimal, verified: bool }),
  Empty: object({}),
};
export const operations = {
  open: ['Open', 'Ready'], observe: ['Observe', 'Subscription'],
  setVisibleRange: ['VisibleRange', 'Empty'], refresh: ['Subscription', 'Revision'],
  acknowledge: ['DeliveryAck', 'Empty'], unsubscribe: ['Subscription', 'Empty'],
  perform: ['Perform', 'Receipt'], cancel: ['Attempt', 'Receipt'], lookup: ['Lookup', 'LookupResult'],
  navigate: ['Navigate', 'Route'], back: ['Empty', 'Handled'], showWebsite: ['Website', 'Handled'],
  service: ['Service', 'Value', 'services'], storageGet: ['Storage', 'Stored', 'storage'],
  storagePut: ['Write', 'Revision', 'storage'], pickFiles: ['FilePicker', 'FileList', 'files'],
  releaseFile: ['FileRequest', 'Empty', 'files'], media: ['Media', 'File', 'media'],
  permission: ['Permission', 'Handled', 'permissions'], notify: ['Notification', 'Handled', 'notifications'],
  share: ['Share', 'Handled', 'share'], haptic: ['Haptic', 'Empty', 'haptics'],
  appearance: ['Appearance', 'Empty', 'appearance'], openExternal: ['External', 'Handled', 'external'],
  diagnostic: ['Diagnostic', 'Empty', 'diagnostics'], close: ['Empty', 'Empty'],
};
export const events = { lifecycle: 'Lifecycle', account: 'Owner', feed: 'Feed', action: 'Receipt',
  route: 'Route', status: 'Fault' };
const common = { contract: { const: contract }, id };
const session = { ...common, session: id };
const tag = (kind, operation) => ({ kind: { const: kind }, operation: { const: operation } });
export const frames = [
  ...Object.entries(operations).flatMap(([op, [request, reply]]) => [
    object({ ...tag('request', op), ...(op === 'open' ? common : session), timeoutMs: timeout, body: ref(request) }),
    object({ ...tag('reply', op), ...(op === 'open' ? common : session), body: ref(reply) }),
    object({ ...tag('error', op), ...(op === 'open' ? common : session), body: ref('Fault') }),
  ]),
  ...Object.entries(events).map(([event, body]) =>
    object({ ...tag('event', event), ...session, stream: id, lifetime: id, body: ref(body) })),
];

export const compat = {
  "manifestSchema": 7,
  "bundleFormat": 4,
  "protocol": 4,
  "adapterApi": 2,
  "sessionState": 2,
  "importEnvelope": 2,
  "credentialEnvelope": 1,
  "cookieEnvelope": 1,
  "packagesIndex": 2
};
export const documentErrors = {
  "RETIRED": "contextReplaced",
  "CONFLICT": "conflict",
  "NOT_FOUND": "missingTarget",
  "DOCUMENT_TOO_LARGE": "invalidInput",
  "STORAGE_FAILURE": "serviceFailure",
  "ORIGIN_NOT_DECLARED": "permissionDenied",
  "MESSAGE_TOO_LARGE": "invalidInput",
  "PAGE_TOO_LARGE": "invalidInput",
  "PATCH_TOO_LARGE": "invalidInput",
  "DEADLINE": "deadline",
  "INVALID_STEPS": "invalidInput",
  "SERVICE_UNREACHABLE": "unavailable",
  "SERVICE_FAILURE": "serviceFailure",
  "AUTHENTICATION_FAILED": "permissionDenied",
  "CERTIFICATE_FAILED": "permissionDenied",
  "CONFIGURATION_REQUIRED": "unavailable",
  "NOT_READY": "unavailable",
  "UNKNOWN_METHOD": "incompatible",
  "INVALID_ARGUMENT": "invalidInput",
  "QUOTA_EXCEEDED": "overload",
  "PROTOCOL_MISMATCH": "incompatible",
  "APPLET_INCOMPATIBLE": "incompatible",
  "ENVELOPE_INVALID": "invalidInput",
  "CONTEXT_REPLACED": "contextReplaced",
  "TARGET_NOT_FOUND": "missingTarget",
  "PRECONDITION_FAILED": "outOfSync",
  "ASYNC_READ": "invalidInput",
  "AUTH_REQUIRED": "permissionDenied",
  "REJECTED": "permissionDenied",
  "NOT_ACTIONABLE": "missingTarget",
  "AMBIGUOUS_TARGET": "missingTarget",
  "PROTECTED_FIELD": "permissionDenied",
  "INPUT_UNAVAILABLE": "unavailable",
  "UNKNOWN_OPERATION": "incompatible",
  "USER_ACTION_REQUIRED": "permissionDenied",
  "FILE_UNAVAILABLE": "unavailable",
  "RATE_LIMITED": "overload"
};
