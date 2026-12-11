# Relay Broker Setup (Phase 7C.1) — local-dev / lab only

Independent operator relay broker for MyServices Pro (Kotlin). It is **not**
MyServices infrastructure: no original hosts, endpoints, credentials, or VPN
profiles are used. Production remote access stays **disabled by default** in
the app; the broker is a lab/development tool until an operator-owned
gateway exists.

## Build & run

```bash
# from repo root (ANDROID_HOME not needed for this module)
./gradlew :relay-server:installDist
# distribution: relay-server/build/install/relay-server/
# main class:   com.mysvcs.relay.MainKt (pure JDK + Kotlin stdlib, zero deps)

java -cp "relay-server/build/install/relay-server/lib/*" com.mysvcs.relay.MainKt \
  --host 127.0.0.1 --port 8765 --ws-port 8766 \
  --admin-token "$RELAY_ADMIN_TOKEN"
```

| Flag | Default | Meaning |
|---|---|---|
| `--host` | `127.0.0.1` | Bind address (loopback unless explicitly changed) |
| `--port` | `8765` | HTTP pipe/admin port |
| `--ws-port` | `port+1` | Raw-socket WebSocket mux port |
| `--admin-token` / env `RELAY_ADMIN_TOKEN` | generated one-time (printed) | Guards `/admin/*` |
| `--token-ttl-hours` | `24` | Gateway token lifetime |
| `--stale-seconds` | `90` | Heartbeat older than this = STALE |
| `--max-channels` | `16` | Concurrent TCP channels per gateway |
| `--channel-idle-seconds` | `120` | Idle channel reap |
| `--audit-file` | stdout | Sanitized audit log path |
| `--tls-p12` + `--tls-pass-env` | off | HTTPS/WSS termination (PKCS#12) |
| `--insecure-lab-tls-to-devices` | off | **Lab only:** do not verify device HTTPS certs (loud warning) |

Enrollment state is **in-memory**: a broker restart drops gateways/tokens —
re-enroll after restart.

## API contract (matches the app transports exactly)

Admin (`Authorization: Bearer <admin-token>`):

- `POST /admin/enroll` `{companyId,label,ttlHours?,devices:[{host,port,proto:tcp|udp|http}]}` → `201 {gatewayId,token,companyId,expiresAtMs}`. The plaintext token is returned **once**; the broker stores only its SHA-256 hash.
- `POST /admin/revoke` `{gatewayId}` — immediate.
- `GET /admin/status` — gateways with status/last-heartbeat (never token material).
- `POST /admin/devices` / `/admin/devices/remove` — allowlist management.

Gateway (`Authorization: Bearer <gateway-token>`, all POST JSON):

- `/pipe/heartbeat` → `{ok,status:CONNECTED,expiresAtMs,serverTimeMs}`.
- `/pipe/open|write|read|close|ping` — TCP channels (`read` returns base64 `data`, `eof` flag). Non-allowlisted target → `403`; channel limit → `429`; bad/expired token → `401`.
- `/pipe/udp` — one-shot UDP exchange (base64 payload, 3 s timeout).
- `/pipe/http` — **GET only**; forwards caller headers (device credentials are supplied by the app per-request, never stored by the broker); inner device status/body pass through (`{status, body}` base64). Device-auth failure surfaces as the inner status (401), broker-auth failure as the outer HTTP status.

WebSocket mux (`ws://host:wsPort/ws`, `Authorization: Bearer` on upgrade):
`{op:ping}`→`"pong"`, `{op:udp}`→data, streaming `{op:open,host,port,tls}`→`{op:opened,channel}` then `{op:data}`, `{op:closed}`; client sends `{op:write}`, `{op:close}`.

## App-side setup (lab)

Settings → *Remote Relay (Lab)*: enable switch, Broker URL, optional WS URL,
gateway token (stored only as Keystore ciphertext; leave the field empty to
keep a saved token, or use *Clear saved gateway token*), **Save**, then
**Test connection**. Status pill shows UNSUPPORTED / DISCONNECTED /
CONNECTING / CONNECTED (+ last-heartbeat line) / STALE / UNAUTHORIZED.

Loopback development from a phone: run the broker on the PC, then
`adb reverse tcp:8765 tcp:8765` and use Broker URL `http://127.0.0.1:8765`.
Cleartext HTTP is permitted **only** to `127.0.0.1`/`localhost`
(`network_security_config.xml`); every other cleartext target stays blocked.

## Security model & read-only enforcement (honest status)

Enforced by the broker today:

- Bearer auth on every pipe/WS operation; admin token separate from gateway tokens; gateway tokens hashed (SHA-256), TTL-bound, revocable, per-company scoped.
- Per-gateway device allowlist `{host, port, proto}` — anything else is `403` before any connection attempt.
- HTTP proxy is GET-only with path/method validation; unsafe paths are rejected.
- Bounded channels/message sizes/idle reap (no unbounded pipes); audit lines contain only gateway short-id, company, action, target, result — never tokens, passwords, or payloads.

**Not enforced by the broker (protocol level):** TCP and WS channels are raw
byte streams. Read-only behavior today comes from the *app* drivers (they only
issue read operations) and from using read-only device credentials. A
malicious or compromised client holding a valid gateway token could send
write commands over a raw TCP channel (e.g. MikroTik API is bidirectional).
The broker cannot inspect those payloads without becoming an application
proxy (it deliberately is not one — SSH/binary protocols must pass through).

## Production requirements (before any non-lab deployment)

1. **TLS everywhere**: `--tls-p12` with a real certificate for app↔broker; verify device certs (never `--insecure-lab-tls-to-devices` outside a lab). App cleartext remains loopback-only.
2. **Protocol-level read-only enforcement at the gateway**: either (a) issue device credentials scoped read-only wherever the device supports it, or (b) place an application-layer filtering proxy in front of write-capable device protocols, or (c) network-segment the gateway host so its device-side reach is limited to read-only management planes. Broker allowlist alone is not sufficient for write-capable raw protocols.
3. **Admin plane hardening**: admin token from a secret manager with rotation; bind admin/pipe ports to a management interface only; no port-forwarding of the plain-HTTP listener.
4. **Persistence & HA**: enrollment state is in-memory — production needs durable, backed-up gateway/allowlist storage and a re-enroll runbook; audit log shipping/retention off-box.
5. **Limits & monitoring**: per-gateway rate limits, alerting on 401/403 spikes and heartbeat staleness, token TTL measured in hours not days.
6. **App hygiene**: gateway tokens are operator secrets — enroll per device/operator, revoke on staff change, never reuse across companies (broker already isolates by company).

Until those exist, keep the lab-only defaults: relay disabled in the app,
broker bound to loopback, throwaway lab tokens with short TTLs.
