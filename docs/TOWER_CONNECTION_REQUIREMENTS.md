# Tower Connection Requirements — What an Authorized Tower Owner Configures (Phase 7B.3)

Clean-room reconstruction from offline sanitized evidence. This describes **our Kotlin app** (`com.aistudio.applet.kkkgsn`).
Nothing here authorizes connecting to any live device; diagnostics require the owner's own approval per run.

## A. Per-device connection checklist

For every router / switch / wireless AP / CPE / OLT you want monitored:

1. **Device record**: name, type, manufacturer (default MikroTik), model (optional, e.g. `RB4011`, `PowerBeam 5AC`, `SXT-SA5`, `CCR2004`), location, region (optional), management IP, MAC (optional), protocol (optional — blank = ICMP-only reachability, no login attempted).
2. **Credential profile** (saved encrypted via Android Keystore; read-only enforced): host, port (protocol default applies), username, password/community. For SNMPv3 optionally AES-128 privacy + passphrase.
3. **SSH only**: record the device host-key fingerprint out-of-band first (`ssh-keygen -lf /path/key` → `SHA256:...`) and paste it into the profile pin field. Without a pin the app refuses SSH entirely (fail-closed, before any packet).
4. **Monitoring**: enable the read-only monitoring profile including this device class (MikroTik / OLT / wireless toggles exist in Monitoring settings).

## B. Network prerequisites

| Path | Requirement |
|---|---|
| Same LAN (direct) | Phone on the tower LAN/VLAN; target is private IPv4 (10/172.16/192.168/100.64), loopback, or `*.local` — or reachable via configured relay. Management interface reachable on the chosen port (8728/8729/22/161/443 or custom). |
| Remote (relay) | Owner-operated relay/gateway endpoint configured in app transport settings (WSS broker or HTTP pipe). **Disabled by default.** No vendor/MyServices backend is used or contacted by our app. |
| Safe diagnostics | Loopback/private targets allowed after manual approval checkbox; public IPs/hostnames only if typed into the explicit allowlist field. One deliberate connection per approval; ≥10 s per-host rate limit. |

## C. Protocol/port quick reference

| Protocol | Port | Auth | Read ops used |
|---|---|---|---|
| RouterOS API | 8728 | username/password | identity, resource, interfaces |
| RouterOS API-TLS | 8729 | username/password | same (TLS) |
| RouterOS REST | 443 (80 ok) | username/password (Basic over TLS) | GET /rest/system/identity etc. |
| SSH | 22 | username/password + **pinned host key** | `/system resource print` (MikroTik), `mca-status` (Ubiquiti), `/interface print` (generic) |
| SNMPv2c | 161 | community (RO) | GET sysName/sysDescr + vendor MIBs |
| SNMPv3 | 161 | SHA auth (±AES-128 priv) | GET only |
| ICMP/TCP | — | none | reachability only (never an outage verdict) |

Unusual ports are rejected by the form (fail-closed); change the protocol selection instead of forcing a port.

## D. Tower/site setup order

Region → POP → Site (tower) → Sectors (azimuth 0–359, frequency in 2.4/5/60 GHz, width 5–160 MHz) → Nodes with the checklist in §A → Tower Builder: add levels or tap **Auto-arrange** (creates Links 30 m / Sectors 20 m / Cabinet 5 m, places devices by role, sector azimuths preserved) → directional links master/slave (+ fiber) as needed.

## E. What remains blocked (unchanged, by design)

- Production relay/gateway: needs the owner's own broker + partner authorization. App ships fail-closed/disabled.
- Provider integrations (SAS4/Earthlink/National FTTH/FiberX/JTPay): no endpoints/tokens; not invented.
- Live verification on real tower hardware: requires separate explicit authorization + a lab/authorized device. Phase 7B.3 verified synthetic fixtures only (loopback RouterOS binary server, counting transport, closed/listening SSH ports).
- Legacy Firestore subscriber `password` field deletion: owner-run only; no production data touched.
