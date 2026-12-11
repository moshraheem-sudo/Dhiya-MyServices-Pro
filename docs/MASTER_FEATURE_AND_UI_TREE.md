# MyServices Pro — Master Feature & UI Tree (Updated with NOC)

## 1. Master Feature Tree
1. **Authentication & Multi-Company Workspaces**
   - Google Sign-In (`CredentialManager`), Guest/Developer Emulator Mode with 7 client-side role presets (`OWNER`, `SUB_MANAGER`, `NETWORK_ENGINEER`, `ACCOUNTANT`, `FIELD_TECHNICIAN`, `SALES_SUPPORT`, `EMPLOYEE`) and explicit local-UX / read-only-device disclosures, Biometric/Device Lock, Multi-company switching & combined view.
2. **Executive Dashboard**
   - Subscriber status KPIs, Financial KPIs, Revenue windows (Today/Yesterday/Week/Month), Package distribution & realized profit, Recent activity ledger.
3. **Subscribers CRM & Unified Subscriber Workspace (`SubscriberWorkspaceScreen`)**
   - Full CRUD, 15 filters, 9 sort modes, Cash/Credit/Partial/Balance/Card renewals, Queue-after-expiry vs immediate renewal, Fixed-price override priority, Debt & credit ledger, Free trial users, Activation requests, GPS & WhatsApp/Telegram alerts.
   - **Unified Subscriber Workspace (`subscriber_workspace/{subscriberId}`)**: Single coherent screen linking Account & Subscription, Billing & Payment History, PPPoE Session, CPE & Devices, Tower/Sector & OLT/PON/Box/ONT associations (`SubscriberAssociationEngine`: `VERIFIED`, `PARTIAL`, `AMBIGUOUS`, `STALE`, `MISSING`), Traffic History, Optical Measurements, Network Health, Active/Historical Incidents, and Maintenance Visits with direct cross-screen navigation.
   - **Reference detail layout (7D.1, `SubscriberReferenceSections.kt`)**: Sheet + workspace share toolbar (back/copy/print), green summary card, debt card, five quick actions (extend/edit/disable/disconnect/more), expandable connection info (duration/traffic/session IP/freshness) and device info (refresh/configuration/actual reachability). Subscription, session and device statuses stay independent.
   - **Prefilled editor & action integrity (7D.2, `SubscriberAddEditDialog.kt`)**: Edit opens the selected subscriber's editor directly from sheet and workspace. Sections: personal, account & credentials (password local-only), subscription/pricing (permission-gated, confirmation on change; balances read-only — money moves only via audited finance transactions), tower/sector/device (read-only binding summary), location, notes. Disconnect is labeled local-only and never presented as provider session termination; workspace renewal requires explicit confirmation.
   - **Subscriber charts & analytics (7D.3, `SubscriberAnalyticsEngine.kt` + `SubscriberAnalyticsSections.kt`)**: Both detail surfaces gain a topology chain card (subscriber→CPE→sector→tower→router, or subscriber→ONT→box→splitter→PON→OLT) and company-checked subscriber-scoped charts: live throughput (Mbps) from the bound CPE node's telemetry only (tower/router totals never substituted), daily/weekly/monthly consumption (GB) via trapezoidal elapsed-time integration with a 1h missing-gap cap and session-counter fallback (weekly never fabricated), wireless signal/latency history with latest CCQ (CCQ history explicitly not recorded), and ONT optical RX/TX history for the subscriber's own ONT. Every card shows an explicit freshness pill (Measured/Cached/Stale/Simulated/Unknown); synthetic series appear only in labeled Guest/demo fixtures. Duplicate timestamps dedupe last-wins; cross-company references resolve to unknown segments. **Independent gateway (7C.2-A audit)**: no site-local gateway runtime exists yet — the 7C.1 broker dials devices directly and 'gateway' is an enrolled broker identity; `PHASE7C2_GATEWAY_ARCHITECTURE.md` specifies the missing dial-out runtime, config sync, edge read-only mediation, TLS/reconnect/revocation requirements, lab tests and 7C.2-B→E sequence. **Final acceptance (7D.4)**: full-stack sheet+workspace verification over one fixture, renewal-cancel no-op test, shared company-isolated session resolution (ACTIVE preferred over closed predecessors) across engine/sheet/workspace, company filters on all binding/association/session/device lookups, precise consumption labels (estimated integration / current-session counters); credential + confirmation audits recorded in `PHASE7D4_CHECKPOINT.md`.
4. **Network & Devices (`DevicesScreen`)**
   - 13 Vendor profiles (`MIKROTIK`, `UBIQUITI`, `HUAWEI`, `ZTE`, `BDCOM`, `CDATA`, etc.), Wireless (`Signal/CCQ/LAN`) & Fiber (`Optical RX/Temp/PON`), Live LAN/TCP probe (`80/443/8291/22`), Threshold settings, Default CPE credentials, Direct jump to NOC.
5. **Network Operations Center (`NocScreen`), Operations Intelligence (`NocIntelligenceScreen`), Fiber (`FiberManagementScreen`) & Tower Builder (`TowerBuilderScreen`)**
   - **NocScreen (`noc`)**: Hierarchy (Regions, POPs, Towers, Directional Links, Sectors, Nodes), Interactive Multi-Mode Topology (Dependency Canvas + `Company -> Region -> POP -> Tower -> Sector -> Device -> Subscriber` Explorer + `OLT -> PON -> Splitter -> Distribution Box -> ONT -> Subscriber` Fiber ODN Explorer + Outage Impact Inspector), RCA Outages, PPPoE/RADIUS accounting & time-series lab, WireGuard & RO MikroTik/SNMP adapters, Unified Incident (`nocCreateSubscriberIncident`) -> `FieldTask` -> Completion cascade (`IncidentLinkRecord`, `NocOutage`, `AlertRecord`).
   - **NocIntelligenceScreen (`noc_intelligence`)**: 5-tab workspace covering Health & Capacity Intelligence (explainable factor scoring with `INSUFFICIENT_DATA` honesty), Alert Lifecycle & Maintenance Windows (dedup, ack, escalate, recovery, timeline), Monitoring Profiles, Single-Flight Cancellation, Restart Recovery & Independent Local `WorkManager` Schedule (`RE-09` original cadence preserved `null`), 8-Dimension Historical Analytics Dashboard, and Secret-Free Company-Scoped Backup/Restore (SHA-256 validated + atomic Room rollback).
   - **FiberManagementScreen (`fiber_management`)**: Multi-vendor OLT inventory & RO SNMP probe (`Huawei`, `ZTE`, `BDCOM`, `C-Data`, `HSGQ`, `V-SOL`, `NSC RTV = UNSUPPORTED`), PON Port Matrix, ONT discovery & historical optical RX/TX trend chart, ODN splitters/distribution boxes/ports, and Fiber Outage RCA.
   - **TowerBuilderScreen (`tower_builder`)**: Tower elevation levels (`TowerLevel`), device placement (`Master`/`Slave` PtP/PtMP & Fiber Trunk), interactive `TowerAzimuthRadarCanvas` sector/backhaul compass, and peer backhaul links.
6. **Finance, Expenses & Cashbox Settlement**
7. **Sales & Inventory (POS)**
8. **Team, Sub-Managers, Field Tasks & Preventive Maintenance (`TeamAndFieldScreen`)**
9. **Packages, Pricing Calculator & Scratch Cards**
10. **Subscriber Portal, QR Login & Messaging Templates**
11. **Reports, NOC Historical Analytics & PDF/POS/CSV Export (`ReportsAndPrintScreen`)**
12. **Smart AI Assistant (Gemini via Firebase AI Logic)**
13. **Settings, Appearance, Arabic Typography & Backup**

---

## 2. UI Navigation Tree
```
MyServicesProApp
├── AuthScreen (Google Sign-In | Guest Owner | Sub-Manager | Employee)
└── AuthenticatedErpShell (Bottom Nav on Compact / NavigationRail on >=600dp)
    ├── [Tab 1] DashboardScreen (`dashboard`)
    ├── [Tab 2] SubscribersScreen (`subscribers`)
    │   ├── SubscriberDetailSheet (7D.1 reference layout; Tower/FTTH Assoc + STALE/AMBIGUOUS/MISSING badges) -> Edit opens prefilled AddEditSubscriberDialog directly
    │   ├── SubscriberWorkspaceScreen (`subscriber_workspace/{subscriberId}`) -> Direct links to NOC / Fiber / Tower / Intelligence / Team / Devices / Reports; Edit opens prefilled editor via onEditSubscriber
    │   └── AddEditSubscriberDialog (7D.2 sections: personal / account & credentials / subscription & pricing / tower·sector·device / location / notes)
    ├── [FAB]   QuickActionsModalSheet (New Activation, Quick Renew, Expense, Debt, POS)
    ├── [Tab 3] DevicesScreen (`devices`) -> NocScreen (`noc`) | NocIntelligenceScreen (`noc_intelligence`) | FiberManagementScreen (`fiber_management`)
    └── [Tab 4] MoreHubScreen (`more`)
        ├── NocScreen (`noc`)
        │   ├── Tab 0: Towers, Hierarchy & Shortcuts -> NocIntelligenceScreen | FiberManagementScreen | TowerBuilderScreen
        │   ├── Tab 1: Multi-Mode Topology (Canvas / Tower Explorer / Fiber ODN Explorer) & RCA Outages -> DispatchTicketDialog
        │   ├── Tab 2: PPPoE / RADIUS Sessions & Counter Lab
        │   └── Tab 3: WireGuard Tunnels, Read-Only MikroTik & Capability Matrix
        ├── NocIntelligenceScreen (`noc_intelligence`)
        │   ├── Tab 0: Health & Capacity Intelligence
        │   ├── Tab 1: Alerts, Escalation, Timeline & Maintenance Windows
        │   ├── Tab 2: Monitoring Profiles & Bounded Sweep Runs (RE-09 notice)
        │   ├── Tab 3: Historical Analytics (8 Evidence-Based Dimensions)
        │   └── Tab 4: Company-Scoped JSON Backup & Safe Restore (SHA-256, Secret-Free)
        ├── FiberManagementScreen (`fiber_management`)
        │   ├── Tab 0: OLT Inventory & RO SNMP Capability Matrix
        │   ├── Tab 1: PON Port Matrix
        │   ├── Tab 2: ONT Discovery & Optical RX/TX History Chart
        │   └── Tab 3: ODN Splitters, Boxes/Ports & Fiber Outage RCA
        ├── TowerBuilderScreen (`tower_builder`) -> Elevation Levels & Azimuth Radar Canvas
        ├── ReportsAndPrintScreen (`reports`) -> Tab 6: NOC Historical Analytics & Availability
        ├── FinanceScreen (`finance`)
        ├── ReceiptArchiveScreen (`receipt_archive`)
        ├── SalesAndInventoryScreen (`sales_inventory`)
        ├── ActivationRequestsScreen (`activation_requests`)
        ├── FreeUsersScreen (`free_users`)
        ├── TeamAndFieldScreen (`team_field`) -> Maintenance Tasks, NOC Incident Links & Tab 3 Preventive Maintenance / Inspections
        ├── PackagesAndCardsScreen (`packages_cards`)
        ├── PortalAndMessagingScreen (`portal_messaging`)
        ├── NotificationsScreen (`notifications`)
        ├── AiAssistantScreen (`ai_assistant`)
        ├── AccountAndCompaniesScreen (`companies_account`)
        └── SettingsScreen (`settings`)
```
