---
name: moksha-emulator
description: Get an Android emulator for this thread, find its adb serial, install the requested Dev app on it, and run the 3-day cleanup of the Moksha verification AVDs. Use before any task that installs on, drives, reads from or forwards ports to an Android device, and when every emulator is in use.
---

# Emulators

The rules in **Devices** of the Moksha `AGENTS.md` always apply: one emulator per thread, never another thread's emulator, a serial on every command, the physical phone only when the user asks in the current task, and Dev packages for all work, never the production app unless the developer explicitly names it. This skill is the procedure.

## Before the first change

Within authorized scope identify the assigned device, installed variants, version codes, intended changes and final inventory. Match the exact application ID from the default build. Do not inspect production without explicit permission. Ask separately for each phone operation and before any data loss under the root rules. Keep temporary checks identifiable. At completion compare the authorized inventory to the intended state, remove temporary installs within permissions and report retained apps and any outstanding cleanup.

## 1. Run the cleanup when it is due

Each emulator takes several gigabytes, so the verification AVDs expire on a 3-day cycle: every 3 days the two most recently used ones stay and the rest are deleted. The cycle covers only `Moksha_Verify_API_37_<n>`; never delete any other AVD, such as `Medium_Phone`.

1. Check the marker file `~/.android/avd/.moksha-avd-cleanup`. When it exists and is less than 3 days old (`find ~/.android/avd/.moksha-avd-cleanup -mtime -3` prints it), skip the cleanup.
2. Otherwise rank those AVDs by last use, newest first: `find ~/.android/avd -maxdepth 2 -name userdata-qemu.img.qcow2 -path "*/Moksha_Verify_API_37_*.avd/*" -exec ls -t {} +`. The emulator writes this file while it runs; an AVD that has never booted has none and counts as the oldest.
3. Exclude any name that does not match `^Moksha_Verify_API_37_[0-9]+$` exactly. Keep the first two. Delete each other one with `"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" delete avd -n <name>`, unless it is booted: an AVD that `adb -s <serial> emu avd name` reports for a serial in `adb devices` belongs to a running thread and stays until the next cycle.
4. `touch ~/.android/avd/.moksha-avd-cleanup` to start the next 3-day cycle, and name the deleted AVDs in the response.

A deleted AVD loses its installs and signed-in sessions.

## 2. Get an emulator

- If your thread already has one open (`open` in `device_list`), or your workspace reference names one, reuse it.
- Otherwise call `device_list`, pick an Android emulator with `booted: false` and `physical: false`, and open it with `device_open`.
- An emulator is in use when it is booted and not open in your own thread's Device panel. Treat it as another thread's, or the developer's, even when it looks idle.
- When every emulator is in use, create a new one instead of sharing: a new AVD named `Moksha_Verify_API_37_<n>`, using the next free `<n>` among the `Moksha_Verify_API_37_*` AVDs, with this system image and device profile:

  ```sh
  "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd -n Moksha_Verify_API_37_<n> -k "system-images;android-37.0;google_apis_playstore;arm64-v8a" -d medium_phone
  ```

  Then open it with `device_open`.
- When no emulator works, report device verification as blocked. Never fall back to the phone.

## 3. Name the device and the app in every command

Find your emulator's adb serial, such as `emulator-5556`, from `adb devices` and `adb -s <serial> emu avd name`. `adb` lives at `$ANDROID_HOME/platform-tools/adb` and may not be on `PATH`. Pass the serial to every device command, and the id of Moksha (Dev) to every command that names an app:

| Command | With the serial and Moksha (Dev) |
| --- | --- |
| adb | `adb -s <serial> ...` |
| Applet verification | `ANDROID_SERIAL=<serial> node tools/verification/android.mjs --device <serial> --application computer.nirvana.moksha.dev --suite embedded` with empty sample slots. |
| Gradle install | `ANDROID_SERIAL=<serial> android/gradlew -p android :app:installDeveloper` (without the serial Gradle installs on every connected device) |
| Gradle install, debug build | `ANDROID_SERIAL=<serial> android/gradlew -p android :app:installDebug -Pmoksha.applicationId=computer.nirvana.moksha.dev` |
| Open the app | `adb -s <serial> shell am start -n computer.nirvana.moksha.dev/computer.nirvana.moksha.MainActivity`. Name the activity: each app has several launcher entries, so opening by package alone can show Android's app chooser |
| Secret entry | `enter-secret.mjs --device <serial>`, where a test accounts skill provides it |

Use the developer variant for Moksha app checks. Never install the debug variant without overriding its production ID. Native applets install independently. The Dev application argument on applet device commands does not require installing Moksha. Confirm the APK ID and signer before any upgrade.

Java class names and the `debug.moksha.*` properties start the same way in both apps. Only the application id differs.

## 4. Install what the task needs

A new emulator starts empty. On your assigned emulator, install only the requested applet's default Dev APK. Install Moksha (Dev) only for a shell task or a platform suite that requires it. Neither needs a prompt on that emulator unless data is at risk. An emulator may already hold an app with the production id, such as an older debug build. Leave it alone. Leave sign-in to the user. Prefer an in-place upgrade and use an empty disposable emulator for clean-install checks. Never copy sessions or data from another thread's emulator.

Ask first, with the question prompt tool, before a step that erases data, as **Installs and removals** in the Moksha `AGENTS.md` says: an uninstall or data clear of something that was on the device before the task, or a build signed with a different key over an installed one. An upgrade keeps an app's data and signed-in sessions only when the APK has the same application id and signing key; a debug-signed build over a release-signed one needs an uninstall, which loses them.

Applet backends run on the computer with ports reserved per applet, so one backend serves every emulator. Start one only when the user asks, and never stop, restart or reconfigure one another thread may be using.

## 5. Finish

- Remove applets and apps you installed only for a check, such as sample or scratch applets, unless the developer chose to keep them. Name what was removed in the response.
- Record the AVD name and serial in workspace references and handoffs.
- Close the emulator with `device_close` unless the user is still using it or asked to keep it open, so another thread can use it.
