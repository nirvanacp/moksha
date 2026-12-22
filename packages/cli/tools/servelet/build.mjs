import { createHash } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { SERVELET_ABI } from '@moksha/contracts';
import { goLibrary, readServelet, toolError } from './locate.mjs';

const LIBRARY_MODULE = 'github.com/nirvanacp/moksha/sdk/servelet/go';
const HOST_IMPORTS = ['sql', 'sql_reply', 'log'];
const EXPORTS = ['_initialize', 'let_alloc', 'let_handle', 'memory'];
const MIN_GO = [1, 24];

function go(args, directory, environment) {
  const result = spawnSync('go', args, { cwd: directory, env: { ...process.env, ...environment }, encoding: 'utf8' });
  if (result.error?.code === 'ENOENT') throw toolError('GO_NOT_FOUND', 'go was not found. Install Go 1.24 or later from https://go.dev/dl/.');
  if (result.error || result.status !== 0) {
    throw toolError('GO_FAILED', `go ${args.join(' ')} failed:\n${(result.stderr || result.stdout || result.error?.message || '').trim()}`);
  }
  return result.stdout.trim();
}

function requireGoVersion(directory) {
  const version = go(['env', 'GOVERSION'], directory, {});
  const match = /^go(\d+)\.(\d+)/.exec(version);
  if (!match || Number(match[1]) < MIN_GO[0] || (Number(match[1]) === MIN_GO[0] && Number(match[2]) < MIN_GO[1])) {
    throw toolError('GO_TOO_OLD', `${version} cannot build servelets; install Go ${MIN_GO.join('.')} or later`);
  }
  return version;
}

/** The modules `go.mod` requires, other than the Hacklet library, which the workspace supplies. */
async function requirements(directory) {
  const text = await readFile(path.join(directory, 'go.mod'), 'utf8');
  const modules = [];
  for (const [, block, single] of text.matchAll(/^require\s*(?:\(([^)]*)\)|(\S+\s+\S+))/gm)) {
    for (const line of (block ?? single).split('\n')) {
      const name = line.replace(/\/\/.*/, '').trim().split(/\s+/)[0];
      if (name) modules.push(name);
    }
  }
  if (modules.includes(LIBRARY_MODULE)) {
    throw toolError('INVALID_SERVELET', `go.mod must not require ${LIBRARY_MODULE}; moksha servelet build supplies it`);
  }
  return modules;
}

// Read just the section sizes and counts needed by the Android compiler budget.
// WebAssembly.Module still validates types, instruction streams and the full encoding.
export function checkCompilationLimits(bytes) {
  const invalid = message => { throw toolError('INVALID_MODULE', message); };
  if (bytes.length > 32 * 1024 * 1024) invalid('Servelet exceeds 32 MiB');
  let offset = 8;
  function u32(end) {
    let value = 0;
    for (let shift = 0; shift <= 28; shift += 7) {
      if (offset >= end) invalid('Truncated module length');
      const byte = bytes[offset++];
      if (shift === 28 && byte > 15) invalid('Invalid module length');
      value += (byte & 127) * 2 ** shift;
      if (byte < 128) return value;
    }
  }
  while (offset < bytes.length) {
    const section = bytes[offset++];
    const size = u32(bytes.length);
    const end = offset + size;
    if (end > bytes.length) invalid('Truncated module section');
    if (section === 3 && u32(end) > 50_000) invalid('Too many defined functions');
    if (section === 11 && u32(end) > 250_000) invalid('Too many data segments');
    if (section === 10) {
      const count = u32(end);
      if (end - offset > 16 * 1024 * 1024) invalid('Code section exceeds 16 MiB');
      if (count > 50_000) invalid('Too many function bodies');
      for (let i = 0; i < count; i++) {
        const length = u32(end);
        if (length > 1024 * 1024) invalid('Function body exceeds 1 MiB');
        if (offset + length > end) invalid('Truncated function body');
        offset += length;
      }
    }
    offset = end;
  }
}

/** Checks that the module is a servelet reactor: its imports are WASI or `let`, its exports are ABI 1. */
export function inspectModule(bytes) {
  checkCompilationLimits(bytes);
  let module;
  try { module = new WebAssembly.Module(bytes); }
  catch (error) { throw toolError('INVALID_MODULE', `Not a WebAssembly module: ${error.message}`); }
  for (const entry of WebAssembly.Module.imports(module)) {
    const known = entry.module === 'wasi_snapshot_preview1' || (entry.module === 'let' && HOST_IMPORTS.includes(entry.name));
    if (!known || entry.kind !== 'function') throw toolError('INVALID_MODULE', `The module imports ${entry.module}.${entry.name}, which the host does not provide`);
  }
  const exports = WebAssembly.Module.exports(module).map(entry => entry.name);
  const missing = EXPORTS.filter(name => !exports.includes(name));
  if (missing.length) throw toolError('INVALID_MODULE', `The module does not export ${missing.join(', ')}; call servelet.Serve and build with moksha servelet build`);
  return module;
}

/**
 * Builds a servelet to `<directory>/dist/servelet.wasm`. The workspace file `dist/go.work` adds the
 * Hacklet Go library, so the servelet's `go.mod` names only its own requirements.
 */
export async function buildServelet(target, output) {
  const directory = path.resolve(target);
  const declaration = await readServelet(directory);
  const goVersion = requireGoVersion(directory);
  const modules = await requirements(directory);
  const out = output ?? path.join(directory, 'dist');
  await mkdir(out, { recursive: true });
  const work = path.join(out, 'go.work');
  await writeFile(work, `go ${MIN_GO.join('.')}\n\nuse (\n\t${JSON.stringify(directory)}\n\t${JSON.stringify(goLibrary())}\n)\n`);
  const environment = { GOWORK: work, GOOS: 'wasip1', GOARCH: 'wasm', CGO_ENABLED: '0', GOFLAGS: '' };
  if (modules.length) go(['mod', 'download', ...modules], directory, environment);
  go(['vet', '.'], directory, environment);
  const wasm = path.join(out, 'servelet.wasm');
  go(['build', '-buildmode=c-shared', '-trimpath', '-buildvcs=false', '-ldflags=-s -w', '-o', wasm, '.'], directory, environment);
  const bytes = await readFile(wasm);
  inspectModule(bytes);
  return {
    serveletId: declaration.id, declaration, goVersion, wasm, abi: SERVELET_ABI,
    bytes: bytes.length, sha256: createHash('sha256').update(bytes).digest('hex'),
  };
}
