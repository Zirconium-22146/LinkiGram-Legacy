# LinkiGram Lite development branch

The `lite` branch is the integration branch for a replacement Android client
targeting Android 5.0/5.1 (API 21/22), with ARMv7 and ARM64 support. It shares the
Legacy repository; the main edition continues on its existing branches.

The branch starts from `base-2.10` and includes the current `feat/legacy-1.6`
history through `38d16e7b`. This preserves the latest fixes and landing removal
while work on the replacement client begins. These changes have not yet passed
their Android build/device acceptance.

## Foundation implementation

`lite-client/` now contains an independent offline API-21 startup scaffold.
It does not implement login or bundle native TDLib yet. See its README for
remaining milestones. Dedicated Lite release signing is required; the Legacy key
must not be reused. Application ID is `org.linkigram.lite` (debug: `.debug`).
The owner must create/back up a new keystore and configure dedicated secrets;
no certificate has been generated or changed by the foundation commit.

## What builds today

`.github/workflows/build-lite.yml` already runs on pushes to `lite` and pull
requests targeting `lite`. It sets `LITE_BUILD=true` and builds the existing
standalone app with `-Plite`. By default it packages both ARM ABIs and uploads
`linkigram-legacy-lite-apk`. That app still requires **API 24** and uses the
existing Telegram codebase and Python bypass. Creating this branch does not
implement the new client or Android 5 support.

The main APK workflow does not run on direct pushes to `lite`. PRs targeting
`main` retain their current build behavior.

## Replacement client

Develop a separate Gradle project under `lite-client/`, with its own settings,
application module and native build. Do not make it include the existing
`TMessagesProj`, its custom `buildSrc`, Media3 included build or Chaquopy runtime.
Keep the old application available until the replacement can be built and tested.

Use a pinned official TDLib revision as the basis for our maintained changes.
Audit/build the JNI and native dependencies for API 21 for each ARM ABI; do not
equate a manifest minimum with runtime support. Use Android Views and dependencies
that support API 21. Preserve license/attribution obligations for reused code.

The first functional milestone is startup, mandatory bypass initialization,
authorization, chat list, text messaging and session restoration on API 21/22.
Implement and test an API-21-compatible transport with parity to the working
bypass before allowing authorization. A prototype must not silently fall back to
direct login. Voice, notifications, ghost behavior and calls are later milestones.

Develop changes in feature branches and review them through PRs targeting `lite`.
Do not merge the rewrite into `main` as a routine Legacy update. Merging/releasing
still requires successful Actions builds and explicit runtime acceptance.

## Switching the Lite workflow

Keep the existing `build-lite.yml` branch triggers. Once `lite-client/` has a
working build, prepare a reviewed workflow patch which:

1. Builds the pinned TDLib and bypass for API 21 (ARMv7 and ARM64), or verifies
   reproducibly built, pinned native artifacts.
2. Runs the new project's checks and release assembly using its Gradle wrapper.
3. Signs with the dedicated Lite signing configuration (never the Legacy key) and
   verifies package/version/minimum SDK and both ABIs.
4. Uploads the new APK path under the Lite artifact name.
5. Removes obsolete Python/old-client setup only after the new build no longer
   needs it; keeps secrets out of source and logs.

The repository owner must apply `.github/workflows/*` changes: the current agent
token cannot write workflows or secrets. No workflow edit is necessary merely to
enable builds for the `lite` branch.

Android 5 blockers for the existing app are recorded in
[`lite-android5-audit.md`](lite-android5-audit.md). The replacement should avoid
inheriting those dependencies rather than downgrade the main edition's toolchain.
