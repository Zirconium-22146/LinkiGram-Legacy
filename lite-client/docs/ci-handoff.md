# Owner CI handoff — foundation only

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

Native CI is a later milestone: use the locked TDLib commit, audited maintained
OpenSSL and explicit API 21 for both ARM ABIs, then inspect ELF imports and run
API 21/22 startup and transport tests. The stock upstream build scripts' defaults
are not accepted as our reproducible build recipe.
