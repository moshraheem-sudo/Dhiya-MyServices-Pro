# Phase 7C.2-E.3-C.3 Checkpoint — on-device gateway integration (UNFINISHED)

Date: 2026-12-13/14 (device clock). Scope held throughout: synthetic loopback
lab only; no original-app interaction by the agent, no production access, no
real network devices, no financial changes. Phone state is **not yet restored**
(see Resume) because the phone owner resumed personal use of the device
mid-test (original app foreground ~12:25–12:26); all agent taps stopped.

## Verified this phase

- Lab broker + gateway + synthetic Ubiquiti CPE fixture (127.0.0.1:18080,
  genuine-shaped JSON: signal −58 dBm, ccq 91.5) reached CONNECTED on both
  sides; Dhiya relay pill reached CONNECTED with the enrolled lab token.
- In LIVE_PERSISTENT (Room) mode, created on-device: region `SyntheticLabSite`
  (REG-01), tower/site `SyntheticTower` (`site_d66a02ba`), node
  `SyntheticAPRlab` (`node_b79fef15`). Duplicate-mapping rule correctly
  rejected a second identical (company, site, device, op) mapping.
- LIVE sweep ran against the mapped Room node. **No remote dispatch occurred**
  and **no data was fabricated**: node stayed `STALE / قياس غير كافية`, last
  genuine values preserved. Broker log: zero operation lines; fixture: zero
  hits. Root cause (code-confirmed): `LiveNetworkProbeCoordinator` fails
  closed with `scope-mismatch` unless `mapping.siteId == node.siteId`, while
  the broker requires the client site to equal the gateway's enrolled site.
  The test mapping used enrolled site `site_dijla_east` ≠ node site
  `site_d66a02ba`, so the app correctly refused before dispatch.

## Fix prepared (not yet proven on device)

- `work/e3c3_lab/lab.py` enrollment `siteId` changed to `site_d66a02ba`
  (the Room node's site) so app scope, mapping, and broker record all agree.
- Lab restarted twice with the fixed enrollment; the new lab token was entered
  on the phone each time (broker `pipe-auth denied` for the stale token, then
  denials ceased after save; pill was still `جارٍ الاتصال` when interrupted).
- Fixture now logs every request (`POST /login.cgi`, `GET …/status.cgi`) to
  `work/e3c3_lab/fixture.log` for dispatch evidence.

## Resume checklist (needs an owner-available phone window)

1. `python work/e3c3_lab/lab.py start-all` (enrolls site `site_d66a02ba`).
2. Dhiya Settings → relay token = new `state.json` enroll token → Save →
   pill `متصل` (allow for exponential-backoff retry after any stale token).
3. Remote mappings: delete the `site_dijla_east` mapping; re-add
   `node_b79fef15 → synthetic-cpe-1`, op `cpe_telemetry_read`, site chip
   `site_d66a02ba`.
4. NOC (LIVE) → `فحص شامل`; verify fixture POST+GET, broker
   `operation-complete … ok`, node card shows signal −58 / ccq 91.5 MEASURED.
5. Failure cases: kill gateway → sweep (last genuine −58 preserved, STALE,
   no fallback); restart gateway → CONNECTED; wrong token → auth failure;
   admin revoke → terminal state; mapped refresh after revoke fabricates nothing.
6. Cleanup: delete mapping, disable relay + clear token + Save, delete the
   synthetic Room region/tower/node, `adb reverse --remove-all`, revoke,
   `lab.py stop-all`, kill fixture by port 18080, delete `state.json`,
   force-stop Dhiya, HOME. Previous relay settings to restore: DISABLED,
   baseUrl `http://127.0.0.1:18765`, wsUrl empty, token empty.

## Current leftover state (preserved, machine-side cleaned)

- Lab processes: **stopped** (broker/gateway/fixture killed; ports
  18080/18765/18766 free). `work/e3c3_lab/state.json` retained (gitignored).
- Phone (Dhiya Guest): relay ENABLED with the last lab token; mapping
  `node_b79fef15 → synthetic-cpe-1 @ site_dijla_east`; Room region/tower/node
  above exist. Restore per step 6 when the phone is next available.
- Screenshots: `docs/phase7c2e3c3_screenshots/lab_01…44` (Dhiya Guest
  synthetic only). Two inadvertent captures of the owner's original-app
  screens were deleted without entering/submitting anything.

## Production Read-Only Guard (same recovery objective)

Centralized `ProductionReadOnlyGuard` (`core/security`): closed typed relay
op allowlist (fail-closed in `RemoteOperationClient.execute`), GET/HEAD-only
device HTTP, SSH reads via the single `ReadOnlyCommandPolicy` (wired in both
SSH executors), management-target validation via `ManagementAccessGuard`,
RouterOS REST read boundary. Landed in commits `30f0a95` and `e8d0790`;
targeted tests (`ProductionReadOnlyGuardTest`, `NocPhase7ATest`,
`NocPhase7C2E1BTest`, `RemoteDeviceMappingsTest`) pass. No APK rebuilt for
the guard (code-only checkpoint; rebuild only if/when E.3-C.3 resumes).

## Blockers / next task

- E.3-C.3 completion blocked only on phone availability (steps 1–6 above).
- Live comparison against the original production data (subscriber/device/
  tower/fiber/session/traffic) remains BLOCKED pending an approved read-only
  data source and credentials (matrix row 93); no credentials were used or
  requested in this phase.
