import { test } from 'node:test';
import assert from 'node:assert/strict';
import { developerCertificate, checkGraph, validateProvider, validateProviderScope } from '../tools/applet/provider.mjs';

const provider = 'computer.nirvana.moksha.runtime.EmbeddedProvider';
test('standalone accepts one packaged provider and ignores comments', () => {
  validateProvider('# descriptor\r\n ' + provider + ' # registration\n');
});
test('reject missing, unexpected and ambiguous providers before installation', () => {
  for (const contents of ['', '# none', 'other.Provider', provider + '\nother.Provider', provider + '\n' + provider])
    assert.throws(() => validateProvider(contents), /exactly one embedded/);
});

test('literal provider dependencies stay off the compiler classpath', () => {
  const dependency = '"computer.nirvana.moksha:provider-embedded:0.8.0"';
  validateProviderScope('runtimeOnly(' + dependency + ') // api(' + dependency + ')');
  for (const scope of ['implementation', 'releaseImplementation', 'api', 'compileOnly'])
    assert.throws(() => validateProviderScope(scope + '(' + dependency + ')'), /runtimeOnly/);
});

test('each build must package only its selected runtime', () => {
  const shared = provider.replace('EmbeddedProvider', 'SharedProvider');
  validateProvider(shared, 'shared');
  assert.throws(() => validateProvider(shared, 'embedded'));
  assert.throws(() => validateProvider(provider, 'shared'));
  assert.throws(() => validateProvider(shared + '\n' + provider, 'shared'));
  assert.throws(() => validateProviderScope('add("liteImplementation", "computer.nirvana.moksha:provider-shared:0.8.0")'));
});

test('distribution verification checks the resolved provider for each classpath', () => {
  const embedded = 'computer.nirvana.moksha:provider-embedded:0.8.0';
  const shared = 'computer.nirvana.moksha:provider-shared:0.8.0';
  checkGraph(embedded, 'embedded', 'runtime');
  checkGraph(shared, 'shared', 'runtime');
  checkGraph('computer.nirvana.moksha:sdk-java:0.8.0', 'shared', 'compile');
  assert.throws(() => checkGraph(shared, 'shared', 'compile'));
  assert.throws(() => checkGraph(embedded + '\n' + shared, 'shared', 'runtime'));
  assert.throws(() => checkGraph(embedded + ' FAILED', 'embedded', 'runtime'));
});

test('the Dev service must have one certificate across Android signing schemes', () => {
  const line = ' certificate SHA-256 digest: ' + 'a'.repeat(64);
  assert.equal(developerCertificate('Signer #1' + line), 'a'.repeat(64));
  assert.equal(developerCertificate('V2 Signer:' + line + '\nV3 Signer:' + line), 'a'.repeat(64));
  assert.throws(() => developerCertificate(''));
  assert.throws(() => developerCertificate('Signer #1' + line + '\nSigner #2' + line.slice(0, -1) + 'b'));
});
