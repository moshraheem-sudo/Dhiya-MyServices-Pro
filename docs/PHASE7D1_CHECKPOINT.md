# Phase 7D.1 Checkpoint — Subscriber Details UI Parity (Reference Layout)

Date: 2026-12-11 · Scope: Kotlin Android app only (`com.aistudio.applet.kkkgsn`). No Flutter/V4/V5. No new charts. No edit-form redesign (7D.2 subscribers list / 7D.3 forms remain separate). Synthetic Guest records only; no original-app interaction, no production access, no real financial operations. All existing actions, permissions, dialogs and advanced workspace sections preserved.

## What changed

New shared sections — `app/src/main/java/com/example/ui/screens/SubscriberReferenceSections.kt`:

- `SubscriberSummaryCard` — green-accent (`EmeraldSecondary`) card: full name, username/phone, independent pills (subscription status, connection status, association status, fixed price), then package, remaining days, expiry date, debt, phone, manager rows.
- `SubscriberDebtCard` — debt amount (coral when > 0, emerald otherwise) + credit balance; actions: **Pay Debt**, **Reminder** (configured WhatsApp debt/expiry template via `sendSubscriberDebtReminder`, same logic the sheet's WhatsApp button used), **Add Debt**. Pay/Add gated by `canCollectDebt || canManageFinance` (unchanged permission).
- `SubscriberQuickActionsRow` — five reference actions: **Extend** (`canRenewSubscribers`), **Edit**, **Disable/Enable** (label/icon switch on `SUSPENDED`; same VM call as before), **Disconnect** (forces session offline only via `updateSubscriberPricingOrStatus(online = false)`; enabled only while online + `canAddSubscribers || canRenewSubscribers`; never touches subscription status), **More** (overflow menu supplied by each surface).
- `SubscriberConnectionInfoCard` — expandable (animated, chevron + session-status pill in header): session duration (`formatSessionDuration(uptimeSeconds)` or stored `sessionDurationText`), download/upload totals (session counters or stored GB), session IP, MAC, NAS IP.
- `SubscriberDeviceInfoCard` — linked device/model/IP/sector/signal rows, actual-reachability pill (`Reachable` / `Unreachable` / `Unknown`, from linked `NetworkDevice.online` falling back to `NocNode.rawReachable`), **Refresh** (existing `nocProbeNodeLan`, permission-gated, disabled without a bound node), **Configuration** (existing binding editor), optional caller slot (sheet's permission-gated read-only CPE fetch button, tag `cpe_fetch_subscriber_btn` preserved).
- Helpers: `formatSessionDuration`, `subscriberClipboardText` / `copySubscriberSummary` (toolbar copy, `trSync` so it is callable from click handlers).

Detail sheet — `SubscriberDetailSheet.kt` (`SubscriberDetailContent`):

- Header replaced by reference toolbar: **Back** (close), title, **Copy** (summary clipboard), **Print** (existing statement PDF handler, now shared with the More menu).
- Removed: pills FlowRow (now inside summary card), "Connection & Plan" card (fields redistributed: package/expiry/debt → summary/debt cards, IP/MAC/traffic → connection card, CPE/sector → device card), primary Renew/Extend row (Extend → quick action; Renew → full-width primary button opening the existing renew modal), finance button row (Pay/Add Debt → debt card; Pricing/Add Credit → More menu), communication row (Call/WhatsApp/Telegram/Map/GPS/QR/PDF → More menu, handlers verbatim).
- Layout order: Toolbar → Summary → Debt → Quick Actions → Open Workspace (existing) → Connection Info → Device Info → Primary Renew → existing NOC telemetry card → Delete (existing).
- Unchanged: renew modal, extend dialog, finance dialog (PAY/ADD_DEBT/ADD_CREDIT/PRICING), GPS dialog, QR dialog, delete-with-debt-transfer dialog, CPE fetch dialog, NOC bind dialog, telemetry card incl. tags `subscriber_noc_telemetry_card`, `subscriber_noc_bind_btn`, `subscriber_noc_probe_btn`, `open_subscriber_workspace_btn`, `cpe_fetch_subscriber_btn`.

Workspace — `SubscriberWorkspaceScreen.kt`:

- `ErpTopBar` gains **Copy** / **Print** actions (existing workspace PDF handler, tower/sector recomputed from state).
- Account card replaced by the shared reference sections with legacy tags kept: summary (`workspace_account_card`), debt card (`workspace_debt_pay_btn` etc.), quick actions (`workspace_extend_btn`, `workspace_toggle_status_btn` preserved; Edit navigates to the subscribers list where the editor lives — deep-link edit is 7D.3 form territory), connection info, device info (Refresh = existing node probe, Configuration = existing bind dialog), primary full-width renew (`workspace_quick_renew_btn`, existing quick-renew execution).
- Unchanged below: `WorkspaceFinanceAndBillingCard` (ledger + finance dialogs), `WorkspaceTopologyAndTelemetryCard`, `WorkspaceIncidentsAndMaintenanceCard`, bind/incident/extend/finance dialogs.

## Independence semantics (verified by test)

Subscription status, live connection status, PPPoE session status and device reachability are rendered from independent sources and never derived from each other. Disconnect only clears the online flag. The Arabic-dark sheet test renders SUSPENDED + "متصل الآن" (online) + "تحديث متأخر" (STALE session) + "غير قابل للوصول" (unreachable device) simultaneously; the English-light workspace test asserts Disconnect disabled while offline with subscription ACTIVE.

## Tests

- New: `NocPhase7D1Test` (3 tests): duration/clipboard helpers; sheet reference layout AR-dark incl. all new tags + independence pills + enabled Disconnect; workspace reference layout EN-light incl. legacy tags, disabled Disconnect, scroll to preserved `workspace_network_topology_card` / `workspace_incidents_card`.
- Full suites: **app 101/101** (98 prior + 3 new), **relay-server 21/21**. `./gradlew :app:testDebugUnitTest :relay-server:test :app:assembleDebug` green.

## APK

- `app/build/outputs/apk/debug/app-debug.apk` SHA-256: `4d33f692a58c8a9fd783951672ca853a3a95e06c0db8b9ca7f2a8d5a48a01d12` (applicationId/version unchanged: `com.aistudio.applet.kkkgsn` v1/1.0).

## Device verification status

- On-device screenshots **pending**: `adb devices` returned empty at verification time (phone disconnected — same blocker noted at 7C.1 close). Rendering is verified by Robolectric compose tests in both Arabic-dark and English-light with synthetic Guest data. Capture Guest synthetic screenshots of sheet + workspace when the phone is reconnected; do not touch the original app.

## Known limitations / deferred

- Workspace **Edit** navigates to the subscribers list (editor dialog is local to that screen); opening the editor directly for the workspace subscriber is part of the 7D.3 form work.
- Reference screenshots supplied as files were unreadable placeholders; the textual layout specification was treated as authoritative (original UI evidence remains in the blutter asm dump).
