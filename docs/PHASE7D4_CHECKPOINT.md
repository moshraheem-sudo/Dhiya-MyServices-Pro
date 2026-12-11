# Phase 7D.4 Checkpoint — Subscriber Final Acceptance

Date: 2026-12-12
Base: `0ac6270` (7D.3). Acceptance-only pass over 7D.1–7D.3: audit, two
minimal integrity fixes, one precision label change, new acceptance tests.
No new features. Synthetic fixtures only; no production/original-app
interaction, no real financial changes, Kotlin only.

## Verified together (details + editing + all five analytics cards)
- `NocPhase7D4Test.fullStackSheet_rendersAllFiveAnalyticsCardsArabicDark`:
  one full fixture (bound CPE telemetry + ACTIVE session + ONT fiber chain)
  renders topology/throughput/consumption/wireless/optical cards incl.
  `subscriber_optical_chart` and the `OLT-74` chain end on the sheet.
- `fullStackWorkspace_rendersAllFiveAnalyticsCardsEnglishLight`: same five
  cards on the workspace (scroll-asserted through the LazyColumn).
- 7D.1 layout suite, 7D.2 editor/integrity suite and 7D.3 analytics suite
  all remain green unchanged (117 app tests total, see below).

## Reference-screenshot comparison (item 2)
The two original reference screenshots are still not accessible as files:
the Dec-9 Temp placeholders were unreadable in 7D.1, and the Dec-10
`codex-clipboard-*.png` set (checked 2026-12-10 23:55 trio) shows an
unrelated Q&A app. Comparison basis therefore remains the 7D.1 textual
layout spec derived from those screenshots in-session, plus the blutter
asm evidence (`subscriber_detail_screen.dart`). The 7D.1 implementation
was built to that spec and is locked by `NocPhase7D1Test`; no layout
deviation was found in this pass.

## Audit findings & fixes (items 3–5)

### Traffic attribution / estimated consumption / buckets / gaps / sessions
- Attribution holds: charts use only the bound CPE node's own telemetry;
  tower/AP/router totals and foreign-company nodes rejected (7D.3 engine
  tests + new 7D.4 foreign-binding test).
- **Session preference fixed**: sheet/workspace/ engine previously took
  `sessions.firstOrNull` (arbitrary order). New shared
  `SubscriberAnalyticsEngine.resolveSession` prefers ACTIVE, then latest
  interim — a closed predecessor no longer shadows the live session
  (`engine_prefersActiveSessionAndRejectsForeignBinding` proves a CLOSED
  newer-interim session loses to the ACTIVE one, fallback = 5.0 GB not 99 GB).
- Counter resets remain delta-safe (`AccountingAndCounterEngine`
  wrap/reset-aware deltas feed daily/monthly accumulations).
- Labels made precise: integrated consumption is now "Estimated from CPE
  measurements" (interval integration between samples is an estimate;
  >1h gaps contribute nothing), fallback is "From current-session
  counters" (see remaining limitation L1).

### Company authorization — **gap found and fixed**
Sheet and workspace resolved bindings/associations/sessions/ONU/devices by
subscriber id/username only (pre-existing code). A foreign-company record
with a colliding subscriber id or username would bind. Fixed minimally:
company filters on sheet (binding, association, linked device) and
workspace (binding, association, ONU, CPE devices, print-path lookups,
bind-dialog existing-binding); explicit foreign-company devices rejected
(blank-company legacy records tolerated). All prior tests pass unchanged.

### Credentials (encrypted handling)
- Subscriber PPPoE `password`: local-only legacy field — omitted from the
  Firestore write map (`ErpRepository:418`), excluded from backups by the
  `NocBackupRestoreEngine` denylist (`"password"`), never serialized to
  exports; lives only in-memory (owner) / Guest snapshot. No plaintext
  at-rest column exists. (Owner-run deletion of any legacy Firestore field
  remains from Phase 7A.)
- Device credentials: AndroidKeyStore AES-GCM vault (unchanged).
- Relay gateway token: DataStore ciphertext (7C.1, unchanged).

### Financial confirmations & cancel
- Workspace renewal executes only after confirmation; **new test**:
  `workspaceRenewCancel_leavesTransactionsAndSubscriberUntouched` — Cancel
  dismisses the dialog, zero transactions, stored subscriber unchanged.
- Editor pricing confirmation + cancel no-op: 7D.2 suite (unchanged).
- Finance dialogs (pay/add-debt/add-credit/pricing) unchanged:
  dismiss-without-confirm executes nothing.

### RTL / themes / scrolling / readability
- AR-dark sheet + EN-light workspace acceptance tests; charts are
  Canvas-rendered inside scrolling cards (sheet Column-scroll, workspace
  LazyColumn) with legends and numeric rows beneath every chart.

## Phone / screenshots (item 6)
Single `adb devices` check: **empty list — phone unavailable**. Per
instruction, no repeated ADB attempts; no install/capture this phase.
On-device Guest screenshots of 7D.1–7D.4 surfaces remain pending
reconnection (synthetic data only when attempted).

## Suites & APK
- App: **117/117** (113 prior + 4 new `NocPhase7D4Test`).
  Relay-server: **21/21**.
- One pre-existing flake observed: `NocPhase7B2Test.
  coordinatorSweepBinaryLifecycleThroughTransport` failed once in a full
  run, passed isolated and in the final full rerun (timing-sensitive
  transport sweep; unrelated files untouched this phase).
- APK SHA-256: `7b25c1ed1bd0022588c057ba8617ac198f4db87604ff65043274c6280e48ed03`
  (35,596,463 bytes). Identity unchanged `com.aistudio.applet.kkkgsn` v1/1.0.

## Remaining defects / limitations (accepted, documented)
- **L1**: Session-counter fallback counts the *current session only*; after
  a same-day reconnect it understates the calendar-day total. Proper fix
  needs day-stamped usage records (schema change — out of scope). Label
  now states current-session scope exactly.
- **L2**: CCQ history is not recorded anywhere; card shows latest CCQ only
  (stated in UI). Needs a recording source to chart history.
- **L3**: Reference screenshots + phone unavailable (above) — visual
  on-device comparison still pending hardware access.
- **L4**: Pre-existing timing flake in `NocPhase7B2Test` sweep lifecycle
  (see Suites). Not introduced or worsened by 7D.4.
