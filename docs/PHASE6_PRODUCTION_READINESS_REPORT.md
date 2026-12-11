# MyServices Pro — Cloud Phase 6 Production Readiness Report

**Application:** `MyServices Pro` (`com.aistudio.myservices.erp`, UI Baseline `v3.0.38`)  
**Phase:** Cloud Phase 6 — Operational Integration, Workflow Unification & Production Readiness  
**Build Target:** `app/build/outputs/apk/debug/app-debug.apk`  
**Debug APK SHA-256:** `cfb7528e64ef1ee1e666848ad638e5d6a12e71fda59c9381a9082cf8892e711f`

---

## 1. Executive Summary & Readiness Classification

| Classification | Scope Covered |
| :--- | :--- |
| **`VERIFIED` (Automated Unit, Migration, Integration & Compose UI Suite — 41/41 Passed)** | • Room v1 → v2 → v3 non-destructive schema migrations (`MIGRATION_1_2`, `MIGRATION_2_3`) & strict `companyId` isolation across 29 tables.<br>• Unified `SubscriberWorkspaceScreen` connecting all 11 subscriber operational & infrastructure records with `SubscriberAssociationEngine` (`VERIFIED`, `PARTIAL`, `AMBIGUOUS`, `STALE`, `MISSING`).<br>• End-to-end subscriber incident creation → `FieldTask` dispatch → task completion cascade resolving `IncidentLinkRecord`, `NocOutage`, `AlertRecord`, and `AlertTimelineEvent`.<br>• Monitoring single-flight `sweepMutex`, mid-sweep cancellation → `MonitoringRunState.CANCELLED`, restart recovery of stranded `RUNNING` runs, and local Android `WorkManager` periodic scheduler (`USER_CONFIGURED_LOCAL`, preserving `RE-09` cadence strictly `null`).<br>• Client-side 7-role RBAC (`OWNER`, `SUB_MANAGER`, `NETWORK_ENGINEER`, `ACCOUNTANT`, `FIELD_TECHNICIAN`, `SALES_SUPPORT`, `EMPLOYEE`) with explicit local-only & read-only-device disclosures.<br>• Full company-scoped JSON backup & atomic `RoomDatabase.withTransaction` restore rollback, SHA-256 integrity validation, cross-company rejection, and credential/Keystore exclusion.<br>• Compose UI verification across LTR Light & RTL Dark (`SubscriberWorkspaceScreen`, `SubscriberDetailContent`, `NocIntelligenceScreen`, `NocInteractiveTopologyGraph`, `PreventiveMaintenanceTab`, `FiberManagementScreen`, `TowerBuilderScreen`).<br>• Loopback RouterOS Binary API/REST sockets & controlled ASN.1 BER SNMPv2c/v3 OLT fixtures (`Huawei`, `ZTE`, `BDCOM`, `C-Data`, `HSGQ`, `V-SOL`, `NSC RTV = UNSUPPORTED`). |
| **`IMPLEMENTED BUT UNVERIFIED ON LIVE HARDWARE`** | • Physical MikroTik RouterOS hardware polling (REST HTTPS, Binary API ports `8728`/`8729`, SNMPv2c/v3 USM).<br>• Physical OLT chassis SNMP polling (`Huawei`, `ZTE`, `BDCOM`, `C-Data`, `HSGQ`, `V-SOL`).<br>• Physical thermal Bluetooth/USB ESC/POS printer output & real WireGuard/L2TP tunnel routing on carrier CGNAT networks.<br>**(No live hardware execution is claimed without physical field verification against Section 6 below.)** |
| **`BLOCKED / AWAITING_RE_SPEC` (`RE-01` .. `RE-11`)** | • Original private backend routing (`api_client`, `company_route` — `RE-01`), WireGuard pipe/20-min timer (`RE-02`), web relay (`RE-03`), original Blutter RouterOS/SNMP field mappings (`RE-04`, `RE-05`), original tower/sector flow remote sync (`RE-06`, `RE-07`), authoritative server RADIUS delta endpoints (`RE-08`), original MyServices scheduler cadence/cooldown (`RE-09` — kept strictly `null`), OLT CLI/HTTP extensions (`RE-10`), and private ISP APIs (`SAS4`, `Earthlink`, `National FTTH`, `FiberX` — `RE-11`). |

---

## 2. End-to-End Operational Workflow Matrix

| Workflow Stage | Entry Point / Action | Persistent State & Cross-Module Propagation |
| :--- | :--- | :--- |
| **1. Subscriber Onboarding** | `SubscribersScreen` / Quick Action → `SubscriberAddEditDialog` → `MainErpViewModel.saveSubscriber` | Inserts `Subscriber` (both auto-ID and explicit custom-ID upserts fixed in `GuestLocalStore`) + initial activation `FinancialTransaction` (`Cash`/`Credit`/`Partial`/`Balance`/`Card`). |
| **2. Network Binding** | `SubscriberWorkspaceScreen` / `SubscriberDetailSheet` → `nocSaveSubscriberBinding` | Persists `NocSubscriberBinding` in `noc_subscriber_bindings` mapping `siteId`, `sectorId`, `nodeId`, `ponPortId`, `distributionBoxId`, `boxPortNumber`, `onuId`, and `pppoeSessionId`. |
| **3. Connectivity Diagnostics** | `SubscriberAssociationEngine.reconcile(...)` & `LanReachabilityMonitor` & `LiveNetworkProbeCoordinator` | Reconciles binding freshness against `staleAfterMillis`, detects duplicate MAC/ONT conflicts (`AMBIGUOUS`), missing upstream telemetry (`MISSING`/`PARTIAL`), and stale polls (`STALE`) without inventing metrics. |
| **4. Incident Creation** | `SubscriberWorkspaceScreen` → `nocCreateSubscriberIncident(...)` (or `NocScreen` → `nocCreateTicketFromOutage`) | Atomically creates `NocOutage` (`OPEN`), `FieldTask` (`NEW`), `AppNotification` (`DEVICE_ALERT`), and `IncidentLinkRecord` in Room & Firestore/`GuestLocalStore`. |
| **5. Technician Assignment** | Assignee picker in Incident / `TeamAndFieldScreen` | Links `FieldTask.assigneeId` / `assigneeName` and `IncidentLinkRecord.assigneeId` constrained by active company scope. |
| **6. Maintenance Execution** | `TeamAndFieldScreen` (Tasks + Tab 3 Preventive Maintenance / Device Inspections) | Records `DeviceInspectionRecord`; `InspectionResult.ACTION_REQUIRED` triggers an `AlertRecord` synced to `AlertTimelineEvent` and notifications. |
| **7. Incident Resolution Cascade** | `saveFieldTask(task.copy(status = COMPLETED))` → `syncIncidentOnTaskUpdate(...)` | Transitions `IncidentLinkRecord.status -> "COMPLETED"`, resolves `NocOutage -> RESOLVED`, resolves matching `AlertRecord -> RESOLVED` + appends `AlertTimelineEvent`, and posts completion `AppNotification`. |
| **8. Subscriber History** | `SubscriberWorkspaceScreen` (`subscriber_workspace/{subscriberId}`) | Displays unified ledger payments, PPPoE session bytes/resets, historical optical RX/TX trend, traffic points, incidents, and technician visits with direct route jumps. |
| **9. Management Reporting** | `ReportsAndPrintScreen` (Tabs 1–6) & `NocIntelligenceScreen` (Tabs 0–3) | Computes 8-dimension historical NOC analytics, subscriber/financial KPIs, CSV/PDF (`A4`, `POS_80`, `POS_58`) receipts, marking unmeasured periods honestly. |

---

## 3. UI, Navigation, RTL/LTR & Theme Audit Fixes

- **Unified Subscriber Entry (`SubscriberWorkspaceScreen`)**: Registered `AppRoutes.SubscriberWorkspace` (`subscriber_workspace/{subscriberId}`) and connected direct launch buttons from `SubscriberDetailSheet` plus direct outward navigation to `noc`, `fiber_management`, `tower_builder`, `noc_intelligence`, `team_field`, `devices`, and `reports`.
- **Responsive Tablet & Phone Parity**: Fixed duplicate tablet detail dialog presentation on expanded widths (`MainActivity`), ensuring modal dialogs and side detail panes do not double-mount.
- **RTL/LTR & Small-Screen Overflow**: Audited bilingual Arabic (`ar` RTL) and English (`en` LTR) labels, `horizontalScroll` filter strips, `FlowRow` status badges, `AutoMirrored` directional icons, and `STALE` / `AMBIGUOUS` / `MISSING` / `UNSUPPORTED` chips across Light and Dark M3 color schemes (`MyServicesProTheme`).
- **Clear Empty, Loading & Error States**: Replaced ambiguous blank lists with descriptive localized empty/loading cards and explicit snackbar/banner error surfacing (including permission-denied messages and RE-09 unverified cadence notices).

---

## 4. Client-Side 7-Role RBAC, Company Isolation & Read-Only Network Enforcement

- **Explicit Local Security Boundary (`RolePermissions`)**: Every role carries `isClientSideOnly = true` and `readOnlyNetworkEnforced = true`, with visible disclosure chips in the workspace shell and `Settings` / `Team` screens clarifying that role checks govern local UI & ViewModel usability only—server-side authorization belongs to backend rules/Firebase Auth.
- **Role Matrix (`MainErpViewModel.buildRolePermissions`)**:
  - `OWNER`: Full local access across ERP, finance, team, company settings, NOC topology, probes, field tasks, and backups.
  - `SUB_MANAGER`: Operational CRM, finance ledger/cashbox/expenses, POS/inventory, probes, and tasks; excludes company settings, team CRUD, subscriber deletion, NOC topology mutations, and backups.
  - `NETWORK_ENGINEER`: NOC topology, `FiberManagement`, `TowerBuilder`, probes, monitoring profiles, and field tasks; excludes finance views, subscriber deletion, and company settings.
  - `ACCOUNTANT`: Financials, settlements, expenses, reports, and company backups; excludes NOC topology, probes, and subscriber deletion.
  - `FIELD_TECHNICIAN`: Field tasks, preventive maintenance, device inspections, and diagnostic probes; excludes financial figures, subscriber deletions, and topology edits.
  - `SALES_SUPPORT`: Subscriber CRM/renewals, POS inventory/sales, messaging templates, and support tasks; excludes cashbox settlement, NOC topology, and backups.
  - `EMPLOYEE`: Limited daily operational CRM/renewals/POS/tasks with profit masking (`canViewFinancials = false`).
- **Company Isolation**: All 29 Room NOC/FTTH/Phase 5–6 tables filter strictly by `activeCompany.id` (unless `allCompaniesCombined` is explicitly active in UI view-only aggregation). Backups, exports, and monitoring runs are always strictly scoped to a single `companyId`.
- **Read-Only Network Enforcement**: MikroTik REST/Binary channels and OLT SNMP drivers permit read/diagnostic GET/GetNext queries only; mutating PPPoE disconnects or unencrypted public-IP router access remain hard-blocked (`403 Unauthorized` / `ManagementAccessGuard`).

---

## 5. Backup & Restore Verification Summary

Verified via `NocPhase6Test.backupRestore_completeRoundTrip_atomicRollbackOnFailure_andSecurityValidation`:
- **Schema Preservation & Completeness**: Round-trips all company-scoped hierarchies, FTTH ODN entities, tower placements, PPPoE sessions, monitoring profiles (`userConfiguredIntervalMinutes`), alert records, `alertTimeline`, `incidentLinks`, maintenance windows, preventive schedules, and device inspections across v1–v3 payloads.
- **Secret & Keystore Exclusion**: Exports never include `noc_device_credentials`, passwords, SNMP privacy keys, API tokens, or `AndroidKeyStore` (`KS1:...`) key material. Payloads containing injected credential/token/passphrase/`KS1:` fields are rejected prior to database mutation.
- **Tamper & Cross-Company Protection**: Any SHA-256 digest mismatch or mismatched `targetCompanyId` is rejected before touching Room.
- **Atomic Rollback Guarantee**: `PersistentNocRepository.restoreCompanyBackupTransactional` runs inside `RoomDatabase.withTransaction`; simulated mid-transaction SQL failures leave pre-existing company data 100% intact.

---

## 6. Controlled Hardware Acceptance-Test Checklist (Lab / Field Protocol)

> **Important:** Live hardware acceptance tests below must be executed on authorized customer lab equipment inside a private management LAN or authorized WireGuard VPN. No live hardware pass is claimed prior to signing off these checks. All `RE-01`..`RE-11` integration seams remain unchanged (`AWAITING_RE_SPEC`).

### A. Pre-Flight Network & Credential Setup
- [ ] **Management Access Isolation**: Verify mobile test device is on private management LAN (`DIRECT_LAN`) or active system WireGuard/L2TP tunnel (`VPN_TUNNEL`). Confirm `LanReachabilityMonitor` updates `DevicesScreen` banner from `OUTSIDE_NETWORK_UNROUTED`.
- [ ] **Read-Only Credentials**: Provision dedicated **read-only** service accounts on target routers (`group=read` on RouterOS) and **SNMPv2c RO community / SNMPv3 AuthPriv** users on OLTs. Store credentials only in `KeystoreCredentialVault` (never plaintext export).
- [ ] **Audit Public-IP Guard**: Attempt targeting a non-RFC1918 public IP over cleartext (`8728`/HTTP) and confirm `ManagementAccessGuard` blocks the request.

### B. MikroTik RouterOS Hardware Acceptance
- [ ] **RouterOS v7 REST (`443` HTTPS)**: Configure `/rest` read-only access; trigger probe -> confirm `MEASURED` identity, RouterOS version, CPU/memory/temp, `/interface`, `/ppp/active`, and wireless registration counts match router WinBox within tolerance.
- [ ] **RouterOS Binary API (`8728` LAN / `8729` TLS)**: Test both post-6.43 single-stage login and pre-6.43 MD5 challenge-response (`=ret=`); confirm read-only query parity and verify `disconnectPppoeSession` remains blocked (`403`).
- [ ] **SNMPv2c / SNMPv3 USM**: Poll `MIKROTIK-MIB` voltage/temperature + `IF-MIB` octets; confirm timeout, backoff retry, and graceful `UNSUPPORTED:MIB_EXCEPTION` handling on missing wireless OIDs without crashing or fabricating zero values.
- [ ] **Transient Failure Grace**: Unplug or firewall a non-critical node for 1 poll cycle -> verify state moves to `DEGRADED` (`failureThresholdBeforeOffline = 2`), then trigger 2nd failure -> verify `OFFLINE` + grouped `RootCauseAnalyzer` outage + downstream `UNREACHABLE_PARENT`.

### C. Multi-Vendor OLT Acceptance (`Huawei`, `ZTE`, `BDCOM`, `C-Data`, `HSGQ`, `V-SOL`, `NSC RTV`)
- [ ] **Huawei (`HW-XPON-MIB`) & ZTE (`ZTE-AN-GPON-MIB`)**: Validate PON port TX/temp/status matrix, ONU list + RX/TX/distance optical decoding, and `autofind` read-only discovery against NMS/CLI ground truth (`±0.5 dBm` tolerance).
- [ ] **BDCOM (`NMS-EPON-MIB`), C-Data (`CDATA-FD-MIB`), HSGQ, V-SOL**: Validate OLT system health, PON optical levels, and ONU Rx power polling; verify unsupported table branches return `UNSUPPORTED` + partial capability notice rather than synthetic zeros.
- [ ] **NSC RTV Verification**: Probe an NSC RTV host (or configured `DeviceVendor.NSC_RTV`) -> verify capability matrix reports `isOltSupported = false` / `DataFreshness.UNSUPPORTED` safely.
- [ ] **PON / Splitter Failure RCA**: Disconnect or simulate LOS on a lab splitter/PON port -> verify `RootCauseAnalyzer` attributes outage at `PON_PORT` or `DISTRIBUTION_BOX` with accurate affected-subscriber count and `alertRecords` deduplication.

### D. Scheduler, Recovery & Read-Only Guard Verification
- [ ] **Cancellation & Restart Recovery**: Start manual sweep of >= 6 targets, cancel mid-flight -> confirm `MonitoringRunState.CANCELLED`; force-stop app mid-sweep, relaunch -> confirm `recoverInterruptedRuns()` marks stranded run `FAILED`.
- [ ] **Local `WorkManager` Cadence (`USER_CONFIGURED_LOCAL`)**: Enable 15m/30m user-configured local profile -> verify `RE-09` original scheduler remains labeled `AWAITING_RE_SPEC` (`null`) while local Android background job runs within OS battery/network constraints.

---

## 7. Automated Test Metrics & Build Artifacts

| Test Class | Tests | Passed | Skipped | Failed | Focus |
| :--- | :---: | :---: | :---: | :---: | :--- |
| `ExampleUnitTest` | 1 | 1 | 0 | 0 | Baseline JVM unit sanity |
| `ExampleRobolectricTest` | 1 | 1 | 0 | 0 | Android context & resources (`MyServices Pro`) |
| `NocEngineTest` | 5 | 5 | 0 | 0 | Accounting counters, RCA, topology math |
| `NocPhase3IntegrationTest` | 9 | 9 | 0 | 0 | Room v1, RouterOS loopback sockets, SNMP BER, Compose `NocScreen` |
| `NocPhase4Test` | 10 | 10 | 0 | 0 | Room `MIGRATION_1_2`, OLT BER fixtures, Association & Compose UI |
| `NocPhase5Test` | 8 | 8 | 0 | 0 | Room `MIGRATION_2_3`, health scoring, alert suppression, backup & Compose UI |
| `NocPhase6Test` | 7 | 7 | 0 | 0 | Unified workflows/cascade, `STALE` association, cancellation/`WorkManager` (`RE-09` null), 7-role RBAC, atomic backup rollback & secret exclusion, LTR/RTL Compose `SubscriberWorkspaceScreen` |
| **Total** | **41** | **41** | **0** | **0** | **100% Pass (`./gradlew :app:testDebugUnitTest`)** |

- **Debug APK Artifact:** `app/build/outputs/apk/debug/app-debug.apk` (`32 MB`, `versionCode = 1`, `versionName = "1.0"`)
- **Full SHA-256 Checksum:** `cfb7528e64ef1ee1e666848ad638e5d6a12e71fda59c9381a9082cf8892e711f`
