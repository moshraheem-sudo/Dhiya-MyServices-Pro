# Master Feature Parity Matrix — Phase 7B.1

Sources read directly from disk (2026-12-11): `D:\App Flutter\MyServices\analysis_reports\` (25 reports),
Blutter output `D:\App Flutter\MyServices\blutter_output\{pp.txt,objs.txt,asm\}` (770 app files),
`D:\App Flutter\MyServices_Rebuild\docs\reverse_engineering\` (14 reports + `_evidence`),
`D:\App Flutter\MyServices_runtime_evidence\portable_package\` (15 reports) and
`MyServices_runtime_evidence\MyServices_portable_evidence.zip` (15 files).
Freebuff reports: **none found** under Documents or `D:\App Flutter` for MyServices (only unrelated
`teleproxy_flutter/.freebuff`) — recorded as absent, not invented.
All PII in raw Codex `work/*.xml` excluded from this matrix.

Status key: **IMPLEMENTED** = Kotlin code exists · **VERIFIED** = automated test/device proof ·
**SIMULATED** = loopback fixture only · **MISSING** = not implemented locally · **BLOCKED** = needs external infra/authorization.

| # | Original feature / evidence | Kotlin implementation | Status | Blocker / note |
|---|---|---|---|---|
| 1 | App-level VPN relay (no Android VpnService): WSS mux primary + HTTP fallback `/api/v2/conn-vpn/pipe/{ws,open,read,write,close,udp,route,ping,release}`, server-side `.ovpn` | `noc/transport/RelayAndSsh.kt`, `DeviceTransport.kt` (clean-room, operator-owned) | IMPLEMENTED + SIMULATED (loopback HTTP broker + RFC6455 WS hub fixtures) | BLOCKED for production: needs owner's own broker/gateway; original gateway owner unknown; must not reuse MyServices infra |
| 2 | 364 endpoints base `https://pro.mysvcs.net` (profile ops status/profile/test/reverse/analyze, jobs check-now/route) | None (deliberately); local equivalents in `noc/engine` | BLOCKED | Vendor backend; do not reuse. No private provider APIs invented |
| 3 | Runtime VPN test 8/8 subscribers + 6 device reads; reverse summary 127; inventory 1/82 reachable (`crs2004` MikroTik API) | Live probe coordinator (bounded sweep) | IMPLEMENTED + VERIFIED (loopback RouterOS fixtures) | Live re-run needs authorized LAN devices |
| 4 | Monitoring cadence: RE-09 cadence null; "20-min reverse / 30min-day 1h-night" is **server copy**, not phone scheduler (no 1200s in `vpn_now.dart`) | `NocMonitoringScheduler` USER_CONFIGURED_LOCAL ≥15m; `LanReachabilityMonitor` RE-02 timer null | IMPLEMENTED + VERIFIED | Matches corrected evidence |
| 5 | Live panel timers 2s graph tick / 5s / 8s health poll (`_startMonitoring`) | Coordinator sweep + UI refresh (no contested constants) | IMPLEMENTED (semantics) | Exact 2/5/8 split not reproduced as phone constants — evidence ambiguous |
| 6 | Remote-off `0/0` = unmeasured/excluded; remote-on `1/81` measured via pipe | `ConnectivityState.UNMEASURED` + assessment summaries | IMPLEMENTED + VERIFIED | — |
| 7 | Outage classification (7B.1 req 8): repeated unreachable alone ≠ physical failure | `OutageAssessment.assess(..., corroboratedByParentOrAgent)`; NocScreen chip reworded | IMPLEMENTED + VERIFIED (tests) | Confirmation needs parent/agent evidence source |
| 8 | MikroTik RouterOS REST v7 (HTTPS 443) read-only | `MikroTikRestTransportChannel` | IMPLEMENTED + VERIFIED (fixtures) | REST cannot tunnel arbitrary sockets; goes through transport gate + direct TLS on LAN (honest limitation) |
| 9 | MikroTik Binary API 8728/8729 (+legacy MD5 challenge) | `MikroTikBinaryApiChannel`, socket via `TransportSockets.tcpConnector(transport)` when transport set | IMPLEMENTED + VERIFIED (7B.1 counting-transport test) | — |
| 10 | SNMP agent reads (Mimosa timeout 5s via VPN port 161 etc.) | `RealSnmpClient` v2c/v3, UDP via `TransportSockets.udpExchange(transport)` | IMPLEMENTED + VERIFIED (fixtures incl. counting transport) | — |
| 11 | SSH to devices | `JSchReadOnlySshExecutor` (mwiede 0.2.21), SHA256 pinning fail-closed, socket via transport provider | IMPLEMENTED + VERIFIED (pin/policy/closed-port tests) | Real device SSH test pending lab device |
| 12 | OLT drivers Huawei/ZTE/BDCOM/C-Data/HSGQ/V-SOL; NSC_RTV unsupported | `FiberOltDrivers` + registry | IMPLEMENTED (drivers) + VERIFIED (SNMP fixtures) | Live OLT pending |
| 13 | Fiber gate: `devices.monitor` permission + VSOL/BDCOM OLT over SNMP for optical path | Gate logic in coordinator/engines | IMPLEMENTED (local equivalent) | Original permission name is server-side |
| 14 | Fiber optical diagnosis (daily book, median baseline, −27 dBm verdict) | `FiberDiagnosis` in `TowerAzimuthAndFiberDiagnosis.kt` + `OpticalReadingSample` persistence | IMPLEMENTED (7B.1) + VERIFIED (unit ladder) | Thresholds below −27 are local policy from the recovered anchor |
| 15 | Tower builder: azimuth helpers `normDeg/angleGap/hintAzimuthFromText/spreadApart/naturalCompare`, radar canvas | `TowerAzimuth` object; radar uses `normDeg` | IMPLEMENTED (7B.1) + VERIFIED (unit) | Screen pre-existed; helpers added, screen not recreated |
| 16 | Sector flow: live registration-table session view per sector/interface | `SectorFlowReader.groupByInterface` over existing bundle wireless stations | IMPLEMENTED (7B.1) + VERIFIED (unit) | Pre-existing stepper contract (`SectorFlowSyncContract`) remains server-sync-shaped, unused without backend |
| 17 | Subscriber sessions (PPPoE active), expiry, traffic accounting | `SubscriberAssociationEngine`, `AccountingAndCounterEngine`, MikroTik bundle activeSessions | IMPLEMENTED + VERIFIED (Phase 3/4/5 tests) | Original usage aggregation source unknown (server-side) |
| 18 | Provider integrations SAS4 (directory+debt+FTTH HTML proxy `/{32hex}/.../ftth/page/...`), Earthlink ×12, National FTTH ×31, FiberX, JTPay 6 states | None | BLOCKED | All server-mediated; credentials never on phone in original; no authorized partner access; debt-cutoff schedule & retry/idempotency unknown |
| 19 | ERP workspace: companies, subscribers CRUD, finance/inventory, Arabic RTL UI | Existing Compose app (preserved) | IMPLEMENTED + VERIFIED on device (7B.1 ADB pass) | — |
| 20 | Firestore sync (user-scoped), Room NOC DB v3 (29 tables) | `ErpRepository`, `PersistentNocRepository` | IMPLEMENTED + VERIFIED | — |
| 21 | Company isolation & security: password never persisted/cloud; backup exclusions; vault | `belongsToUserCompany()` on 32 rules; password rejected by rules + not serialized; `KeystoreCredentialVault`; `allowBackup=false` | IMPLEMENTED + VERIFIED (rules inspected, tests) | Legacy Firestore `password` field deletion = owner-run (`LEGACY_PASSWORD_MIGRATION.md`); no prod data touched |
| 22 | Alerts & maintenance, root-cause grouping | `AlertAndMaintenanceEngine`, `RootCauseAnalyzer`, `NetworkIntelligenceEngine` | IMPLEMENTED + VERIFIED (Phase 3–6 tests) | — |
| 23 | Backup/restore with secret exclusion + SHA-256 + atomic restore | Backup engine (pre-existing) | IMPLEMENTED + VERIFIED | — |
| 24 | Original unknowns: active WS-vs-HTTP choice in 8/8 test, `.ovpn` gateway owner, SAS proxy token lifetime | — | BLOCKED / UNKNOWN | Cannot be resolved from client evidence alone |

## Phase 7B.1 changes in this commit
- `RoutingDeviceTransport` activated in `MainErpViewModel` (LAN state from `LanReachabilityMonitor`) and `NocMonitoringScheduler`.
- Actual protocol traffic over transport: RouterOS binary socket connector, SNMP UDP exchange, SSH socket factory (`TransportSockets` bridge; counting-transport tests prove it).
- Real WebSocket relay client (OkHttp WS, Bearer header, JSON ops, timeout/cancel, HTTP fallback) + minimal RFC6455 hub fixture in tests. Production WS remains unconfigured/disabled.
- Outage correction (row 7). Tower azimuth helpers, fiber diagnosis ladder, sector-flow reader (rows 14–16).
- Tests: 63 (56 prior + 7 new in `NocPhase7B1Test`).
