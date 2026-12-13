# Phase 7C.2-E.3-C.2 Checkpoint — Remote Device Mapping Settings

Base: `a640704` (7C.2-E.3-C.1). Audit commit `2212e19` already separate.
No production requests, no original-app interaction, no real device polling,
identity/signing/data preserved (`adb install -r`).

## What was built

Persistent settings surface for the explicit remote-operation mappings
(E.3-A/B engine), replacing the hardcoded empty map:

- **New screen** `RemoteDeviceMappingsScreen` (route `remote_mappings`),
  entered from Settings → Data & Devices ("Remote Device Mappings (via
  Gateway)", count subtitle, role-gated Open button next to CPE credentials).
  Arabic RTL + English via existing `tr()`, existing theme/components
  (`ErpTopBar`, `ErpCard`, `CompactButton`, `EmptyStatePanel`).
- **Add / edit / delete:** list of scoped mappings (node id, remote device
  id, operation+params summary, site/gateway/ONT extras) with edit/delete
  actions and a delete confirmation dialog; inline form for add/edit with
  node/site/ONT suggestion chips from the scoped NOC data, company fixed to
  the active company (company picker only in combined scope), optional
  gateway/ONT ids, and the closed 7-operation picker with per-operation
  parameter fields (RouterOS path/query, SNMP OID, walk root+maxEntries,
  SSH reading key, CPE section, ONT optical none).
- **Persistence:** mappings are configuration identifiers + typed params
  only (no credential field exists), encoded by the new fail-closed
  `RemoteDeviceMappingCodec` into `UserUiPreferences.remoteDeviceMappingsJson`
  (DataStore). Empty by default; decode drops malformed/invalid/duplicate
  entries and never guesses.
- **Reactive wiring:** hardcoded `val remoteDeviceMappings = emptyMap()`
  replaced by `_remoteDeviceMappings` StateFlow loaded from prefs and
  consumed live by `LiveNetworkProbeCoordinator.remoteMappingsProvider`;
  `MainErpUiState.remoteDeviceMappings` carries the company-scoped entries
  to the UI (set on snapshot apply, mapping load, and every save/delete).

## Rules enforced (ViewModel)

- **Role:** save/delete require `canManageNocTopology` (OWNER /
  NETWORK_ENGINEER); UI is read-only otherwise.
- **Company isolation:** single-company scope requires
  `mapping.companyId == activeCompany`; combined scope requires a known
  company id. Delete is likewise scoped. The broker remains dispatch
  authority regardless.
- **Validation:** typed-params `validate()` in the form, `RemoteDeviceMapping`
  init in the ViewModel path, ONT id must exist in the scoped company when
  ONTs are loaded.
- **Duplicates:** one mapping per node id (edit-replace); a second node may
  not claim the same (company, site, remote device, operation).
- **No fallback:** with no mapping (default) remote polling never engages;
  unmapped nodes keep exact prior direct-LAN behavior. No shipped defaults.

## Verification

- New `RemoteDeviceMappingsTest` (6): codec round-trip of all 7 operations,
  fail-closed decode (malformed/dup/invalid dropped), duplicate rule,
  VM save→persist (prefs JSON + UI state), foreign-company rejection,
  duplicate rejection, edit-replace, delete→notfound, role-gate rejection.
- Full suites: **app 162/162, gateway 119/119 (1 POSIX skip), relay 30/30**.
- APK: 35,641,586 B, SHA-256
  `b176aace62b6a89286bc5b777d8535f1404b5d9cd992aa22b4accb35746feca5`,
  `com.aistudio.applet.kkkgsn` v1/1.0 unchanged.
- On-device Guest (idle phone): Settings entry shows count; empty state
  verified; added synthetic mapping (synthetic-node-1 →
  synthetic-gw-device-1, `cpe_telemetry_read all`, synthetic-site-1), saved
  with success snackbar; **force-stop + relaunch proved persistence**
  (Settings subtitle "1 explicit mapping", list intact); then deleted via
  confirmation dialog back to the empty state — device left clean.
  Screenshots: `docs/phase7c2e3c2_screenshots/` (verify_02…10; one
  heads-up-notification capture was discarded for containing unrelated
  personal data).

## Remaining

Row 83's settings-surface half is resolved; its on-device relay CONNECTED
capture (adb-reverse lab broker+gateway, synthetic devices) is the next
task. Production remote operation still requires the operator's own broker/
gateway host and certificate (unchanged, blocked on owner infra).
