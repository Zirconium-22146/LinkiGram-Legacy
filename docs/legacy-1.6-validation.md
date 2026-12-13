# Legacy 1.6 validation

One commit: startup work, a conservative ART profile and last-crash diagnostics.

## Startup

- The bypass retains its independent, immediate Python startup path.
- Enabled plugin initialization and its queue ordering are unchanged.
- Plugin inventory probes ignore cache directories and non-plugin files, so
  leftover runtime files alone no longer trigger Python plugin startup.
- App lifecycle notifications with no plugin instances/debugger listener no longer
  start the Python plugin runtime merely to deliver an event to nobody.
- Deferred contact/download restoration skips inactive account slots. Check login,
  adding another account, contacts and queued downloads after installation.
- Startup trace writes are coalesced over 250 ms; the original mark timestamps
  remain intact, while bursts do not repeatedly rewrite the same file.

## ART profile

`TMessagesProj_AppStandalone/src/main/baseline-prof.txt` is a small **manually
authored seed**, not a device-recorded Macrobenchmark profile. It names existing
startup, chat rendering and settings methods. AGP must rewrite/package it for the
minified standalone variant. ProfileInstaller supports sideloaded APKs.

CI acceptance: both Android builds succeed; the Lite APK contains nonempty
`assets/dexopt/baseline.prof` and `assets/dexopt/baseline.profm`.
Do not claim a measured startup or scrolling improvement from these rules.
Device-recorded profile generation and cold-start/frame timing comparisons remain
future work; Android builds run in GitHub Actions rather than locally.

## Crash diagnostics

- No crash: diagnostics displays an explicit empty-state dialog.
- Trigger the existing force-crash action, restart, then open Diagnostics → Last
  crash log. Verify selectable text, copy and Android's share chooser.
- Share only on explicit request; the chooser receives a bounded text file with a
  temporary read grant. The dialog warns about personal data before sharing.
- Reader chooses the newest nonempty readable copy from internal storage, all
  external media directories and the public Download copy. An inaccessible file
  does not hide another readable copy. Reads are bounded to 256 KiB and done off
  the UI thread. Oversize reports display a truncation marker.
- Leave the diagnostics page during loading: no stale dialog should appear.

PR merge and release require a successful build and the user's device check.

## Restored ARMv7 support

Lite packages both `arm64-v8a` and `armeabi-v7a`. `-PngArm64Only` remains an
explicit opt-in for the separate ARM64 build. Other size reductions are retained.
Validate both ABI library directories and their Python runtime in the Lite APK;
test install, startup, bypass login, voice and plugins on a 32-bit ARM device.
Compilation and packaging checks alone do not establish ARMv7 runtime correctness.

## Local checks

- `python3 Tools/test_legacy_crash_log.py`: compiles the production reader against
  minimal Android stubs and tests empty storage, UTF-8, internal/media/Download
  fallback, newest-copy selection, exact read limit, truncation and unreadable files.
- `Tools/check_braces.py` and `git diff --check`: pass for changed sources.
- Existing `Tools/test_ghost_reads.py` cannot compile its outdated stubs (missing
  existing preferences APIs and TL fields); no ghost production code is changed.

## Concurrent update checks

Manual requests join an in-flight background check and receive its result on the
UI thread. Pending callbacks are drained and the busy flag reset in `finally`,
including early returns and network failures. A waiting manual screen suppresses
the background check's extra update sheet.

`python3 Tools/test_update_check_overlap.py` compiles the production check method
with deterministic queue/network stubs. It verifies two concurrent manual callers
for available/latest/empty/invalid/missing-APK/error results, exactly one HTTP
check, one completion per caller, UI queue dispatch, subsequent checks, and active
download ownership. On device: open update settings immediately after launch;
repeat with no network and with an update available.

Build guide and RU/ZH checkout examples point at this Legacy repository, and the
guide lists the current NDK and Lite build command.
