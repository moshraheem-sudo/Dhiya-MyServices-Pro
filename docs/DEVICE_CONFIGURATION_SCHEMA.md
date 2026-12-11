# Device Configuration Schema — Recovered Original vs Kotlin (Phase 7B.3)

Source: offline sanitized evidence only (`DEVICE_PROTOCOL_MATRIX.md`, `DEVICE_CONNECTION_WORKFLOWS.md`,
`TOWER_AND_SECTOR_WORKFLOWS.md`, `TOWER_TOPOLOGY_ALGORITHMS.md`). No live traffic, no original app interaction.

## 1. Add-device form (original, recovered)

| Field | Required | Default | Notes (evidence) |
|---|---|---|---|
| name | yes | — | Display name |
| type | yes | routers | routers / switches / wireless / OLT … |
| manufacturer | yes | MikroTik | Ubiquiti, Huawei, ZTE, … |
| model | no | — | e.g. RB4011, PowerBeam, SXT, CCR |
| location | no | — | Free text |
| region (+ Manage) | no | — | Region entity link; Manage opens region CRUD |
| IP address | yes | — | Management address |
| MAC | no | — | |
| protocol | no | (none → ICMP only) | ICMP works without credentials |

Without protocol/credentials the original performs ICMP reachability only — no auth attempt is invented.

## 2. Credential profile (per device, stored on phone in original; Keystore in Kotlin)

| Field | RouterOS REST | RouterOS API 8728 | RouterOS API-TLS 8729 | SSH 22 | SNMPv2c 161 | SNMPv3 161 |
|---|---|---|---|---|---|---|
| host | required | required | required | required | required | required |
| port default | 443 (80 accepted) | 8728 | 8729 | 22 | 161 | 161 |
| username | required | required | required | required | community (stored in username field) | required |
| secret | required | required | required | required | = community (no separate secret) | auth passphrase required |
| priv protocol | — | — | — | — | — | AES-128 optional; requires passphrase |
| SSH host-key pin | — | — | — | **required (fail-closed)** | — | — |

Kotlin schema: `DeviceCredentialProfile(id, companyId, label, host, port, protocol, username, encryptedSecret-via-Keystore, snmpPrivProtocol, sshHostKeyPin, readOnlyEnforced=true)`.
Room v4 adds `sshHostKeyPin TEXT NOT NULL DEFAULT ''` (public fingerprint, not a secret; blank on edit preserves stored pin).

## 3. Validation rules reconstructed (Kotlin `noc/config/DeviceConfigValidation.kt`, pure + bilingual)

- Host classification: LOOPBACK (`127.0.0.1`/`localhost`) · PRIVATE_LAN (10/8, 172.16/12, 192.168/16, 100.64/10, `*.local|*.internal|*.wg`) · PUBLIC · HOSTNAME · INVALID. Node form rejects INVALID/blank name; PUBLIC host alone is valid config but diagnostic traffic to it needs allowlist.
- Ports: per-protocol default + known set; anything else → `PORT_UNUSUAL` error (fail-closed at form level).
- Username/secret required per table above; existing stored secret satisfies edit-without-retyping.
- SNMPv3 + AES requires secret (`SNMPV3_PRIV_SECRET`).
- SSH requires pin (`SSH_PIN_REQUIRED`); pin format `SHA256:<base64>` recommended (any non-blank accepted at form level; JSch verifies bytes against device at connect time and fails closed on mismatch).
- MAC (when given): `AA:BB:CC:DD:EE:FF` shape.
- Tower/sector: azimuth 0–359; frequency in 2.4/5/60 GHz bands; channel width ∈ {5,10,20,40,80,160} MHz.
- Link editor (tower builder): master/slave devices, fiber tab, `a_device_id/a_port/b_device_id/b_port/kind=fiber/flip` semantics preserved in Kotlin placement/link models.

## 4. Protocol operations actually performed (read-only)

- RouterOS binary API/TLS: `/system identity print`, `/system resource print`, interface/capability reads (login challenge-response; TLS 8729 when selected).
- RouterOS REST: `/rest/system/identity` GET (through selected transport `httpExchange`; never direct-socket tunnel pretence).
- SNMP: GET-only (v2c community / v3 SHA+AES) sysName/sysDescr + vendor MIB bundles.
- SSH (new 7B.3 call site): read-only commands by vendor — MikroTik `/system resource print`, Ubiquiti `mca-status`, generic `/interface print`. Pin verified before auth; output first line only, sanitized.
- ICMP/TCP: reachability fallback via transport gate (ports probe), never presented as outage proof.

## 5. LAN vs remote (original "VPN") prerequisites

Original is **app-level relay, not Android VPN**: WSS mux + HTTP fallback `/api/v2/conn-vpn/pipe/*`, server-side `.ovpn` profile (user-profile precedence, company fallback). Kotlin clean-room equivalent: operator-owned relay/SSH-tunnel endpoint configured by the tower owner; **disabled by default, fail-closed**. No `.ovpn`, token, or profile was extracted (none exists in sanitized evidence). Direct LAN access requires: private/loopback target (or explicit allowlist for diagnostics), management service enabled on device, credential profile saved (+ SSH pin recorded out-of-band via `ssh-keygen -lf <device>`).

## 6. Tower builder auto-arrangement (recovered)

Original "arrange for me": shape from model (BaseBox→sector, PowerBeam→dish PtP, SXT→panel, CCR→router), role from wireless mode + client count, links top level, sectors alternating middle rings, routers/switches cabinet bottom, direction from name pending compass. Kotlin `TowerAutoArrange`: classify by role/name/vendor → levels (top/middle/bottom, creates Links/Sectors/Cabinet at 30/20/5 m if none), azimuth from linked sector → name hint (directional devices only) → even distribution; `spreadApart` (≥20°) applied only to explicit azimuths; idempotent (skips placed nodes). Entry: Tower Builder top bar "Auto-arrange" (`tower_auto_arrange_btn`).
