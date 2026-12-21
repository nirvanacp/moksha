import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateProvider } from '../tools/applet/provider.mjs';

const provider = 'computer.nirvana.moksha.runtime.EmbeddedProvider';
test('standalone accepts one packaged provider and ignores comments', () => {
  validateProvider('# descriptor\r\n ' + provider + ' # registration\n');
});
test('reject missing, unexpected and ambiguous providers before installation', () => {
  for (const contents of ['', '# none', 'other.Provider', provider + '\nother.Provider', provider + '\n' + provider])
    assert.throws(() => validateProvider(contents), /exactly one embedded/);
});
