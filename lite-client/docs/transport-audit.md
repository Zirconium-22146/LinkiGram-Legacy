# API 21 transport and TDLib audit

## Evidence and limits

TDLib official Android scripts at `ba53e6aefe05047ca11c476bfad519c5d580e7d5`
accept explicit Android minimum API (argument 6) and ABI list (argument 7).
JSONJava builds the native `tdjni` target and exposes `JsonClient` in
`org.drinkless.tdlib`. This is a feasible build route, not proof of API 21 support.

Do not run the scripts with defaults: their OpenSSL default is 1.1.1w (obsolete),
minimum API is 16, and they include x86. Select a maintained OpenSSL revision,
pin its source integrity and build both ARM ABIs at API 21. Audit JNI library
names, generated outputs, libc++ symbols, ELF dependencies and page alignment.
Native binaries are not vendored or loaded by the current startup shell.

## Preserve working Legacy behavior

Reference: `TMessagesProj/src/main/python/flowseal_tg_ws/android.py` and
`.../wsbypass/TgWsBridge.java`. Keep those and Legacy's existing bypass unchanged.
The current Chaquopy 17.2 runtime and cryptography wheel cannot be assumed API-21
compatible. Do not import them into this independent Gradle project.

Required transport parity before allowing authorization:

- Local listener bound only to loopback; fresh private secret, no secret logging.
- Existing MTProto secret modes and DC routing used by the working client.
- Current WebSocket and configured fallback modes, without direct-network fallback.
- Bounded startup/shutdown, listener errors, stale reconnect callbacks and retries.
- Wi-Fi/mobile transitions, foreground/background and cold process restoration.
- Stop/close TDLib on transport failure; no authorization before proxy acknowledged.
- Verify request ordering using a fake TDLib adapter and failure injection.
- Runtime verification: login/code/2FA, DC migration, reconnect and message traffic
  on API 21/22 and current Android, both ARM ABIs.

## Present guarantee

There is no network permission, TDLib instance, login UI or bypass implementation.
`ConnectionGate` always denies authorization and has no setter to unlock it.
A future implementation must introduce the complete verified routing handshake,
not replace the deny policy with a readiness flag based only on an open port.

TLS on Android 5 (certificate store, SNI, TLS 1.2, certificate validation) must be
explicitly tested. Never fix it with trust-all certificates or disabled hostname
verification. Measure the actual native + transport APK size before advertising
Lite size or performance advantages.
