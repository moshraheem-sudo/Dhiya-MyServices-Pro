# Phase 7D.3 Checkpoint — Subscriber Charts & Analytics

Date: 2026-12-11
Base: `4c4db0a` (7D.2). Scope: reusable subscriber-scoped analytics on both
existing detail surfaces. No 7D.1/7D.2 cards, actions, dialogs or permissions
removed or changed. Synthetic fixtures only; no production/financial access.

## Implemented

### Engine — `noc/engine/SubscriberAnalyticsEngine.kt`
Single company-checked resolution (`resolve(state, subscriber, linkedDevice,
nowMillis, timeZone)`) feeding both surfaces:

- **Binding/session/CPE scoping**: binding and session matched by
  `companyId + subscriberId` (session also by username within company).
  CPE node = binding node (role `CPE_ONT`) or device-linked CPE node,
  verified `companyId == subscriber.companyId`. Foreign-company nodes,
  tower/router/AP nodes are rejected — node totals are never substituted
  for individual consumption.
- **Scoped points**: only that CPE node's telemetry, `timestampMillis > 0`,
  `DUPLICATE_IGNORED` quality filtered, sorted, timestamp-deduped
  (last sample wins).
- **Freshness** (explicit pill on every card): no points → `UNKNOWN`;
  synthetic-demo source or `SIMULATED` freshness → `SIMULATED`; otherwise
  `AccountingAndCounterEngine.classifyFreshness` (MEASURED ≤120s,
  CACHED ≤15min, else STALE).
- **Consumption (GB)**: trapezoidal integration of scoped Mbps samples over
  elapsed intervals into day (calendar), week (Monday-start) and month
  buckets. Intervals > 1h (`MAX_INTEGRATION_INTERVAL_MS`) are missing data
  and contribute nothing — gaps are never invented across. Without ≥2
  samples, falls back to the session's own current-period daily/monthly
  counters as single buckets; weekly stays honestly empty
  (`consumptionFromSamples=false`, labeled in UI).
- **Wireless**: signal/latency series from scoped points; latest values
  fall back point → CPE node → linked device. CCQ is latest-value only
  (history not recorded — stated in UI), from CPE node or linked device.
- **Optical**: subscriber's own ONT (binding `onuId`, else
  `onus.subscriberId`) within company; readings filtered by company +
  `onuId`, sorted, timestamp-deduped last-wins; freshness derived like
  throughput.
- **Topology**: fiber chain when an ONT is linked
  (subscriber→ONT→box(+port)→splitter→PON→OLT), else wireless chain
  (subscriber→CPE→sector→tower→router, router walked up from CPE parent).
  Every lookup is company-checked; foreign references render as unknown
  (`—`) segments instead of leaking data.

### UI — `ui/screens/SubscriberAnalyticsSections.kt`
- Canvas primitives: `AnalyticsLineChart` (multi-series, optional
  per-series normalization for dBm+ms / RX+TX) and `AnalyticsGroupedBars`
  (down/up pairs), legends, freshness pill (`AnalyticsFreshnessPill`:
  MEASURED emerald, CACHED cyan, STALE amber, SIMULATED violet,
  UNKNOWN grey) and honest empty states.
- Cards: `SubscriberTopologyAnalyticsCard` (horizontally scrolling icon
  chain), `SubscriberThroughputAnalyticsCard` (live chart + current/peak/
  average + bound-measurement + session-average rows),
  `SubscriberConsumptionAnalyticsCard` (Daily/Weekly/Monthly switcher,
  per-bucket GB rows, source note), `SubscriberWirelessAnalyticsCard`,
  `SubscriberOpticalAnalyticsCard` (rendered only when an ONT is linked).

### Integration (additive only)
- Sheet (`SubscriberDetailSheet.kt`): topology → throughput → consumption →
  wireless → optical (if ONT), inserted after the existing NOC telemetry
  card, before the 7D.2 delete block. Tags: `subscriber_topology_chain_card`,
  `subscriber_throughput_card`/`subscriber_throughput_chart`,
  `subscriber_consumption_card` (+ `..._period_day/week/month`,
  `subscriber_consumption_chart`), `subscriber_wireless_card`/`..._chart`,
  `subscriber_optical_card`/`..._chart`.
- Workspace (`SubscriberWorkspaceScreen.kt`): same five cards as new
  LazyColumn items between the 7D.1 primary-renew item and the finance
  card. Tags: `workspace_topology_chain_card`, `workspace_throughput_card`,
  `workspace_consumption_card`, `workspace_wireless_card`,
  `workspace_optical_card`. All prior workspace cards/tags unchanged.

## Verification — `NocPhase7D3Test` (6 tests, synthetic fixtures only)
1. `engine_scopesPointsToOwnCompanyCpeNodeAndDedupes` — tower-node and
   foreign-company points excluded; duplicate timestamp last-wins;
   foreign-company binding target rejected (`cpeNode == null`, no points).
2. `engine_derivesFreshnessStates` — SIMULATED / MEASURED / STALE.
3. `engine_integratesConsumptionWithGapCapAndSessionFallback` — constant
   8/4 Mbps × 1h integrates to exactly 3.6/1.8 GB (daily + monthly);
   2h gap contributes nothing; fallback uses session daily 5.0/1.0 GB and
   monthly 40.0 GB with weekly honestly empty.
4. `engine_scopesOpticalAndBuildsBothTopologyChains` — wireless chain
   names (CPE/sector/tower/router), foreign tower → unknown segment,
   own-ONT readings only (foreign-company reading excluded, dedupe
   last-wins), fiber chain kinds + `Box-A · 7` / `1/1` / `OLT-A` labels.
5. `detailSheet_rendersAnalyticsCardsArabicDark` — all sheet tags present;
   three `محاكاة تجريبية` (Simulated) pills for demo fixtures.
6. `workspace_showsUnavailableStatesAndRejectsForeignTelemetryEnglishLight`
   — cards present; `No throughput measurements recorded…`, `No linked CPE
   found`, `Unknown` pills despite foreign CPE points existing.

Note: an engine bug was caught by test 4 — `distinctBy` (first-wins) ran
before the last-wins map; removed so duplicate timestamps keep the last
sample, matching the telemetry dedupe above.

## Suites & APK
- App unit tests: **113/113** (107 prior + 6 new), relay-server **21/21**.
- APK: `app/build/outputs/apk/debug/app-debug.apk`,
  SHA-256 `1d79c254000dd32dc1746d53911107945a1b7383b34b111895a4842bb0d96859`
  (35,597,296 bytes). Identity unchanged:
  `com.aistudio.applet.kkkgsn` v1/1.0.

## Known limits / deferred
- Phone ADB unavailable at verification (`adb devices` empty) — on-device
  Guest screenshots of the new cards pending reconnection; original app untouched.
- CCQ history: no recording source exists today; card shows latest CCQ
  only and says so. Signal/latency history likewise needs CPE telemetry
  points (present in Guest demo seeding, labeled Simulated).
- Consumption from samples needs ≥2 scoped points within the 1h gap cap;
  sparser real-world polls will show the session-counter fallback.
- `MASTER_PROJECT_REFERENCE.md` does not exist as a separate file; the
  canonical masters updated are `MASTER_FEATURE_PARITY_MATRIX.md` (row 61)
  and `MASTER_FEATURE_AND_UI_TREE.md` (§3, 7D.3 bullet).
