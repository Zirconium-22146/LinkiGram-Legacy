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

Main and Lite package both `arm64-v8a` and `armeabi-v7a`. `-PngArm64Only` remains
an explicit opt-in. Other size reductions are retained.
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

## Tab visibility and animations

Child controllers cache visibility and stories offsets by fragment. Only the
currently selected fragment can change the shared tab bar. Switching pages
applies the destination's cached state and resets scroll hiding once; pager
animation frames on the same page do not repeatedly reset it. Search/overlay,
preview and scroll reasons are combined before updating the animator.

The active dialogs list forwards scrolling only after a user drag, including its
fling. Layout/data changes and the outgoing folder page cannot hide the bar.
Reaching the start of the list, including a programmatic scroll, restores it
unless search/preview still requires hiding. Resume resets scroll hiding without
overriding search state. The bottom bar's enabled/clickable threshold is corrected
from the unreachable `factor > 1` to `factor > 0.99f`.

`python3 Tools/test_top_tabs_visibility.py` compiles and executes the production
Java controller/state methods. It covers inactive callbacks, destination state,
scroll direction, search, preview, list start and resume. This is not an Android
rendering/frame-timing test. In the APK check rapid tab taps, interrupted pager
swipes, search opening/closing, stories collapse/expand, scroll-to-top, and return
from a chat/background, with both upper and lower tab placements.

## Native size settings

Remove forced loop unrolling from the already size-optimized client library.
Compile the widget renderer with `-Os` instead of `-O2`, retaining floating point
semantics, exceptions, RTTI, native exports and the prebuilt Nova engine. Both
ABIs, Python bypass and plugin keep rules remain packaged. Compare the resulting
main APK with the previous 98,607,675-byte universal APK, including per-ABI
`libtmessages` and `libtwidget` compressed/uncompressed sizes. Savings are not yet
measured; check widget rendering/animations and media playback after building.

Do not compile the obsolete `tgwsbridge.cpp` or link `libtgwsproxy.a`. The current
`TgWsBridge.java` has no native declarations and runs Flowseal through Chaquopy.
The former C++ source retained seven unreachable JNI exports and their Rust
transport despite section GC. Remove the duplicate-symbol suppression which was
only needed to co-link that old Rust runtime. Keep the source/archive in the
repository for reference, and keep the working Python bypass untouched. Verify
the APK has Flowseal/Python/crypto for both ABIs and no old `TgWsBridge_native*`
ELF exports, then check bypass login/reconnect on the built app.

## Android 5 Lite status

Not implemented. The compatibility audit is in `docs/lite-android5-audit.md`.
`minSdk` stays at 24; no claim of API 21 compatibility is made by this patch.
