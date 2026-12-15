# LinkiGram Lite — isolated foundation

This is an **offline startup scaffold**, not a working Telegram client. No login,
chat list, bypass implementation, native TDLib binary or Android 5 runtime claim.
Legacy and its existing Lite workflow are intentionally unchanged.

## Build on GitHub Actions only

Independent project: AGP 8.7.3 / Gradle 8.9 / JDK 17 / compile SDK 35; API 21 minimum.
No dependencies on Legacy buildSrc, Chaquopy, AndroidX, Media3 or TMessagesProj.

```sh
cd lite-client
./gradlew :app:lintDebug :app:assembleDebug
```

Release: `./gradlew :app:lintRelease :app:assembleRelease`, with the four dedicated
signing environment variables described in [docs/signing.md](docs/signing.md).
The separate `lite-foundation.yml` workflow builds the offline debug scaffold. The existing
Lite workflow **still builds the old API-24 client**, even if its PR check is green.

## Milestones

1. Offline startup shell, separate identity and signing policy (this change).
2. Reproducible pinned TDLib JSONJava + maintained OpenSSL build for API 21,
   both ARM ABIs, ELF/API audit and 16-KiB compatibility.
3. API-21-compatible mandatory bypass; local proxy integration, DC routing,
   reconnect and fail-closed TDLib initialization proven before enabling login.
4. Phone/code/2FA authorization, chats, text messaging and session restoration.
5. API 21/22 runtime acceptance; modern Android regression checks; distribution.

See [transport audit](docs/transport-audit.md). Native versions are recorded in
`native/dependencies.json`. The included upstream Java JNI declaration is inert:
no code in this scaffold references it or loads a native library.

## Checks without Android SDK

`python3 tools/test_foundation.py` executes the production connection gate with
javac/java and checks identity, offline manifest and toolchain/signing contracts.
These checks do not replace lint, Android builds or device acceptance.
