# Phase 7B.4 Checkpoint — CPE/ONT device login credentials + settings audit

Base: `229d525` (7B.3). This phase continues the offline investigation pattern:
no original-app interaction, no protected-storage access, no credential
extraction, no production scanning/changes, no invented provider APIs.
Kotlin only; production relay/providers remain disabled; no Flutter/V4/V5.

## 1. Dedicated Device Login Credentials screen (original structure)

New route `cpe_credentials` → `ui/screens/DeviceLoginCredentialsScreen.kt`,
reachable from Settings → Data & Devices → "ONU / Ubiquiti / TP-Link Login
Credentials" (Open) and from Devices overflow menu. Five families in the
original order, each with its family icon and bilingual (AR/EN) hint:

1. ONT Huawei/ZTE — username + password
2. Ubiquiti — username + password
3. Legacy TP-Link/CPE — username + password (hint warns about device lockout
   after repeated wrong attempts; connecting stays manual-only)
4. TP-Link Archer/Tenda — password only (no username field)
5. MikroTik CPE — username + password + configurable API connection
   (enabled switch, port, TLS switch; default port 8728)

Multiple ordered profiles per family: add ("+ Add another profile"), edit,
delete (trash), reorder (up/down arrows, persisted immediately), password
visibility eye toggle per row, one secure Save button persisting drafts.
Existing profiles show "Password (saved — leave empty to keep)"; secrets are
never displayed back. **No default/hardcoded passwords anywhere** — the copy
deliberately does not reproduce literal default values seen in evidence
screenshots (structure only).

## 2. Storage + integration (Keystore vault, no cycling)

- Room **v5**: `noc_cpe_credentials` (`CpeCredentialEntity`, companyId +
  companyId/family/sortOrder indices), `MIGRATION_4_5`, mappers/DAO.
- Model: `CpeCredentialFamily` (schema flags: `needsUsername`,
  `isPasswordOnly`, `supportsApiConnection`) + `CpeCredentialProfile`
  (snapshot exposes only `hasStoredSecret`, never plaintext).
- Repository: `saveCpeCredentialProfile` (Keystore-encrypts; blank secret on
  edit preserves stored secret and order; password-only forces username="";
  auto order = max+1 in family), `deleteCpeCredentialProfile`,
  `reorderCpeCredentialProfiles` (`require()` rejects foreign ids),
  `resolveExplicitCpeProfile(companyId, family, profileId)` — the **sole**
  resolution API: exact id+company+family match only. There is deliberately
  **no cycling/fallback API**, so one user-approved selection = one attempt.
- Legacy plaintext DataStore settings (`cpe_tplink_creds` = "admin / admin"
  style) **deleted** from `AppPreferences`; `purgeLegacyPlaintextCpeCredentials()`
  removes the three keys (idempotent, called at VM init). The plaintext
  credential summary previously shown in Settings and the legacy
  `CpeCredentialsDialog` (Settings + Devices) are removed — replaced by
  navigation to the new screen.

## 3. Read-only CPE drivers (cross-checked vs original services)

`noc/adapters/CpeDeviceDrivers.kt`: raw HTTP/1.1 session with cookie jar over
`TransportSockets.tcpConnector(transport)` (the GET-only
`transport.httpExchange` cannot do form login; HTTP-relay transport honestly
yields Unsupported/Unreachable). One attempt with exactly the explicitly
resolved credential. Outcomes are a sealed type separating
Success / AuthFailed / Unreachable / Unsupported / Failed, reasons sanitized
(secret never echoed).

- **Huawei ONT**: `GET /asp/GetRandCount.asp` (onttoken) → `POST /login.cgi`
  → `sid` cookie → `GET /html/amp/opticinfo/opticinfo.asp` (RX dBm).
- **ZTE ONT**: `/start.ghtml` sessionid → `POST /login.gch` → getpage
  pid=1002 opticinfo (best-effort from documented endpoints; lab confirmation
  pending).
- **Ubiquiti airOS**: `POST /login.cgi` → SESSIONID → `/index.cgi?uri=/status.cgi`
  (signal/ssid).
- **Tenda**: `GET /login.html` → `POST /login/Auth` → `/goform/getStatus`.
- **TP-Link legacy**: `POST /userRpm/LoginRpm.htm` → `StatusRpm.htm` (uptime).
- **TP-Link Archer**: RSA-encrypted login is **Unsupported by design** (not
  faked).
- **MikroTik CPE**: reuses `MikroTikBinaryApiChannel.readSystemIdentity`;
  port 8729 ⇒ TLS kind; Unauthorized→AuthFailed, Unconfigured→Unsupported,
  TransportFailure→Unreachable.

Verified against a loopback HTTP fixture server (synthetic credentials only):
Huawei RX −19.5 dBm + wrong-password AuthFailed; Ubiquiti signal −62/ssid +
bad-creds AuthFailed; Tenda −55; TP-Link legacy uptime.

## 4. Settings audit (all original sections checked)

Present and retained: feature stories card (switch), manager/actor name
("name in records" dialog), display scope (hide-profits switch), Excel/CSV
export + JSON backup (Google Drive part remains honestly blocked), default
printer (type/paper/name/direct/prevent-duplicate + test print), receipt
printer + print templates (header/footer/showDebt/showUsername).

**Gap found and implemented**: the original Settings has
WhatsApp & Telegram (templates • scheduling) and My Notifications
(finance • devices) rows — ours had the destination screens but no Settings
entry. New **Communications & Notifications** section in Settings navigates
to `PORTAL_MESSAGING` and `NOTIFICATIONS`, with an honest note that external
sending requires a provider gateway (not invented).

## 5. Diagnostics + auth/loss separation

- Approval is required **even for private targets** (runner checks approval
  before allowlist) — added a zero-traffic regression test (0 TCP calls,
  0 sockets when unapproved).
- `LiveNetworkProbeCoordinator.suspectedOutcome`: packetLoss=100 is now
  synthesized **only** for UNREACHABLE/TIMEOUT. AUTH_FAILED/UNSUPPORTED keep
  the last measured loss with MISSING_INTERIM quality (the 7B.3 pin-missing
  loss=100 synthesis is likewise removed).
- `RootCauseAnalyzer`: new rule — consecutiveFailures≥1 with
  MISSING_INTERIM telemetry → DEGRADED — so auth failures stay DEGRADED
  without invented loss. Test: auth-type node loss stays 0.0 with state
  DEGRADED; reachability node (loss=100) also DEGRADED.

## 6. Verification

- Tests: **84 total** (78 prior + 6 new in `NocPhase7B4Test`: family schema +
  legacy-field absence, CRUD/reorder/blank-preserve/explicit-resolution,
  Huawei fixture, Ubiquiti/Tenda/TP-Link fixtures, diagnostic zero-traffic,
  RCA auth/loss separation). Three consecutive full executions green.
- Room upgraded **v4→v5**; Phase4/5 migration tests chained with
  `MIGRATION_4_5`.
- APK SHA-256 (7B.4): `fc143847d1c855c1dddd092f07b7f8732d6914adb632628199425168975d0554`
  (`app/build/outputs/apk/debug/app-debug.apk`, identity unchanged:
  `com.aistudio.applet.kkkgsn` 1.0/1).

## 7. On-device acceptance (OUR app only) — partial, honestly reported

APK installed successfully on phone `dd0bd404`. A fast foreground capture
showed OUR app already signed in (session preserved across `install -r`) on
the Settings screen with the **new Communications & Notifications section**
rendered correctly (Arabic RTL; WhatsApp/Telegram + My Notifications rows;
honest gateway note), plus manager name, display scope and fingerprint rows
above it.

Full traversal (opening the CPE credentials screen, adding/deleting a
synthetic profile) was **not** completed on-device: the phone was in active
personal use throughout (a live online eFootball match, then the owner
actively using OUR app — including generating a PDF account-statement print
preview from the new build, which incidentally verifies launch + printing).
Rather than repeatedly stealing foreground from the owner's live session,
acceptance stops at the captured Settings evidence; the CPE screen itself is
one tap from Settings → Data & Devices and is unit/fixture-verified. The
original app was never touched; the game activity was restored after the
single capture. No credentials were entered on-device.

## 8. Explicitly not done / blocked

- No live contact with any real CPE/ONT/router; drivers verified only against
  loopback fixtures. ZTE flow and TP-Link Archer login remain unconfirmed
  (Archer = honest Unsupported).
- Production relay + providers (SAS4/Earthlink/National FTTH/FiberX/JTPay):
  owner's own gateway + partner authorization required. No endpoints/tokens.
- Legacy Firestore subscriber `password`: owner-run deletion only.
- Original unknowns unchanged (WS-vs-HTTP active choice, `.ovpn` gateway
  owner, usage aggregation, debt-cutoff schedule, SAS proxy token lifetime).

## 9. Next phase candidates

1. Owner taps through Settings → CPE credentials on-device (add/edit/delete a
   synthetic profile) to close the visual acceptance gap.
2. Authorized lab device (any one of Huawei ONT / airOS / Tenda / MikroTik
   CPE) to confirm drivers live, then enable the explicit "fetch device info"
   action already fully wired in UI/storage.
3. Production gateway authorization → relay/providers per 7B.2/7B.3 plans.
