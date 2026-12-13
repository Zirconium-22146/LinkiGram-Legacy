# Lite Android 5 compatibility audit

Status: **blocked; no Android 5 support has been implemented**. The current Lite
APK requires API 24. Keep bypass login working while solving these blockers.

## Build and Python runtime

`build.gradle` uses Chaquopy 17.2.0 and Android Gradle Plugin (AGP) 9.5.2.
`buildSrc/build.gradle.kts` also compiles the custom build plugins against AGP
9.5.2. `TMessagesProj/build.gradle` and the standalone application set `minSdk 24`
and CMake `ANDROID_PLATFORM=android-24`.

Chaquopy 17.2 requires API 24. The latest documented API-21-compatible line is
15.0 (15.0.1), with tested AGP versions 7.0–8.5. An AGP downgrade is not just a
version-string change: custom build plugins use Android variant/artifact APIs and
internal resource tasks and must be ported and built together with the app.

Sources:

- https://chaquo.com/chaquopy/doc/current/versions.html
- https://chaquo.com/chaquopy/doc/current/android.html
- https://chaquo.com/chaquopy/doc/15.0/android.html

`TgWsBridge.java` starts Chaquopy and imports `flowseal_tg_ws.android` for the
working bypass. Removing Python without replacing this transport breaks the
required login path. Python 3.11 alone is not the blocker: Chaquopy 15 supports
it, but the current runtime distribution and native wheels must be replaced or
rebuilt for API 21. The checked-in ARM64 cryptography wheel targets API 24.

## Dependencies and native code

- `TMessagesProj_Modules/webrtc/build.gradle` declares API 23. Its Java and native
  implementation needs an API 21 audit; overriding the manifest is insufficient.
- AndroidX Core 1.16, Material 1.13, WebKit 1.14, CameraX 1.6, Room/SQLite,
  credentials and the Firebase stack need compatible dependency versions or
  feature-specific replacements. Recheck every resolved AAR's manifest and API
  usage; do not assume version downgrades are source-compatible.
- Media3 is an included build/submodule. Audit the pinned revision, not an
  unrelated Maven release, including decoder/session dependencies.
- Native CMake targets currently compile against API 24. Some prebuild scripts
  default to API 21, but that does not establish the provenance/API floor of all
  checked-in Rust, WebRTC, codec and widget archives. Check undefined symbols,
  Android API notes and runtime loading on both ARM ABIs.
- Java code needs lint/API checks with an API 21 minimum, then API 21/22 runtime
  startup, storage, permissions, TLS, notification, media and call checks.

## Implementation paths

1. Preserve Python bypass: port an independent Lite build configuration and custom
   plugins to a compatible AGP/Chaquopy combination, pin/rebuild API 21 wheels,
   then backport the Android/native/dependency API usage. Keep the main build's
   current toolchain isolated.
2. Replace the Lite Python transport with a feature-equivalent Java/native
   implementation. The repository contains older Java/native bypass code, but
   parity with the current Python flow has not been established. Verify login,
   reconnect, DC routing, secrets and the currently required bypass modes before
   using it, then remove Python/plugin dependencies from Lite and perform the
   remaining Android/native/dependency backport.

Neither path is completed by the current tab/size changes. Do not lower `minSdk`
or use `tools:overrideLibrary` to produce an installable but incompatible APK.

## Acceptance before claiming Android 5 support

- API-21/22-compatible merged manifest, resolved dependency graph and ELF symbols.
- Successful signed Lite APK built in Actions for ARMv7 and ARM64.
- Install and cold start on API 21/22; bypass login/reconnect and ordinary chat,
  ghost mode, voice recording/playback, notifications and calls checked there.
- Main universal APK remains compatible with both ABIs and the current bypass.
