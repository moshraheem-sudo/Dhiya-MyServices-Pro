# MyServices Pro — Independent ISP Billing, AAA & NOC Architecture

## 1. Reverse-Engineering Baseline vs. Implemented NOC Capabilities

Based on `/public/assets/aistudio/Paste_December_11__2026_-_10_00AM_0a0f19b6` (analysis of `com.mysvcs.rad_mysvcs` / `ar.json` + Blutter findings):

### Confirmed in Original Reference Application
- **13 Device Vendors (`DeviceVendor`)**: MikroTik, Ubiquiti, TP-Link, Tenda, Mimosa, Cisco, Huawei, ZTE, BDCOM, C-Data, HSGQ, NSC RTV, Other across `WIRELESS`, `FIBER_ONU`, and `FIBER_OLT`.
- **Provider Adapters (`ProviderType`)**: `LOCAL`, `SAS4`, `EARTHLINK`, `NATIONAL_FTTH`, `FIBERX`, `MIKROTIK` (private endpoints remain `AWAITING_RE_SPEC` / `SANDBOX_SIMULATION`).
- **Original App Screenshots**: Out-of-network VPN banner, top active status pill, tower/sector grouping, and IP/MAC session reports.

### Cloud Phase 3 Runtime Architecture (`MyServices_Rebuild`)
1. **Persistent Company-Scoped Room Engine (`NocDatabase` + `PersistentNocRepository`)**:
   - Stores Regions, POPs, Towers/Sites, Directional Links, Sectors/PONs, Topology Nodes, Subscriber Bindings, Measured PPPoE Sessions, Historical Telemetry (`TelemetryPoint`), Outages, Tunnels, and encrypted Credentials per `companyId`.
   - Explicitly separates **Live Persistent Mode (`LIVE_PERSISTENT`)** from **Synthetic Demo Mode (`SYNTHETIC_DEMO`)**.
   - Every node, session, and binding surfaces explicit `DataFreshness` (`MEASURED`, `CACHED`, `STALE`, `SIMULATED`, `UNSUPPORTED`, `UNKNOWN`).
2. **Interactive Multi-Level Topology & Editable Dependencies (`NocTopologyGraph`)**:
   - Visual hierarchy across Core Router -> Tower Router -> Switch / OLT -> Sector / AP -> CPE / ONT with directional backhaul/fiber links (`FIBER_TRUNK`, `MICROWAVE_BACKHAUL`, `BACKUP_LINK`), pan/zoom `Canvas` edges, tap-to-inspect node details, edit parent dependencies, probe, or simulate outage impact.
3. **Authorized Read-Only MikroTik Channels (`MikroTikChannels.kt`)**:
   - **RouterOS v7 REST (`MikroTikRestTransportChannel`)**: HTTPS/LAN `GET` over `/rest/system/identity`, `/rest/system/resource`, `/rest/interface`, `/rest/ppp/active`, and wireless/wifi registration tables; missing endpoints marked `unsupportedFeatures`.
   - **RouterOS Binary API (`MikroTikBinaryApiChannel`)**: Ports `8728` (LAN plaintext) and `8729` (API-SSL TLS) supporting both post-6.43 single-stage `/login` and pre-6.43 MD5 challenge-response (`=ret=`), querying `/system/identity/print`, `/system/resource/print`, `/interface/print`, `/ppp/active/print`, and wireless registration tables.
   - Strict read-only guard: `disconnectPppoeSession` returns `403 Unauthorized`; `ManagementAccessGuard` blocks unencrypted public IP access.
4. **Secure SNMP Client & Capability Catalog (`SnmpClientEngine.kt`)**:
   - Pure Kotlin ASN.1 BER `RealSnmpClient` supporting **SNMPv2c** (`Get`/`GetNext` walk) and **SNMPv3** (RFC 3414 USM Engine Discovery, HMAC-SHA1/SHA256, AES-128 CFB privacy).
   - Maps vendor-specific OIDs (`VendorSnmpMibCatalog` for MikroTik voltage/temperature, Ubiquiti signal/CCQ, Cisco/Huawei/ZTE/BDCOM Entity-Sensor temperature) and explicitly flags MIB exceptions (`0x80..0x82`) as `UNSUPPORTED:MIB_EXCEPTION`.
5. **AndroidKeyStore Secret Vault (`KeystoreCredentialVault.kt`)**:
   - Encrypts router/SNMP passwords and passphrases at rest via `AndroidKeyStore` AES-256-GCM (`KS1:` prefix) without storing plaintext secrets in Room entities.
6. **Dynamic LAN & VPN Reachability (`LanReachabilityMonitor.kt`)**:
   - Observes Android `ConnectivityManager` (`NetworkCapabilities`, `LinkProperties`) to classify `DIRECT_LAN`, `VPN_TUNNEL`, `OUTSIDE_NETWORK_UNROUTED`, or `UNKNOWN` against configured site/device private CIDRs, dynamically driving `DevicesScreen`'s out-of-network banner.
7. **Bounded Probe Coordinator & Transient Grace (`LiveNetworkProbeCoordinator.kt`)**:
   - Executes concurrent probes bounded by `Semaphore(4)` with backoff retry (`ProbeRetryPolicy`) and `failureThresholdBeforeOffline = 2` (single transient failure moves to `DEGRADED`, preventing false outage storms; sustained failure triggers grouped `RootCauseAnalyzer` outage and marks children `UNREACHABLE_PARENT`).
   - All unconfirmed RE timers (`SweepScheduleConfig`, `AlertSuppressionPolicy`, `vpnFallbackWindowMinutes`) remain `null` until Blutter evidence confirms them.
8. **Unified Subscriber & ERP Telemetry Wiring**:
   - Connects measured/cached/stale NOC bindings, PPPoE sessions, and historical node throughput sparklines to `SubscriberDetailSheet`, `DashboardScreen`, `ReportsAndPrintScreen` (merged Tab 3 + CSV export), and `DevicesScreen`.

---

## 2. Measurable Evaluation of Open-Source NOC & AAA Components

| Component | Decision | Rationale |
|---|---|---|
| **FreeRADIUS** | **SELECTED (Core AAA)** | Mature RFC-2865/2866 PPPoE auth & interim accounting on ISP core; app ingests normalized session counters via `AccountingAndCounterEngine`. |
| **LibreNMS** | **SELECTED (Server Poller)** | Complementary multi-vendor MIB polling behind WireGuard/LAN alongside direct on-device `RealSnmpClient` triage. |
| **WireGuard + Site Agent** | **SELECTED (NAT Traversal)** | Solves CGNAT/double-NAT towers without exposing public management ports. |
| **Zabbix / NetBox / Grafana** | **SKIPPED / DEFERRED** | Avoided duplicate inventory/WebView overhead on mobile; native Compose graphs & Room topology cover 1–50 tower deployments. |

---

### Cloud Phase 4 Runtime Architecture (`Fiber, Tower Intelligence & Subscriber Integration`)
1. **Persistent FTTH/ODN Topology (`NocDatabase` v2 with `MIGRATION_1_2`)**:
   - Models OLTs (`OltDevice`), PON ports (`PonPort`), splitters (`FiberSplitter`), distribution boxes (`DistributionBox`), individual box ports (`DistributionBoxPort`), ONU/ONT devices (`OnuDevice`), and optical time-series readings (`OpticalReadingSample`) scoped per `companyId`.
2. **Multi-Vendor Read-Only OLT Drivers (`FiberOltDrivers.kt`)**:
   - Supports **Huawei** (`HW-XPON-MIB`), **ZTE** (`ZTE-AN-GPON-MIB`), **BDCOM** (`NMS-EPON-MIB`), **C-Data** (`CDATA-FD-MIB`), **HSGQ** (Partial MIB), and **V-SOL** (`VSOL-OLT-MIB`) with capability matrices (`OltCapabilityMatrix`), optical power decoding, and autofind where supported by MIB.
   - Explicitly flags **NSC RTV** (`NscRtvDriver`) and unsupported sub-features (`isOltSupported = false` / `DataFreshness.UNSUPPORTED` / `CompanyApiOutcome.Unconfigured`), and enforces read-only `ManagementAccessGuard`.
3. **Fiber Management & Advanced Tower Builder Screens (`FiberManagementScreen.kt`, `TowerBuilderScreen.kt`)**:
   - **Fiber Management**: 4-tab workspace for OLT inventory & SNMP probes, PON matrix, ONT discovery + optical RX/TX trend chart (`OpticalHistoryChart`), and ODN splitters/boxes/ports & fiber outage diagnosis.
   - **Tower Builder**: Elevation level management (`TowerLevel`), device placement (`TowerDevicePlacement`), interactive `TowerAzimuthRadarCanvas`, Master/Slave wireless PtP/PtMP & fiber trunk relationships.
4. **Subscriber Network Reconciliation (`SubscriberAssociationEngine.kt`)**:
   - Cross-references actual `Subscriber` records with towers, sectors, CPEs, PPPoE sessions, OLTs, PON ports, boxes/ports, and ONT serials/MACs, surfacing `VERIFIED`, `PARTIAL`, `AMBIGUOUS` (conflicts), and `MISSING` diagnostics inside `SubscriberDetailSheet`.
5. **Time-Series Traffic Accounting & Extended Outage RCA**:
   - `AccountingAndCounterEngine.processHistoricalTrafficSeries(...)` handles counter resets, 32-bit counter wraps, duplicate sequence filtering, missing intervals, `bps`/`GB`/`GiB` conversion, and `DataFreshness`.
   - `RootCauseAnalyzer.evaluate(...)` covers `TOWER`, `SECTOR`, `NODE`, `OLT`, `PON_PORT`, and `DISTRIBUTION_BOX` failures with parent-child suppression, affected subscriber counts, and `OutageConfidenceLevel.INSUFFICIENT_EVIDENCE` when telemetry is stale, unknown, or single-sample.
6. **Incident -> Maintenance Task -> Notification Synchronization (`MainErpViewModel.kt`)**:
   - Dispatches technician `FieldTask` from any NOC/Fiber outage, logs `NotificationCategory.DEVICE_ALERT` alerts, persists `IncidentLinkRecord` in Room (`noc_incident_links`), and syncs task completion back to incident records and notifications.

---

## 3. Cloud Phase 5 Runtime Architecture (`Operations Intelligence, Monitoring Automation & Integration Readiness`)
1. **Persistent Network Monitoring (`MonitoringProfile`, `MonitoringRunRecord`, `LiveNetworkProbeCoordinator.runProfiledSweep`)**:
   - Bounded concurrent sweeps (`Semaphore` configurable 1–8), per-profile timeouts, retry count & backoff, and MikroTik/OLT toggles while explicitly leaving `RE-09` original scheduler cadence unassigned (`null`, `AWAITING_RE_SPEC`).
   - Persists run summaries and distinguishes `MEASURED`, `CACHED`, `STALE`, `SIMULATED`, `UNSUPPORTED`, and `UNKNOWN` telemetry states.
2. **Evidence-Based Network Health & Capacity Intelligence (`NetworkIntelligenceEngine.kt`)**:
   - Computes target health scores and capacity utilization (reachability, latency, packet loss, optical RX/TX, PON port load, subscriber/sector capacity, box ports, and site power/UPS) using configurable thresholds and plain-language reasons.
   - Zero signal fabrication: targets with `UNKNOWN` or `UNSUPPORTED` freshness receive `scorePct = null` and `HealthGrade.INSUFFICIENT_DATA`.
3. **Advanced Alert Lifecycle & Maintenance Suppression (`AlertAndMaintenanceEngine.kt`, `NocIntelligenceScreen.kt`)**:
   - Deduplicates recurring conditions by `dedupKey` (`occurrenceCount` / `suppressedCount`), applies active `MaintenanceWindow` suppression, supports Acknowledge -> Escalate (linked to `FieldTask`, `TeamMember`, and `AppNotification`) -> auto-Recovery detection, and records `AlertTimelineEvent` history.
4. **Interactive Multi-Hierarchy Topology Explorer (`NocTopologyGraph.kt`)**:
   - Supports **Dependency Canvas**, **Tower Hierarchy Explorer** (`Company -> Region -> POP -> Tower -> Sector -> Device -> Subscriber`), and **Fiber ODN Tree Explorer** (`OLT -> PON -> Splitter -> Distribution Box -> ONT -> Subscriber`), plus Persisted vs. Inferred link badges and an Affected-Subscriber Impact Inspector.
5. **Historical Analytics (`NetworkIntelligenceEngine.computeHistoricalAnalytics`) & Reports (`ReportsAndPrintScreen.kt` Tab 6)**:
   - Reports all 8 dimensions (Availability, Traffic Utilization, Optical Signal Trends, Subscriber Connectivity, Device Outages, Incident Frequency, Recovery Duration, Capacity Utilization) with explicit incomplete-coverage notes when data is absent.
6. **Preventive Maintenance (`TeamAndFieldScreen.kt` Tab 3 `Preventive` + `PreventiveMaintenanceTab.kt`)**:
   - Manages recurring `PreventiveMaintenanceSchedule` workflows, technician task generation, `DeviceInspectionRecord` checklists, and measurement-driven health triggers.
7. **Company-Scoped Data Protection (`NocBackupRestoreEngine.kt`)**:
   - Exports tenant-isolated NOC/FTTH/Phase 5 JSON bundles with **strict exclusion of credentials and `AndroidKeyStore` key material**, verifies SHA-256 checksums, blocks tampered or cross-company imports, and restores cleanly without disturbing saved router/OLT secrets.
8. **RE Gap Preservation & Blutter Integration Seams (`NetworkArchitectureContracts.kt`)**:
   - Keeps `RE-01`..`RE-11` explicit and prepares `ProviderExternalSyncContract`, `SectorFlowSyncContract`, and `MonitoringTelemetrySyncContract` for future verified Blutter schemas.

---

## 4. Cloud Phase 6 Runtime Architecture (`Operational Integration, Workflow Unification & Production Readiness`)
1. **Unified Subscriber Workspace (`SubscriberWorkspaceScreen.kt`, `SubscriberWorkspaceSections.kt`)**:
   - Consolidates all 11 subscriber records (account, billing ledger, PPPoE session, CPE/devices, tower/sector, OLT/PON/box/ONT, traffic history, optical measurements, network health, incidents, and maintenance visits) into one Workspace with direct navigation to target infrastructure screens.
   - Reuses `SubscriberAssociationEngine` to classify associations honestly across `VERIFIED`, `PARTIAL`, `AMBIGUOUS`, `STALE`, and `MISSING` without fabricating missing telemetry.
2. **End-to-End Operational Cascades (`MainErpViewModel.kt`, `GuestLocalStore.kt`)**:
   - `nocCreateSubscriberIncident` atomically creates a persistent `FieldTask`, `NocOutage`, `IncidentLinkRecord`, and `AppNotification`.
   - `saveFieldTask` (`TaskStatus.COMPLETED`) cascades via `syncIncidentOnTaskUpdate` to mark `IncidentLinkRecord -> COMPLETED`, `NocOutage -> RESOLVED`, and linked `AlertRecord -> RESOLVED` with `AlertTimelineEvent` entries.
   - `nocRecordInspection` with `ACTION_REQUIRED` triggers an alert record synced across Notifications and NOC Alerts.
   - `GuestLocalStore.saveSubscriber` and `saveInventory` properly upsert custom-ID records alongside auto-generated IDs.
3. **Monitoring Lifecycle & Independent Local Scheduler (`LiveNetworkProbeCoordinator.kt`, `NocMonitoringScheduler.kt`)**:
   - Enforces single-flight `sweepMutex`, graceful cancellation (`MonitoringRunState.CANCELLED`), restart recovery (`recoverInterruptedRuns()` -> stranded `RUNNING` runs marked `FAILED`), and `failureThresholdBeforeOffline` transient degradation before declaring outages.
   - Adds user-configured Android `WorkManager` periodic scheduling (`NocMonitoringWorker` / `MonitoringWorkScheduler`, `>= 15` minutes, battery/network constrained) clearly labeled `USER_CONFIGURED_LOCAL`, preserving `RE-09` original cadence strictly `null` (`AWAITING_RE_SPEC`).
4. **7-Role Client-Side RBAC & Company Isolation**:
   - Supports `OWNER`, `SUB_MANAGER`, `NETWORK_ENGINEER`, `ACCOUNTANT`, `FIELD_TECHNICIAN`, `SALES_SUPPORT`, and `EMPLOYEE` across ViewModel mutations and UI gates with explicit `isClientSideOnly = true` and `readOnlyNetworkEnforced = true` notices (no claims of server-enforced authorization).
5. **Atomic Backup & Restore (`NocBackupRestoreEngine.kt`, `PersistentNocRepository.kt`)**:
   - Preserves `incidentLinks`, `alertTimeline`, and `userConfiguredIntervalMinutes` across schema versions v1–v3, rejects SHA-256 tampering, secret/token/Keystore injections, and cross-company mismatches, and commits restorations inside `RoomDatabase.withTransaction` so mid-restore failures roll back atomically.

---

## 5. Verification Boundary (Phase 6)
- **Verified in Automated Local/Robolectric Suite (`NocPhase6Test`, `NocPhase5Test`, `NocPhase4Test`, `NocPhase3IntegrationTest`, `NocEngineTest`)**:
  - Real SQLite `v1 -> v2 -> v3` (`MIGRATION_1_2` + `MIGRATION_2_3`) migrations, unified incident->task->outage->alert cascade workflows, `SubscriberAssociationEngine` `STALE` detection, monitoring cancellation/restart recovery/`WorkManager` scheduling (`RE-09` null preserved), 7-role client-side RBAC + company isolation, atomic `withTransaction` backup/restore rollback + secret exclusion, and Compose UI rendering across LTR/RTL & Light/Dark (`SubscriberWorkspaceScreen`, `SubscriberDetailContent`, `NocIntelligenceScreen`, `NocInteractiveTopologyGraph`, `PreventiveMaintenanceTab`).
  - Verified Run (`./gradlew :app:testDebugUnitTest`): **41/41 passed (0 failed, 0 errors, 0 skipped)** across `ExampleUnitTest` (1), `ExampleRobolectricTest` (1), `NocEngineTest` (5), `NocPhase3IntegrationTest` (9), `NocPhase4Test` (10), `NocPhase5Test` (8), and `NocPhase6Test` (7).
  - Verified Debug APK (`./gradlew assembleDebug`): `app/build/outputs/apk/debug/app-debug.apk` (`versionCode = 1`, `versionName = "1.0"`, `32M`, SHA-256 `cfb7528e64ef1ee1e666848ad638e5d6a12e71fda59c9381a9082cf8892e711f`).
- **Pending Live Hardware & RE Verification**: Physical MikroTik routers (`8728/8729`/REST), physical OLT chassis (`Huawei`, `ZTE`, `BDCOM`, `C-Data`, `HSGQ`, `V-SOL`), live WireGuard VPN pipes, and unconfirmed `RE-01`..`RE-11` original backend/scheduler protocols remain unactivated until field hardware access and verified Blutter artifacts are supplied (see `docs/PHASE6_PRODUCTION_READINESS_REPORT.md` for the Controlled Hardware Acceptance-Test Checklist).
