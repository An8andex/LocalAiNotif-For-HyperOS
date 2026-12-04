# LocalAiNotif For HyperOS · Fork Edition

This fork is based on upstream v2.3.0 and carries the personal `2.3.0-fix.1` build.

## Included changes

- Optional OpenAI-compatible summary backend, custom prompt, token and temperature settings, and no-thinking request options.
- Local MNN / system MiMo / third-party API engine selection with local model files retained when MNN is not selected.
- Fused XiaoAi / Nebula glow theme and a card-edge rim for group summaries and notification recaps.
- Real notification round-trip self-test with provider-owned, nonce-bound state.
- v2.3.0 system notification rendering alignment and stacking fixes.

## Build

The checked-in personal-test helper is `tools/personal-test/build-lite.sh`. It compiles the Java source, patches the official v2.3.0 binary manifest to versionCode 32 / versionName `2.3.0-fix.1`, preserves the official resources/native libraries/Xposed metadata, aligns, signs, and validates the APK.

Set `KS_PASS` in the environment and place the corresponding personal test keystore at `$HOME/.localai-personal-test/testkey.jks`, or override `KEYSTORE`, `KS_ALIAS`, `KS_PASS`, and `KS_KEY_PASS`. The keystore and passwords are not part of this source branch. Use API 36 `android.jar`, R8/D8 (verified with 8.9.35), apksigner, zipalign, and the verified upstream v2.3.0 APK referenced by the helper. Set `OFFICIAL_APK`, `ANDROID_JAR`, `D8_JAR`, and `APKSIGNER_JAR` to your own tool and input paths.

The prebuilt personal-test artifact is in `releases/LocalAiNotif-v2.3.0-fix.1.apk`.

## Verification boundary

Source compilation, unit/contract tests, APK alignment, signature verification, manifest round-trip decoding, and LSPosed metadata preservation were checked offline. Runtime behavior and the card rim geometry still require validation on a HyperOS device with the target SystemUI build.

This is an unofficial fork. The upstream author and project are not responsible for fork-specific changes.
