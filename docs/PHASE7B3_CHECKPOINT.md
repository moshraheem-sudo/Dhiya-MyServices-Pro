# Phase 7B.3 Checkpoint — Tower Configuration Recovery & Safe Connection Readiness

Base: `39499c4` (7B.2). Identity/signing unchanged (`com.aistudio.applet.kkkgsn`, 1.0/1). Kotlin only; no Flutter/V4/V5.

## Delivered

1. **Offline evidence recovery only** — original add-device fields, protocol matrix (8728/8729/22/161/443, RouterOS cmds, SNMP GET-only), tower-builder auto-arrange semantics, relay (`.ovpn` server-side) prerequisites. No original-app interaction, no credential/profile extraction, no live traffic.
2. **Config schema + validation** — `noc/config/DeviceConfigValidation.kt` (host classes, per-protocol ports/defaults, username/secret, SNMPv3-AES, SSH pin, MAC, azimuth/frequency/channel-width; bilingual errors), wired into credential dialog (SSH chip + pin field, validation-gated save) and Devices form (model/region/protocol, additive `NetworkDevice` fields).
3. **SSH production call site** — `ManagementProtocol.SSH`, Room v3→v4 `sshHostKeyPin` (+`MIGRATION_3_4`, blank-edit preserves pin), coordinator branch: pin check **before any traffic** → transport gate → `JSchReadOnlySshExecutor.fromTransport` (MikroTik `/system resource print`, Ubiquiti `mca-status`, generic `/interface print`), `TelemetrySource.SSH_RO`. Fixed RCA flip (suspected/pin outcomes now packetLoss=100 → DEGRADED persists).
4. **Safe read-only diagnostic mode** — `SafeDiagnosticRunner` (approval, allowlist: private/loopback auto, public/hostname exact-match only, 10 s/host rate limit, step timeouts, cancellation, sanitized ≤200-char output; SSH = TCP-only, no auth) + `SafeDiagnosticsDialog` via NOC chip `noc_safe_diag_chip`.
5. **Tower auto-arrange** — `TowerAutoArrange` + VM `nocAutoArrangeTower` (creates Links/Sectors/Cabinet levels if none; idempotent skip; sector azimuths preserved; hint-azimuth only for directional devices; spreadApart on explicit azimuths) + Tower Builder button `tower_auto_arrange_btn`.

## Verification

- Tests: **78/78** (72 prior + 6 new `NocPhase7B3Test`), 3 consecutive full executions, results regenerated each run. Migration tests updated to chain 1→2→3→4.
- APK: `app-debug.apk` SHA-256 `23d4ab0647f32389fca4ba906104acf40fe376f41f32fe12dc2819d684f7833b` (33,625,790 bytes).
- ADB (phone `dd0bd404`, OUR app only): install Success; Guest login Arabic RTL → home → Devices → NOC live mode → Safe Diagnostic dialog screenshot-verified (Run disabled pre-approval). Diagnostic **not executed** on device (no authorized target). Phone returned to launcher; original app untouched.

## Docs

`TOWER_CONNECTION_REQUIREMENTS.md` · `DEVICE_CONFIGURATION_SCHEMA.md` · `ORIGINAL_VS_KOTLIN_CONNECTION_PARITY.md` · `SAFE_READ_ONLY_TEST_PLAN.md` · matrix addendum rows 34–38 (row 27 gap closed).

## Blocked / next (unchanged, needs owner authorization)

- Live RouterOS/OLT/SSH verification — needs authorized lab device + explicit permission (7B.3 rules forbade connecting).
- Production relay/gateway + provider integrations — owner infrastructure/authorization.
- Legacy Firestore subscriber `password` deletion — owner-run.
