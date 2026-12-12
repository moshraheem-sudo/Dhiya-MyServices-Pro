# Phase 7C.2-A — Independent Gateway Architecture Audit

Date: 2026-12-12 · Base: `09c459b` (7D.4) · Type: **documentation/audit only**
(no gateway implemented, no APK rebuilt, no production access).

Inspected: `relay-server` (`Main.kt`, `BrokerCore.kt`, `RelayBroker.kt`,
`WsSession.kt`, `LabDevices.kt`, `BrokerE2ETest.kt` — 21 tests) and the app
side (`noc/transport/DeviceTransport.kt` incl. `RoutingDeviceTransport`,
`noc/transport/RelayAndSsh.kt` incl. `HttpRelayDeviceTransport`,
`WsRelayDeviceTransport`, `ConfigurableRelayTransport`,
`RelayConnectionTracker`, `ReadOnlyCommandPolicy`;
`noc/security/KeystoreCredentialVault.kt`; `MainErpViewModel` relay wiring;
`AppPreferences` relay-token storage; `network_security_config.xml`).

## 1. Current architecture (as built, Phase 7C.1)

```text
┌──────────────────────────── Android app ────────────────────────────┐
│ RoutingDeviceTransport                                               │
│   ├─ on-LAN private IPs ──► DirectDeviceTransport (raw sockets)      │
│   └─ remote ──► ConfigurableRelayTransport                           │
│        ├─ HttpRelayDeviceTransport  (Bearer JSON pipe, per-op POST)  │
│        └─ WsRelayDeviceTransport    (short-lived WS per op/socket)   │
│ RelayConnectionTracker + heartbeat loop (VM): 30s, backoff ≤300s     │
└──────────────┬───────────────────────────────┬──────────────────────┘
        HTTPS/HTTP pipe (8765)          WSS/WS mux (8766, raw socket)
┌──────────────▼───────────────────────────────▼──────────────────────┐
│ :relay-server broker (pure JDK+Kotlin, zero deps)                    │
│ GatewayStore (in-memory) · ChannelRegistry · TcpChannel threads      │
│ AuditLog (sanitized) · /admin/* · /pipe/* · /health                  │
└──────────────┬───────────────────────────────────────────────────────┘
        broker dials devices ITSELF (TCP / UDP / HTTP-GET)
┌──────────────▼─────────────── lab devices (LAN/VPN) ─────────────────┐
```

**Critical fact:** today there is *no independent gateway process*. The
broker itself dials device hosts. "Gateway" in 7C.1 means an enrolled
broker-side identity (token record + per-company allowlist,
`GatewayStore` in `BrokerCore.kt`). An independent gateway runtime means
a new site-local process that dials *outbound* to the broker and dials
devices locally — none of that exists yet.

### Enrollment & token lifecycle (today)
1. Operator calls `POST /admin/enroll` (admin Bearer token, constant-time
   compared) with `{companyId, label, devices[{host,port,proto}]}` (≤64).
2. Broker mints a 32-byte token, stores only its **SHA-256 hex**, returns
   plaintext **once**. TTL default 24h (`--token-ttl-hours`); heartbeat
   does **not** extend it; expiry is a hard reject.
3. Token is pasted into the app's relay settings; stored only as
   Keystore AES-256-GCM ciphertext (`relayTokenCipher`, DataStore);
   plaintext is memory-only (`RelayEndpointConfig.token`).
4. `POST /admin/revoke` removes the record and closes all its channels
   immediately. Restarting the broker loses all enrollments (in-memory).

## 2. Existing capabilities inventory

| Area | Capability | Evidence |
|---|---|---|
| HTTP pipe | `open/write/read/close/ping/udp/http/heartbeat`, Bearer-authenticated, per-op POST, base64 payloads, ≤256KiB msgs | `RelayBroker.handlePipe`, `HttpRelayDeviceTransport` |
| WS mux | ops `ping/udp/open/write/close` (+`opened/data/closed` frames), RFC6455 raw-socket server, masked-frame enforcement, oversize close 1009, early-byte FIFO (banner-safe) | `WsSession.kt`, `WsBroker82` |
| HTTP proxy op | **GET-only forced**, header/CRLF sanitization, `isSafePath` (single-slash, no spaces/controls), capped response (1MiB dechunked), device-auth status pass-through | `RelayBroker.httpGetOnce/parseHttpResponse` |
| Device authorization | Per-window allowlist `host:port:proto` checked **before** any connect; exact port+proto, case-insensitive host; denial audited (`403 not-allowlisted`) | `GatewayStore.isAuthorized` |
| Company isolation | Token → single `companyId`; channels scoped by `gatewayId` (`registry.get` rejects cross-gateway channels); cross-company test exists | `BrokerE2ETest.companyIsolationBetweenGateways` |
| Channel limits | ≤16 channels/gateway (429), 1MiB/channel buffer w/ reader backpressure, 120s idle reap, EOF reap, per-gateway close-all on revoke | `ChannelRegistry`, `TcpChannel` |
| Health/status | `/health`, `/admin/status` (per-gateway status/channels/devices), heartbeat ≤90s stale window → `STALE`, `DISCONNECTED` when never seen | `GatewayRecord.statusAt` |
| Audit | Sanitized lines only (gw short-id, company, action, target, result); secrets/payloads structurally excluded; optional file sink | `AuditLog` |
| TLS (broker) | Optional PKCS12 for **both** listeners (HTTPS + WSS); plain HTTP default w/ startup warning; `--insecure-lab-tls-to-devices` lab-only trust-all device TLS | `Main.kt`, `RelayBroker.start` |
| App transport | `RoutingDeviceTransport` (on-LAN direct vs relay), hot-swappable `ConfigurableRelayTransport` (disabled ⇒ fail-closed `DISABLED`), HTTP-pipe channel lifecycle + WS `openSocket` streaming (`WsRelaySocket`), cancellation-safe | `DeviceTransport.kt`, `RelayAndSsh.kt` |
| App heartbeat | 30s loop, exponential backoff 10s→300s, `RelayConnectionTracker` (sticky UNAUTHORIZED, age-based STALE, surfaces `expiresAtMs`), total-function failure handling (malformed URLs fail soft) | `MainErpViewModel`, `RelayConnectionTracker` |
| App cleartext policy | Cleartext permitted **only** for `127.0.0.1`/`localhost`; everything else HTTPS | `network_security_config.xml` |
| App-side read-only | Drivers issue reads only; SSH `ReadOnlyCommandPolicy` allowlist (print/get/monitor/show); `ManagementAccessGuard.validateReadOnlyTarget`; device-address policy (private/loopback or TLS/tunnel) | `RelayAndSsh.kt`, `NocDeviceAdapters.kt` |
| Credential custody (app) | Device secrets: AndroidKeyStore AES-256-GCM vault. Relay token: Keystore ciphertext in DataStore | `KeystoreCredentialVault.kt`, `AppPreferences.kt` |
| Tests | Broker E2E 21 (enroll/admin auth/pipe auth/TCP lifecycle/allowlist/company isolation/revoke/device admin/429/HTTP proxy+auth/unsafe path/UDP/404s/stale/expiry/audit-no-secrets/EOF/WS ping+streaming/WS bad-token/banner ordering); app-side transport/tracker tests (`NocPhase7C1Test` et al.) | `BrokerE2ETest.kt` |

## 3. Missing independent-gateway runtime components

Everything below is **absent today**; the broker-dials-devices topology
must not be mistaken for a gateway.

1. **Gateway process itself** — no gateway binary/module, no site-local
   runtime, no packaging/deployment story. (:relay-server is the broker
   only.)
2. **Gateway→broker outbound channel** — broker accepts inbound from the
   app only. A gateway behind NAT/unroutable LAN needs a dial-out
   persistent connection (WSS preferred) to the broker, with the broker
   treating the gateway as a relay endpoint for `open/write/close/udp/http`
   ops. No such reverse channel, session resume, or relay-of-relay
   routing exists.
3. **Gateway enrollment client** — enrollment is an admin API call +
   manual token paste into the *app*. A gateway needs its own
   provisioning flow: bootstrap credential → long-lived gateway identity
   (token or certificate), stored with OS-appropriate custody, rotation
   and expiry handling. No client, no rotation (24h TTL expiry today
   means manual re-enroll).
4. **Config distribution** — allowlists live only in broker memory.
   A gateway needs versioned, integrity-protected config sync (device
   allowlist per company/site), local caching, and **fail-closed**
   behavior when config is stale/absent. Nothing is pushed or pulled.
5. **Edge device dialing** — trivially reusable (sockets/UDP/HTTP-GET
   code exists broker-side) but must move behind the gateway link with
   identical limits (16 channels, 256KiB msgs, timeouts) and identical
   semantics (banner/early-bytes FIFO, EOF events).
6. **Edge credential custody** — device passwords for SSH/RouterOS/SNMPv3
   currently live app-side (Keystore vault). If the gateway terminates
   device protocols, it needs its own vault (file perms/TPM/OS keychain)
   and must never log secrets (broker `AuditLog` discipline is the model).
7. **Site dimension** — isolation today is per-`companyId` + flat
   `host:port:proto` list. No site concept, no CIDR/subnet rules, host
   matching is string-based (DNS names allowed → rebinding risk at the
   edge; production should pin resolved IPs or require IP-literal
   allowlists).
8. **Durability/HA** — enrollment + allowlists are in-memory (restart =
   re-enroll everything); single broker instance; audit appends to
   stdout/file with no rotation/retention/shipping.
9. **Observability** — `/admin/status` is basic; no metrics, no alerting
   on 401/403 spikes or heartbeat staleness, no per-gateway rate limits
   beyond channel caps.
10. **App↔broker transport hardening for production** — no certificate
    pinning, no mTLS (`needClientAuth=false`), HTTP fallback path is
    stateless per-op (fine) but WS sessions are ephemeral per socket with
    **no reconnect/resume** (`WsRelaySocket` dies with its socket;
    channels close on WS session end).

## 4. Gateway→broker authenticated outbound requirements

- **Transport:** persistent `wss://` (TLS 1.2+) dial-out from gateway to
  broker; HTTP long-poll only as lab fallback. Reuse the existing op
  vocabulary (`open/write/close/udp/http`, `ping`, `heartbeat`) so app
  and broker contracts stay unchanged — the gateway becomes a transparent
  relay endpoint, not a new protocol.
- **Auth:** per-gateway Bearer token (256-bit, SHA-256 at rest server-side
  — reuse `GatewayStore`) for phase 1; mTLS client certificates as the
  production target (broker already builds `SSLContext`s; gateway client
  certs need `needClientAuth` + trust manager on both listeners).
  Admin token stays separate and off the gateway path entirely.
- **Heartbeat:** gateway heartbeat ≤30s (broker stale threshold 90s
  leaves ≥2 missed beats of slack); app-side tracker already mirrors
  this cadence. Heartbeat must **not** extend token TTL (current
  semantics — keep).
- **Reconnect:** exponential backoff mirroring the app loop
  (10s × 2ⁿ, cap 300s, jitter); on reconnect, gateway re-announces
  identity + config version; broker closes orphaned channels from the
  dead session (WS behavior today: `myChannels` cleanup) — never replay
  payloads across sessions.
- **Expiry/revocation:** the gateway must fail closed on `401`/expiry
  (stop dialing devices), surface `expiresAtMs` to its operator log, and
  require re-enrollment out-of-band. No silent token renewal, no retry
  storms with dead tokens (broker audits every denied attempt).
- **Limits parity:** identical caps at the edge (channels/gateway,
  message size, idle reap, connect/UDP timeouts) — the edge must not
  become the unbounded path.

## 5. Company/site isolation & device authorization requirements

Existing (keep): gateway↔company 1:1 binding; allowlist checked before
connect; channels scoped by gateway id; admin-only enrollment/revocation
with audit; ≤64 devices per enrollment.

Required for a gateway runtime:
- Site scoping: allowlist entries grouped by site (gateway serves one
  site by default); config carries `{companyId, siteId, version,
  devices[]}` signed/versioned; gateway rejects config whose company
  ≠ its enrolled company or whose version regresses.
- Host resolution policy: prefer IP-literal allowlists for production;
  if DNS names are allowed, resolve-and-pin at connect time and re-check
  the pinned IP against private-range policy (`DeviceAddressPolicy`).
- Deny-by-default at the edge: no cached-allowlist → no dialing;
  allowlist older than a defined maximum age → no dialing (fail closed),
  with the age surfaced in gateway status.

## 6. Protocol-level read-only enforcement

Honest current state (unchanged since 7C.1):
- **Broker-enforced:** HTTP op is GET-only with path/header safety;
  everything else over raw TCP/WS channels is opaque bytes.
- **App-enforced:** drivers issue reads only; SSH allowlist policy;
  management-target guard. A holder of a valid gateway token could send
  writes over a raw channel — the broker cannot see them.

Requirements for the gateway phase (pick per protocol, defense in depth):
1. **Device-side read-only credentials** (strongest, preferred wherever
   supported: RouterOS groups, SNMP read-only communities/v3 users,
   SSH forced commands).
2. **Edge mediation** for write-capable protocols that must stay
   app-driven: RouterOS binary/REST command filtering, SSH command
   allowlist (reuse `ReadOnlyCommandPolicy` rules at the edge), SNMP
   GET/GETNEXT-only enforcement. UDP/SNMP is naturally request/response;
   the edge can enforce PDU-type gating cheaply.
3. **Network segmentation** as backstop: gateway host reaches only
   management planes of allowlisted devices.
4. Audit every denied write attempt at the edge with the same sanitized
   discipline as the broker.

## 7. TLS, reconnect, heartbeat, revocation — requirements

- **TLS:** production = HTTPS/WSS with a real certificate on both broker
  listeners (`--tls-p12` exists today); app cleartext stays loopback-only
  (policy file already enforces) so production endpoints *must* be
  https/wss in app settings. Gateway dial-out: server-cert verification
  mandatory (never the lab trust-all flag outside labs); mTLS as target
  state; documented cert-rotation procedure (restart-free reload or
  scheduled restart window).
- **Heartbeat:** app↔broker loop exists (30s, STALE at 90s,
  DISCONNECTED/UNAUTHORIZED sticky states). Gateway↔broker needs the
  same contract + broker-side `/admin/status` visibility per gateway.
- **Reconnect:** app HTTP pipe is stateless per op (self-healing);
  WS channels are session-bound (die on disconnect — feature, not bug:
  no zombie streams). Gateway link reconnect must re-authenticate,
  resync config version, and start with zero channels.
- **Revocation:** broker revoke is immediate and closes channels
  (proven by test). Gateway must additionally honor broker-side
  revocation on its next heartbeat/handshake (401 → fail closed, below).

## 8. Required laboratory integration tests (gateway phase)

Existing 21 broker E2E tests + app transport tests stay as the base.
New lab tests required before any non-lab claim:

1. Gateway dial-out with **no inbound path** to the gateway (broker and
   gateway on different interfaces/VLANs; devices only gateway-reachable).
2. Full op parity through gateway vs broker-direct: TCP echo, banner
   early-bytes ordering, EOF, UDP echo (SNMP-shaped), HTTP GET + auth +
   body, unsafe-path rejection — same `LabDevices` fixtures.
3. Allowlist denied at the **edge** when broker config is removed/stale;
   stale-config fail-closed after defined max age.
4. Token expiry mid-session; revoked token mid-stream (channels closed,
   gateway stops dialing, no retry storm).
5. Heartbeat loss → STALE transitions at gateway and broker; reconnect
   with backoff cap; zero channels after reconnect.
6. Two gateways / two companies on one broker: cross-company isolation
   through the gateway path (allowlist + channel scoping).
7. Channel-limit (429) and oversize-message (413/1009) enforcement at
   the edge identical to broker-direct.
8. Read-only mediation: RouterOS `set`/SSH write command attempted over
   the gateway → denied + audited; SNMP SET → denied.
9. TLS lab PKCS12 handshake (https+wss) and wrong/untrusted cert
   rejection; plain-HTTP listener unreachable from gateway config.
10. Audit-sink assertion extended: gateway-path audit lines contain no
    tokens/passwords/payloads.
11. App end-to-end (Robolectric/instrumented-lab): supervisor sweep over
    gateway transport produces identical probe outcomes vs direct.

## 9. Implementation sequence (future phases; not started)

| Step | Deliverable | Exit criteria |
|---|---|---|
| 7C.2-B | Gateway skeleton: dial-out WSS client to broker, enrollment-by-token, heartbeat, config pull+cache (in-memory), op relay to *lab fixtures only* | Tests 1–2, 4–5 above green; broker/app contracts unchanged |
| 7C.2-C | Edge device dialing parity (TCP/UDP/HTTP) + limits + audit parity | Tests 2–3, 6–7, 10 green; 21 broker E2E still green |
| 7C.2-D | Hardening: mTLS lab mode, IP-pinned allowlists, read-only mediation (SSH/RouterOS/SNMP), fail-closed stale config | Tests 3, 6, 8, 9 green |
| 7C.2-E | Durability: persisted enrollment/allowlist store, audit rotation/shipping hooks, re-enroll runbook | Broker restart preserves enrollments; runbook documented |
| Gate | Production readiness | Owner gateway host + partner authorization + real TLS cert/domain (external blockers, unchanged) |

## 10. Acceptance criteria (for the gateway phases)

1. App connects only via existing contracts; zero app changes required
   beyond endpoint config (or any change is additive/backward-compatible).
2. Gateway has no inbound listeners required; all device dialing is
   allowlist-bound and company/site-scoped; foreign config rejected.
3. Token expiry and revocation fail closed at both broker and gateway
   within one heartbeat cycle; no payload replay after reconnect.
4. Read-only posture is enforced at ≥1 layer below the app (device
   credentials and/or edge mediation) for every write-capable protocol
   carried; denials audited without secrets.
5. All §8 lab tests green in CI-equivalent local runs; existing broker
   (21) and app suites unaffected.
6. No production deployment, credentials, or network access without the
   external gate items (owner host, partner authorization, real cert).

*Companion:* `RELAY_BROKER_SETUP.md` (7C.1 runbook + honest enforcement
status), `PHASE7C1_CHECKPOINT.md`. This audit adds no code.

## 11. Phase 7C.2-B implementation status (foundation only)

Implemented per §9 step 7C.2-B, narrowed by instruction (no device
forwarding yet):

- **New `:gateway` module** (`com.mysvcs.gateway`, pure JDK+Kotlin, zero
  deps, Java 17): `GatewayRuntime` (dial-out JDK `HttpClient` WebSocket
  with Bearer + `X-Mysvcs-Role: gateway` headers, `hello` handshake,
  heartbeat sender, tick loop, bounded-capped-backoff reconnect),
  `GatewayLinkTracker` (pure state machine: CONNECTED only with fresh
  config; terminal UNAUTHORIZED/REVOKED/CONFIG_REJECTED; UNCONFIGURED /
  CONFIG_STALE / STALE fail-closed), `GatewayJson` (minimal parser),
  CLI `Main` (token via env/file, optional PKCS12 truststore or lab
  trust-all, never prints secrets).
- **Broker (additive only):** `GatewayRecord.configVersion` (bumped on
  device add/remove), `GatewayLinkRegistry` (live links, config push,
  terminal revoke frame + socket close, `closeAll()` on shutdown — found
  necessary by test: broker stop otherwise leaves established WS
  session sockets open), gateway-role branch in `WsSession`
  (`hello-ok` + immediate `config` push, `heartbeat`→`heartbeat-ok`,
  `config-request`). Existing app contracts untouched; all 21 broker
  tests pass unchanged.
- **Identity separation:** gateway authenticates with its own enrolled
  token (broker-asserted `gatewayId`/`companyId` verified against
  locally configured expectations; mismatch ⇒ fail closed terminal).
- **Verification:** `GatewayFoundationTest` 8/8 lab tests — connect +
  config apply + broker-side link visibility; bad-token UNAUTHORIZED
  terminal; revoke push ⇒ REVOKED; device-add config v2 push; stale
  config ⇒ CONFIG_STALE (heartbeat does not refresh config age);
  bounded reconnect after broker stop terminates DISCONNECTED; expired
  token rejected at handshake; **wss loopback** with a keytool-generated
  lab PKCS12 (broker TLS + gateway truststore). No device traffic is
  forwarded; §9 steps 7C.2-C+ remain future work.

## 12. Phase 7C.2-C implementation status (authorization & operation contract)

Per instruction, 7C.2-C delivers the authorization/operation contract
**before** any device dialing (the §9 "edge dialing parity" step moves to
a later phase). No arbitrary TCP forwarding, no real devices contacted.

- **Versioned policy (broker-owned):** enrollment and `POST /admin/policy`
  carry `siteId`, `allowedOps` (closed read-only set: `routeros_read`,
  `snmp_get`, `snmp_walk`, `ssh_read`, `cpe_telemetry_read`,
  `ont_optical_read` — unknown names rejected with 400),
  `policyTtlMs`, `maxConcurrentOps` (1–16), `opTimeoutMs` (1–60s).
  Policy version = config version; updates bump it, refresh the policy
  expiry window, and push a new config frame to the linked gateway.
  Per-device policy (`deviceId`, `siteId`, `ops`) rides the existing
  device allowlist entries additively; re-adding a host:port:proto
  replaces its policy entry. `/admin/status` exposes policy state.
- **Gateway contract (`GatewayOperations.kt`):** sealed typed params per
  operation (RouterOS read path with traversal/control rejection, SNMP
  OID format + walk caps, SSH **named reading key only** — arbitrary
  commands are unrepresentable), `OperationRequest` with identity,
  single-use nonce, validity window (≤5 min TTL, ≤60s clock skew),
  origin, protocol version. `OperationDispatcher` authorizes against the
  pushed policy — gateway/company/site match, device exists and belongs
  to the gateway site, operation allowed at gateway **and** device
  scope, policy unexpired and policy age within bounds, link usable,
  origin must be APP — then enforces replay protection (nonce recorded
  only when accepted for dispatch) and resource limits (policy
  concurrency refused **before** the nonce is burned; handler bounded
  by the policy timeout on a daemon executor). Every denial returns
  before any handler runs. Authorized-but-unhandled operations return
  `HANDLER_UNAVAILABLE` (real protocol handlers are a later phase).
- **Role separation:** a gateway-role credential on the application HTTP
  pipe gets 403 (`X-Mysvcs-Role: gateway` check in `handlePipe`);
  application ops on a gateway link are refused (`unknown-gateway-op`);
  gateway-originated operation requests are denied
  (`ORIGIN_NOT_ALLOWED`); `operation-result` frames are audited by
  request id + outcome only, never payloads.
- **Verification:** `GatewayContractTest` 11/11 — all six read operations
  succeed through synthetic handlers; foreign-company, foreign-gateway,
  foreign-site (request- and device-side), expired-policy, stale-policy,
  no-policy, unauthorized-operation (gateway- and device-scope), unknown
  device, replayed nonce, expired/skewed request, gateway-origin, and
  invalid-params (bad OID, path traversal, arbitrary SSH command,
  params/type mismatch) all deny with handler counters at zero;
  concurrency limit refuses pre-handler; policy timeout bounds a slow
  handler; live in-process broker enrollment + `/admin/policy` +
  device-policy update drive real dispatch decisions. `GatewayPolicyBrokerTest`
  6/6 — config frames carry policy fields, policy update bumps/pushes v2,
  unknown ops rejected (400) at enroll and policy update, gateway role
  403 on app pipe (app role still 200), gateway link refuses app ops and
  audits operation results without payloads, status exposes policy.
  Suites: gateway 19/19, relay-server 27/27. No Android changes → no APK
  rebuild. Insecure TLS remains lab-only (`--insecure-lab-tls`, unchanged).

## 13. Phase 7C.2-D.1 implementation status (RouterOS & SNMP drivers)

Read-only protocol handlers behind the 7C.2-C dispatcher gate
(`GatewayDeviceDrivers.kt`); no other operation types gain handlers yet.

- **SNMPv2c (`SnmpReadHandler`):** minimal BER codec; only GetRequest /
  GetNextRequest PDUs are constructible (no SET exists in the code).
  Community is a per-call `CharArray` provider result, converted for the
  packet build and zero-filled afterwards; never logged. Responses are
  verified (PDU type, community, request-id, error-status) before their
  varbinds become readings (`value`/`oid` for GET; `count` + `<i>.oid`/
  `<i>.value` for WALK, stopping outside the root subtree or at
  endOfMibView; a mid-walk timeout returns the partial walk). The UDP
  transport slices receives against a deadline and checks thread
  interruption, so dispatcher cancellation is prompt. SNMPv3/USM is NOT
  implemented at the gateway yet (the Android app driver has it; gateway
  v3 is a recorded gap below).
- **RouterOS binary API (`RouterOsReadHandler`):** mirrors the app
  driver's framing (length-prefixed words, `!re`/`!done`/`!trap`
  sentences); sends ONLY `<path>/print` (+ optional validated `?query`)
  sentences. Login supports single-stage and the legacy MD5
  challenge-response second stage. Port 8729 selects TLS (context
  injectable; Main reuses the broker `--tls-store` context or the
  lab-only `--insecure-lab-tls`). Password arrives as a wiped-after-use
  `CharArray` provider result; failures surface only as fixed codes
  (`auth-failed`, `trap`, `fatal`, `timeout`, `transport-eof`,
  `connect-failed`, `cancelled`, `unconfigured`, …) via
  `DriverFailureException`, which the dispatcher maps to the FAILED
  detail without exception messages.
- **Authorization preserved:** handlers resolve the device endpoint from
  the live pushed policy (`DeviceEndpointResolver` over
  `policySnapshot()`), verify device proto (SNMP=udp, RouterOS=tcp),
  and run only after dispatcher policy/company/site/device/op checks —
  unauthorized requests never open a socket (fixture-verified).
  Timeouts: handler socket/UDP budgets are independent constants;
  the dispatcher's policy `opTimeoutMs` still bounds the overall
  result via future cancellation (the handler does not receive the
  policy deadline directly — recorded gap).
- **CLI wiring (`Main`):** `--snmp-community-env NAME`,
  `--routeros-user NAME`, `--routeros-pass-env NAME` register handlers
  (warn-and-disable when env is unset; secrets never printed).
- **Verification:** `GatewayDriverTest` 10/10 against loopback fixtures
  — a UDP SNMP agent (community-checked, GET/GETNEXT over real BER):
  GET success + provider-array wipe, WALK subtree collection, wrong
  community ⇒ sanitized timeout, unauthorized ⇒ denied with zero
  packets, interrupt ⇒ prompt `cancelled`. A scripted TCP RouterOS
  server: single-stage login + `/print` success, legacy MD5 challenge
  verified server-side, auth-failure/trap ⇒ sanitized codes (no
  password/message leakage in results), unauthorized ⇒ denied with
  zero connects, silent server ⇒ bounded timeout. Suites: gateway
  29/29, relay-server 27/27. No Android changes → no APK rebuild.
- **Remaining gaps:** SNMPv3 (USM auth/priv) at the gateway; RouterOS
  REST transport (binary API only here); per-request deadline
  propagation into handlers; credential custody beyond env/file
  (no OS keystore on the gateway host yet); no live-device verification
  (synthetic fixtures only, per instruction).

## 14. Phase 7C.2-D.2 implementation status (SSH read driver)

`SshReadHandler` (`GatewaySshDriver.kt`), still zero-dependency: a
minimal SSH-2 client subset implemented in-module.

- **Crypto/transport:** diffie-hellman-group14-sha256 key exchange
  (RFC 3526 prime), aes128-ctr + hmac-sha2-256 packet protection
  (RFC 4253 framing, packet_length in clear, MAC verified per packet),
  password auth only. Server algorithm lists are intersected against
  the client's fixed proposals (`kex-mismatch` otherwise).
- **Strict host-key pinning:** per-device-id SHA256 fingerprints
  (`SHA256:<base64-nopad>`) are mandatory — an unpinned device fails
  (`host-key-unpinned`) **before connecting**; a mismatched key fails
  (`host-key-mismatch`) after kex but **before authentication**; the
  exchange-hash RSA signature (rsa-sha2-256/512, ssh-rsa) is verified
  against the presented host key. Pin comparison is constant-time.
- **Predefined readings only:** `readingKey -> exact command` map
  validated at construction (keys charset-checked; commands single-line,
  ≤512 chars, no shell metacharacters `; & | > < $ `` `). Unknown keys
  fail (`unknown-reading`) before connecting. The exec request carries
  the mapped string verbatim — request input never becomes command text.
- **Channel discipline:** one session channel, one exec request; no
  shell/PTY/subsystem requests are ever sent, forwarding/global requests
  are never originated (server global requests answered failure when
  they ask). Exit-status captured; non-zero ⇒ `exit-status-<n>`;
  stdout capped (default 64 KiB, `output-too-large`); stderr counted
  toward the cap and discarded.
- **Deadlines/cancellation:** one overall deadline bounds connect +
  handshake + auth + exec; socket reads are sliced at 50 ms against the
  deadline and thread interruption, so dispatcher cancellation aborts
  promptly anywhere in the protocol. Password via wiped `CharArray`
  provider; failures are fixed `DriverFailureException` codes.
- **CLI wiring (`Main`):** `--ssh-user`, `--ssh-pass-env`,
  `--ssh-pins-env` (env: `deviceId=SHA256:...` comma list),
  `--ssh-commands-file` (`reading-key=exact command` lines).
- **Verification:** `GatewaySshDriverTest` 10/10 against an in-JVM
  minimal SSH server fixture (independently framed server transport,
  generated RSA host key, password auth, exec channel): dispatcher
  success with server-verified exact mapped command + wiped password
  array; pin mismatch ⇒ denied before auth (0 auth attempts); unpinned
  and unknown-reading ⇒ denied before connect (0 accepts); wrong
  password ⇒ sanitized `auth-failed`; non-zero exit, over-cap output,
  silent-server timeout, dispatcher unauthorized ⇒ zero connects;
  invalid mappings rejected at construction. Suites: gateway 39/39,
  relay-server 27/27. No Android changes → no APK rebuild.
- **Remaining gaps:** interop is fixture-verified only (no local sshd
  available to test against; real OpenSSH negotiation quirks — e.g.
  strict-kex extension, other kex/cipher/host-key algorithms such as
  curve25519/ecdsa/ed25519 — are unsupported by design in this subset);
  publickey auth not implemented (password only); per-request deadline
  still not propagated by the dispatcher (handler-local deadline);
  gateway-host credential custody beyond env/file unchanged.

## 15. Phase 7C.2-D.3 implementation status (CPE & ONT read drivers)

`GatewayCpeDrivers.kt`: CPE telemetry + ONT optical handlers behind the
7C.2-C dispatcher, endpoint flows/parsing mirrored from the Android app
CPE drivers (same codebase knowledge), hardened to gateway rules.

- **ONT optical (`OntOpticalHandler`, ONT_OPTICAL_READ):** Huawei flow
  (GetRandCount token → `/login.cgi` with token echo →
  `/html/amp/opticinfo/opticinfo.asp`, `stOpticInfo`/`stSendStatus`
  parsing, RX in dBm) and ZTE flow (`/start.ghtml` session token →
  `/login.gch` → `/getpage.gch pid=1002 opticinfo`). Devices without an
  explicit profile fail `unsupported-model` before connecting. ZTE
  firmware variants are **unverified against real hardware** (fixture
  only) — several ZTE ONT generations differ in login page flow.
- **CPE telemetry (`CpeTelemetryHandler`, CPE_TELEMETRY_READ):**
  Ubiquiti airOS (`/login.cgi` → `/index.cgi?uri=/status.cgi`: ssid,
  signal, ccq/txCcq, firmware, uptime), legacy TP-Link
  (`LoginRpm.htm` → `StatusRpm.htm`: uptime, signal), Tenda
  (`/login/Auth` → `getStatus` + `getWifi` whitelisted fields only —
  `wifiPwd`/`wifiPwd_5G` are NEVER extracted or surfaced), MikroTik CPE
  via RouterOS binary API section prints (`wireless`/`lan`/`system`+`
  identity`). **TP-Link Archer is unsupported by design** (RSA/AES
  encrypted management protocol; profile ⇒ `unsupported-model` before
  connecting) — same honest posture as the app.
- **Transport/security:** own minimal HTTP/1.1 session client (cookie
  jar, chunked/length/close bodies) over deadline-sliced sockets — one
  overall deadline per operation, prompt cancellation. TLS when the
  profile pins it or port is 443: verified `SSLContext` with HTTPS
  endpoint identification; an insecure/lab context is injectable only
  by an explicit lab caller (Main reuses the broker TLS context).
  Credentials are per-device provider results (fresh `CharArray` per
  operation, wiped after use); readings are whitelist-only maps with
  no secrets, form values, or page dumps.
- **CLI wiring (`Main`):** `--ont-profiles-env`, `--cpe-profiles-env`,
  `--cpe-credentials-env` (deviceId=vendor[:tls] / deviceId=user:pass
  comma lists; parsers unit-tested).
- **Verification:** `GatewayCpeDriverTest` 14/14 loopback fixtures —
  Huawei token-echo login + RX parse, Huawei auth-failure sanitized,
  ZTE flow, unprofiled ONT unsupported pre-connect, Ubiquiti/Tenda/
  TP-Link-legacy telemetry (incl. Tenda wifiPwd absence), MikroTik
  wireless section via binary print, Archer unsupported pre-connect,
  dispatcher-unauthorized zero-requests, silent-server bounded
  timeout, Huawei over verified-TLS loopback succeeding while the
  default-trust context fails the handshake. Suites: gateway 53/53,
  relay-server 27/27. No Android changes → no APK rebuild.
- **Remaining gaps:** ZTE ONT variants unverified (single fixture flow);
  Huawei flow mirrors the app's evidence-based scraping (field
  semantics beyond RX remain partially unlabeled, surfaced neutrally
  as in the app); TP-Link Archer deliberately unsupported (needs a
  separate RSA/AES protocol effort + authorization); per-request
  deadline propagation and gateway-host credential custody unchanged;
  no live CPE/ONT verification (fixtures only, per instruction).

## 16. Phase 7C.2-D.4-A implementation status (security & cancellation hardening)

No new protocols; all D.1–D.3 drivers preserved behind the strengthened gate.

- **Deadline propagation:** `OperationHandler.execute(request, deadlineMs)`
  (default delegates to the deadline-free form, so existing handlers/tests
  are unchanged). The dispatcher computes one overall deadline per dispatch
  (policy `opTimeoutMs`, capped by request expiry when in-window) and passes
  it into every handler: SNMP overall deadline bounds the whole walk with
  the per-exchange slice inside it; RouterOS (and MikroTik-CPE) reads go
  through `DeadlineInputStream` (50ms slices, interrupt + deadline checks,
  socket `soTimeout` mutated per slice); SSH/CPE/ONT take
  `min(propagated, handler cap)`; connect timeouts use remaining budget.
- **Cancellation:** the dispatcher tracks in-flight futures;
  `cancelActive()` interrupts handler threads (drivers unwind via sliced
  reads and close their device sockets through `use{}`). Cancellation
  surfaces deterministically as `Failed("cancelled")`
  (`CancellationException` mapped in the dispatcher). `GatewayRuntime`
  calls `cancelActive()` on: revoke frame (before link close), company-
  rejected config (policy invalidation), WS onClose/onError (link loss),
  every tick where the link is unusable or the policy snapshot has expired,
  and `stop()` (before dispatcher shutdown).
- **Raw-channel fallback prevention:** the closed read-only operation enum +
  policy/device allowlists remain the only dispatchable surface; the broker
  refuses gateway-role credentials on *every* app pipe endpoint
  (`/pipe/open`, `/pipe/udp`, heartbeat, … → 403 "gateway role forbidden")
  and gateway-link sessions accept only hello/heartbeat/config-request/
  operation-result frames (application `open` etc. → `unknown-gateway-op`).
  A denied operation therefore has no alternate raw path for a gateway
  identity.
- **Broker shutdown leak fixed:** `RelayBroker` now tracks every accepted
  WS session socket (app + gateway) and `stop()` closes them all (in
  addition to `gatewayLinks.closeAll()`), so peers observe shutdown
  immediately instead of hanging until GC.
- **Verification:** `GatewayHardeningTest` 7/7 — propagated deadline seen
  by handler (≈policy timeout), dispatcher 400ms deadline caps a real SNMP
  handler against a silent UDP agent despite its 2000ms internal timeout,
  silent-TCP RouterOS bounded by 500ms policy deadline, `cancelActive()`
  interrupts a blocked handler in <3s with `Failed(cancelled)`, unauthorized
  requests invoke the handler **zero** times, live revocation and live
  link-loss (broker stop) each cancel an in-flight operation. Relay:
  gateway-role 403 on `/pipe/open` + `/pipe/udp` with role-specific body,
  app role not role-refused, broker `stop()` closes an established client
  WS socket. Suites: **gateway 60/60, relay-server 29/29**. No Android
  changes → no APK rebuild.
- **Remaining gaps:** handlers that ignore interrupts entirely (none in-tree;
  all production drivers slice) rely on the dispatcher's future timeout;
  RouterOS connect uses the connector's own timeout param fed with the
  remaining budget; per-request deadline propagation into *future* handlers
  requires overriding the two-arg `execute`; gateway-host credential custody
  beyond env/file and live-device verification unchanged.

## 17. Phase 7C.2-D.4-B.1 implementation status (gateway credential vault)

`GatewayCredentialVault.kt` — encrypted credentials for the standalone gateway:

- **Scoping:** every entry is keyed by exact `(companyId, siteId, deviceId,
  protocol)`; the scope string is also the AES-GCM AAD, so ciphertext cannot
  be transplanted across scopes (fixture-proven). Resolution is explicit-only:
  a miss returns null and drivers fail closed as `unconfigured` — there is no
  cross-device/cross-protocol/cross-scope fallback anywhere.
- **Encryption & master key:** standard AES-256-GCM per entry (random 12-byte
  IV, 128-bit tag); username+secret sealed as one JSON plaintext blob. The
  32-byte master key is stored in a separate key file, AES-GCM-wrapped under a
  PBKDF2-HMAC-SHA256 key (210k iterations, random salt) derived from a
  passphrase read only from a named environment variable. Files are written
  atomically (temp + move) with owner-only POSIX permissions where supported.
- **Provisioning/rotation/deletion:** `gateway vault init|put|delete|list|rotate`
  CLI — secrets/passphrases via `--secret-env`/`--pass-env`/`--new-pass-env`
  only (never argv, never printed); `init` refuses to overwrite existing files;
  `rotate` generates a fresh master key, re-seals every entry, and rewraps the
  key file (optionally under a new passphrase); `list` shows scopes only.
  **There is no export/get operation by design.**
- **Driver integration:** providers became device-aware
  (`(deviceId) -> CharArray?`, null = fail-closed) across SNMP/RouterOS/SSH,
  with per-device `usernameProvider`s on RouterOS/SSH and split ONT (`ont`)
  vs CPE (`cpe`) protocol providers (explicit selection, no cross-protocol
  fallback). `VaultCredentialProviders` authorizes BEFORE resolving: company
  and site come from the live broker-pushed policy (device must be present in
  it), never from the request; unauthorized devices do not even reach
  `vault.open` (counting-vault fixture). In `Main`, `--vault-file` +
  `--vault-key-file` + `--vault-pass-env` select vault credentials with
  precedence over env credentials for the same driver (never merged); a vault
  that fails to load aborts startup fail-closed. Opened secrets are fresh
  `CharArray` copies owned/wiped by callers.
- **Verification:** `GatewayCredentialVaultTest` 8/8 — exact-scope roundtrip,
  cross-scope misses, opened-copy mutation isolation, rotation (old passphrase
  rejected, secrets intact, deletion works), tampered ciphertext fails closed,
  transplanted ciphertext fails AAD, persisted files contain neither secret
  nor username, wrong passphrase cannot unwrap, provider authorization-before-
  resolution (vault open-count unchanged for unauthorized devices), and a real
  SNMP GET against a loopback agent authenticated solely from the vault
  (missing protocol credential => `unconfigured`, zero packets). CLI smoke:
  init/put/list via `:gateway:run`. Suites: **gateway 68/68, relay-server
  29/29**. No Android changes → no APK rebuild.
- **Remaining gaps:** passphrase custody is operator/env responsibility (no OS
  keystore integration for the standalone JVM gateway yet); vault file has no
  multi-process locking (single gateway process assumed); per-entry usernames
  are sealed with the secret (list shows scopes only by design); SSH host-key
  pins remain env-configured (not vault entries); live-device verification
  unchanged (fixtures only).

## 18. Phase 7C.2-D.4-B.2 implementation status (protocol security audit & hardening)

Audit findings were verified against the code and fixed where a real gap
was found; everything below is fixture-proven. No new protocols.

- **TLS hostname verification (gap found & fixed):** RouterOS `defaultConnect`
  previously created a raw `SSLSocket` with **no endpoint identification** —
  chain-validated but hostname-blind. It now enforces HTTPS endpoint
  identification (+ SNI for DNS names, `startHandshake`) like the CPE/ONT
  client (which already enforced endpoint ID and now also sends SNI).
  The broker's own device-HTTPS path (`httpGetOnce`) had the same gap in
  verified mode and is fixed identically. New fixture: a *trusted* cert issued
  for `wrong.example` is now rejected when connecting to 127.0.0.1, while a
  cert with SAN `ip:127.0.0.1` completes the RouterOS read. The wss gateway
  link relies on JDK HttpClient verification (verified default context).
- **Insecure TLS restricted to loopback labs:** `--insecure-lab-tls`
  (gateway) now refuses to start unless the broker host is loopback;
  `--insecure-lab-tls-to-devices` (broker) refuses unless the broker binds
  loopback. Trust-all contexts remain available only inside those explicit
  lab modes (and in tests' injected lab contexts).
- **Identity separation (gap found & fixed):** the link tracker verified
  company but never gateway identity. It now takes `expectedGatewayId`:
  a foreign gatewayId at `hello-ok` or in a config push terminates the link
  as CONFIG_REJECTED (config path returns the new `REJECTED_IDENTITY`,
  cancelling in-flight ops before socket close). Broker-side separation
  (gateway-role 403 on all app pipes, gateway links accept only gateway
  frames, dispatcher binds request gatewayId/company/site) was already in
  place and re-verified by the existing suites.
- **SSH hardening:** legacy `ssh-rsa`/SHA1 host-key *signatures* are now
  rejected (`host-key-type-unsupported`) and removed from client proposals;
  only rsa-sha2-256/512 signatures verify (the `ssh-rsa` key-blob format is
  unchanged). Negotiation offers exactly one approved suite
  (dh-group14-sha256 / aes128-ctr / hmac-sha2-256 / rsa-sha2 host keys) and
  the peer must contain it — the client never speaks anything else, so no
  downgrade path exists. Approved commands remain the construction-validated
  predefined map only (single exec channel, no shell/PTY/forwarding).
  Fixture: a SHA1-signing server is rejected with **zero** auth attempts.
  *Library note (honest):* the zero-dependency minimal SSH subset was kept
  rather than swapping to JSch in this phase — it implements exactly one
  approved suite with strict pinning and signature verification, and a
  library swap would expand scope and regression risk; JSch remains the
  recorded option if broader interop (curve25519/ed25519/publickey) is ever
  authorized. Unsupported by design: non-RSA host keys, publickey auth,
  curve25519/ecdh kex.
- **Cancellation on policy shrink:** the dispatcher tracks
  `(deviceId, operation)` per in-flight future; `cancelActiveWhere` cancels
  only ops the current policy no longer authorizes. The runtime invokes it
  on every applied config and every tick (backstop), so an admin policy
  update that removes a device or operation cancels the blocked read
  immediately — fixture-proven live (policy update removing `routeros_read`
  cancels the in-flight op with `Failed(cancelled)`).
- **Vault permissions & crash-safe rotation:** `load` now refuses
  group/other-accessible vault or key files where POSIX permissions exist
  (best-effort skip on non-POSIX filesystems). Vault and key files carry a
  shared `keyId` fingerprint of the master key; a mismatch (e.g. rotation
  interrupted between the two writes) refuses load with recovery guidance
  instead of silent data loss. CLI `rotate` snapshots the previous pair to
  `.bak` files first, then writes vault-then-key; restoring the `.bak` pair
  recovers the pre-rotation state (fixture-proven).
- **Verification:** `GatewaySecurityHardeningTest` 11/11 (1 POSIX-permission
  test assumption-skipped on Windows), SSH SHA1 test added to
  `GatewaySshDriverTest`, relay loopback-gate test added. Suites:
  **gateway 80 tests 0 failures (1 skipped), relay-server 30/30**. No Android
  changes → no APK rebuild.
- **Remaining risks (honest):** TLS trust still depends on the operator-
  supplied PKCS12/default trust store contents; SNI is omitted for IP-literal
  hosts (SAN matching applies); SSH custom subset lacks modern kex/host-key
  types (see library note); vault permission enforcement is POSIX-only
  (Windows relies on ACLs/EFS operator-side); rotation crash window is
  detectable+recoverable via `.bak`, not transactional; no live-device
  verification (fixtures only).

### 19. Phase 7C.2-D.4-C.1 — SNMPv3 USM read transport (GET/WALK)

Status: **implemented and tested** (`GatewaySnmpV3.kt`, `GatewaySnmpV3Test` 12/12;
no live device verification). SNMPv3 is an explicit per-deployment profile:
when configured, the v3 handlers are registered **instead of** v2c (no
downgrade fallback anywhere), and noAuth profiles fail closed.

- **USM discovery per operation**: empty-engineId discovery learns
  engineId/boots/time; responses must carry the discovered engineId, a
  **non-decreasing** boots/time (older values → `stale-engine-time`), and the
  exact request msgId (`response-id-mismatch`). Report PDUs surface as
  `usm-report` (diagnostic codes only; never messages/secrets).
- **Authentication**: SHA1 (12-byte authParam) or SHA-256 (24-byte, RFC7860)
  selected by `--snmp3-sha256`/provider config. Response MAC is verified in
  constant time **before** the privacy-flag check; wrong passwords →
  `auth-failed`. AES-128-CFB privacy with a SecureRandom salt (the Android
  reference's `nanoTime` salt practice was not carried over), full 32-bit
  boots/time IVs, and a hard downgrade rule: a plaintext or unexpectedly
  encrypted response to the configured profile →
  `security-level-mismatch`, even with a valid MAC.
- **Authorization before network**: per-device OID allowlist prefixes
  (`--snmp3-oid-allowlist-env` `dev=prefix|prefix;dev2=prefix`, or the vault
  scope) are checked **before** credentials are resolved and before any
  packet is sent; a device with no allowlist is entirely denied
  (`oid-not-allowed`, zero packets — tested). GET/WALK semantics mirror the
  v2c handler's output shape and deadline/cancellation behavior; there is
  **no SET** (client builder refuses non-GET/GETNEXT tags).
- **Credentials**: vault scope `snmpv3` (username = USM user; secret format
  `authPassword` or `authPassword:privPassword`) via
  `VaultCredentialProviders.snmpV3CredentialProvider()` — authorized from the
  live policy before the vault is opened (B.1 property), no fallback; or the
  global env profile (`--snmp3 --snmp3-user --snmp3-auth-pass-env
  [--snmp3-priv-pass-env] [--snmp3-sha256]`). Credentials are wiped after use.
- **Interop honesty**: the fixture shares the codec's key localization, so
  SHA-256/AES interop with third-party agents is unverified; DES privacy and
  SHA-224/SHA-384/SHA-512 auth are not implemented (AES/SHA1/SHA256 only).

Suite after C.1: gateway 92 tests (12 new), relay-server 30 — all passing
(1 POSIX-permission skip on Windows).

### 20. Phase 7C.2-D.4-C.2 — RouterOS REST (HTTPS GET) read transport

Status: **implemented and tested** (`GatewayRouterOsRest.kt`,
`GatewayRouterOsRestTest` 14/14; no live device verification). REST is a
**separate operation** (`routeros_rest_read`) and handler — the binary API
handler, SNMPv2c/v3, SSH and CPE/ONT drivers are untouched, and there is no
automatic fallback between REST and binary in either direction (REST is
registered only with explicit `--routeros-rest` enablement).

- **HTTPS only, verified**: connections use a verified SSLContext with HTTPS
  endpoint identification (hostname/IP SAN) and SNI, same posture as the
  RouterOS binary TLS path (B.2). A trusted certificate issued for the wrong
  host is rejected at handshake (`connect-failed`); an IP-SAN certificate is
  accepted (both fixture-tested with real keytool certificates). Plain HTTP
  is not an option at this layer.
- **GET only**: the handler constructs nothing but `GET` requests with Basic
  auth and `Accept: application/json` (mirroring the Android REST channel).
  Write verbs are unrepresentable; **redirects are refused**
  (`redirect-rejected`, never followed — fixture-verified single request).
  401/403 → `auth-failed`, other non-2xx → `http-error`, a 2xx error payload
  → `device-error`.
- **Explicit endpoint allowlists**: per-device `/rest/...` prefixes
  (`--routeros-rest-allowlist-env`, `dev=/rest/system|/rest/ppp/active`)
  are authorized **before** credentials resolve and before any packet is
  sent; a device with no entry is entirely denied (`endpoint-not-allowed`,
  zero connections — tested). Matching is at segment boundaries with
  traversal/encoding shapes refused in both params validation and the
  matcher. No allowlist is implied even though the app's read paths
  (/rest/system/resource, /rest/system/identity, /rest/ppp/active,
  /rest/interface, registration tables) are the expected contents.
- **Credentials**: device-scoped vault scope `routeros-rest` via the
  policy-checked providers (authorized from the live policy before the
  vault opens; a miss never falls back to env), or the env RouterOS
  user/pass when no vault is configured. Passwords are wiped after the
  Basic header is built; credentials are never logged or returned.
- **Deadlines/cancellation**: one propagated deadline bounds
  connect+request+read through the deadline-sliced HTTP session shared
  with the CPE drivers; revocation/policy-shrink cancellation behaves
  exactly as for the other handlers (silent-server fixture bounded).
- **Output**: RouterOS JSON (array or single object) flattened like the
  binary handler (`rows`, single-row unprefixed, multi-row `idx.key`);
  scalar fields only, 256-field per-row cap, nested values dropped.
- The shared `GatewayHttpSession` gained a validated extra-headers
  parameter (CR/LF injection refused); CPE/ONT behavior is unchanged.

Suite after C.2: gateway 106 tests (14 new, 1 POSIX skip), relay-server 30 —
all passing. The broker's closed op set gains `routeros_rest_read`
(additive only).

### 21. Phase 7C.2-E.1-A — Broker-to-gateway typed operation routing

Status: **implemented and tested** (`/pipe/operation` + `/pipe/operation-cancel`
in RelayBroker, pending-op correlation in `GatewayLinkRegistry`,
`GatewayOperationRoutingTest` 10/10 end-to-end; no Android changes yet).

Flow: an authenticated application client POSTs a typed operation to the
broker; the broker authorizes it against the enrolled record, forwards one
`operation-request` frame over the connected gateway's authenticated WS
link, and returns the gateway's correlated `operation-result`. Typed
operations **never** use the raw pipe channels and the broker never dials
devices for them (no raw fallback, by construction).

- **Authority from the record, not the client**: gatewayId/companyId/siteId
  are derived from the authenticated enrollment; client-supplied values may
  only match (mismatch → 403 `gateway-mismatch`/`company-mismatch`/
  `site-mismatch`). Device must appear in the record's device list, the
  operation in both the gateway policy and the device's op set; unknown
  operations are rejected against the broker's closed set (400). Gateway
  dispatcher re-authorizes everything independently (defense in depth).
- **Liveness gates**: expired policy → 403 `policy-expired`; no live link →
  503 `gateway-offline`; heartbeat older than the broker stale window →
  503 `gateway-stale` (heartbeat-based, so app-pipe activity cannot mask a
  dead gateway). Revoked gateways fail authentication outright, and any
  in-flight pendings complete as `failed/gateway-revoked`.
- **Correlation + deadlines**: broker-issued/validated requestId (duplicates
  in flight → 409), fresh broker nonce per submission, per-gateway
  concurrency cap from policy, effective timeout = min(client, policy)
  stamped into issued/expires. Results are matched by requestId **and**
  link identity — a gateway can only answer its own requests.
- **Cancellation**: broker timeout or `POST /pipe/operation-cancel` sends
  `operation-cancel`; the gateway now dispatches off its WS listener thread
  (previously a blocking dispatch starved later frames, including cancels)
  and `OperationDispatcher.cancelRequest` interrupts exactly that handler.
  The gateway's `failed` frame now carries its fixed-vocabulary `detail`
  (e.g. `cancelled`) so the outcome is visible end-to-end.
- **Response-field allowlist**: forwarded params are rebuilt field-by-field
  per operation (unknown fields dropped); result readings are sanitized at
  broker ingress — reading-key shape allowlist, credential-looking keys
  (`password`/`token`/`secret`/…) and non-scalars dropped, size/field caps —
  before anything reaches the application client (fixture-verified: a
  handler returning `password`/`auth_token` fields leaks neither).
- **Result mapping**: ok→200 (filtered reading), denied→403+reason,
  handler-unavailable→503, timeout→504, failed→502+detail, submitting-side
  timeout→504 with cancel sent. Audit lines carry ids/outcomes only.

Suite after E.1-A: gateway 116 tests (10 new, 1 POSIX skip), relay-server
30 — all passing. The app-side client for `/pipe/operation` is a later
phase (no Android changes here).

### 22. Phase 7C.2-E.1-B — Android typed remote operation client

Status: **implemented and tested** (`RemoteOperationClient.kt`,
`NocPhase7C2E1BTest` 9/9; app 126/126, gateway 116/116, relay 30/30).
Debug APK SHA-256 `d475197ba364a7d39fb69958c9f9d0a17258b18e343e518537c5afe4231beac1`.
Phone on-device verification still pending (no device connected).

- **Typed requests, no credential surface**: `RemoteOperationParams` mirrors
  the closed read-only contract (RouterOS binary/REST reads, SNMP
  GET/WALK, SSH named readings, CPE telemetry sections, ONT optical).
  `RemoteOperationRequest` has deviceId/operation/params/scope/timeout/
  requestId only — there is no field that can carry a device credential,
  and client-side validation (same shapes as broker/gateway) refuses
  malformed shapes before any network call.
- **Existing auth/settings/tracking reused**: the client reads the
  hot-swapped `ConfigurableRelayTransport` endpoint config whose token the
  ViewModel decrypts from Keystore ciphertext (7C.1); token is memory-only,
  never logged/persisted by this client. Outcomes feed the shared
  `RelayConnectionTracker` (success → CONNECTED with heartbeat refresh,
  401 → sticky UNAUTHORIZED, transport failure → failure counting), and
  the VM wires `remoteOperationClient` with the active-company provider.
  No raw relay fallback: this client only ever calls `/pipe/operation`
  and `/pipe/operation-cancel`.
- **Correlation + accurate states**: response requestId/operation must
  match the submission or the reading is discarded (`ProtocolError`).
  Broker outcomes map distinctly — Denied(reason), GatewayOffline vs
  GatewayStale, HandlerUnavailable, Timeout, DuplicateRequest,
  Failed(fixed-vocabulary detail), AuthFailed, Unconfigured,
  InvalidRequest, TransportFailure.
- **Deadlines/cancellation**: timeoutMs validated (100ms–60s) and bounds
  connect/read/call; coroutine cancellation aborts the OkHttp call and
  best-effort posts `/pipe/operation-cancel` in a NonCancellable scope so
  broker/gateway unwind the operation (fixture-verified). Explicit
  `cancel(requestId)` is also exposed.
- **Company isolation**: companyId comes from the request or the VM's
  active-company provider and is sent for broker record verification; the
  client never treats client-supplied scope as authority.
- Direct-LAN transport, probe coordinator and all subscriber interfaces
  are untouched; the client is additive and currently uncalled by UI
  (engine/UI integration is a later phase).

### 23. Phase 7C.2-E.2-A — End-to-end remote operation verification

Status: **verified end-to-end, no mock broker** (`NocPhase7C2E2ATest` 8/8).
Full chain in one JVM test process: real Android `RemoteOperationClient`
→ real `RelayBroker` (`/pipe/operation`) → real `GatewayRuntime` over its
authenticated WS link → real RouterOS binary / SNMPv2cv handlers →
synthetic loopback device fixtures (RouterOS TCP agent, SNMP UDP agent)
→ sanitized reading in the Android outcome. The gateway and relay modules
are test-only classpath dependencies of the app tests (never packaged
into the APK).

Verified: RouterOS read (device login counted, tracker CONNECTED);
SNMP GET (agent observed the fixture community, value returned);
credential-looking device field (`password`) stripped at broker ingress so
nothing sensitive reaches the Android reading; company isolation
(other-company client → `Denied(company-mismatch)`, zero device contact);
unauthorized device/operation denied before dispatch; correlated
requestIds on every success; deadline → `Timeout` within bound;
explicit cancel → gateway handler interrupted (`Failed(cancelled)`);
revocation → next call `AuthFailed` with tracker UNAUTHORIZED.

**Confirmed integration defect found and fixed (only fix this phase):**
handler-level deadline expiry surfaces end-to-end as gateway
`failed/detail=timeout` (driver timeout codes), which the Android client
classified as generic `Failed`. `RemoteOperationClient` now maps
`failed/timeout` to the accurate `Timeout` outcome. No other defects were
confirmed; LAN functionality and subscriber interfaces untouched.

Suite after E.2-A: app 134/134 (8 new), gateway 116/116 (1 POSIX skip),
relay-server 30/30. Debug APK SHA-256
`5a99aec23b9d57ee775734558430e71dff89d6a2d3623ba640b15dd642cca4a2`
(Android changed by the mapping fix, hence rebuilt). On-device phone
verification still pending (no device connected).

### 24. Phase 7C.2-E.2-B — Remaining-protocol end-to-end verification

Status: **verified end-to-end, no mock broker** (`NocPhase7C2E2BTest` 8/8
Robolectric + `NocPhase7C2E2BRestTlsTest` 2/2 plain JUnit). Same real chain
as E.2-A (Android `RemoteOperationClient` -> real `RelayBroker` -> real
`GatewayRuntime` -> real gateway drivers -> synthetic loopback device
fixtures -> Android outcome), extended to the remaining drivers:

- **RouterOS REST** over verified TLS (HTTPS endpoint identification,
  IP-SAN keytool fixture): GET-only, Basic auth observed by fixture,
  `password` device field stripped at broker ingress; non-allowlisted
  path refused pre-network (`endpoint-not-allowed`, zero fixture
  requests); plain-HTTP endpoint and untrusted-certificate endpoint both
  fail `connect-failed` with zero HTTP requests reaching the fixture.
  The TLS-success tests run as plain JUnit because Robolectric's sandbox
  cannot host a TLS server socket (Conscrypt module access; SunJSSE
  class-init broken in-sandbox); a test-only real `org.json` dependency
  and a test-JVM `--add-opens java.base/java.net` arg support this
  (Conscrypt installed by earlier Robolectric tests in the shared fork
  reflectively reads `InetAddress` during handshakes). Test-scope only;
  no production changes.
- **SNMPv3 authPriv (SHA-1/AES)**: real USM discovery, HMAC verification
  and AES-CFB decryption in the fixture agent; value returned end-to-end;
  wrong signing key -> `Failed(auth-failed)`.
- **SSH**: DH group14-sha256 / aes128-ctr / hmac-sha2-256 fixture server,
  pinned RSA host key; named-reading exec returns stdout + exit 0, no
  credential in the outcome; wrong pin -> `Failed(host-key-mismatch)`
  with zero authentication attempts; hanging server + client cancel ->
  `Failed(cancelled)` (gateway handler interrupted).
- **Ubiquiti CPE telemetry**: session login then status fetch observed
  by the fixture; whitelisted fields (ssid/ccq/signalDbm) returned.
- **Huawei ONT optical**: token -> login -> optic-info flow observed;
  `rxDbm=-22.5` parsed and returned.

No integration defects were confirmed in production code this phase; the
only fixes were test-environment (TLS provider/module access and an
orderly-close race in the TLS fixture). LAN functionality and subscriber
interfaces untouched.

Suite after E.2-B: app 144/144 (10 new), gateway 116/116 (1 POSIX skip),
relay-server 30/30. No Android production changes, so the debug APK is
unchanged from E.2-A: SHA-256
`5a99aec23b9d57ee775734558430e71dff89d6a2d3623ba640b15dd642cca4a2`.
Remaining gaps unchanged: live (non-fixture) verification, SNMPv3
SHA-256/DES interop, publickey/curve25519 SSH, on-device phone check.

### 25. Phase 7C.2-E.3-A — Device monitoring integration

Status: **integrated and verified through the production call path**
(`NocPhase7C2E3ATest` 5/5). `LiveNetworkProbeCoordinator` now accepts
`remoteOperationClientProvider` + `remoteMappingsProvider`; the ViewModel
wires its live `remoteOperationClient` (hot-swapped relay settings) and an
explicit `remoteDeviceMappings` config (empty by default — no mappings are
fabricated; an authorized settings surface can populate it later without
coordinator changes). Both the coordinator sweep and the single-node
refresh (`probeSingleNodeAndPersist`) share the path via `attemptProbeOnce`.

Behavior contract:
- A node with an explicit `RemoteDeviceMapping` is polled remotely **only
  when the direct LAN route is not verified**; verified direct LAN always
  takes the existing paths unchanged.
- Company/site scope is checked against the mapping before dispatch
  (mismatch = fail-closed error outcome, zero network activity). The
  broker still derives authority from its enrolled record.
- Remote results are final for the attempt: success maps only genuinely
  returned fields (firmware/cpu/uptime/signal/ccq/temperature/optical)
  onto the node with source `REMOTE_GATEWAY_RO`, quality VALID,
  freshness MEASURED, poll timestamp and measured duration as latency.
  Any failure (denied/auth/timeout/handler/transport) persists DEGRADED
  (OFFLINE past the failure threshold) + MISSING_INTERIM + STALE/UNKNOWN
  freshness with the accurate outcome in the summary — **never** falling
  back to raw relay channels, LAN probing via the routing transport, or
  another protocol path.
- Confirmed defect fixed in the shared freshness derivation: a failed
  poll's attempt timestamp made `refreshNodeFreshness` claim MEASURED;
  MISSING_INTERIM nodes now persist STALE/UNKNOWN (all suites green).

Verified with fixtures (real broker + gateway + RouterOS device):
measured telemetry persisted from a sweep; broker denial and scope
mismatch fail closed with counting-transport proof of zero socket/LAN
activity and zero device contact; verified LAN route bypasses remote
entirely (LAN source persisted, fixture untouched); single-node refresh
uses the same remote path. UI and subscriber screens unchanged.

Suite after E.3-A: app 149/149 (5 new), gateway 116/116 (1 POSIX skip),
relay-server 30/30. Debug APK SHA-256
`15cc67e9573631f2cee460efe645a6cf6695e6dcf1120af085bca6f1794a2020`.
Remaining gaps: mappings have no settings UI yet (explicit config only);
live (non-fixture) verification and on-device phone check outstanding.

### 26. Phase 7C.2-E.3-B — Subscriber telemetry & analytics integration

Status: **integrated and verified through the production path**
(`NocPhase7C2E3BTest` 2/2). Remote CPE/ONT polls (E.3-A coordinator path)
now feed the exact records subscriber screens/analytics already render:

- **CPE**: genuine Ubiquiti readings (signal/CCQ/firmware/uptime) persist
  onto the subscriber-bound CPE_ONT node and its telemetry points;
  `SubscriberAnalyticsEngine` resolves them company-scoped (latest signal
  -58 dBm, CCQ 92% in the fixture verification) for the existing wireless
  card/chart. No tower/AP totals are substituted.
- **ONT**: an explicit `RemoteDeviceMapping.onuId` makes a successful
  Huawei optical read persist the mapped ONU (company-verified) plus an
  `OpticalReadingSample` (source REMOTE_GATEWAY_RO, MEASURED) — the same
  series the optical chart uses for LAN OLT polls. A reading without Rx
  produces no sample (never fabricated).
- **Failure honesty**: dropped-device polls persist DEGRADED/OFFLINE +
  MISSING_INTERIM with the last genuine signal/CCQ/Rx preserved verbatim
  (not zeroed, not re-measured), ONU freshness STALE with the last Rx kept
  and the failure recorded in `lastDownReason`; the node summary carries
  the persisted `Remote gateway probe failed: ...` detail. Zero raw/LAN
  fallback sockets (counting transport), zero device contact on denial
  paths from E.3-A unchanged.
- **Status distinction**: analytics now carries `subscriptionStatus`
  (subscriber record), `sessionStatus` (resolved PPPoE session, shared
  resolver), `deviceReachability` (CPE/ONT node state) and
  `remoteLinkState`/`remoteFailureDetail` (gateway poll outcome) as
  separate fields — verified ACTIVE subscription + ACTIVE session
  coexisting with OFFLINE reachability and FAILING remote link. The
  wireless card gained reachability/remote-gateway rows; layout and all
  other screens unchanged. Cross-company subscriber resolves to no CPE,
  no optical readings, UNKNOWN reachability.

Noted during verification (no production change): the gateway Ubiquiti
handler treats an HTTP 500 status page as an empty-but-successful
telemetry map (`httpStatus=500`, absent fields simply not extracted) —
the app side preserves last values for absent fields, so no fabricated
or zeroed readings result either way.

Suite after E.3-B: app 151/151 (2 new), gateway 116/116 (1 POSIX skip),
relay-server 30/30. Debug APK SHA-256
`a29bf8b886921efcb58e43c2bc45ccd3af4213aea5446d98b6da651d495feb81`.
Remaining gaps: live verification; CCQ/signal history charts depend on
accumulated scoped points over time (latest-only until then, as labeled
in the existing UI).


## 27. Phase 7C.2-E.3-B.1 — telemetry accuracy & reachability fix (2026-12-11)

**Defect confirmed (in the E.3-B fixture, before the fix):** a Ubiquiti CPE
answering HTTP 500 on `/index.cgi` produced a gateway `Success` reading map
containing only `vendor`/`httpStatus` — no signal, CCQ, firmware, or uptime —
which the app then applied as a genuine measurement. A device error page was
indistinguishable from telemetry.

**Gateway fix (`GatewayCpeDrivers.kt`):** two shared guards in the CPE/ONT
drivers — `requireSuccessStatus` (401 stays `auth-failed`; any other non-2xx
is `http-<status>`, never parsed as data) and `requireGenuineReading`
(`empty-reading` when no measurement key is present). Applied and audited:

- Ubiquiti status page: non-2xx rejected; genuine keys
  ssid/ccq/txCcq/firmware/uptime/signalDbm.
- Tenda `getStatus`: non-2xx rejected; genuine ssid/signal/wifi keys.
- TP-Link legacy `StatusRpm.htm`: non-2xx rejected after the existing
  password-page auth heuristic; genuine uptime/signalDbm.
- Huawei ONT: login 401/`>=400` explicit; opticinfo non-2xx rejected;
  missing Rx ⇒ `empty-reading` (previously a success map with vendor only).
- ZTE ONT: login `>=400` explicit; page non-2xx rejected; missing Rx ⇒
  `empty-reading`.
- MikroTik CPE (RouterOS binary in the CPE handler): zero rows **and** no
  system identity ⇒ `empty-reading` (a zero-row answer with an identity is a
  genuine empty query result and still succeeds gateway-side; the app guard
  below still blocks freshness renewal from content-free maps).

RouterOS binary/REST read handlers (`GatewayDeviceDrivers`,
`GatewayRouterOsRest`) intentionally keep empty-result-set successes — an
empty collection is a legitimate query answer — but the app-side guard makes
them unable to renew freshness. SNMP/SSH handlers already require their
value/stdout payloads; blank payloads are likewise blocked app-side.

**Tests (gateway):** `GatewayCpeDriverTest` +3 — Ubiquiti HTTP-500 status
page ⇒ `Failed/http-500`, Huawei opticinfo HTTP-500 ⇒ `Failed/http-500`,
ZTE page without Rx ⇒ `Failed/empty-reading` (fixture flags `ubiquiti500`,
`huaweiInfo500`, `zteNoRx` in `VendorHttpFixture`).

**App defense-in-depth (`RemoteDeviceProbe.isGenuineReading`):** a success
map is a measurement only if some genuine key (telemetry names, SNMP `value`,
or OID keys starting `.`) has a non-blank value; `vendor`/`httpStatus`/`rows`
alone or an all-blank map is not. The coordinator converts non-genuine
successes to the `empty-reading` failure path **before** any persistence:
no freshness renewal, no optical sample, last genuine values and original
timestamps preserved.

**Reachability honesty (`remoteFailureOutcome`):** a remote poll failure
(gateway unreachable, auth failure, transport error, device HTTP error,
empty reading) now **never** confirms an outage: `rawReachable` keeps its
last measured value and state caps at `DEGRADED` (RCA's MISSING_INTERIM
rule), with the failure count still incrementing so `remoteFailureOutcome`
summaries/incident counters remain visible. Only direct measurement
evidence can mark a node OFFLINE — remote failures therefore cannot
aggregate into false outages in RCA. Failure details stay distinct
(`http-500`, `empty-reading`, `auth-failed`, `timeout`, …) and surface in
analytics (`remoteLinkState=FAILING`, `remoteFailureDetail`); no failure
path falls back to raw relay/LAN probing (unauthorized-fallback guard
unchanged, asserted by zero socket/TCP counts in the new test).

**App test:** `NocPhase7C2E3BTest.http500PagesDoNotRenewFreshnessOrCreateSamples`
(real gateway 500 pages via the full coordinator→Room→analytics path):
signal/CCQ/Rx preserved, exactly the original optical sample/timestamp,
ONU `STALE`, `remoteLinkState=FAILING`, detail contains `http-500`, zero
fallback sockets; the transport-drop failure test now asserts
`deviceReachability=DEGRADED` exactly.

**Verification:** `:app:testDebugUnitTest` **152/152**, `:gateway:test`
**119/119** (1 pre-existing POSIX skip), `:relay-server:test` **30/30**.
APK SHA-256 `94b81ad6fd0c69d666330eac2478412c44dfaa6b3ce9c6b352b85637dc054f3e`.
