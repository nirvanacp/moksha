import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdirSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { checkProvider } from '../../cli/moksha/src/applet/provider.mjs';

export const sha = data => createHash('sha256').update(data).digest('hex');
export const json = file => JSON.parse(readFileSync(file, 'utf8'));
export const capture = (cmd, args, cwd) => execFileSync(cmd, args, {
  cwd, encoding: 'utf8', maxBuffer: 8 * 1024 * 1024,
}).trim();

export function inspect(file, expectedId, signed) {
  const info = capture('aapt', ['dump', 'badging', file]);
  const match = info.match(/^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'/m);
  if (!match || match[1] !== expectedId || /^application-debuggable/m.test(info))
    throw Error('Unexpected or debuggable package for ' + expectedId);
  const result = { id: match[1], code: Number(match[2]), version: match[3] };
  if (signed) {
    const certs = capture('apksigner', ['verify', '--print-certs', file]);
    const signers = [...certs.matchAll(/^Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})$/gm)];
    if (signers.length !== 1) throw Error('Expected one verified signer for ' + expectedId);
    result.signer = signers[0][1];
  }
  return result;
}

// The caller supplies a signer. Staging and verification never need access to Keychain.
export function archive(parent, sources, artifacts, sign) {
  mkdirSync(parent, { recursive: true, mode: 0o700 });
  const stage = mkdtempSync(join(parent, '.staging-'));
  const files = [];
  try {
    for (const artifact of artifacts) {
      const { input, label, id, signer, version, code, provider, policy } = artifact;
      const aligned = join(stage, 'aligned.apk');
      const name = label + '-' + version + '-' + code + '.apk';
      const output = join(stage, name);
      if (sha(readFileSync(input)) !== artifact.digest) throw Error('Build changed before signing');
      capture('zipalign', ['-P', '16', '-f', '4', input, aligned]);
      sign(artifact, aligned, output);
      rmSync(aligned);
      capture('zipalign', ['-c', '-P', '16', '4', output]);
      const actual = inspect(output, id, true);
      if (actual.signer !== signer || actual.code !== code || actual.version !== version)
        throw Error('Unexpected version or signing certificate for ' + label);
      if (provider) checkProvider(output, provider, policy);
      files.push({ name, id, version, code, sha256: sha(readFileSync(output)) });
    }
    const created = new Date().toISOString();
    const manifest = JSON.stringify({ created, sources, files }, null, 2) + '\n';
    writeFileSync(join(stage, 'manifest.json'), manifest);
    const sums = [...files, { name: 'manifest.json', sha256: sha(manifest) }];
    writeFileSync(join(stage, 'SHA256SUMS'), sums.map(f => f.sha256 + '  ' + f.name + '\n').join(''));
    capture('shasum', ['-a', '256', '-c', 'SHA256SUMS'], stage);
    const dest = join(parent, created.replaceAll(':', '-') + '-' + sources.platform.slice(0, 8));
    renameSync(stage, dest);
    return dest;
  } finally {
    rmSync(stage, { recursive: true, force: true });
  }
}

// No passwords in command arguments, build environments, log messages or files.
export function signWithPasswords({ file, alias }, aligned, output, storePass, keyPass) {
  const input = Buffer.concat([storePass, Buffer.from('\n'), keyPass, Buffer.from('\n')]);
  try {
    execFileSync('apksigner', ['sign', '--v4-signing-enabled', 'false', '--ks', file,
      '--ks-key-alias', alias, '--ks-pass', 'stdin', '--key-pass', 'stdin',
      '--out', output, aligned], { input, stdio: ['pipe', 'ignore', 'ignore'] });
  } catch {
    throw Error('Signing failed. Check the selected keystore, alias and Keychain entries.');
  } finally {
    input.fill(0);
  }
}
