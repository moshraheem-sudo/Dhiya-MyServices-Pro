# Phase 7B checkpoint (start)
Baseline Phase 7A: 50 tests pass, debug APK 73bb247d... (32MB).
App INSTALLED on phone dd0bd404 (com.aistudio.applet.kkkgsn) and launched: MainActivity foreground, pid alive. (7A install had failed user-restricted; now Success.)
Git: initialized this phase (was not a repo). .gitignore excludes keystores, .env, local.properties, build artifacts, google-services.json.
Plan: RoutingDeviceTransport into LiveNetworkProbeCoordinator (preflight + LAN stage + outcome assessment), JSch SSH behind ReadOnlySshExecutor (fingerprint pinning, read-only policy), HTTP relay lifecycle vs JDK loopback broker fixture in tests, suspected-vs-confirmed UI labels, extend belongsToUserCompany to all company-scoped collections, legacy password migration doc (no prod data touched).
## Phase 7B complete
Git: baseline commit 3b72b42 (162 files; keystores/.env/local.properties/google-services/.aistudio/work excluded).
Coordinator: RoutingDeviceTransport gate before RouterOS/SNMP vendor clients (UNSUPPORTED/AUTH/TIMEOUT -> DEGRADED suspected outcome, never OFFLINE), LAN stage via transport when configured, NodeProbeOutcome.assessment+transportKind. Default transport=null preserves legacy (MainErpViewModel/scheduler unchanged) — wire RoutingDeviceTransport(...) there when broker/LAN policy decided.
SSH: mwiede JSch 0.2.21, fingerprint pinning (SHA256:, unpinned/mismatch AUTH_FAILED), vault-supplied secret param, ReadOnlyCommandPolicy, cancellation disconnect.
Relay: HttpRelay lifecycle open(24-hex channel)/ping/close vs JDK loopback broker fixture (auth 401, udp echo base64), OkHttp cancellation on coroutine cancel; WsRelay falls back to configured HTTP (live WS server fixture NOT implemented — limitation).
UI: NocScreen DEGRADED="Suspected - re-probe", OFFLINE="Confirmed (repeated)" chips.
Security: belongsToUserCompany on all 32 company-scoped create/update rules; LEGACY_PASSWORD_MIGRATION.md (owner-run delete-field + rotate, no prod data touched).
Tests: 56/56 (Phase7B +6). APK sha256 13835f796d4ac31064c0b9f66a971ec0c5751f513e737e1285437ed981d30b7d, installed+launched on dd0bd404.
Item 7 of brief was truncated ("Cross-check") — not executed; needs full text.
