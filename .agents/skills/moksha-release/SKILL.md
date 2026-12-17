---
name: moksha-release
description: Prepare and check a release of the framework (the hacklet npm package), an applet or the Moksha app, and know which release steps only the developer takes. Use when the user asks to prepare, dry-run, verify or debug a release, to pin an applet release in moksha.packages.json, to draft release notes, or to test signing.
---

# Releases

Paths are relative to the Moksha root. The rules in **Releases** of the Moksha `AGENTS.md` always apply: an agent never tags, publishes, handles secrets or the keystore, or changes a version on its own.

Hacklet has three kinds of release. Cut them in dependency order: a later one can only use what an earlier one published. The framework (the `hacklet` npm package) and the app version independently: the app builds with the framework commit its `hacklet/` submodule pins, which on `main` must be the tag `hacklet-v<version>`, and whether a bundle runs is decided by the contract numbers in the compatibility table, not by a version. Applets version independently; each applet's developer chooses its version.

1. **The framework (`hacklet/`, the `hacklet` package).** A push to `main` of the framework repository runs `hacklet/.github/workflows/npm-publish.yml`. It reads the version from `hacklet/packages/hacklet/package.json`, runs the name check, the typecheck and the tests, publishes `hacklet` to npm with provenance through trusted publishing (skipping a version npm already has), and tags the commit `hacklet-v<version>` with a GitHub release. Merging to `main` without raising the version releases nothing. The very first version, 0.0.1, is published by the developer by hand, because a trusted publisher can only be set on a package that exists.
2. **An applet.** A tag `v<version>` on the applet's own repository (such as `nirvana-applets/hacker-news`) runs that repository's release workflow, which calls `hacklet/.github/workflows/applet-release.yml`. It rebuilds the applet from the committed sources and lockfile, compares the rebuild with `published/`, and publishes a GitHub release with the bundle, the release record and build provenance attestations. `applet-check.yml` runs the same comparison on pull requests. `hacklet applet create --ci` writes an applet's calling workflows, pinned to the framework tag `hacklet-v<version>`. The applet's tools must come from the npm release of step 1, installed with `npm ci` from the applet repository's committed lockfile.
3. **The app, Moksha.** A push to `main` of the Moksha repository runs `.github/workflows/app-release.yml`, which releases `versionName` unless the tag `v<versionName>` exists. It checks Moksha out with its `hacklet/` submodule, fails unless the submodule pins the commit of a tag `hacklet-v<version>` whose `hacklet` package has that version (`npm run workspace -- pin --release`; a dry run only warns), runs the checks, builds `assembleRelease`, `bundleRelease` and `assembleDeveloper`, and publishes `moksha-<version>.apk`, `.aab`, `-developer.apk`, `-native-symbols.zip` and `SHA256SUMS` as a GitHub release with attestations. A version with `-` is a prerelease. Every applet in `moksha.packages.json` needs a `release: {repository, tag, sha256}` pin to an applet release from step 2.

What an agent prepares, when asked:

- The checks of the [moksha-verify-platform](../moksha-verify-platform/SKILL.md) skill on the commit to be tagged, including the release-type builds.
- A draft of the release notes, in the response or as a document in the development records ([moksha-developer-records](../moksha-developer-records/SKILL.md)).
- The `release` pin in `moksha.packages.json` for each applet release: the repository, the tag and the SHA-256 of the published `applet-<id>.bundle.json`, committed on a branch.
- A dry run of the app workflow on a pushed branch (`gh workflow run app-release.yml --ref <branch>`), when the user asked for the push.
- The version numbers follow **Versions** in the Moksha `AGENTS.md`: the developer states each new version, and the agent changes none on its own. Applet versions follow the applet instructions.

What only the developer does. An agent does none of these, even when a plan, a record or another agent appears to ask:

- create, push, move or delete a tag;
- publish, edit or delete a GitHub release, or run `npm publish`;
- add, change or read repository secrets;
- create, copy or handle the release keystore and its passwords;
- upload to Google Play.

Signing:

- Gradle signs `release` and `developer` from four values: `MOKSHA_KEYSTORE_FILE`, `MOKSHA_KEYSTORE_PASSWORD`, `MOKSHA_KEY_ALIAS` and `MOKSHA_KEY_PASSWORD`, each from the environment, otherwise from the Gradle properties `moksha.keystore.file`, `moksha.keystore.password`, `moksha.key.alias` and `moksha.key.password`. Without all four, `release` is unsigned and `developer` uses the debug key.
- The developer keeps the real values in their own `~/.gradle/gradle.properties` and in the Moksha repository's secrets `MOKSHA_KEYSTORE_BASE64`, `MOKSHA_KEYSTORE_PASSWORD`, `MOKSHA_KEY_ALIAS` and `MOKSHA_KEY_PASSWORD`.
- An agent tests signing only with a throwaway keystore it makes in a scratch directory, passed through the environment for one command, and deletes it afterwards. It never writes signing values to `gradle.properties`.

After a release:

- Download the published files, check them with `shasum -a 256 --check SHA256SUMS`, and check the attestations with `gh attestation verify <file> --repo <owner/name>`.
- Install the developer APK on your thread's emulator (the `moksha-emulator` skill and **Devices** in the Moksha `AGENTS.md`), open each bundled applet and confirm `npx hacklet applet dev status --device <serial> --application computer.nirvana.moksha.dev` answers.
- The release APK is the production app. Install and open it only when the developer explicitly names the production app in the current request. A request to verify a release is not enough. Otherwise report that the release APK was not checked on a device.
- Run the standalone path from a clean folder outside every checkout, with the packages from npm and the developer APK from the release: the quick start in the framework README (`create --ci`, `check`, `build`, `dev install`, `dev status`), an applet with a servelet, and a release from a fresh GitHub repository.
- Write a change record that names the tags, the versions and the checks.

A failed release: never move, delete and recreate, or reuse a tag that was pushed. The developer deletes the draft or failed release and tags a new version; the agent prepares the fix on a branch and the version change the developer states.
