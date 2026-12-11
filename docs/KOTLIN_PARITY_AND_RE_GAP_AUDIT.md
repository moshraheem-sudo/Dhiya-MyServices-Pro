# Kotlin Parity Audit, Network Gap Analysis & Reverse-Engineering Register

**Target Platform:** Android Native (Kotlin + Jetpack Compose + Material 3)  
**Reference Baseline:** MyServices Pro `v3.0.38` summary (`2,683` keys / `47` namespaces) + 12 supplied UI screenshots  
**Purpose:** Strictly separate verified operational capabilities from synthetic/sandbox demos and unconfirmed reverse-engineering mechanisms, while preparing clean Kotlin contract seams (`com.example.noc.contracts`) to receive verified Blutter specifications later.

---

## 1. Evidentiary Classification Legend

| Tag | Meaning |
| :--- | :--- |
| `CONFIRMED_LOCAL_RUNTIME` | Executes real on-device/LAN logic or socket/HTTP calls at runtime without fabricating data. |
| `FIRESTORE_USER_SCOPED` | Persists and streams real user-scoped documents in Cloud Firestore (or `GuestLocalStore` in Guest Mode). |
| `SANDBOX_SIMULATION` | Seeded in-memory/local simulation; explicitly labeled synthetic and **not** connected to live external ISP/OLT/RADIUS systems. |
| `OBSERVED_IN_SCREENSHOTS` | UI/UX feature directly visible in the 12 supplied MyServices Pro `v3.0.38` screenshots. |
| `AWAITING_RE_SPEC` | Behavior, protocol, endpoint, or timing rule not yet verified by supplied Blutter/assembly evidence. |

---

## 2. Implemented Kotlin Screen & Module Audit

### A. Core ERP, Billing, Finance & Auth Modules

| Area / Module | Kotlin Files | Current Status | Verification / Parity Notes |
| :--- | :--- | :--- | :--- |
| **App Shell & Navigation** | `MainActivity.kt`, `AppRoutes.kt` | `CONFIRMED_LOCAL_RUNTIME` | Adaptive `NavigationBar` (phone) / `NavigationRail` (tablet), center Quick Actions FAB, 18 routes (`subscriber_workspace/{subscriberId}` added), Biometric/Keyguard gate, Guest Developer Mode, 7 client-side RBAC roles (`OWNER`, `SUB_MANAGER`, `NETWORK_ENGINEER`, `ACCOUNTANT`, `FIELD_TECHNICIAN`, `SALES_SUPPORT`, `EMPLOYEE`) with explicit local-only + read-only disclosures. |
| **Authentication & Company Routing** | `AuthScreen.kt`, `AccountAndCompaniesScreen.kt`, `ErpRepository.kt` | `FIRESTORE_USER_SCOPED` (Google Auth + Guest) | Google Sign-In via Credential Manager + local Guest bypass. **Gaps vs Screenshots (`91b08996`)**: Email/password sign-up verification, password recovery, and 2FA code flow are absent; private `company_route` / `api_client` backend switching is `AWAITING_RE_SPEC`. |
| **Dashboard & Analytics** | `DashboardScreen.kt`, `MainErpViewModel.kt` | `FIRESTORE_USER_SCOPED` | Time greeting, company switcher (+ All Combined), Donut ring chart with 7 clickable subscriber statuses, Balance/Points + Debtors tiles, Financial Analytics (`Revenue` / `Packages` tabs), Deferred debt banner, Relative-time activity feed, privacy number masking (`••••••`). |
| **Subscribers CRM & Unified Workspace** | `SubscribersScreen.kt`, `SubscriberDetailSheet.kt`, `SubscriberWorkspaceScreen.kt`, `SubscriberWorkspaceSections.kt` | `FIRESTORE_USER_SCOPED` | 15 filters, 9 sort options, pagination, bulk actions, fixed-price discount override, QR, WhatsApp/Telegram intents, location pin/maps, debt/ledger actions, plus **Unified Subscriber Workspace** uniting billing, PPPoE session, CPE, Tower/Sector, FTTH ODN, traffic history, optical RX/TX, health, incidents, and maintenance visits (`VERIFIED`/`PARTIAL`/`AMBIGUOUS`/`STALE`/`MISSING`). Live ISP/RADIUS sync remains bounded by real local/LAN/SNMP measurements. |
| **Subscriptions, Packages & Cards** | `PackagesAndCardsScreen.kt` | `FIRESTORE_USER_SCOPED` | Package CRUD, scratch card generator/batch import/status filters, point rewards & pricing rules. |
| **Finance, Cashbox & Expenses** | `FinanceScreen.kt`, `FinanceAndInventoryRepository.kt` | `FIRESTORE_USER_SCOPED` | Financial ledger, daily cashbox settlements, recurring expenses (`Rent`, `Generator`, `Salaries`, `Other`), deleted-subscriber debt archive, cashbox closing audit. |
| **POS Sales & Inventory** | `SalesAndInventoryScreen.kt` | `FIRESTORE_USER_SCOPED` | Inventory items, installment/cash/debt sales, 10 `MovementType` stock audit logs (`Purchase`, `Sale`, `Shortage`, `Surplus`, `Damaged`, `Faulty`, `Repaired`, `Write-off`, `Supplier Return`, `Cancel Sale`). |
| **Team, Field Tasks & Hub Sub-Screens** | `TeamAndFieldScreen.kt`, `HubSubScreens.kt`, `MoreHubScreen.kt` | `FIRESTORE_USER_SCOPED` | RBAC permissions, staff credit/debt settlements, installation/maintenance/collection tasks, Activation Requests, Receipt Archive, Free Users queue, WhatsApp/Telegram templates, Notifications feed. |
| **Reports & Thermal/PDF Print** | `ReportsAndPrintScreen.kt`, `ExportPrintHelper.kt` | `CONFIRMED_LOCAL_RUNTIME` | 6 tabs (`Financial`, `Subscribers`, `Activity`, `Sessions IP/MAC`, `Accounts`, `Earthlink`), 6 time ranges + Custom, real Android PDF generation (`A4`, `POS_80`, `POS_58`), CSV export/share, thermal preview. **Gaps**: Reports `Sessions` searches static `Subscriber.ipAddress/macAddress` rather than live `PppoeSession`; no direct Google Drive API sync or ESC/POS Bluetooth raw socket printer yet. |
| **Settings, Theme, Fonts & AI** | `SettingsScreen.kt`, `SettingsDialogs.kt`, `AiAssistantScreen.kt`, `AiAssistantViewModel.kt` | `CONFIRMED_LOCAL_RUNTIME` | Dark/Light/System theme, 2 design styles, 3 display scales, AR/EN toggle, 5 bundled fonts (`Cairo`, `Tajawal`, `Almarai`, `IBM Plex`, `Noto Kufi`), `v3.0.38` badge, Firebase AI Logic (`Firebase.ai`) assistant & contextual error explainer. **Gaps vs Screenshots (`e28b1f5a`, `3dc3c944`, `fa320460`)**: Real-time `نطاق العرض` (Display Scope selector) vs profit hiding only, `المساعدة والدعم` help center dialog/URL wiring, top persistent status pill (`"1 جهاز"` + link icon in all screens). |

---

#### B. Networking, NOC, Fiber, Operations Intelligence & Telemetry Modules (Cloud Phase 6 Updated)

| Module | Kotlin Files | Provenance | What Actually Works vs. Simulated / Missing |
| :--- | :--- | :--- | :--- |
| **Persistent Room NOC, FTTH & Phase 5–6 Store (v3)** | `NocEntities.kt`, `NocFiberTowerEntities.kt`, `NocPhase5Entities.kt`, `NocDao.kt`, `NocDatabase.kt` (`MIGRATION_1_2`, `MIGRATION_2_3`), `PersistentNocRepository.kt`, `KeystoreCredentialVault.kt` | `CONFIRMED_LOCAL_RUNTIME` | 29 company-scoped Room tables covering Hierarchy, Nodes, Bindings, Sessions, Outages, Tunnels, Credentials, FTTH/ODN, Tower Levels/Placements, Incident Links, Monitoring Profiles/Runs (`CANCELLED` supported), Alerts/Timeline, Maintenance Windows, Preventive Schedules, and Device Inspections with non-destructive `v1->v2->v3` migrations and AES-256-GCM vault. `SYNTHETIC_DEMO` stays isolated in `NocLocalEngine`. |
| **Monitoring Lifecycle & Independent WorkManager Scheduler** | `LiveNetworkProbeCoordinator.kt`, `NocMonitoringScheduler.kt`, `NocPhase5Models.kt`, `NocIntelligenceScreen.kt` | `CONFIRMED_LOCAL_RUNTIME` (`RE-09` schedule `null`) | Single-flight `sweepMutex`, cancellation -> `MonitoringRunState.CANCELLED`, `recoverInterruptedRuns()`, configurable `MonitoringProfile` + independent user-configured Android `WorkManager` schedule (`>= 15m`, `USER_CONFIGURED_LOCAL`). Does **not** claim to replicate `RE-09` original cadence, which stays strictly `null` (`AWAITING_RE_SPEC`). |
| **Network Health, Capacity & 8-Dimension Analytics** | `NetworkIntelligenceEngine.kt`, `NocIntelligenceTabs.kt`, `ReportsAndPrintScreen.kt` | `CONFIRMED_LOCAL_RUNTIME` | Evidence-based scoring across Reachability, Latency, Loss, Optical RX, PON/Sector/Box utilization, and Site Power + 8 Historical Analytics dimensions (`Reports` Tab 6 & `NocIntelligence` Tab 3). Explicitly marks `INSUFFICIENT_DATA` (`scorePct = null`) when measurements are `UNKNOWN`/`UNSUPPORTED`. |
| **Unified Incident Cascades & Preventive Maintenance** | `AlertAndMaintenanceEngine.kt`, `PreventiveMaintenanceTab.kt`, `TeamAndFieldScreen.kt`, `MainErpViewModel.kt` | `CONFIRMED_LOCAL_RUNTIME` | `nocCreateSubscriberIncident` + `dedupKey` suppression + active `MaintenanceWindow` suppression + Acknowledge/Escalate/Recovery + `syncIncidentOnTaskUpdate` cascading task completion to `IncidentLinkRecord`, `NocOutage`, and `AlertRecord`, plus `nocRecordInspection` alert creation. |
| **Read-Only Multi-Vendor OLT SNMP Drivers** | `FiberOltDrivers.kt`, `FiberOltDialogs.kt`, `FiberManagementScreen.kt` | `CONFIRMED_LOCAL_RUNTIME` | Strictly read-only SNMPv2c/v3 OLT drivers & capability matrices for **Huawei, ZTE, BDCOM, C-Data, HSGQ, V-SOL**, explicit `UNSUPPORTED` marking for **NSC RTV** and missing MIB sub-features, optical history chart, and ODN topology. Verified with controlled BER UDP fixtures; live chassis lab test pending (checklist in `PHASE6_PRODUCTION_READINESS_REPORT.md`). |
| **Multi-Mode Topology Explorer & Tower Builder** | `NocTopologyGraph.kt`, `TowerBuilderScreen.kt`, `NocManagementDialogs.kt` | `CONFIRMED_LOCAL_RUNTIME` | Dependency Canvas + interactive **Tower Hierarchy Explorer** + **Fiber ODN Explorer**, Persisted vs. Inferred badges, and Affected-Subscriber Impact Inspector. Original `sector_flow_controller.dart` state machine remains `AWAITING_RE_SPEC`. |
| **Company-Scoped Backup & Atomic Safe Restore** | `NocBackupRestoreEngine.kt`, `PersistentNocRepository.kt`, `NocIntelligenceTabs.kt` | `CONFIRMED_LOCAL_RUNTIME` | Exports company-isolated NOC/Phase 5–6 JSON bundles (`incidentLinks`, `alertTimeline`, `userConfiguredIntervalMinutes`) with SHA-256 integrity hash, strictly excluding credentials & `AndroidKeyStore` keys; rejects tampered, secret-injected, or cross-company imports and executes inside `RoomDatabase.withTransaction` with full rollback on error. |
| **Subscriber Association, Accounting & RCA** | `SubscriberAssociationEngine.kt`, `AccountingAndCounterEngine.kt`, `RootCauseAnalyzer.kt`, `SubscriberWorkspaceScreen.kt`, `SubscriberDetailSheet.kt` | `CONFIRMED_LOCAL_RUNTIME` | Reconciles `Subscriber` records across Tower/Sector/CPE/PPPoE/PON/Box/ONT (`VERIFIED`/`PARTIAL`/`AMBIGUOUS`/`STALE`/`MISSING`), handles counter resets/32-bit wraps/duplicates, and propagates RCA outages without overstating confidence. |
| **MikroTik REST, Binary API & SNMPv2c/v3** | `MikroTikChannels.kt`, `SnmpClientEngine.kt`, `NocDeviceAdapters.kt` | `CONFIRMED_LOCAL_RUNTIME` | Read-only RouterOS v7 REST, Binary API (`8728`/`8729`), and ASN.1 BER SNMPv2c/v3 USM. Verified against loopback sockets & BER fixtures; live router verification pending lab test. |
| **LAN / VPN Reachability & ISP Providers** | `LanReachabilityMonitor.kt`, `ProviderAdapters.kt`, `DevicesScreen.kt` | `AWAITING_RE_SPEC` / `SANDBOX_SIMULATION` | Dynamic `ConnectivityManager` LAN/VPN detection driving banner; in-app VPN pipe (`RE-02`), web relay (`RE-03`), 20-min timer, and private ISP endpoints (`SAS4`/`Earthlink`/`FTTH`/`FiberX` `RE-11`) await Blutter RE. |

---

## 3. Priority Feature Gap Breakdown (Remaining Items Awaiting Hardware / RE Evidence)

1. **Multi-Step Original Sector Flow & Tower Remote Sync (`RE-06`, `RE-07`)**:
   - *Implemented*: Persistent `Region -> POP -> Tower -> Level -> Placement/Azimuth/Master-Slave -> Sector -> Binding`, `TowerBuilderScreen`, and hierarchical `NocTopologyGraph` explorers.
   - *Remaining*: Original `sector_flow_controller.dart` state machine & server sync schema from Blutter (`SectorFlowSyncContract`).
2. **Vendor CLI/HTTP OLT Extensions & Live Chassis Verification (`RE-10`)**:
   - *Implemented*: Read-only SNMP OLT drivers (`Huawei`, `ZTE`, `BDCOM`, `C-Data`, `HSGQ`, `V-SOL`, `NSC RTV = UNSUPPORTED`), PON matrix, ONT discovery/optical history, splitters/boxes/ports, and ODN outage RCA.
   - *Remaining*: Live OLT hardware chassis connectivity + any vendor-proprietary HTTP/CLI endpoints discovered by Blutter.
3. **In-App VPN Pipe, Web Relay & 20-Minute Fallback (`RE-02`, `RE-03`)**:
   - *Remaining*: `conn_vpn_api` WireGuard pipe control, `device_web_relay` tunneling, and RE-02 timer confirmation.
4. **Periodic Background Scheduler & Alert Suppression (`RE-09`)**:
   - *Remaining*: Verified `30m/60m` day/night cadence, `2s` detail refresh, `1h` cooldown, and `connection_readings_uploader` endpoint (`MonitoringTelemetrySyncContract`).
5. **Private Company API Routing & ISP Providers (`RE-01`, `RE-11`)**:
   - *Remaining*: Exact backend endpoints and token payloads for `SAS4`, `Earthlink`, `National FTTH`, `FiberX` (`ProviderExternalSyncContract`), and Google Drive / raw ESC-POS thermal socket printing.

---

## 4. Kotlin Contract Seams Prepared for Upcoming Reverse-Engineering Specs

All contracts are isolated in `app/src/main/java/com/example/noc/contracts/` so Blutter findings can be plugged in incrementally as concrete implementations without touching ERP billing UI or breaking Guest Mode:

| Contract File | Interfaces & Models Added | Target Future Implementation |
| :--- | :--- | :--- |
| `NetworkArchitectureContracts.kt` | `SpecProvenance`, `SubsystemReadiness`, `ArchitectureReadinessRegistry`, `CompanyApiRouteContract`, `VpnTransportController`, `NetworkReachabilitySnapshot`, `DeviceWebRelayContract`, `ProbeSchedulerContract`, `SweepScheduleConfig`, `AlertSuppressionPolicy`, **`ProviderExternalSyncContract`**, **`SectorFlowSyncContract`**, **`MonitoringTelemetrySyncContract`** | Company private API routing, subnet/VPN transport router, web relay, WorkManager/coroutine sweep scheduler, and Phase 5 external ISP/SectorFlow/Telemetry sync adapters. |
| `ProtocolAndTopologyContracts.kt` | `MikroTikTransportChannel`, `RouterOsCredentialHandle`, `SnmpClientContract`, `FiberOltServiceContract`, `PonPortSnapshot`, `OntDiagnosticSnapshot`, `TowerTopologyServiceContract`, `SectorFlowSessionState`, `SubscriberTelemetryContract`, `SubscriberUplinkMapping`, `LiveRateSample` | RouterOS Binary API 8728/8729 + REST parsers, SNMP client, Fiber OLT drivers, Tower/Sector Flow engine, and Subscriber usage/uplink sync. |

---

## 5. Register of Mechanisms Awaiting Reverse-Engineering Evidence (Unconfirmed)

The following items **must not** be fabricated or hardcoded as operational until verified from the upcoming Blutter/assembly reverse-engineering artifacts:

| ID | Target Reference Modules / Rule | Unconfirmed Questions Requiring Blutter Evidence | Prepared Kotlin Slot |
| :--- | :--- | :--- | :--- |
| **RE-01** | `api_client.dart`, `company_route.dart`, `active_company.dart` | Exact base URLs, tenant route headers, auth token/refresh mechanism, and how active company context modifies API routing. | `CompanyApiRouteContract` |
| **RE-02** | `device_net.dart`, `vpn_pipe.dart`, `conn_vpn_api.dart`, `vpn_now.dart` | Exact LAN-vs-outside subnet heuristic triggering `"أنت خارج شبكتك"`, WireGuard/VPN control API (`conn_vpn_api`), auto-return condition, and whether a **20-minute VPN fallback rule** exists in the binary. | `VpnTransportController`, `NetworkReachabilitySnapshot.vpnFallbackWindowMinutes` |
| **RE-03** | `device_web_relay.dart` | How remote HTTP/HTTPS device management requests are encapsulated or proxied through a web relay when direct LAN/VPN is unavailable. | `DeviceWebRelayContract` |
| **RE-04** | `routeros_channel.dart`, `mikrotik_api.dart`, `mikrotik_binary_api.dart` | Exact RouterOS binary API v6/v7 login handshake (pre-6.43 challenge vs 6.43+ cleartext-over-TLS), API tags, queried paths (`/ppp/active`, `/interface`, `/queue`), and credential protection at rest. | `MikroTikTransportChannel` |
| **RE-05** | `snmp_client.dart`, `mikrotik_snmp.dart` | Supported SNMP versions (`v1`/`v2c`/`v3`), exact OIDs polled per vendor (CPU, interface octets, wireless CCQ/signal, optical DOM), and timeout/retry behavior. | `SnmpClientContract` |
| **RE-06** | `tower_api.dart`, `tower_layout.dart`, `screens/network_devices/tower/` | Tower hierarchy schema (POP/Region -> Tower -> Sector -> Link), directional graph coordinate layout algorithm, and remote sync API vs local store. | `TowerTopologyServiceContract` |
| **RE-07** | `sector_flow.dart`, `sector_flow_controller.dart`, `sector_flow_session.dart` | Step-by-step state transitions in the sector flow workflow, auto-discovery vs manual binding, and session completion side effects. | `SectorFlowSessionState`, `TowerTopologyServiceContract.advanceSectorFlow()` |
| **RE-08** | `subscriber_uplink.dart`, `subscriber_usage_store.dart`, `traffic_api.dart` | Authoritative source of online/without-internet status (`RADIUS` vs live NAS poll vs local cache), traffic counter rollup intervals, and chart sampling units. | `SubscriberTelemetryContract` |
| **RE-09** | `deep_probe_scheduler.dart`, `device_sweep_coordinator.dart`, `devices_check_runner.dart`, `connection_readings_uploader.dart` | Exact verification of **30-min daytime / 60-min night** sweep cadence, **2-second** live detail refresh, **1-hour alert suppression cooldown**, **single-open-maintenance-task** deduplication, and `connection_readings_uploader` batch API. | `ProbeSchedulerContract`, `SweepScheduleConfig`, `AlertSuppressionPolicy` |
| **RE-10** | `services/fiber/*`, `screens/network_devices/fiber/*` | Exact OLT management transport (SSH/Telnet/SNMP/HTTP) per vendor (`Huawei`, `ZTE`, `BDCOM`, `C-Data`, `HSGQ`, `NSC RTV`), PON indexing format, and unconfigured ONT provisioning workflow. | `FiberOltServiceContract` |
| **RE-11** | Authorized ISP Provider APIs (`SAS4`, `Earthlink`, `National FTTH`, `FiberX`) | Official endpoint paths, request signatures/cookies/tokens, duplicate-charge prevention lock tokens, and renewal/card activation payloads. | `IspProviderAdapter` (`ProviderAdapters.kt`) |
