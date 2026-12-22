# Local installation

**DIST-01** Use Node 24.15.0 and the project's matching local SDK and CLI. Set MOKSHA_HOME to the SDK workspace when resolving local builds. Run `moksha doctor` there. Obtain rebuilt local artifacts if stale. Keep installed versions aligned with kit.json. Use an empty destination for generation. Retain the local tarballs and Gradle repository required for builds. Publishing is a separate decision.

For Kotlin, Java, Flutter and React Native, keep the generated Gradle runtime flavors. Use `implementation` for diagnostics, `standaloneRuntimeOnly` for provider-embedded and `liteRuntimeOnly` for provider-shared at the SDK version. Each APK must contain exactly one provider. Keep screens and toolkit bindings independent of the choice. When upgrading compare the app Gradle file, manifests and SDK dependencies with a fresh scaffold, preserving the existing application ID and version.

Run `moksha applet build . --json` for normal Standalone development. For experimental Lite work select `--runtime shared`. Use `--runtime all` for distribution checks. Release builds require both variants and the public runtime certificate SHA-256 digest in MOKSHA_RUNTIME_RELEASE_SHA256. Never substitute a Dev digest for release. Check each entry in `artifacts` against the APK manifest. Standalone Dev ends in .dev and runs independently. Lite Dev ends in .lite.dev, needs Moksha Dev and requests approval. They have separate storage, drafts and login. Install on the assigned serial only.

Give both variants the same app name. Set it once as `android:label` in the main manifest. Put the applet's art in `res/drawable/launcher_background` and `res/drawable/launcher_foreground`, and keep the important part inside the middle 66 of 108 dp. `res/mipmap-anydpi/ic_launcher.xml` combines them. In the `lite` source set the file with the same name adds `@drawable/moksha_badge` from the SDK, so people can see that the applet needs Moksha. Keep the bottom right of the foreground free of small details. Standalone never carries the badge.

Rebuild through the CLI after page or manifest edits to regenerate bindings, assets and trust policy. Direct Gradle builds may use stale inputs. Refresh vendored SDK code from a fresh scaffold after changing SDKs.

Apply [device safety](safety.md) before each operation. Never change a signing key or erase an existing installation to resolve a conflict.

For an embedded app with a Go service follow [the Android asset contract](../servelets/service.md). Rebuild the service before packaging and verify a write and read across session restart.
