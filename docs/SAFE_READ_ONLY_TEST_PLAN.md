# Safe Read-Only Test Plan — Isolated Diagnostic Mode (Phase 7B.3)

All execution in 7B.3 was synthetic (loopback fixtures / Robolectric). No live device, LAN scan, or original-app interaction occurred.

## Safety contract (enforced in `SafeDiagnosticRunner`, not just UI)

1. **Manual approval**: `approved=false` → BLOCKED step, zero traffic.
2. **Allowlist**: loopback + private IPv4 (incl. `*.local/.internal/.wg`, CGNAT 100.64/10) auto-allowed; PUBLIC/hostname only on exact string match in allowlist (default empty).
3. **Rate limit**: ≥10 s between runs per host (per runner instance); violation → BLOCKED `rate-limit` step.
4. **Timeouts**: TCP gate 3 s budget, protocol read 6–7 s; cooperative cancellation honoured.
5. **Read-only ops only**: RouterOS identity print · REST GET identity · SNMP GET sysDescr · SSH = TCP reachability only (no auth attempt in diagnostic mode).
6. **Sanitization**: secrets/usernames stripped, `password|secret|token|community =…` masked, newlines flattened, ≤200 chars. Rendered report cannot contain the entered password (asserted in test).

## Test matrix (executed — `NocPhase7B3Test`, 6 tests)

| # | Case | Fixture | Expected / asserted |
|---|---|---|---|
| 1 | Validation table | pure functions | host classes; PORT_UNUSUAL; USERNAME/SECRET_REQUIRED; SSH_PIN_REQUIRED; SNMPV3_PRIV_SECRET; azimuth/freq/width/MAC; default ports 8728/8729/161/22 |
| 2 | Policy gates | Direct transport, closed loopback port | unapproved→blocked; public w/o allowlist→blocked; allowlisted public→allowed; 2nd run→rate-limited; sanitize masks secrets |
| 3 | RouterOS diagnostic | loopback binary-API fixture server | allowed; ≥1 TCP gate + ≥1 socket via CountingTransport; identity step OK; report excludes secret |
| 4 | Coordinator SSH branch | in-memory Room + counting transport; closed port (no-pin), listening plain-TCP socket (pinned) | no-pin: DEGRADED persisted, **0 sockets, 0 TCP** (pin checked pre-traffic), summary "pin missing… Not an outage"; pinned: executor socket opened via transport, result not SSH-sourced |
| 5 | Tower auto-arrange | pure snapshot data | roles/levels correct (links top, APs mid, router/switch cabinet), sector azimuths 10°/190° preserved, idempotent skip |
| 6 | Pin persistence | in-memory Room v4 | pin round-trips; blank-pin edit preserves stored pin + secret |

## Manual on-device acceptance (OUR app only, Guest) — done 7B.3

Installed debug APK on phone `dd0bd404`; Guest login (Arabic RTL) → Devices → NOC (live Room mode) → `Safe Diagnostic` chip opened dialog (protocol chips RouterOS API 8728/8729 · REST · SNMPv2c/v3 · SSH, port auto, Run disabled until approval). **Run was not executed on device** (no authorized target). App returned to launcher afterwards.

## Future authorized live test (requires separate explicit authorization)

1. Lab/owner device on isolated LAN; profile saved with correct RO credentials (+ SSH pin via `ssh-keygen -lf`).
2. Safe Diagnostic (approval + allowlist if public) → expect identity step OK, sanitized report.
3. Enable monitoring profile for that device only → bounded sweep → telemetry source/mode labelled honestly; unreachable ⇒ DEGRADED/UNKNOWN, never "outage" without corroboration.
4. Relay path only with owner's own gateway endpoint configured.
