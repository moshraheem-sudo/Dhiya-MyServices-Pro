# Phase 7B.1 Checkpoint

Build: `:app:testDebugUnitTest :app:assembleDebug` — **63/63 pass** (56 prior + 7 new
`NocPhase7B1Test`). Note: `NocPhase6Test.rolePermissions_...` flaked once in a full run
(`UncaughtExceptionsBeforeTest` ← Room `:memory:` re-open already-closed) and passed
standalone and on full rerun — pre-existing Robolectric/Room race, not caused by 7B.1 logic.
APK SHA-256 `7d61d52515575d4ff4d7e0479ca0165e3dda134e68f85ab2afdb7f8829ee0c6f` (34 MB),
installed on device `dd0bd404` (`adb install -r` Success), `com.aistudio.applet.kkkgsn/.MainActivity`
foreground, Arabic login screen verified via `uiautomator dump` (guest/employee/Google entry,
v3.0.38 footer, privacy policy). Beyond-login traversal was **not** completed in this pass:
the device was concurrently in use by its owner (eFootball `jp.konami.pesam` foreground);
no further taps were issued into the owner's session. Retry traversal when the phone is free.

Delivered (evidence in `docs/MASTER_FEATURE_PARITY_MATRIX.md`):
- Routing transport activated (ViewModel LAN state + monitoring scheduler).
- Real traffic over transport: RouterOS binary socket connector, SNMP UDP exchange,
  SSH socket factory — counting-transport tests prove socket/UDP usage.
- Real WebSocket relay client (OkHttp WS + Bearer header + JSON ops + HTTP fallback),
  verified against a minimal RFC6455 hub fixture. Production WS stays unconfigured.
- Outage semantics corrected: repeated unreachable alone never confirms physical failure;
  corroboration flag required.
- Tower azimuth helpers, fiber diagnosis ladder (−27 dBm gate, median baseline),
  sector-flow reader grouped by interface.
- Parity matrix (24 rows) across all evidence roots; Freebuff MyServices reports absent on disk.

Blocked (unchanged): production relay/provider integrations pending owner's own
broker/gateway + partner authorization; legacy Firestore subscriber `password` deletion
owner-run only; live lab-device RouterOS/SSH/OLT tests pending hardware access.
Identity, signing, and existing screens preserved; Kotlin remains the sole target.
