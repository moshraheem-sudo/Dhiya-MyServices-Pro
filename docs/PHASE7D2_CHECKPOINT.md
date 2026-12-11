# Phase 7D.2 Checkpoint — Subscriber Editing & Action Integrity

Date: 2026-12-11 · Scope: Kotlin Android app only. Builds on Phase 7D.1 (`e672331`); its layout and functionality are preserved. No new charts. No production access, original-app interaction, real financial changes, Flutter or V4/V5. Synthetic Guest records only.

## 1. Direct prefilled editor from both detail entry points

- **Sheet** (`SubscriberDetailContent`): Edit quick action already invoked the list-owned editor with the selected subscriber; unchanged and now covered by the reorganized dialog.
- **Workspace** (`SubscriberWorkspaceScreen`): new `onEditSubscriber: (String) -> Unit` parameter; the Edit quick action now calls it with the workspace subscriber id instead of navigating to the list bare.
- `MainActivity`: hoisted `editSubscriberId` + `editSubscriberRequestKey` state beside `addSubscriberTrigger`; workspace callback sets both and `navigateToTab(AppRoutes.SUBSCRIBERS)`.
- `SubscribersScreen`: new optional `editSubscriberId` / `editRequestKey` parameters; a `LaunchedEffect` resolves the id against current state and opens `AddEditSubscriberDialog` prefilled. Defaults preserve all existing call sites.

## 2. Editor organization (`SubscriberAddEditDialog.kt`, complete rewrite of the form body)

The dialog now renders six `ErpCard` sections in the existing scrolling `AlertDialog` (height cap raised 460→520dp for small screens; content still `verticalScroll`):

1. `subscriber_editor_personal_section` — contacts import (unchanged), full name\*, nickname, phone.
2. `subscriber_editor_account_section` — PPPoE username\*, password (existing local-only label/transformation), and in edit mode read-only Status/Debt/Credit rows with a note that balances are managed via Finance actions.
3. `subscriber_editor_pricing_section` — package dropdown (unchanged), fixed price, permanent discount, add-mode initial activation block (unchanged). In edit mode without pricing permission, fixed/discount render as read-only rows with an explanatory note.
4. `subscriber_editor_associations_section` — area/sector text, CPE model, plus read-only bound tower/sector/linked-device summary resolved from `state.noc` bindings/sessions and `state.networkDevices`, with a note that bindings are managed in the workspace.
5. `subscriber_editor_location_section` — latitude/longitude fields bound to the existing model fields (blank/invalid preserves the stored value on save).
6. `subscriber_editor_notes_section` — notes field bound to the existing `notes` model field.

All existing fields, labels, the contacts launcher and validation (`fullName` + `username` required for Save enablement, repository `require(...)` mirror) are preserved. The Firestore update map already persisted `latitude`/`longitude`/`notes`/`area`/`deviceModel`, so no schema or repository change was needed; the Guest store persists the whole object.

## 3. Separation of profile edits from financial/provider-side changes

- **Profile fields** (name, nickname, username, password-local, phone, area, device model, coordinates, notes, package assignment) save through the existing VM gate: create requires `canAddSubscribers`; edit requires `canAddSubscribers || canRenewSubscribers` (`MainErpViewModel.saveSubscriber`, unchanged).
- **Balances** (debt/credit) are not editable in the editor. The dialog forces `debtAmount = initial.debtAmount` in edit mode (pre-existing behavior, now explicit and read-only in UI); money moves only through `payOrAddDebtOrCredit` / renew / extend, which write actor-stamped `FinancialTransaction` records (the audit trail) under `canCollectDebt || canManageFinance` (payments) or `canRenewSubscribers` (renew/extend).
- **Pricing** (package/fixed/discount) in edit mode: fields are hidden behind read-only rows without `canAddSubscribers || canRenewSubscribers`, and any pricing change requires an explicit confirmation dialog (`subscriber_editor_pricing_confirm_btn`) summarizing package/fixed/discount before `performSave()` runs. No new audit channel was invented; success/failure reporting stays with the existing VM `notifySuccess`/`reportError` path, and financial effects remain actor-stamped transactions.

## 4. Disconnect honesty (7D.2 §5)

- Quick-action label is now "قطع محلي" / "Disconnect (local)" on both surfaces (single shared `SubscriberQuickActionsRow`).
- A persistent caption under the quick-actions row states: "Disconnect changes the local flag only; it does not terminate the provider session." (AR equivalent rendered in Arabic locales.)
- No provider-side session termination is claimed anywhere; the action still only calls `updateSubscriberPricingOrStatus(online = false)`. Provider PPPoE session termination remains unavailable-by-design (read-only drivers), matching the synthetic-data disclosures elsewhere.

## 5. Renewal confirmation, freshness, save/cancel, company isolation (§6)

- **Workspace renewal**: the primary button now opens a confirmation dialog (`workspace_renew_confirm_btn`) naming the subscriber, package and cash amount; the VM `renewSubscriber` call executes only on confirm. Sheet renewal already ran through the modal form. Extend dialogs were already explicit forms.
- **Session freshness**: `SubscriberConnectionInfoCard` gained a "Last Session Update" row (`formatDateTime(lastInterimMillis)`) whenever a session exists, next to the independent session-status pill.
- **Save/Cancel**: Save stays disabled until name+username are non-blank; Cancel dismisses with no VM call (state is dialog-local). Verified by test.
- **Company isolation**: the dialog preserves `initial.companyId` on save (active company is only a fallback for creates); VM/repository writes stay user-scoped. Verified by test with active company ≠ subscriber company: saved record keeps its own companyId and its debt untouched.

## 6. Verification

New `NocPhase7D2Test` (6 tests, synthetic Guest data, Robolectric compose):

1. Workspace Edit captures the subscriber id via `onEditSubscriber`; "Disconnect (local)" label + honesty caption render; "Last Session Update" freshness row renders.
2. Editor (AR dark): all six section tags exist, fields prefilled; profile rename saves through the VM guest store with debt (15000) and companyId preserved; dialog dismisses.
3. Pricing change (fixed price 30000) does not persist until the confirmation button is pressed; then persists (`fixedPrice == 30000`).
4. Without add/renew permission, pricing fields are absent (read-only rows + note present).
5. Cancel after editing leaves the stored record untouched and dismisses.
6. Workspace renewal: no transaction exists after opening the confirm dialog; exactly the confirmation click produces the renewal transaction in the guest store.

Note on test mechanics: the guest VM's `uiState` combine never fires under Robolectric (the injected test prefs flow does not emit), so persistence assertions read `vm.guestStore.state` — the guest persistence layer the VM itself writes through. This is a test-harness property, not app behavior.

Full suites: **app 107/107** (101 prior + 6 new), **relay-server 21/21**. AR-dark and EN-light both exercised; editor and workspace are scrollable (`verticalScroll` dialog body, `LazyColumn` workspace).

## 7. APK & device status

- `app/build/outputs/apk/debug/app-debug.apk` SHA-256: `ae9a10177aed10bbe6d124ab8919c608fb5df52894e5e8c2de2c13918ba524a6` (applicationId/version unchanged).
- On-device screenshots **pending**: `adb devices` empty at verification time (same phone-disconnect blocker as 7D.1/7C.1). Coverage this phase is Robolectric compose tests in AR-dark + EN-light with synthetic records. Capture updated detail/edit screens when the phone reconnects; original app untouched.

## 8. Explicitly unchanged / deferred

- No repository, Room schema, VM permission model, or dialog-logic changes beyond the editor presentation + confirmation gate and the workspace renew confirmation.
- Provider-side session termination, remote subscription changes and real financial operations remain unavailable by design (read-only posture from earlier phases).
- Deep-linking into the editor is now done for detail surfaces; list/sheet/workspace entry points all reuse the same dialog instance and VM path.
