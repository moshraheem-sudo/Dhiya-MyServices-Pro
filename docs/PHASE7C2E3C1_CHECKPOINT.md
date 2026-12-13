# Phase 7C.2-E.3-C.1 Checkpoint — Subscriber Consistency & UI Fixes

Base: `226beea` (7C.2-E.3-B.1). Audit committed separately first:
`2212e19` (USB parity audit, rows 81–86). No original-app interaction, no
production requests, no financial changes, no remote-mapping UI (that stays
7C.2-E.3-C.2 scope), identity/signing/data preserved (`adb install -r`).

## Bug: subscribers tab (1) vs More-hub full list (0)

**Reproduction result (pre-fix APK, Guest, on device):** the clean tab→hub
path did *not* reproduce (both showed 1; hub subtitle verified "1 subscriber").
Code inspection showed both paths already render the single company-scoped
`state.subscribers` (scoped in `applySnapshotToUiState`), but the screen's
local filters (`searchQuery`, `selectedPkgId`, `selectedMgrId`, `currentPage`)
were plain `remember` with no company/jump keying, while only the ViewModel
filter was reset on hub jumps. A retained package/manager/search selection
(e.g. a package id from another company, or from an earlier tab visit kept
alive by `saveState/restoreState` tab navigation) therefore filtered the
scoped list to a bogus empty state — a unit test now proves a foreign package
id yields 0 on the comp_dijla scope while ALL/empty yields the scoped row.

**Fix (single source + guaranteed reset):**
- Extracted pure `SubscriberListFilter.apply(...)` (`viewmodel/SubscriberListFilter.kt`),
  exact prior semantics; `SubscribersScreen` now delegates to it.
- Local list state keyed by `companyId:subscriberListResetKey`
  (`remember(listResetKey)`), so company switches and external jumps always
  start from the unfiltered scoped list.
- New `MainErpViewModel.jumpToSubscribersFilter()` (filter + reset-key bump)
  used by all external jumps in `MainActivity` (dashboard ×1, More hub,
  free-users, global search); in-screen chips keep `setSubscriberFilter`.
- More-hub subtitle now reads `state.subscribers.size` (the rendered source)
  instead of `state.kpis.totalSubscribers`.

## Settings version label

All six hardcoded `v3.0.38` strings (Settings pill, Auth footer,
AccountAndCompanies about, GlobalOverlays support — AR+EN) replaced with
`v${BuildConfig.VERSION_NAME}` (actual build metadata; `buildConfig=true`
already enabled). No other hardcoded version strings remain in `app/src/main`.

## Devices FAB overlap

Center quick-actions FAB suppressed on the Devices route in `MainActivity`
(that screen already has a header "+ device" button; the centered FAB
overlapped the empty-state add button because short content cannot scroll
the button clear — bottom padding was already 96dp). Quick actions remain
available from the other three tabs. No other route/layout changed.

## Verification

- New regression suite `SubscriberListConsistencyTest` (4 tests): ALL/empty ==
  scoped list (tab count == hub count), foreign-package stale state yields 0
  (bug class), status/search still apply, sorting preserved.
- Full suites: **app 156/156, gateway 119/119 (1 POSIX skip), relay 30/30**.
- APK rebuilt: `app-debug.apk` 35,592,453 B, SHA-256
  `aa7e2a08d4582310cb468b709ab076ec628c0d19c720e2b779d0025a98bdbb96`,
  `com.aistudio.applet.kkkgsn` v1/1.0 (unchanged).
- On-device (Guest, phone idle at launcher): installed `-r` Success; tab = 1,
  More→full list = 1 (same screenshot state), Devices empty-state add button
  fully visible with no FAB, Settings version pill reads **v1.0**.
  Screenshots: `docs/phase7c2e3c1_screenshots/` (verify_01…04).

## Remaining (unchanged)

Row 82 resolved by this phase. Row 85 partially resolved (version + FAB done;
login affordances remain with a future auth pass). Remote-mapping settings
UI + on-device relay CONNECTED proof remain the next task (7C.2-E.3-C.2);
provider/blocked backlog (row 86) unchanged.
