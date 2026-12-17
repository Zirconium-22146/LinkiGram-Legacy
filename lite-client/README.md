# LinkiGram Lite — isolated foundation

Two **offline debug builds**: an interactive chat preview and an opt-in JNI probe.
The default preview uses local fixtures and shares its Views and chat model with
`clientCheck`. It has no login or network access. Android 5 runtime acceptance is pending.
Legacy and its existing Lite workflow are intentionally unchanged.

The `clientCheck` build type compiles the Android integration separately. Its
launcher is disabled at the controller level (API ID zero, no credentials, no
native payload or INTERNET permission). `preDebugBuild` also compiles this code
against Android 35. Only the offline preview or probe is distributed by CI.
See [integration checks](docs/client-check.md).

## Build on GitHub Actions only

Independent project: AGP 8.7.3 / Gradle 8.9 / JDK 17 / compile SDK 35; API 21 minimum.
No dependencies on Legacy buildSrc, Chaquopy, AndroidX, Media3 or TMessagesProj.

```sh
cd lite-client
./gradlew :app:lintDebug :app:assembleDebug
```

Release: `./gradlew :app:lintRelease :app:assembleRelease`, with the four dedicated
signing environment variables described in [docs/signing.md](docs/signing.md).
The separate `lite-foundation.yml` workflow builds the offline debug preview. The existing
Lite workflow **still builds the old API-24 client**, even if its PR check is green.

## Milestones

1. Offline startup shell, separate identity and signing policy.
2. Pinned TDLib JSONJava + OpenSSL build for API 21, both ARM ABIs,
   ELF/API audit and 16-KiB alignment checks (awaiting native CI and devices).
3. API-21-compatible mandatory bypass; local proxy integration, DC routing,
   reconnect and fail-closed TDLib initialization proven before enabling login.
4. Phone/code/2FA authorization, chats, text messaging and session restoration.
5. API 21/22 runtime acceptance; modern Android regression checks; distribution.

See [transport audit](docs/transport-audit.md). Native versions are recorded in
`native/dependencies.json`. Only `-PliteNative=true` debug builds load TDLib.
The probe reads `version` and `commit_hash` synchronously without creating a
client. See [CI and device checks](docs/ci-handoff.md) for setup and expected output.

## Checks without Android SDK

`python3 tools/test_foundation.py` executes the production connection gate with
javac/java and checks identity, offline manifest and toolchain/signing contracts.
It also exercises probe failures, synthetic package integrity, C route policy and
local transport framing with Python 3.11+, a host C compiler and JDK 17. The
`:transport` module compiles separately; offline APKs do not include OkHttp.
These checks do not replace lint, Android builds or device acceptance.
