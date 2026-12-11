# Phase 7A report
Scope: transport abstraction + connectivity states + RE correction + security audit/remediation. Providers & production remote remain BLOCKED.
See RE_REGISTER_CORRECTED.md for RE-01..11 and PHASE7A_CHECKPOINT.md for build/test/device evidence.
Next priorities: (1) owner S0 relay decision + own broker/gateway; (2) bundle SSH client behind ReadOnlySshExecutor over DeviceTransport (RouterOS/airOS reads); (3) wire RoutingDeviceTransport into LiveNetworkProbeCoordinator lan stage behind flag; (4) live lab verification (MikroTik/OLT) + device install after USB-installs enabled; (5) apply belongsToUserCompany to remaining company-scoped collections; (6) purge legacy Firestore 'password' fields via migration script (owner-run).
