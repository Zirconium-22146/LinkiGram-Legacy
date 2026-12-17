# Lite CI — offline chat preview and JNI probe

The default debug launcher is `PreviewActivity`. Check the “Демо · без сети”
label, open a chat, type a draft, rotate, add a local message, load earlier rows,
go back and reopen the chat. Closing the demo discards all changes. No login,
network permission or live transport is included. The JNI build still launches
`MainActivity` and excludes the preview and chat UI.

The preview subtitle should show `AES ✓` after a local known-answer test of
the device's crypto provider. The JNI probe reports `AES-CTR работает` for
the same test. Record failures with the Android version and device model.
The check is independent of native loading, TLS, WSS and account access.

The separate `.github/workflows/lite-foundation.yml` builds this offline scaffold
on relevant PRs targeting `lite`, relevant pushes to `lite` and the foundation
feature branch, and manual dispatch. The owner explicitly authorized workflow
changes through PR. The old Lite workflow remains unchanged.

This job has read-only repository permissions, no release secrets and no Legacy
submodule initialization. It checks APK identity, API floor, absence of INTERNET
permission, debug certificate validity and uploads lint reports.

Runner: Ubuntu, JDK 17, Android SDK platform 35 and build-tools 35.0.0.
Checkout the **feature branch/PR SHA**, not `main` or the old Lite source.
Do not use the Legacy root Gradle wrapper or initialize its native submodules.

Steps for the offline debug scaffold:

```sh
python3 lite-client/tools/test_foundation.py
cd lite-client
./gradlew --no-daemon :app:lintDebug :app:assembleDebug
```

Upload only `lite-client/app/build/outputs/apk/debug/app-debug.apk` with an
unambiguous name such as `linkigram-lite-foundation-debug`. This APK has no
TDLib native payload; do not claim dual-ABI native acceptance from this build.

Do not publish this debug scaffold as a working Telegram client or overwrite the
old artifact. Dedicated release signing setup is in `signing.md`. Before any
release, compare public certificate fingerprints to ensure Lite differs from
Legacy. The offline scaffold can be tested without exposing any signing secrets.

## Native debug probe

Use separate Ubuntu 24.04 jobs for each ABI with Python 3.11+, JDK 17,
NDK 27.2.12479018, SDK CMake 3.22.1, Ninja, make, Perl, PHP CLI, gperf and
the host C/C++ compiler. From `lite-client/`, run one command per builder:

```sh
python3 native/build.py armeabi-v7a --jobs 2
python3 native/build.py arm64-v8a --jobs 2
```

Merge both `.native/package/` trees from the **same commit** in a clean job.
Keep the `jniLibs/` and `assets/` subdirectories. No signing secrets required.

```sh
python3 native/verify.py payload
bash ./gradlew --no-daemon -PliteNative=true :app:lintDebug :app:assembleDebug
python3 native/verify.py app/build/outputs/apk/debug/app-debug.apk
```

Check `org.linkigram.lite.nativeprobe.debug`, min SDK 21, launcher activity,
absence of INTERNET, `zipalign -c -P 16 4` and `apksigner verify --min-sdk-version 21`.
Publish as `linkigram-lite-tdlib-api21-jni-probe`. On API 21 and 22 and modern
Android, record OS, process ABI, cold start and rotation results. Expected:
`TDLib 1.8.72 · ba53e6ae`, `JNI работает` and `Вход заблокирован`. Cover both
32-bit ARMv7 and 64-bit ARM64 processes. A successful ELF audit alone is insufficient.
