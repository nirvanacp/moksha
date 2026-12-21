const providers = ['embedded', 'shared'];

/** The caller supplies project support and build purpose, never infer either from the device. */
export function runtimeMatrix({ supported, purpose, runtime }) {
  if (!['development', 'integration', 'release'].includes(purpose))
    throw Error('Expected a development, integration or release build');
  if (!Array.isArray(supported) || !supported.length || supported.some(id => !providers.includes(id)) ||
      new Set(supported).size !== supported.length) throw Error('Invalid supported runtimes');
  const available = providers.filter(id => supported.includes(id));
  if (runtime !== undefined && runtime !== 'all' && !available.includes(runtime))
    throw Error('Unsupported runtime for this applet');
  if (purpose === 'integration' && runtime === undefined)
    throw Error('Explicitly select a runtime or all for integration');
  if (purpose === 'release') {
    if (runtime !== undefined && runtime !== 'all' && (available.length !== 1 || runtime !== available[0]))
      throw Error('Release verification must include all supported runtimes');
    return available;
  }
  if (runtime === 'all') return available;
  if (runtime === undefined) return [available[0]];
  return [runtime];
}

/** Run common checks once. Fail fast, and never overlap two installs on one emulator. */
export async function verifyRuntimes(selection, { common, verify }) {
  const modes = runtimeMatrix(selection);
  await common();
  for (const runtime of modes) await verify(runtime);
}
