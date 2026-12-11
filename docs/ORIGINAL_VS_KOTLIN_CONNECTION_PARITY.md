# Original vs Kotlin — Connection/Configuration Parity (Phase 7B.3 delta)

Baseline: `MASTER_FEATURE_PARITY_MATRIX.md` (7B.2). This file records only the 7B.3 connection-configuration delta.

| Capability (original evidence) | Kotlin status after 7B.3 | Evidence |
|---|---|---|
| Add-device form: name*, type* (default routers), manufacturer* (default MikroTik), model, location, region+Manage, IP*, MAC, protocol (optional; ICMP w/o creds) | IMPLEMENTED — Devices form carries model/region/protocol chips + validation; ICMP-only chip when protocol blank | `DevicesScreen`, `DeviceConfigValidation.validateNodeInput`, `NetworkDevice.model/region/managementProtocol` (additive) |
| Per-device credential profiles on phone (host/port/user/secret, SNMP priv) | IMPLEMENTED + VERIFIED — Keystore-encrypted, RO-enforced; Room v4 migration preserves rows | `saveCredentialProfile`, `MIGRATION_3_4`, tests 7B3-6 |
| SSH connection path (original: SSH supported; wire details server-mediated) | IMPLEMENTED (clean-room) — JSch via transport socket factory, **SHA256 pin fail-closed before any traffic**, vendor RO commands | Coordinator SSH branch; tests 7B3-4 (no-pin: 0 sockets/0 TCP; pinned: socket via transport) |
| RouterOS API 8728 / REST / SNMP ports & ops | IMPLEMENTED + VERIFIED (7B.1/7B.2) — unchanged | `NocPhase7B2Test` |
| Tower builder auto-arrange (shape-from-model, role-from-mode, links top / sectors rings / cabinet bottom, direction from name) | IMPLEMENTED + VERIFIED — `TowerAutoArrange`, idempotent, sector azimuth preserved, spread only explicit azimuths | Test 7B3-5; UI `tower_auto_arrange_btn` |
| Link editor master/slave + fiber tab (`kind=fiber`, flip) | IMPLEMENTED (7B.1) — unchanged | Tower builder screens |
| Azimuth helpers (`normDeg/angleGap/hintAzimuthFromText/spreadApart/naturalCompare`) | IMPLEMENTED (7B.1) — hint now restricted to directional devices in arranger | `TowerAzimuth…`, test 7B3-5 |
| Remote access via server `.ovpn` relay (WSS mux + HTTP pipe) | PARTIAL/BLOCKED — operator-owned relay only, disabled+fail-closed by default; no profile/token extracted or reused | Transport settings; matrix row 76 |
| One-shot manual connection test to a device | IMPLEMENTED (safer superset) — Safe Diagnostics: approval + allowlist (private auto / public exact-match) + 10 s/host rate limit + timeouts + sanitized output; SSH diag = TCP only, never authenticates | `SafeDiagnosticRunner`, `SafeDiagnosticsDialog` (`noc_safe_diag_chip`), tests 7B3-2/3 |
| Config validation (original form rules) | IMPLEMENTED — host classes, per-protocol ports (unusual rejected), user/secret/SNMPv3-priv/SSH-pin, MAC, azimuth/freq/width bands; bilingual errors | `DeviceConfigValidation`, test 7B3-1 |
| Outage semantics: unreachable ≠ outage | CORRECTED — suspected/pin outcomes now persist packetLoss=100 so RCA keeps DEGRADED (was flipping to ONLINE) | Coordinator fix + test 7B3-4 |

## Deliberate divergences (safety superset, not gaps)

- Diagnostic mode is stricter than the original's implicit "test connection": explicit per-run approval, allowlist, rate limit.
- SSH pin is mandatory in Kotlin (original accepted any host key server-side); ours is stored plaintext in Room (fingerprint is public data) while passwords remain Keystore-only.
- Unusual ports are form-rejected; original allowed free-form. Fail-closed chosen deliberately.

## Still unknown in original (unchanged)

Active WS-vs-HTTP choice in 8/8 test · `.ovpn` gateway owner mechanics · usage aggregation source · debt-cutoff schedule · SAS proxy token lifetime. None affect local LAN/diagnostic parity above.
