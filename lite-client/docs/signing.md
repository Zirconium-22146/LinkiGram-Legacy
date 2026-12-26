# Separate Lite identity and signing

- Release application ID: `org.linkigram.lite`.
- Debug application ID: `org.linkigram.lite.debug` (debug certificate, never a release).
- Legacy package, data and keystore are unchanged. No shared user ID or session import.
- Release **requires a new dedicated Lite key**. Do not copy the Legacy keystore.
- Changing the certificate for the same package prevents ordinary in-place updates.
  The new package allows installation alongside Legacy/old Lite; this is not migration.

## Owner setup (not performed by the agent)

Create a release key using a trusted JDK/key-management environment:

```sh
keytool -genkeypair -keystore linkigram-lite-release.jks \
  -alias linkigram-lite -keyalg RSA -keysize 3072 -validity 10000
```

Let keytool prompt for passwords; do not put passwords in shell history or chat.
Back up the key and passwords securely. Losing this key prevents normal updates.
Record its public SHA-256 certificate fingerprint with `keytool -list -v`.

In GitHub repository settings add dedicated secrets:

- `LITE_KEYSTORE_BASE64` — base64 of the **new** keystore (encoding is not encryption).
- `LITE_KEYSTORE_PASSWORD`, `LITE_KEY_ALIAS`, `LITE_KEY_PASSWORD`.

The owner-applied workflow will decode the keystore into runner temporary storage
and provide `LITE_KEYSTORE_PATH` plus the three corresponding environment variables.
Use an absolute keystore path. Never commit keystores, passwords or base64 content.
Release build fails if any of the four environment variables is missing.

Before first distribution, check `apksigner verify --verbose --print-certs`:
Lite fingerprint must differ from Legacy; subsequent Lite releases must match it.
APK v1 signing is required for API 21/22 (alongside modern signature schemes).
The new key has **not** been generated or installed in Actions by this change.
