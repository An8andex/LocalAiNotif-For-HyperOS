# LocalAiNotif For HyperOS · Fork Edition

This fork is based on upstream `v2.3.6`. The current pre-release test build is `2.8.5-privacy-beta1` (`versionCode 73`), while the current stable release is `2.8.5` (`versionCode 72`). A matching `2.8.5-privacy-beta1-debug` build is provided for detailed diagnostics, maintained on the fork's `main` branch.

## Included changes

- Optional OpenAI-compatible summary backend, custom prompt, token and temperature settings, and no-thinking request options.
- Local MNN / system MiMo / third-party API engine selection with local model files retained when MNN is not selected.
- Fused XiaoAi / Nebula glow theme and a card-edge rim for group summaries and notification recaps.
- Real notification round-trip self-test with provider-owned, nonce-bound state.
- v2.3.0 system notification rendering alignment and stacking fixes.
- LSPosed hot reload support, on-device F1/MiMo classification fixes and lockscreen layout compatibility synced from upstream v2.3.5-pre.3.
- Original-language summaries, Japanese/Korean prompts, delivery fact checks and the five-language interface from upstream v2.3.5.
- v2.3.6 fixes: recover hidden priority rows after Control Center handoffs, skip redundant HyperMusicCover lock screen moon refreshes, and the English README.
- Third-party API entry and engine option in the restructured settings pages; the fused glow stays the only style.

## Build

The [personal test builder](tools/personal-test/build-lite.sh) compiles the fork's Java sources and patches the official v2.3.6 binary manifest to versionCode 73 and versionName `2.8.5-privacy-beta1`. Set `DEBUG_BUILD=1` to build `HyperDigest-v2.8.5-privacy-beta1-debug.apk` with versionName `2.8.5-privacy-beta1-debug`, expanded diagnostic buffers and `DiagnosticLog.d` verbose logs; both builds share the same package and signing key. It preserves the official resources, native libraries and Xposed metadata, then checks 16 KiB ZIP alignment for the native libraries.

Set `OFFICIAL_APK` (upstream v2.3.6 release), `ANDROID_JAR` (API 36), and `D8_JAR` (verified with R8/D8 8.9.35). The script generates `Messages.java` from `i18n/*.json` and `ModuleVersion.java` from `AndroidManifest.xml` before compiling. The script also requires JDK 17+, Python 3, and `zipalign`. Run `UNSIGNED_ONLY=1 bash tools/personal-test/build-lite.sh` to produce an unsigned build. To sign, set `APKSIGNER_JAR` and `KS_PASS` and run the same script without `UNSIGNED_ONLY=1`. The default test keystore is `$HOME/.localai-personal-test/testkey.jks`. Use `KEYSTORE` and `KS_ALIAS` to select your own test signing identity, and `KS_KEY_PASS` if the key has a separate password.

The build output defaults to `.personal-test-output/`; release notes live in `releases/`. Publishing is local: build and sign with this script, push a `<versionCode>-<versionName>` tag to GitHub, and upload the APK to the LSPosed mirror manually. The upstream automatic release workflow and Xposed sync helper were removed from this fork.

## Verification boundary

Source compilation, unit/contract tests, APK alignment, signature verification, manifest round-trip decoding, and LSPosed metadata preservation were checked offline. Runtime behavior and the card rim geometry still require validation on a HyperOS device with the target SystemUI build.

This is an unofficial fork. The upstream author and project are not responsible for fork-specific changes.
