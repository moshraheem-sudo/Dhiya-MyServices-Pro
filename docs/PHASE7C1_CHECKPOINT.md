# Phase 7C.1 Checkpoint — independent local-dev relay broker + app integration

Base: `8f3ed19` (7C.1 WIP checkpoint). Final closure pass: build-artifact
untracking, full final test suites, docs. No new features. Production relay
remains **disabled by default**; no original-app interaction, no production
network access, no MyServices infrastructure/credentials reused.

## 1. Broker (`:relay-server`) — implemented

Pure JDK + Kotlin, zero dependencies. Admin enroll/revoke/status/devices
(`Authorization: Bearer` admin token, SHA-256-hashed gateway tokens, TTL,
per-company isolation, per-gateway `{host,port,proto}` allowlist), HTTP pipe
(TCP channels with backpressure/idle-reap, UDP exchange, GET-only HTTP proxy
with app-supplied device-auth forwarding), raw-socket RFC6455 WS mux,
sanitized audit (no tokens/passwords/payloads), TLS-ready `--tls-p12`,
insecure-to-devices flag off by default with loud warning. See
`RELAY_BROKER_SETUP.md` for the full contract and production requirements.

## 2. App integration — implemented

`ConfigurableRelayTransport` (hot-swapped from prefs; disabled = legacy
direct-only behavior), encrypted token storage (Keystore ciphertext only,
write-only field, *Clear saved gateway token*), heartbeat loop with bounded
backoff, `RelayConnectionTracker` status machine feeding the Settings status
pill (UNSUPPORTED/DISCONNECTED/CONNECTING/CONNECTED/STALE/UNAUTHORIZED +
last-heartbeat/expiry lines), `RoutingDeviceTransport` relay selection
off-LAN, probe channels opened **and closed** (no leaks).

## 3. Session/logout investigation — implemented (code-level)

Root cause of the post-force-stop login flash for persisted accounts:
`collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)`
showed the auth screen while Firebase asynchronously restores the persisted
user. MainActivity now gates on the first real auth emission
(loading placeholder meanwhile). Guest mode remains session-only by design.
On-device owner-account verification still needs an isolated test account
(unavailable); Guest behavior was verified on device.

## 4. Bugs found by device/manual testing and fixed

- VM init-order NPE (`relayTracker` accessed before initialization via
  `Dispatchers.Main.immediate` inline launch) — caught by unit test, would
  have crashed on device.
- **Process crash:** hand-mangled broker URL (`tp://…`) made
  `Request.Builder.url` throw inside the heartbeat loop. Fixed with URL
  validation in HTTP postJson, parse check in `isConfigured()`, fail-soft
  request building for WS (ws:// accepted by OkHttp but rejected by
  `toHttpUrlOrNull` — hence builder-based validation), and a total
  (never-throwing) `relayAttemptOnce`. Regression test:
  `malformedRelayUrlsNeverThrow`.
- Loopback cleartext blocked by targetSdk 36 policy → loopback-only
  `network_security_config.xml` (127.0.0.1/localhost; all other cleartext
  remains blocked).
- `remember(prefs)` discarded unsaved relay field edits on any prefs
  emission → keyed on the relay fields only.

## 5. Verification

- **Unit/E2E tests (final):** app **98/98**, relay-server **21/21**
  (`BrokerE2ETest`: enroll/heartbeat/401s, TCP channel lifecycle, allowlist +
  company isolation, revoke, 429 limits, HTTP proxy GET + auth passthrough,
  UDP echo, STALE decay, token expiry, audit-no-secrets, WS ping/udp/stream).
  One full-suite run initially failed 4 WS tests due to the `toHttpUrlOrNull`
  ws:// regression — fixed (above) and re-ran green.
- **Lab smoke 11/11** against the real `installDist` broker with synthetic
  loopback TCP/HTTP devices (enroll → heartbeat CONNECTED → TCP banner/echo →
  HTTP proxy 200 → 403 non-allowlisted → 401 wrong token → close).
- **On device:** Guest → Settings relay traversal verified with correct
  field filling/verification (URL, WS blank, 43-char token in password field,
  switch state read from checkable node), Test-connection flow, restore to
  disabled/UNSUPPORTED with token cleared, force-stop → login screen
  (expected for session-only Guest). **Final CONNECTED-pill confirmation was
  blocked:** the phone disconnected from ADB mid-run during the closing
  verification (and had earlier foreground contention from active owner use).
  The loopback-cleartext fix that unblocks CONNECTED is included in the
  final APK below but its on-device CONNECTED capture remains pending —
  re-run `Temp/ms7c1_ondevice4.py` when the phone is available and idle.
  Broker was terminated and the ADB reverse mapping removed by the script's
  cleanup in every run; after the disconnect the reverse mapping is moot
  (device offline) and no broker process remains (ports 18765/18768 free).

## 6. Final APK

`app-debug.apk` SHA-256:
`030638d38e35a46ff1eebe818166e4b968cc02fc9fa68e13a78fa510ea9205da`
(35,508,665 bytes; applicationId `com.aistudio.applet.kkkgsn`, unchanged).

## 7. Remaining blockers / next steps

- On-device CONNECTED screenshot (above) — phone availability/idle-device needed.
- Owner-session logout on-device check needs an isolated test account.
- Real SSH handshake through relay not lab-verified (no SSH server fixture);
  TCP banner/streaming verified instead.
- Production: operator gateway + partner authorization, TLS, durable
  enrollment state, gateway-side protocol-level read-only enforcement —
  see `RELAY_BROKER_SETUP.md` §Production requirements. Everything stays
  disabled by default until then.
