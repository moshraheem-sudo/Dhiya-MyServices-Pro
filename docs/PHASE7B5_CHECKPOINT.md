# Phase 7B.5 Checkpoint — CPE runtime acceptance & driver integration

Base: `32f97dd` (7B.4). No repeated 7B.4 implementation. Zero production
impact: synthetic fixtures + Guest-mode synthetic data on OUR app only; the
original app was never touched; no production device was contacted.

## 1. Device Login Credentials screen — on-device inspection (task 1–2)

Guest traversal on OUR installed app (phone `dd0bd404`), compared section by
section against the five original screenshots supplied in 7B.4:

- All five families in original order with family icons: ONT Huawei/ZTE
  (cable icon), Ubiquiti (Wi-Fi icon), TP-Link legacy/CPE (router icon),
  TP-Link Archer/Tenda (password-only, no username field), MikroTik CPE
  (API enabled switch, port 8728, TLS switch).
- Arabic RTL layout correct; hint texts wrap without overflow; screen
  scrolls smoothly through all families; eye visibility toggles work.
- Add ("+ إضافة اعتماد آخر") created draft rows; secure Save persisted
  (re-entry shows username + "password saved — leave empty to keep", secret
  never displayed); second profile added; reorder (move-down) flipped order
  on screen *and* in persisted state; after `force-stop` + relaunch both
  synthetic profiles were still present in the same order; both were then
  deleted (cleanup verified — no synthetic data left on the phone).
- Screenshots: `docs/phase7b5_screenshots/01–07`.

Minor observation (out of scope, not investigated): the owner's account
session presented the login screen once after force-stop (auth restore
timing); Guest session was unaffected and worked throughout.

## 2. Production call graph — connected (task 3)

Before 7B.5, `CpeDeviceDrivers.readDevice` and
`resolveExplicitCpeProfile` had **zero production callers**. Now wired:

Devices row / Subscriber Detail / Tower Monitoring inspector
→ shared `CpeFetchDialog` (pick ONE saved profile, approve exact target)
→ VM `nocFetchCpeForDevice` / `nocFetchCpeForNode`
→ `CpeDeviceInfoService.fetch` (guards → resolver → drivers)
→ `CpeDeviceDrivers` / `ZteOntDriver` over the shared
`RoutingDeviceTransport` (relay disabled = fail-closed).

Entry points (permission-gated like the credentials row):
`cpe_fetch_btn_<deviceId>` (Devices), `cpe_fetch_subscriber_btn`
(Subscriber Detail, via linked `NetworkDevice`), `cpe_fetch_node_btn`
(Tower Monitoring inspector). The dialog shows distinct localized outcomes:
success fields / authentication failed / timed out / unreachable /
unsupported — never secrets.

Service guards run **before** any secret resolution or socket:
unapproved target, cross-company device, blank host, Archer vendor,
unsupported vendor, MikroTik API disabled in profile, bogus/foreign/deleted
profile — all fail closed with zero traffic (unit-verified with a counting
transport).

## 3. Evidence cross-check & driver upgrades (tasks 4–5)

Re-mined `DEVICE_PROTOCOL_MATRIX.md` + Blutter `strings.txt` (service files):

- **Huawei** (`huawei_ont_service`): login now sends
  `UserName=&PassWord=&x.X_HW_Token=` plus the pre-login
  `Cookie: body:Language:english:id=-1` (both evidence strings); token
  fallback `[0-9a-fA-F]{16,}` added; `:443` uses TLS; `stOpticInfo`
  5-arg and `stSendStatus` parse sources implemented (args surfaced
  neutrally as `opticInfo` since evidence does not label their semantics;
  RX taken from a dBm-suffixed arg or a negative-decimal candidate).
  Fixed a real regex backtrack bug (`-21.25` was parsed as `1.25`).
- **ZTE** (`zte_ont_service`): vendor dispatch now routes ZTE devices to
  `ZteOntDriver` (endpoints evidence-confirmed). Honest limitation: the
  `login.gch` form field names are best-effort — not evidence-confirmed;
  a page without a parseable RX is reported as fetched-without-RX, never
  as a fabricated value.
- **Ubiquiti** (`ubnt_api`): status payload now also surfaces evidence keys
  `ccq`, `tx_ccq`, `fwVersion|firmwareVersion`, `uptime`. Note: the
  original's primary airOS path is SSH (`mca-status`) — already covered by
  the coordinator's pinned-SSH path; the HTTP driver remains generic.
- **Tenda** (`tenda_service`): read-only
  `/goform/getWifi?random=&modules=wifiBasicCfg` added — surfaces
  `wifiSSID[_5G]`, `wifiEn[_5G]`, security modes. The payload's
  `wifiPwd[_5G]` fields are **deliberately never parsed** (test proves
  absence from results). Write endpoints (`setWifi`, `sysReboot`) are not
  implemented (read-only mandate).
- **TP-Link Archer/Agile/MER**: evidence confirms RSA/AES-encrypted login
  (`&operation=login`, `&data=&h=&s=`, stok sessions). **Unsupported by
  design**: the service returns UNSUPPORTED before resolving any secret or
  opening any socket; the dialog explains this. Not claimed operational.
- **MikroTik CPE**: binary-API identity read (8728/8729 by profile port/TLS)
  via the existing channel; `wifiwave2`/`w60g` REST reads from
  `mikrotik_cpe_service` are **not** implemented (gap recorded in matrix).

Timeout is now a distinct driver outcome (`TimedOut` via
`SocketTimeoutException`; MikroTik transport-failure causes containing
"timeout" map likewise) instead of being folded into Unreachable.

## 4. Security audit (task 6)

- Company isolation: profiles are company-scoped in Room; the service
  additionally requires `target.companyId == activeCompanyId`; foreign or
  cross-family profile ids resolve to nothing (tests: 0 sockets).
- Encrypted storage: Keystore ciphertext in Room v5 (7B.4); snapshot/UI
  expose only `hasStoredSecret`.
- Legacy migration: plaintext DataStore credential keys removed from code
  and purged at startup (`purgeLegacyPlaintextCpeCredentials`, smoke-tested
  under Robolectric; behavioral seeding is impossible without the
  file-private DataStore delegate — documented limitation).
- Deletion: repository delete + service post-delete failure verified;
  on-device delete verified twice (§1).
- Secrets in logs/exports/backups: no `Log`/`println` in drivers or
  service; ShadowLog test proves the login secret never reaches logs or
  results. JSON backup builder is finance-only by signature (no credential
  inputs exist). Platform backup: `allowBackup=false` and the Room DB is
  excluded in both `backup_rules.xml` and `data_extraction_rules.xml`.

## 5. Measured-loss integrity (task 7)

Removed the last synthesized-loss sites in the probe coordinator
(`suspectedOutcome` for TIMEOUT, `timeoutOutcome`): gate outcomes
(UNREACHABLE = inferred, TIMEOUT, AUTH_FAILED, UNSUPPORTED) now keep the
last **measured** `packetLossPct` with `MISSING_INTERIM` quality and an
incremented failure count; RCA keeps DEGRADED via the consecutive-failure
rule; the distinct state stays visible in `OutageAssessment`. Retry logic
(`probeSucceeded`) already required `state == ONLINE`, so removing the
loss=100 marker does not change retry behavior. Tests seed loss=12.0 and
prove it survives timeout and unreachable gates unchanged.

## 6. Verification

- Tests: **91 total** (84 prior + 7 new in `NocPhase7B5Test`: evidence
  happy paths incl. Huawei form/cookie capture + stOpticInfo, ZTE dispatch,
  Ubiquiti fields, Tenda getWifi secret-exclusion; 10-case guard matrix
  with zero-traffic assertions; auth/unreachable/timeout taxonomy +
  ShadowLog hygiene; coordinator measured-loss preservation ×2; legacy
  purge smoke). Three consecutive full executions green.
- Fixed along the way: ZTE RX regex backtrack (`1.25` bug), Ubiquiti
  `jsonNum` trailing-comma capture (`93,` bug).
- APK SHA-256 (7B.5): `1c9cab1a26ed2ce2458d316010422f253f56f95dfac50dbc5e2c626a6b4f426d`
  (`app/build/outputs/apk/debug/app-debug.apk`; identity unchanged
  `com.aistudio.applet.kkkgsn` 1.0/1).
- On-device: §1 (Guest, synthetic; cleaned up; user's game restored to
  foreground after each scripted run — verified via `topResumedActivity`).

## 7. Remaining gaps

- No live-device confirmation for any CPE driver (needs one authorized lab
  device: Huawei ONT / airOS / Tenda / MikroTik CPE / ZTE ONT).
- TP-Link Archer/MER/Agile unsupported (RSA/AES login) — by design.
- ZTE `login.gch` field names unverified; Ubiquiti HTTP login is generic
  (original is SSH-first); MikroTik wifiwave2 REST not implemented.
- CPE fetch over the production path requires the phone on the target LAN;
  relay remains disabled (fail-closed Unreachable) until the owner's
  gateway exists.
- Owner-account login screen appeared once after force-stop (auth restore
  timing) — unrelated to this phase, noted for owner's awareness.
- Legacy Firestore subscriber `password`: owner-run deletion only.
- Production relay/providers (SAS4/Earthlink/National FTTH/FiberX/JTPay):
  owner's gateway + partner authorization required.

## 8. Phase 7C readiness

Ready when **one** of these lands (either unblocks the rest):
1. An authorized lab CPE/ONT on a test LAN (any single vendor) → live
   driver confirmation + first real fetch through the now-complete call
   graph, then per-vendor sign-off.
2. Owner gateway infrastructure (relay endpoint + credentials) → transport
   acceptance for REST/OLT/SSH/CPE over relay, then provider integrations
   per 7B.2/7B.3 plans.

Code-side, nothing blocks 7C: call graph complete, guards tested, outcomes
honest, storage encrypted and isolated, UI verified on-device. Suggested
7C scope: lab-device acceptance per vendor, MikroTik wifiwave2 read,
Archer feasibility only with lab-captured (non-secret) protocol evidence.
