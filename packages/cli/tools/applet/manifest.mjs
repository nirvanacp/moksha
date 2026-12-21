export function toolError(code, message) { return Object.assign(new Error(message), { code }); }
export function requireValue(condition, message) { if (!condition) throw toolError('INVALID_PACKAGE', message); }
