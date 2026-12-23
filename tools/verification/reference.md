# Repeat the old Android reference

The baseline suite and the historical tools/verification/bench.mjs driver require the frozen hosted APK. Neither can launch native applets.

Use a disposable thread-owned emulator with an empty Dev slot. Keep a separate Git
worktree of Moksha at `75fe925acf6a69afb4f452b152083a07720072bd` with its pinned
framework `489326a7cac14058a8b299c60338b2aaeb319efa`. Use its setup instructions
to build the developer variant. Set MOKSHA_REFERENCE_APK_SHA256 to the original
recorded digest and MOKSHA_REFERENCE_APK to the retained copy outside Gradle outputs.
Never calculate the expected digest from the file under test. Set REFERENCE_SDK to the absolute SDK package directory in that frozen checkout and
ANDROID_SERIAL to the assigned emulator. Run these commands in the candidate checkout.
Check the developer APK metadata and the recorded artifact hash before installation.
Do not install over any existing app. The hash comparison below checks the installed
APK again before the driver stops its process.

```sh
set -eu
: "${REFERENCE_SDK:?}" "${ANDROID_HOME:?}" "${ANDROID_SERIAL:?}"
dev=computer.nirvana.moksha.dev
apk="${MOKSHA_REFERENCE_APK:?}"
export MOKSHA_REFERENCE_APK_SHA256="${MOKSHA_REFERENCE_APK_SHA256:?}"
test "$(shasum -a 256 "$apk" | cut -d ' ' -f1)" = "$MOKSHA_REFERENCE_APK_SHA256"
test "$("$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer" manifest application-id "$apk")" = "$dev"
"$ANDROID_HOME/platform-tools/adb" -s "$ANDROID_SERIAL" install "$apk"
sdk="$REFERENCE_SDK"
mkdir -p target
stage="$(mktemp -d target/reference.XXXXXX)"
cp -R tools/verification/reference/. "$stage/"
npm install --prefix "$stage" --ignore-scripts --no-save --no-package-lock "$sdk"
node "$sdk/tools/cli.mjs" applet build "$stage"
node "$sdk/tools/cli.mjs" applet dev install "$stage" --device "$ANDROID_SERIAL" --application "$dev"
npm run verify:android -- --suite baseline --device "$ANDROID_SERIAL" --application "$dev"
```

Discard onboarding and setup runs. Repeat the last command for each cold process.
The test uses the exported manager Activity and its launcher tile. It reads the
public example page title, creates 5,000 detached DOM rows on the emulator, waits
500 ms, then sends 50 pages through the old watch. A real tap issues an inspect
command against the page module. No form is sent to the site. The device needs a
network connection. A changed page title fails the run.

The Android elapsed clock measures cold manager launch to accessible rows, the
subset after selecting the tile, and touch dispatch through visible confirmation.
These include polling and input overhead. They cannot measure the first changed
frame. Use the separate frame measurements for that. Remove only the disposable
Dev install after the run. The probe APK and instrumentation are Gradle-managed.

## Compare equal work

Set `MOKSHA_MEASURE_WORK=1` for the reference and candidate runs. In the
reference procedure run `node tools/verification/measure.mjs "$stage"` after
copying the sources into the staging directory and before building them. Use
an empty Dev slot for each installation and remove the disposable reference
install before the candidate run. The candidate suite instruments its own
temporary sources when that variable is set. Leave it unset for the ordinary
viewport smoke check.

Both measurement builds create 5,000 buttons with the reference search field,
read the same 50 pages and inspect the first record. The runner rejects a
different extracted row count, page count, serialized numeric value size or
button count. The two fixtures use memory-only feeds and start on a fresh
install. Neither restores a launch snapshot. Test encrypted launch cache work
separately with the cache suite.

- Extraction measures reading an already created detached list. It excludes
  fixture creation and the fixed 500 ms wait.
- Delivery uses the emulator wall clock just before publication and at the
  renderer callback. It includes page packing and bridge scheduling. Discard
  runs with clock adjustments. Value bytes exclude envelopes and metadata.
- Rendering measures synchronous list construction and replacement with
  performance.now(). It excludes subsequent layout, drawing and presentation.
- The driver reads these numbers after confirmation. Alternate build order
  and report variation. Use frame traces for a release decision.

## Compare public cache work

For a separate run set both `MOKSHA_MEASURE_WORK=1` and
`MOKSHA_MEASURE_CACHE=1` before staging the reference and keep them set
through the baseline suite. Start with an empty Dev slot. Use one run per
fresh install. The extra feed changes scheduling, so exclude these samples
from the equal-work delivery comparison.

The probe checks a nonempty persisted file and all 32 generated public titles
after stopping and reopening the reference process. Reference replay spans
subscription through the stale callback and includes bridge scheduling.
The same probe writes those 32 titles with the new Android launch cache,
closes and reopens the database, then compares every title. Timings include
fresh key creation on write and authenticated decryption on read. The probe
process stays alive. The two intervals have different endpoints and cannot
establish a user-visible speedup. Keep the cache suite for expiry, account
changes and corruption.
