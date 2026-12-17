# API 21 transport and TDLib audit

## Evidence and limits

TDLib official Android scripts at `ba53e6aefe05047ca11c476bfad519c5d580e7d5`
accept explicit Android minimum API (argument 6) and ABI list (argument 7).
JSONJava builds the native `tdjni` target and exposes `JsonClient` in
`org.drinkless.tdlib`. This is a feasible build route, not proof of API 21 support.

Do not run the scripts with defaults: their OpenSSL default is 1.1.1w (obsolete),
minimum API is 16, and they include x86. `native/build.py` uses the upstream
CMake project with OpenSSL 3.5.10 (archive SHA-256 in `dependencies.json`),
API 21 and static libc++. `native/verify.py` checks the machine type, JNI_OnLoad,
direct dependencies and strong imports against NDK stubs, plus ARM64 segment
alignment. These checks cannot detect every runtime failure, including dynamic
symbol lookups. Only the offline debug probe loads `libtdjsonjava.so`.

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

There is no network permission, TDLib instance or login UI in either APK.
`ConnectionGate` always denies authorization and has no setter to unlock it.
A future implementation must introduce the complete verified routing handshake,
not replace the deny policy with a readiness flag based only on an open port.

## Transport under test

The independent `:transport` Java module is compiled, not packaged. It binds an
ephemeral IPv4 loopback port and creates a fresh private `dd` secret. It converts
abridged, intermediate and padded intermediate streams to binary WSS frames on
the fixed production `kws` host list. Media can retry the regular WSS host. The
raw TCP fallback in Legacy's `bridge.py` is intentionally excluded. No custom
relays, fake TLS or test DC routing are enabled. The host test uses real local
sockets and a fake WSS peer; live WSS and Android crypto providers need testing.

`:stream-crypto` uses the platform AES-256/CTR provider with block-aligned
updates. A partial block is consumed across successive fragments. Relay reuses
the frame buffer, with 8 KiB of scratch per direction instead of additional
packet-sized work arrays. A fragmented NIST SP 800-38A F.5.5 vector runs in
the preview and JNI probe, and must pass before creating the real client.

The OkHttp callback test uses a fake WebSocket factory. It verifies the HTTPS
endpoint, binary handshake, delayed callbacks, interruption and send pressure.
The per-socket send queue is capped at one maximum packet plus 64 KiB and its
header. Incoming messages above the frame limit are rejected before making a
second copy; OkHttp still buffers each incoming WebSocket message internally.

The native build links `route_guard.c` into tdjsonjava using `--wrap` for
socket/connect/getaddrinfo. With no selected port it rejects new sockets. When
selected, it accepts TCP to 127.0.0.1 on that exact port and numeric lookups only.
This guards references linked into this DSO, not the whole OS. Revocation does
not close existing sockets; close TDLib and the bridge before reusing the port.
The offline probe checks the closed state and compares resolved addresses of all
three libc calls with their wrappers from a separate translation unit. It does not
open a socket. The client requires both checks before creating a TDLib instance.
The Linux CI test links the same two C files and drops one linker flag at a time
to exercise the negative cases. Verify the probe on both ARM targets before
enabling network permission.

At the pinned TDLib revision, `Td.cpp` queues `setNetworkType` and `addProxy`
until `setTdlibParameters` initializes the database. Queue networkTypeNone and
the nested `proxy` object first; do not wait for replies before parameters.
Check `addedProxy.is_enabled`, id, host, port, proxy type and secret again via
`getProxies` before allowing a network type. Never pass null to `pingProxy`.

`ProxyStartup` implements this sequence in the isolated transport module. The
adapter must enqueue requests, pass replies from a single receive loop, call
`tick(System.nanoTime())` on idle iterations, and close on listener failure.
The 45-second deadline covers initialization through a second `getProxies`
after the explicit ping. Loss of the listener, a changed `enabled_proxy_id`
or a closing client revokes the port. Wait for `authorizationStateClosed`
before another attempt. `READY` describes routing only, never account state.
`:transport:checkProxyStartup` uses a fake TDLib adapter and real local bind.
Navigation sends `openChat`/`closeChat` on the single receiver queue; this matters
for updates in groups and channels. Requests remain behind the proxy gate.

TDLib persists proxies, while each Lite listener gets a new port and secret.
After validating the entire initial list, remove only disabled `Lite` records
matching the loopback MTProxy format. Keep the native port closed until a fresh
list verifies the active entry and confirms cleanup. Duplicate IDs, failed
deletions and stale rechecks abort startup under the same 45-second deadline.

TLS on Android 5 (certificate store, SNI, TLS 1.2, certificate validation) must be
explicitly tested. Never fix it with trust-all certificates or disabled hostname
verification. Measure the actual native + transport APK size before advertising
Lite size or performance advantages.
