# Dhiya read-only recovery | 2026-12-14

Baseline 30f0a95 preserves the unfinished guard, SSH and relay integration. Keep lab screenshots local and untracked because credential-entry screens may contain sensitive data. Preserve the concurrent edit to ProductionReadOnlyGuardTest separately.

## Evidence
Installed com.mysvcs.rad_mysvcs 3.0.41 (211), verified via package manager. Local work/ro211 copies only of packaged base and ARM64 code. SHA-256 base 561631F35C6CCA49FF494A3AC6CCB1731B6DF65CD3B562B49484C44147008AE6 and ARM64 9CC1CC304AC19001DBBE2706C626B333A0B108FFEE5ABE4A81D5AA19BBB08BF5.
Archived 3.0.38 (208) libapp.so 32,375,696 bytes vs 33,620,880 in 211. Both contain MikrotikApi, MikrotikSnmp, /ppp/active/print, /interface/print, rx-byte, tx-byte and /login. Prior Blutter MikrotikBinaryClient query and challenge helpers, SNMP column readers and runtime device form support separate device management. FirebaseAuth, Authorization and Bearer markers alone establish neither login flow nor service authorization. No fresh symbol reconstruction or authenticated original trace. No private tokens accessed.

## First independent source
Operator RouterOS REST via existing read-only profile and Basic authentication. Require approved NAS and operator-confirmed read-only rights before live use. Prefer HTTPS. Local read-only flag cannot verify server permissions. Map .id, name, address, caller-id and uptime to session fields. Subscriber and company IDs remain unbound. Do not infer ownership from username alone. Compare scoped NAS session IDs and timestamps, then interface byte deltas over the same interval. Tower mapping and OLT optical readings need separately approved inventory.

Guard limits RouterOS REST to six fixed GET resources, checks effective scheme and profile, and disables redirects on direct clients. Malformed PPP rows fail the read. Aggregate failures flag unavailable data. Remaining gaps include malformed interface payloads, UI handling of unavailable lists, IPv6 REST literals excluded by host validation, binary and relay parameter coverage, and ssh_read denied despite a typed mapping. No global enforcement claim.

Focused Kotlin compilation of guard, MikroTikChannels, DeviceTransport and RouterReadBoundaryTest against existing debug classes, JUnit 4.13.2 PASS 2/2. No prior suite, build, installation or live requests. All six real comparisons blocked pending explicit authorized source and reference readings. Next obtain approved scoped NAS profile reference and compare active sessions first.
