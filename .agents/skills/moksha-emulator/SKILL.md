---
name: moksha-emulator
description: Get an Android emulator for this thread, find its adb serial, install Moksha and applets on it, and run the 3-day cleanup of the Moksha verification AVDs. Use before any task that installs on, drives, reads from or forwards ports to an Android device, and when every emulator is in use.
---

# Emulators

The rules in **Devices** of the Moksha `AGENTS.md` always apply: one emulator per thread, never another thread's emulator, a serial on every command, and the physical phone only when the user asks in the current task. This skill is the procedure.

## 1. Run the cleanup when it is due

Each emulator takes several gigabytes, so the verification AVDs expire on a 3-day cycle: every 3 days the two most recently used ones stay and the rest are deleted. The cycle covers only `Moksha_Verify_API_37_<n>` and the AVDs made before the app was renamed, `Hacklet_Verify_API_37` and `Hacklet_Verify_API_37_<n>`; never delete any other AVD, such as `Medium_Phone`.

1. Check the marker file `~/.android/avd/.moksha-avd-cleanup`. When it exists and is less than 3 days old (`find ~/.android/avd/.moksha-avd-cleanup -mtime -3` prints it), skip the cleanup.
2. Otherwise rank those AVDs by last use, newest first: `find ~/.android/avd -maxdepth 2 -name userdata-qemu.img.qcow2 \( -path "*/Moksha_Verify_API_37*" -o -path "*/Hacklet_Verify_API_37*" \) -exec ls -t {} +`. The emulator writes this file while it runs; an AVD that has never booted has none and counts as the oldest.
3. Keep the first two. Delete each other one with `"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" delete avd -n <name>`, unless it is booted: an AVD that `adb -s <serial> emu avd name` reports for a serial in `adb devices` belongs to a running thread and stays until the next cycle.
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

## 3. Find the serial and use it everywhere

Find your emulator's adb serial, such as `emulator-5556`, from `adb devices` and `adb -s <serial> emu avd name`. `adb` lives at `$ANDROID_HOME/platform-tools/adb` and may not be on `PATH`. Pass the serial to every device command:

| Command | With the serial |
| --- | --- |
| adb | `adb -s <serial> ...` |
| Applet tools | `hacklet applet ... --device <serial>`, with `--application computer.nirvana.moksha.dev` for the developer build |
| Gradle install | `ANDROID_SERIAL=<serial> android/gradlew -p android :app:installDebug` (without it Gradle installs on every connected device) |
| Secret entry | `enter-secret.mjs --device <serial>`, where a test accounts skill provides it |

## 4. Install what the task needs

A new emulator starts empty. On your own emulator, install the Moksha debug build and the applets the task needs without asking. Leave sign-in to the user. Prefer an in-place upgrade and use an empty disposable emulator for clean-install checks. Never copy sessions or data from another thread's emulator.

Ask first, with the question prompt tool, before a step that erases data, as **Installs and removals** in the Moksha `AGENTS.md` says: an uninstall or data clear of something that was on the device before the task, or a build signed with a different key over an installed one. An upgrade keeps an app's data and signed-in sessions only when the APK has the same application id and signing key; a debug-signed build over a release-signed one needs an uninstall, which loses them.

Applet backends run on the computer with ports reserved per applet, so one backend serves every emulator. Start one only when the user asks, and never stop, restart or reconfigure one another thread may be using.

## 5. Finish

- Remove applets and apps you installed only for a check, such as sample or scratch applets, unless the developer chose to keep them. Name what was removed in the response.
- Record the AVD name and serial in workspace references and handoffs.
- Close the emulator with `device_close` unless the user is still using it or asked to keep it open, so another thread can use it.
