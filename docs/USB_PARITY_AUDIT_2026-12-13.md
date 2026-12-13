# USB-Assisted Parity Audit — 2026-12-13 (audit only, no code changes)

Scope: read-only, privacy-preserving. No production requests, no credential
extraction/use, no original-app modification, no financial/network-device
changes. Original app was inspected only on its unauthenticated login /
account-gate screens (already visible, placeholder text only); authenticated
original screens are compared from prior RE evidence (see §4), not relogged.
One screenshot taken while another app unexpectedly came to foreground was
deleted unread beyond recognition and is not retained. Dhiya was traversed
in Guest (synthetic seeded data only). All customer/financial values are
omitted from this report; screenshots kept under `docs/usb_parity_audit_2026-12-13/`
are Dhiya-Guest or original-login screens only.

## 1. Actual project state (verified, contradicts brief)

| Item | Brief said | Actual (2026-12-13) |
|---|---|---|
| Git HEAD | `a832908` Phase 7C.2-E.3-B | **`226beea` Phase 7C.2-E.3-B.1** (one commit past brief), branch `master`, **working tree clean**, no remote |
| Latest APK | — | `app/build/outputs/apk/debug/app-debug.apk` 35,596,964 B, built 2026-12-12 17:40+03, SHA-256 `94b81ad6…3e9c6b3ce9c6b352b85637dc054f3e` — matches B.1 commit message; `com.aistudio.applet.kkkgsn` v1/1.0, minSdk 24/target 36 |
| Was latest APK on phone? | — | **No.** Installed Dhiya lastUpdate was 2026-12-11 21:55 (pre-7D.3/7C.2-E.3 era). Reinstalled with `adb install -r` (Success, data preserved) → lastUpdate 2026-12-13 22:20. Identity/signing/data preserved; no rebuild |
| Test suites | — | Not rerun this audit (audit-only). Last recorded at HEAD: app 152/152, gateway 119/119 (1 POSIX skip), relay 30/30 (B.1 commit) |
| Docs | — | `docs/` has PHASE7A→7D4 checkpoints, PHASE7C2_GATEWAY_ARCHITECTURE §1–27, MASTER_FEATURE_PARITY_MATRIX rows 1–80, MASTER_FEATURE_AND_UI_TREE, RE_REGISTER_CORRECTED, etc. No unnamed pending phase after B.1 is defined in docs — next phase must be chosen (see §6) |

## 2. USB device verification

- `adb devices -l`: **`dd0bd404` device**, product `marble_global`, model
  `23049PCD8G`, Android 15 / SDK 35, 1080×2400 @440dpi. ADB 1.0.41 (plat-tools 37.0.1).
- Original: `com.mysvcs.rad_mysvcs` **3.0.41 (code 211)**, installed via Play
  Store, updated 2026-12-13 14:22. Prior RE evidence was on **3.0.38 (208)** —
  3-version drift: anything only in 208 evidence is unverified on 211.
- Dhiya: `com.aistudio.applet.kkkgsn` present (also many unrelated aistudio
  packages on device — left untouched).
- Phone was dozing at launcher on connect; later it was in active personal
  use (foreground changed under audit). Device interaction stopped at that
  point; both apps force-stopped and launcher restored. No taps were made
  against any third-party app intentionally.

## 3. Live visual/behavioral comparison performed this session

### 3.1 Login / entry (both apps, live, this session) — verified

| Aspect | Original (dark, live) | Dhiya (live) | Verdict |
|---|---|---|---|
| Account gate | "Choose account type": employee (typed) + admin cards, back arrow | Guest / employee / Google entry, account persistence | **PARTIAL** — Dhiya has no distinct admin-vs-employee typed cards on gate (role choice inside AuthScreen per matrix) |
| Employee login | Username + masked password (eye toggle), Forgot password, Login, Google, Create account, 14-day trial banner, privacy policy | Email + password, Google, Guest, create/login tabs, terms/privacy text | **PARTIAL** — Dhiya lacks visible Forgot-password + trial banner on login; adds Guest (original has none) |
| Theme control | Segmented moon/sun/"A (auto)" at top of both gate screens | Theme in Settings (verified below) | Dhiya equivalent exists, different placement; original **light theme unverified this session** (foreground interruption) |
| Language | Arabic RTL | Arabic RTL (default on device) | Match |

### 3.2 Dhiya authenticated-equivalent traversal (Guest, live, this session)

Verified on-device (screenshots §audit dir): launch→login (AR-dark) → Guest
→ Home dashboard (company/scope chip, quick tiles, counts, money empty
state) → Subscribers tab (search+voice, filter chips الكل/نشط/قاربت تنتهي/
منته منتهي/متصل, package + page-size chips, synthetic seeded subscriber,
redacted here) → Subscriber detail sheet (toolbar back/copy/print; summary
card w/ independent subscription/connection/association pills; debt card;
5 quick actions extend/edit/disable/local-disconnect/more + honesty caption
"local only"; unified-workspace button; connection info; device info;
tower/sector binding empty-state; topology chain; live-throughput/
consumption(daily-weekly-monthly)/signal-latency/optical analytics cards
with freshness pills and explicit unavailable empty states) → Devices tab
(UNKNOWN pill, connected/disconnected/alerts counters, NOC + OLT shortcuts,
name/IP/MAC search + voice, status & manufacturer filters, empty state;
**minor visual defect: global FAB overlaps the empty-state "add device"
button**) → More hub (all sections: reports/print, finance, receipt
archive, POS, activation requests, free users, team/field, NOC, NOC
intelligence, fiber, tower builder, full subscriber list, packages/cards,
portal/messaging, notifications, AI assistant, companies, settings) →
NOC (tabs towers-topology/PPPoE sessions, Room-vs-simulated mode,
safe-diagnostic entry, tower/session/RCA cards, add region/POP/tower) →
Fiber (OLT/PON/ONT tabs, counters, 7-driver support matrix) → Tower
Builder (empty state) → Settings (verified sections: account, feature
stories, hide-profits display scope, biometric lock, WhatsApp/Telegram
comms, CSV/JSON backup, CPE credential profiles entry, thresholds
signal −75dBm/CCQ 75%/optical −26dBm/temp 65°C, providers, print spooler
ESC/POS 58/80 + A4, app-permissions viewer, language AR/EN, fonts, support,
privacy, **Remote Relay (Lab)** section — persisted broker
`http://127.0.0.1:18765`, state "not configured", honesty caption).

**Observed discrepancy to reproduce:** More-hub → "full subscriber list"
showed **0** subscribers while the Subscribers tab (same Guest session)
showed **1**. Likely company-scope/filter difference; unconfirmed — treat
as suspected defect (§6 P0-1), not yet a proven bug.

**Stale label:** Dhiya Settings shows version `v3.0.38` while APK is
1.0/1.0 and original is now 3.0.41 — cosmetic compat label, incorrect to
present as app version.

## 4. Original-app comparison basis (reused evidence, not relogged)

Authenticated original behavior is taken from:
`D:\App Flutter\MyServices\analysis_reports\` (25 reports, SCREEN_INVENTORY
~110 pages/~70 sheets), `blutter_output` (770 app files), and
`MyServices_runtime_evidence\portable_package\` (Dec-11 sanitized reports:
COMPLETE_UI_TREE, DEVICE_CONNECTION_WORKFLOWS, TOWER_AND_SECTOR_WORKFLOWS,
SUBSCRIBER_DATAFLOW, TRAFFIC_ACCOUNTING_ANALYSIS, MONITORING_AND_OUTAGE_ANALYSIS,
VPN_AND_REMOTE_ACCESS_ANALYSIS, STATIC_DYNAMIC_EVIDENCE_MATRIX).
Runtime-verified there (account-gated, values omitted): 4-tab shell;
Devices inventory (API/SNMP/SSH labels, connected/disconnected filters,
Full check/Immediate refresh/list-card/tower views, Add-device sheet with
ICMP-without-credentials note); MikroTik live panel (2s graph tick, 8s
health poll, CPU/RAM/temp/PSU/interfaces/traffic chart); Mimosa SNMP-timeout
vs ping-success separation; tower topology (7 towers/6 links then) + link
editor (wireless master/slave + fiber switch-port tabs, per-end device
picker) + tower builder Automatic tab ("Arrange for me" rules);
subscriber detail (identity/plan/expiry/debt/last-connection/device-info,
More sheet: usage daily/monthly + movements) + edit sheet (opened, not
saved, then); VPN connection page (Communication → Connection alerts →
VPN; encrypted profile, connection test 8/8 subs + 6 device reads then,
reverse-check status) via app-level WSS/HTTP pipe to vendor backend +
operator `.ovpn` (no Android VpnService); fiber home gated by
`devices.monitor` + SNMP-registered VSOL/BDCOM OLT (why Fiber tap returned
to list). Static-only: ~380 screen files, 364 endpoints, SAS4/Earthlink/
National-FTTH/FiberX/JTPay server flows.

## 5. Confirmed gaps (prioritized)

Status key: **MISSING** not implemented · **PARTIAL** local equivalent ·
**BLOCKED** needs owner infra/authorization · **UNVERIFIED** cannot confirm
on current evidence · **INCORRECT/SUSPECT** observed mismatch.

### P0 — confirm/fix before new features
1. **SUSPECT (live):** full-subscriber-list 0 vs tab 1 in same Guest session (§3.2). Reproduce + fix scope/filter mismatch.
2. **MISSING:** settings surface for `RemoteDeviceMapping` — confirmed in code: `MainErpViewModel.remoteDeviceMappings = emptyMap()` hard-coded; coordinator accepts provider but **nothing can populate it** (E.3-A/B left this explicitly). Remote gateway path is therefore unreachable from UI on a real phone.
3. **UNVERIFIED (device):** relay CONNECTED state on-device — pending since 7C.1 (row 54/56); Settings shows lab broker persisted but "not configured". Needs adb-reverse lab broker+gateway run (synthetic devices only).
4. **UNVERIFIED (original drift):** original authenticated UI on **3.0.41** vs evidence on 3.0.38; original light-theme login. Both need an authorized, attended session — do not log in with stored credentials unattended.

### P1 — missing/incomplete vs original (from matrix rows 1–80, reconfirmed)
5. **BLOCKED:** all vendor-server features — SAS4, Earthlink, National FTTH (incl. project screens), FiberX, JTPay, Drive backup upload, public portal hosting, live WhatsApp/Telegram/broadcast, server AI assistant, subscription paywall/seats, vendor VPN pipe/gateway (rows 1,2,18,24; Dhiya correctly uses own broker/gateway instead — production blocked on owner's own host/cert, not code).
6. **MISSING screens:** print template designer + Bluetooth receipt-printer flow (PARTIAL now); QR credential sheet; QR staff check-in; voice commands (voice *search* icons exist live in Dhiya, function unverified; `RECORD_AUDIO` is **not** in Dhiya's requested permissions while original requests+has it granted — flag); Apple sign-in; desktop shell (deliberate); bespoke Cisco/Ruijie/AirFiber/Ubiquiti/Mimosa live panels (protocol-generic instead, row: live panels PARTIAL).
7. **PARTIAL:** sector-flow server-sync contract inert (reader works); tower builder verified only empty-state live; fiber live OLT/ONU unverified (fixtures only, all protocols); SSH device interop fixture-only (no curve25519/ed25519/publickey); TP-Link Archer unsupported by design (RSA/AES never attempted); ZTE ONT single-flow fixture only.
8. **PARTIAL (subscriber analytics):** L1 current-session-only consumption fallback after reconnect; L2 CCQ history not recorded (latest only); Huawei stOpticInfo arg semantics unlabeled; original usage sheet had month selector + per-day bars vs Dhiya daily/weekly/monthly engine labels — month-period parity **unverified**.
9. **Permissions delta:** original requests location(2), contacts, BT_CONNECT, RECORD_AUDIO, notifications, biometric, badge misc; granted at audit: notifications, BT_CONNECT, RECORD_AUDIO. Dhiya requests: INTERNET, ACCESS_NETWORK_STATE, POST_NOTIFICATIONS, BIOMETRIC/FINGERPRINT, WAKE_LOCK, RECEIVE_BOOT, FOREGROUND_SERVICE (+GSF). Missing-vs-original that matter: RECORD_AUDIO (voice search), location (location picker is manual lat/lng; original evidence also manual), BLUETOOTH_CONNECT (BT printing). Each needs a decision, not blind parity.

### P2 — cosmetic/accuracy
10. Settings version label `v3.0.38` stale/wrong (§3.2).
11. Devices empty-state button overlapped by FAB (§3.2).
12. Login: Dhiya no Forgot-password/trial affordances visible; original gate admin/employee cards not mirrored (typed-login PARTIAL, row: Auth).

## 6. Prioritized continuation plan & exact next task

**Exact next implementation task — Phase 7C.2-E.3-C: remote-mapping settings
surface + on-device relay verification (synthetic lab only).**
1. (30m) Reproduce P0-1 (full-list 0 vs 1) in Guest; fix the scope/filter
   cause; add regression test. No other change bundled.
2. Settings UI (Data & Devices area, near CPE credentials + Remote Relay
   Lab): CRUD for explicit `RemoteDeviceMapping` (nodeId, companyId, siteId,
   gatewayId, deviceId, protocol/op, optional onuId) persisted encrypted/
   scoped like CPE profiles; validation fail-closed; empty-by-default
   (no fabricated mappings). Wire `remoteMappingsProvider` to it.
3. On-device proof (phone now available): run repo relay-server + gateway
   on PC, `adb reverse`, enroll synthetic gateway/device, set mapping,
   verify CONNECTED pill + one remote CPE/ONT/company-check read rendered
   in subscriber/device screens — synthetic loopback device only, screenshots
   to `docs/phase7c2e3c_screenshots/`. No production/LAN device contact.
4. Fix P2-10/P2-11 opportunistically in same phase; tests + APK hash +
   parity rows per phase convention.

Then, in order: **7C.2-E.3-D** live-lab readiness checklist execution only
when owner supplies lab RouterOS/OLT/CPE + own gateway host/cert (BLOCKED
until then); **7D.5** subscriber-detail month-selector parity + CCQ/signal
history recording (L1/L2 schema decision); **7E** permissions decisions
(RECORD_AUDIO/BT_CONNECT/location) + print-designer/BT-printer scoping.
Provider integrations (P1-5) remain BLOCKED pending owner partner
authorization — do not invent endpoints.

## 7. What was NOT done

No code changes, no rebuilt APK (existing HEAD APK reused), no tests rerun,
no original login, no subscriber/finance values read or transcribed, no
production/LAN/device contact, no Flutter/V4/V5 work, nothing written
outside drive D. This audit doc + matrix rows 81–86 are the only changes
(working tree, uncommitted for review).
