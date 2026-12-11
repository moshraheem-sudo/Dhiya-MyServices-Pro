# Phase 7B.2 Checkpoint — Runtime Acceptance & Final Parity Audit

Baseline: `00c40bd` (Phase 7B.1). All Phase 7B.1 functionality preserved; identity/signing unchanged; production relay + providers remain disabled/unconfigured.

## Test results
- Full suite: **72/72 pass** (63 prior + 9 new `NocPhase7B2Test`), three consecutive full runs (`cleanTestDebugUnitTest`, `--no-build-cache` on reruns). No `UncaughtExceptionsBeforeTest` in final runs.
- APK: `app/build/outputs/apk/debug/app-debug.apk`, 35,190,137 bytes, **SHA-256 `25e0b51ed8753b4cd991f39485c1b9b5f3e56eee4fe529282170b24d0704ec55`**.
- Install/ADB: **not executed — `adb devices` empty** at every check during this pass (handset detached). The 7B.1 APK was previously installed and its Arabic login screen device-verified; this build could not be installed. Retry when the phone is attached.

## Task 1 — Room/Robolectric race: ROOT CAUSE + FIX
Cause: test-created `MainErpViewModel`s were never cleared. Their `viewModelScope` Room-flow collectors (and the `applySnapshotToUiState -> syncLinkedErpDevices` cascade) kept querying after `tearDown()` closed the `:memory:` DB; the resulting `IllegalStateException: attempt to re-open an already-closed object` surfaced in the next test as `UncaughtExceptionsBeforeTest`. Empirically verified during the fix: invoking `onCleared()` alone does **not** cancel `viewModelScope` (only `ViewModelStore.clear()` → `ViewModel.clear()` closes the scope), and lifecycle 2.10 `ViewModel` has no `mBagOfTags` field for reflection hacks.
Fix (test-side only, production untouched): Phase 3/4/5/6 tests register every VM into a test-owned `ViewModelStore`; `tearDown` now does `vmStore.clear()` → Room query-executor barrier → settle/drain loop → `db.close()`. 9 construction sites registered (Phase 6 via its factory).

## Task 2 — Parity audit
`docs/MASTER_FEATURE_PARITY_MATRIX.md` expanded from 24 rows to 33 feature rows + a screen-by-screen audit table (original 380 screen files / ~110 pages grouped by module → Kotlin equivalents with VERIFIED / IMPLEMENTED / PARTIAL / BLOCKED / ABSENT status) + 7B.2 security audit section + runtime-blocker section. Sources re-read from disk: `analysis_reports/`, `MyServices_Rebuild/docs/reverse_engineering/`, portable package. Notable honest gaps: National FTTH + SAS FTTH + provider top-ups BLOCKED (server-mediated); print designer/Bluetooth printer, QR sheets, voice commands, desktop shell ABSENT; WhatsApp/Telegram live sending BLOCKED; live-vendor panels PARTIAL (protocol-generic, no bespoke Cisco/Ruijie/AirFiber screens).

## Task 3 — ADB runtime: BLOCKED (hardware)
No device attached during this pass (`adb devices` empty). Prior device evidence stands (install Success, Arabic login verified 7B.1; beyond-login traversal withheld then because the phone was in the owner's eFootball session). Remaining traversal: Guest login → Dashboard/Subscribers/Devices/NOC/Towers/Sectors/Fiber/Monitoring/Settings + RTL re-check, on the new APK, when the phone is free.

## Task 4 — Transport lifecycle (RouterOS/SNMP/SSH/HTTP)
Defects found and fixed:
1. **REST bypassed the selected transport** (direct OkHttp always). Now `MikroTikRestTransportChannel(transport=…)` routes every request through `DeviceTransport.httpExchange` (new API: Direct OkHttp, HttpRelay `/pipe/http` {status,body-b64}, Routing delegate; incapable/disabled transport fails closed). Coordinator default passes its transport. Verified direct + relay counting tests.
2. **Manual OLT probe bypassed transport** (`NocPhase4Delegate` created a direct `RealSnmpClient`). Now accepts `transport` (VM passes shared `routingTransport`); SNMP flows over it.
3. Coordinator sweep verified end-to-end against fixtures: gate `tcpConnect` → binary socket via transport → login → telemetry → node ONLINE persisted (counting transport + Room).
4. Binary API and SNMP-over-UDP-over-transport re-verified (7B.1 tests still pass).
5. **SSH**: `JSchReadOnlySshExecutor.fromTransport(...)` added; test proves the SSH TCP connection is opened through the transport socket provider (pinning fail-closed unchanged). Remaining gap: no production call site invokes SSH (no SSH protocol in the management model) — documented, not faked.

## Task 5 — WS/HTTP relay capabilities
- **TCP streaming**: WS relay now implements `openSocket` (`WsRelaySocket`: open/write/data/closed/close base64 JSON ops). Verified: RouterOS binary login + identity reads streamed through a proxy hub to a RouterOS fixture; close op received (cleanup). HTTP relay gained `writeChannel/readChannel` ops; verified echo streaming + read-after-close rejection. HTTP relay still provides no `Socket` (polling only) — documented.
- **UDP**: WS JSON udp op + HTTP fallback (7B.1 tests pass).
- **Auth**: Bearer on HTTP posts and WS upgrade verified at the hub (`wsRelaySendsAuthorizationHeader`); missing token fails closed before sending.
- **Cancellation**: defects fixed — WS swallowed `CancellationException` as null (now rethrown, socket closed); HTTP `execute()` ignored cancellation until response (rewritten to `enqueue` + `suspendCancellableCoroutine`). Both verified prompt (<3 s against 4–5 s delays).
- **Fallback**: WS→HTTP fallback retained and tested (7B.1). **Cleanup**: channel close ops on both relays verified; WS socket close is idempotent.

## Task 7 — LAN lab devices: HARDWARE BLOCKER
No lab RouterOS/OLT/SSH device was available during this pass; no unauthorized LAN probing performed. All protocol evidence is from controlled localhost fixtures. Live-device acceptance remains pending hardware access.

## Task 8 — Security & company-isolation audit (read-only)
Recorded in the parity matrix. Highlights: manifest/backup exclusions intact (`allowBackup=false`, DB + credential prefs excluded from cloud backup and device transfer), only launcher exported, FileProvider not exported, `supportsRtl=true`; subscriber password never serialized (rules reject it); no secret logging in transport/adapters; Firestore catch-all deny + `belongsToUserCompany()` on company paths (33 usages); Room scoped by `companyId`; 7-role RBAC verified (Phase 6). No production data read or modified. Operator relay must use `https/wss` (platform cleartext denied by default).

## Phase 7C readiness requirements
1. Attach phone → install APK `25e0b51e…`, complete ADB traversal (Task 3 list) incl. Arabic RTL screenshots.
2. Lab access: one MikroTik (8728 + REST 443), one SNMP OLT/CPE, optionally SSH host with pinned fingerprint → re-run lifecycle tests against real devices (read-only credentials only).
3. Operator relay broker implementing the clean-room ops (`/pipe/{open,write,read,close,udp,http,ping}` + WS open/write/data/close) if remote access is wanted; keep disabled until then.
4. Product decision: wire SSH executor into a production protocol path (needs model/UI change) or formally defer.
5. Optional feature gaps by priority: print designer parity, QR login sheets, WhatsApp/Telegram live sending (needs authorized service), Drive backup (needs operator OAuth).
6. Owner-run legacy Firestore `password` deletion remains outstanding (unchanged).
