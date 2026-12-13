# Dhiya production read-only checkpoint

2026-12-14 | Base e8d0790 with newer 779e3a9 preserved

## Authorization and evidence

The latest lab record documents a synthetic relay scope mismatch and pending phone recovery. DHIYA_RO_211.md records the original build 211 evidence and the independent RouterOS field mapping. Neither grants production access. Checked project records, local configuration filenames and relevant environment variable names only. No approved production MikroTik source identified. No device screen, private app storage, secrets, credential values or original tokens inspected. Phone profile availability remains unknown. No live sessions, interfaces or traffic measured. No subscriber, accounting or network changes.

## Kotlin app boundaries

- RouterOS binary allows two login shapes and fixed single-word print reads. REST stays on the six scoped resources. Direct TLS sockets enable hostname checks. Direct public cleartext is denied.
- SSH allows the exact supported device reads with existing pin checks. Typed relay ssh_read remains closed until a gateway command mapping is independently approved.
- SNMP GET and GETNEXT are checked before encoding. In-flight packet identity, bytes and destination bind direct UDP to the read client. No implicit public community or default v3 identity. Missing profiles and ambiguous sweep matches fail closed. OLT reads require explicit binding or a unique scope match.
- CPE and ONT status pages and login forms have separate method, path and field checks. Operator approval remains mandatory. Vendor authentication is the only permitted device form submission.
- Remote production uses the HTTPS broker and typed operations. Raw HTTP pipe and WebSocket channels are limited to loopback lab brokers. No bearer redirects. This intentionally limits legacy remote connections. Gateway and relay server implementations were not modified. Server permissions remain an independent control.
- Local credential editing starts with blank host and account. Secret reuse requires matching scope, endpoint, protocol, username and pin. New SNMPv2c community input uses the masked encrypted field. Legacy stored profiles are not migrated. Re-enter the community when editing a legacy profile.

## Next authorized comparison

Use a separately provisioned operator read-only account, a single company and an explicit NAS endpoint. Prefer REST HTTPS or API TLS with a valid certificate. Confirm server rights independently. Select the matching device protocol and saved profile, then approve the manual diagnostic. Compare active session IDs and interface names at the same time. Use two synchronized byte-counter samples per interface for rates, treating counter resets and missing samples as unavailable. Never derive subscriber ownership from username alone. Keep comparison output aggregate and sanitized.

## Verification for ee9dbcc

- PASS offline Gradle :app:compileDebugKotlin after final changes. No APK assembled or installed.
- PASS focused JUnit 4 ProductionBoundaryRegressionTest 7/7 during implementation. Includes binary no-write, profile scope, missing SNMP, relay, SSH and endpoint policy.
- PASS focused JUnit 4 DevicePacketGuardTest 2/2 against final debug classes. Includes exact CPE forms and scoped UDP packets.
- NOT RUN prior suites, physical device workflow, end-to-end production comparison or independent gateway verification. Local checks cannot verify operator permissions or production compatibility.
- Existing untracked cur.png and cur.xml remain untouched. Preserve the phone recovery checklist in PHASE7C2E3C3_CHECKPOINT.md.
