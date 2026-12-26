import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';

// Only disposable emulator projects get this picker and the conformance entry point.
export function addVectors(base, target) {
  const dart = target === 'flutter';
  const main = dart ? 'src/main' : 'android/app/src/main';
  function replace(file, before, after) {
    const path = join(base, file);
    const source = readFileSync(path, 'utf8');
    if (!source.includes(before)) throw Error('Fixture entry point changed in ' + file);
    writeFileSync(path, source.replace(before, () => after));
  }
  const fixture = name => readFileSync(join(import.meta.dirname, name), 'utf8');
  replace('page.ts', "'public-demo'", "(doc.body.dataset.owner || sessionStorage.fixtureOwner || 'public-demo')");
  // The host prefetches one viewport on either side. Three rows make the last range distinct.
  replace('page.ts', '], { complete: true }', "{ key: 'third', value: { title: 'Third' } },\n        ], { complete: true }");
  replace(main + '/AndroidManifest.xml', '</application>', `
    <provider android:name="androidx.core.content.FileProvider" android:authorities="\${applicationId}.fixture"
        android:exported="false" android:grantUriPermissions="true">
      <meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/fixture_paths"/>
    </provider>
  </application>`);
  mkdirSync(join(base, main, 'res/xml'), { recursive: true });
  writeFileSync(join(base, main, 'res/xml/fixture_paths.xml'),
    '<paths><cache-path name="fixture" path="test-images/"/></paths>');
  replace(main + '/java/applet/MainActivity.kt', 'override val configurationHash',
    fixture('FixturePicker.kt') + '\n    override val configurationHash');
  if (dart) {
    replace('lib/main.dart', "import 'dart:async';",
      "import 'dart:async';\nimport 'dart:convert';\nimport 'package:flutter/services.dart';");
    replace('lib/main.dart', 'void main() => runApp(const MaterialApp(home: Reader()));', fixture('vectors.dart'));
  } else {
    replace('index.js', "AppRegistry.registerComponent('Reader', () => App);", fixture('vectors.js'));
  }
}
