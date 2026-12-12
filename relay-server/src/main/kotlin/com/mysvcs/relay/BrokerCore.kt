package com.mysvcs.relay

import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Broker configuration. Production safety defaults: loopback bind, TLS off only
 *  for local development (explicit --tls-p12 to enable), tight limits. */
data class BrokerConfig(
    val bindHost: String = "127.0.0.1",
    val port: Int = 8765,
    /** Dedicated raw-socket WebSocket mux port (0 = ephemeral; Main derives port+1 for fixed binds). */
    val wsPort: Int = 0,
    val adminToken: String,
    /** Gateway token lifetime; heartbeat does not extend it (short-lived auth). */
    val tokenTtlMs: Long = 24L * 60 * 60 * 1000,
    /** A gateway with no heartbeat/activity for this long reports STALE. */
    val staleAfterMs: Long = 90_000,
    val maxChannelsPerGateway: Int = 16,
    /** Per-channel inbound buffer cap; reader thread blocks past this (backpressure). */
    val maxChannelBufferBytes: Int = 1_048_576,
    /** Max single write/message payload accepted from a client. */
    val maxMessageBytes: Int = 262_144,
    /** Channels idle longer than this are closed by the reaper. */
    val channelIdleTimeoutMs: Long = 120_000,
    val tcpConnectTimeoutMs: Int = 5_000,
    val udpTimeoutMs: Int = 3_000,
    val maxHttpResponseBytes: Int = 1_048_576,
    /** Optional audit file; null = stdout only. */
    val auditFile: String? = null,
    /** PKCS12 path for TLS (HttpsServer). Null = plain HTTP (development only). */
    val tlsPkcs12Path: String? = null,
    val tlsPkcs12Password: String? = null,
    /** Lab only: skip certificate verification when the broker calls devices over HTTPS. */
    val insecureLabTlsToDevices: Boolean = false,
    /** Test/embedding hook: receive sanitized audit lines (stdout remains the default sink). */
    val auditSink: ((String) -> Unit)? = null
)

/**
 * Sanitized audit log. Records WHO/WHAT/RESULT only: gateway short-id, company id,
 * operation, target host:port, outcome code. Tokens, passwords, Authorization
 * headers and payload bytes are NEVER written here (enforced by taking only
 * these fields as parameters).
 */
class AuditLog(
    private val file: String? = null,
    private val sink: (String) -> Unit = { println(it) }
) {
    private val tsFmt = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }
    private val lock = Any()
    private val out: OutputStream? = try {
        file?.let { java.io.FileOutputStream(File(it), true) }
    } catch (_: Exception) { null }

    fun log(gatewayId: String?, companyId: String?, action: String, target: String?, result: String, detail: String? = null) {
        val line = buildString {
            append(tsFmt.get().format(Date()))
            append(" gw=").append(gatewayId?.take(8) ?: "-")
            append(" company=").append(companyId ?: "-")
            append(" action=").append(action)
            append(" target=").append(target ?: "-")
            append(" result=").append(result)
            if (!detail.isNullOrBlank()) append(" detail=").append(detail.replace(Regex("[^A-Za-z0-9_./:-]"), "_").take(80))
        }
        synchronized(lock) {
            sink(line)
            try { out?.write((line + "\n").toByteArray(Charsets.UTF_8)); out?.flush() } catch (_: Exception) { }
        }
    }

    fun close() { try { out?.close() } catch (_: Exception) { } }
}

enum class DeviceProto { TCP, UDP, HTTP }

/** Read-only operation types a gateway policy may authorize (Phase 7C.2-C).
 *  The set is closed on purpose: there is no write operation to authorize. */
object GatewayOperationTypes {
    const val ROUTEROS_READ = "routeros_read"
    const val ROUTEROS_REST_READ = "routeros_rest_read"
    const val SNMP_GET = "snmp_get"
    const val SNMP_WALK = "snmp_walk"
    const val SSH_READ = "ssh_read"
    const val CPE_TELEMETRY_READ = "cpe_telemetry_read"
    const val ONT_OPTICAL_READ = "ont_optical_read"
    val ALL: Set<String> = setOf(ROUTEROS_READ, ROUTEROS_REST_READ, SNMP_GET, SNMP_WALK, SSH_READ, CPE_TELEMETRY_READ, ONT_OPTICAL_READ)
    fun isKnown(op: String): Boolean = op in ALL
}

data class AuthorizedDevice(
    val host: String,
    val port: Int,
    val proto: DeviceProto,
    /** Phase 7C.2-C policy identity; empty = derived as host:port by the gateway. */
    val deviceId: String = "",
    /** Owning site; empty = inherits the gateway enrollment site. */
    val siteId: String = "",
    /** Operations authorized on this device; empty = all read-only types. */
    val ops: Set<String> = emptySet()
) {
    fun key(): String = "${normalizeHost(host)}:$port:${proto.name}"
    companion object {
        fun normalizeHost(host: String): String = host.trim().lowercase().trimEnd('.')
    }
}

enum class GatewayStatus { CONNECTED, STALE, DISCONNECTED }

data class GatewayRecord(
    val gatewayId: String,
    val companyId: String,
    val label: String,
    /** SHA-256 hex of the bearer token. The plaintext token is shown once at enrollment. */
    val tokenHash: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    @Volatile var lastHeartbeatMs: Long = 0L,
    @Volatile var lastActivityMs: Long = 0L,
    /** Phase 7C.2-B: monotonic allowlist version pushed to a linked gateway. */
    @Volatile var configVersion: Long = 1L,
    val devices: MutableSet<AuthorizedDevice> = ConcurrentHashMap.newKeySet(),
    /** Phase 7C.2-C: versioned company/site/device authorization policy. */
    @Volatile var siteId: String = "",
    @Volatile var allowedOps: Set<String> = GatewayOperationTypes.ALL,
    @Volatile var policyExpiresAtMs: Long = 0L,
    @Volatile var maxConcurrentOps: Int = 4,
    @Volatile var opTimeoutMs: Long = 10_000L
) {
    /** Policy version mirrors configVersion (one monotonic version per snapshot). */
    val policyVersion: Long get() = configVersion
    fun isPolicyExpired(now: Long): Boolean = policyExpiresAtMs > 0L && now >= policyExpiresAtMs
    fun statusAt(now: Long, staleAfterMs: Long): GatewayStatus {
        val last = maxOf(lastHeartbeatMs, lastActivityMs)
        if (last <= 0L) return GatewayStatus.DISCONNECTED
        return if (now - last <= staleAfterMs) GatewayStatus.CONNECTED else GatewayStatus.STALE
    }
    fun isExpired(now: Long): Boolean = now >= expiresAtMs
}

/** Enrollment, revocation, token auth, heartbeat and per-gateway device allowlists. */
class GatewayStore(
    private val config: BrokerConfig,
    private val audit: AuditLog
) {
    private val byTokenHash = ConcurrentHashMap<String, GatewayRecord>()
    private val byId = ConcurrentHashMap<String, GatewayRecord>()
    private val rng = SecureRandom()

    fun enroll(
        companyId: String,
        label: String,
        devices: List<AuthorizedDevice>,
        now: Long = System.currentTimeMillis(),
        siteId: String = "",
        allowedOps: Set<String> = GatewayOperationTypes.ALL,
        policyTtlMs: Long = config.tokenTtlMs,
        maxConcurrentOps: Int = 4,
        opTimeoutMs: Long = 10_000L
    ): Pair<GatewayRecord, String> {
        val tokenBytes = ByteArray(32).also { rng.nextBytes(it) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        val rec = GatewayRecord(
            gatewayId = UUID.randomUUID().toString(),
            companyId = companyId,
            label = label,
            tokenHash = sha256Hex(token),
            createdAtMs = now,
            expiresAtMs = now + config.tokenTtlMs,
            devices = ConcurrentHashMap.newKeySet<AuthorizedDevice>().apply { addAll(devices) },
            siteId = siteId.trim(),
            allowedOps = allowedOps.filter { GatewayOperationTypes.isKnown(it) }.toSet().ifEmpty { GatewayOperationTypes.ALL },
            policyExpiresAtMs = now + policyTtlMs.coerceAtLeast(1L),
            maxConcurrentOps = maxConcurrentOps.coerceIn(1, 16),
            opTimeoutMs = opTimeoutMs.coerceIn(1_000L, 60_000L)
        )
        byTokenHash[rec.tokenHash] = rec
        byId[rec.gatewayId] = rec
        audit.log(rec.gatewayId, rec.companyId, "enroll", "devices=${devices.size}", "ok")
        return rec to token
    }

    /** Returns the record + plaintext-valid flag; null = unknown token. */
    fun authenticate(bearerToken: String?, now: Long = System.currentTimeMillis()): GatewayRecord? {
        if (bearerToken.isNullOrBlank() || bearerToken.length > 512) return null
        val rec = byTokenHash[sha256Hex(bearerToken)] ?: return null
        if (rec.isExpired(now)) return null
        return rec
    }

    fun revoke(gatewayId: String): Boolean {
        val rec = byId.remove(gatewayId) ?: return false
        byTokenHash.remove(rec.tokenHash)
        audit.log(rec.gatewayId, rec.companyId, "revoke", null, "ok")
        return true
    }

    fun heartbeat(rec: GatewayRecord, now: Long = System.currentTimeMillis()) {
        rec.lastHeartbeatMs = now
    }

    fun touch(rec: GatewayRecord, now: Long = System.currentTimeMillis()) {
        rec.lastActivityMs = now
    }

    fun addDevice(gatewayId: String, device: AuthorizedDevice): Boolean {
        val rec = byId[gatewayId] ?: return false
        // Re-adding the same host:port:proto replaces its policy entry (one entry per key).
        rec.devices.removeIf { it.key() == device.key() }
        rec.devices.add(device)
        rec.configVersion++
        audit.log(rec.gatewayId, rec.companyId, "device-add", "${device.host}:${device.port}/${device.proto}", "ok")
        return true
    }

    fun removeDevice(gatewayId: String, device: AuthorizedDevice): Boolean {
        val rec = byId[gatewayId] ?: return false
        val removed = rec.devices.removeIf { it.key() == device.key() }
        if (removed) rec.configVersion++
        audit.log(rec.gatewayId, rec.companyId, "device-remove", "${device.host}:${device.port}/${device.proto}", if (removed) "ok" else "noop")
        return true
    }

    /** Phase 7C.2-C: update the versioned authorization policy; null fields keep current values.
     *  Returns the record, or null when the gateway is unknown. Bumps the version and
     *  refreshes the policy expiry window (policyTtlMs from now, default: current window). */
    fun updatePolicy(
        gatewayId: String,
        now: Long = System.currentTimeMillis(),
        siteId: String? = null,
        allowedOps: Set<String>? = null,
        maxConcurrentOps: Int? = null,
        opTimeoutMs: Long? = null,
        policyTtlMs: Long? = null
    ): GatewayRecord? {
        val rec = byId[gatewayId] ?: return null
        if (siteId != null) rec.siteId = siteId.trim()
        if (allowedOps != null) rec.allowedOps = allowedOps.filter { GatewayOperationTypes.isKnown(it) }.toSet().ifEmpty { GatewayOperationTypes.ALL }
        if (maxConcurrentOps != null) rec.maxConcurrentOps = maxConcurrentOps.coerceIn(1, 16)
        if (opTimeoutMs != null) rec.opTimeoutMs = opTimeoutMs.coerceIn(1_000L, 60_000L)
        val ttl = policyTtlMs?.coerceAtLeast(1L) ?: (rec.policyExpiresAtMs - now).coerceAtLeast(1L)
        rec.policyExpiresAtMs = now + ttl
        rec.configVersion++
        audit.log(rec.gatewayId, rec.companyId, "policy-update", "site=${rec.siteId}", "ok", "v=${rec.configVersion} ops=${rec.allowedOps.size}")
        return rec
    }

    fun isAuthorized(rec: GatewayRecord, host: String, port: Int, proto: DeviceProto): Boolean =
        rec.devices.any { it.port == port && it.proto == proto && it.host.equals(host.trim(), ignoreCase = true) }

    fun all(now: Long = System.currentTimeMillis()): List<GatewayRecord> =
        byId.values.filter { !it.isExpired(now) }

    fun byId(gatewayId: String): GatewayRecord? = byId[gatewayId]

    companion object {
        fun sha256Hex(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}

/**
 * Phase 7C.2-B: live gateway links. A gateway runtime dials OUT to the
 * broker over the WS mux with header `X-Mysvcs-Role: gateway`; the broker
 * registers the link here and pushes versioned config frames (and a
 * terminal revoke frame) over it. The link carries NO device traffic in
 * this phase — connection/identity/config-sync foundation only.
 */
class GatewayLink(
    val gatewayId: String,
    val companyId: String,
    private val sendText: (String) -> Unit,
    private val closeAction: () -> Unit
) {
    fun send(frame: String) { try { sendText(frame) } catch (_: Exception) { } }
    fun close() { try { closeAction() } catch (_: Exception) { } }
}

/** Phase 7C.2-E.1-A: one in-flight typed operation awaiting its gateway result. */
class PendingOperation(
    val gatewayId: String,
    val requestId: String,
    val operation: String,
    val future: java.util.concurrent.CompletableFuture<Map<String, Any?>>
)

sealed class OperationSubmitOutcome {
    data class Accepted(val pending: PendingOperation) : OperationSubmitOutcome()
    object NoLink : OperationSubmitOutcome()
    object Duplicate : OperationSubmitOutcome()
    object LimitExceeded : OperationSubmitOutcome()
}

class GatewayLinkRegistry(private val audit: AuditLog) {
    private val links = ConcurrentHashMap<String, GatewayLink>()
    private val pending = ConcurrentHashMap<String, PendingOperation>()

    fun register(link: GatewayLink) {
        links.put(link.gatewayId, link)
        audit.log(link.gatewayId, link.companyId, "gateway-link", null, "ok", "connected")
    }

    fun unregister(gatewayId: String) {
        links.remove(gatewayId)
        failPendingForGateway(gatewayId, "gateway-disconnected")
    }

    /**
     * Phase 7C.2-E.1-A: register + forward one typed operation to its gateway.
     * The future completes ONLY from that gateway's correlated
     * `operation-result` frame (matched requestId + link identity), from
     * link loss/revocation, or never (caller timeout path cancels). Typed
     * operations travel exclusively over the authenticated gateway link —
     * the broker never dials devices itself for them (no raw fallback).
     */
    fun submitOperation(rec: GatewayRecord, frameJson: String, requestId: String, operation: String): OperationSubmitOutcome {
        val link = links[rec.gatewayId] ?: return OperationSubmitOutcome.NoLink
        if (pending.containsKey(requestId)) return OperationSubmitOutcome.Duplicate
        val inFlight = pending.values.count { it.gatewayId == rec.gatewayId }
        if (inFlight >= rec.maxConcurrentOps.coerceIn(1, 16)) return OperationSubmitOutcome.LimitExceeded
        val op = PendingOperation(rec.gatewayId, requestId, operation, java.util.concurrent.CompletableFuture())
        if (pending.putIfAbsent(requestId, op) != null) return OperationSubmitOutcome.Duplicate
        link.send(frameJson)
        audit.log(rec.gatewayId, rec.companyId, "operation-submit", requestId.take(64), "ok", operation)
        return OperationSubmitOutcome.Accepted(op)
    }

    /** Correlate a gateway `operation-result` frame to its pending request.
     *  Frames from any other gateway, or with unknown ids, are ignored. The
     *  reading is field-sanitized here, at broker ingress, before it can
     *  reach an application client. Returns true when a pending op completed. */
    fun completePending(gatewayId: String, body: Map<String, Any?>): Boolean {
        val requestId = JsonMini.str(body, "requestId") ?: return false
        val op = pending[requestId] ?: return false
        if (op.gatewayId != gatewayId) return false // a gateway may only answer its own requests
        if (!pending.remove(requestId, op)) return false
        val result = JsonMini.str(body, "result") ?: "failed"
        val sanitized = LinkedHashMap<String, Any?>()
        sanitized["result"] = result
        JsonMini.str(body, "operation")?.let { sanitized["operation"] = it }
        JsonMini.str(body, "reason")?.let { sanitized["reason"] = it }
        JsonMini.str(body, "detail")?.let { sanitized["detail"] = it.take(64) }
        (body["durationMs"] as? Number)?.let { sanitized["durationMs"] = it.toLong() }
        // The gateway frames embed `reading` as a JSON string (see
        // OperationResult.toFrameJson); accept a real object too.
        val readingRaw: Any? = when (val r = body["reading"]) {
            is String -> try { JsonMini.parse(r) } catch (_: Exception) { null }
            else -> r
        }
        sanitized["reading"] = sanitizeReading(op.operation, readingRaw)
        op.future.complete(sanitized)
        return true
    }

    /** Ask the gateway to cancel one in-flight operation (broker timeout or
     *  application cancel request). The pending future still completes from
     *  the gateway's own `failed/cancelled` result. */
    fun cancelOperation(gatewayId: String, requestId: String): Boolean {
        val op = pending[requestId] ?: return false
        if (op.gatewayId != gatewayId) return false
        val link = links[gatewayId] ?: return false
        link.send(JsonMini.objJson(
            "op" to JsonMini.strField("operation-cancel"),
            "gatewayId" to JsonMini.strField(gatewayId),
            "requestId" to JsonMini.strField(requestId)
        ))
        audit.log(gatewayId, null, "operation-cancel", requestId.take(64), "ok", op.operation)
        return true
    }

    fun failPendingForGateway(gatewayId: String, detail: String) {
        pending.values.filter { it.gatewayId == gatewayId }.forEach { op ->
            if (pending.remove(op.requestId, op)) {
                op.future.complete(mapOf("result" to "failed", "detail" to detail, "operation" to op.operation))
            }
        }
    }

    fun pendingCount(): Int = pending.size

    fun get(gatewayId: String): GatewayLink? = links[gatewayId]

    fun isLinked(gatewayId: String): Boolean = links.containsKey(gatewayId)

    /** Broker shutdown: drop every gateway link socket (sessions unregister themselves). */
    fun closeAll() {
        val snapshot = links.values.toList()
        links.clear()
        pending.clear()
        snapshot.forEach { it.close() }
    }

    /** Push the current versioned allowlist config to the linked gateway, if any. */
    fun pushConfig(rec: GatewayRecord): Boolean {
        val link = links[rec.gatewayId] ?: return false
        link.send(configFrame(rec))
        audit.log(rec.gatewayId, rec.companyId, "gateway-config-push", "devices=${rec.devices.size}", "ok", "v=${rec.configVersion}")
        return true
    }

    /** Terminal revoke: notify the gateway (fail closed there), then drop the link. */
    fun notifyRevoked(gatewayId: String, companyId: String?) {
        failPendingForGateway(gatewayId, "gateway-revoked")
        val link = links.remove(gatewayId) ?: return
        link.send("{\"op\":\"revoke\",\"gatewayId\":${JsonMini.strField(gatewayId)}}")
        audit.log(gatewayId, companyId, "gateway-link", null, "ok", "revoked")
        link.close()
    }

    companion object {
        /** Response-field allowlist (7C.2-E.1-A): broker-ingress sanitization of
         *  gateway readings before they reach an application client. Keys must
         *  match the reading-field shape (`rows`, `idx.key`, vendor fields) and
         *  must not look credential-bearing; values are scalars only, capped. */
        private val READING_KEY = Regex("""^(\d+\.)?[A-Za-z0-9][A-Za-z0-9._-]{0,127}$""")
        private val SECRET_KEY_HINTS = listOf("password", "passwd", "secret", "token", "credential", "authorization", "cookie", "apikey", "api_key", "privatekey", "private_key")

        fun sanitizeReading(operation: String, raw: Any?): Map<String, String> {
            val obj = raw as? Map<*, *> ?: return emptyMap()
            val out = LinkedHashMap<String, String>()
            for ((k, v) in obj) {
                if (out.size >= 512) break
                val key = k.toString()
                if (!READING_KEY.matches(key)) continue
                val lower = key.lowercase()
                if (SECRET_KEY_HINTS.any { it in lower }) continue
                val text = when (v) {
                    is String -> v.take(8192)
                    is Boolean -> v.toString()
                    is Number -> v.toString()
                    else -> continue // nested/null values never forwarded
                }
                out[key] = text
            }
            return out
        }

        fun configFrame(rec: GatewayRecord): String {
            val devs = rec.devices.sortedWith(compareBy({ it.host.lowercase() }, { it.port }, { it.proto.name }))
                .joinToString(",") { dev ->
                    JsonMini.objJson(
                        "host" to JsonMini.strField(dev.host),
                        "port" to dev.port.toString(),
                        "proto" to JsonMini.strField(dev.proto.name.lowercase()),
                        "deviceId" to JsonMini.strField(dev.deviceId),
                        "siteId" to JsonMini.strField(dev.siteId),
                        "ops" to "[${dev.ops.sorted().joinToString(",") { JsonMini.strField(it) }}]"
                    )
                }
            return JsonMini.objJson(
                "op" to JsonMini.strField("config"),
                "gatewayId" to JsonMini.strField(rec.gatewayId),
                "companyId" to JsonMini.strField(rec.companyId),
                "label" to JsonMini.strField(rec.label),
                "configVersion" to rec.configVersion.toString(),
                "expiresAtMs" to rec.expiresAtMs.toString(),
                "siteId" to JsonMini.strField(rec.siteId),
                "policyVersion" to rec.policyVersion.toString(),
                "policyExpiresAtMs" to rec.policyExpiresAtMs.toString(),
                "allowedOps" to "[${rec.allowedOps.sorted().joinToString(",") { JsonMini.strField(it) }}]",
                "maxConcurrentOps" to rec.maxConcurrentOps.toString(),
                "opTimeoutMs" to rec.opTimeoutMs.toString(),
                "devices" to "[$devs]"
            )
        }
    }
}


/**
 * One proxied TCP connection. A daemon reader thread moves bytes into a bounded
 * queue (backpressure to the device past the cap); HTTP-poll reads drain it,
 * WebSocket sessions push from it.
 */
class TcpChannel(
    val channelId: String,
    val gatewayId: String,
    val targetHost: String,
    val targetPort: Int,
    val socket: Socket,
    private val maxBufferBytes: Int,
    /** Set later (WebSocket mode): bytes arriving before a consumer is armed are queued, never dropped. */
    @Volatile var pushConsumer: ((ByteArray) -> Unit)? = null,
    private val onEof: (() -> Unit)? = null
) {
    private val queue = ArrayBlockingQueue<ByteArray>(64)
    private val buffered = AtomicLong(0)
    private val pending = java.util.concurrent.ConcurrentLinkedQueue<ByteArray>()
    @Volatile var closed = false; private set
    @Volatile var eof = false; private set
    @Volatile var lastActivityMs: Long = System.currentTimeMillis()
    private val closeOnce = AtomicBoolean(false)

    // Reader ALWAYS enqueues (bounded, with backpressure). HTTP mode drains via
    // read(); WebSocket mode arms a pusher thread that drains the same queue in
    // FIFO order and only then fires onEof — so early device bytes (banners)
    // are never dropped or reordered.
    private val reader = Thread {
        try {
            val input = socket.getInputStream()
            val buf = ByteArray(16384)
            while (!closed) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                val chunk = buf.copyOf(n)
                lastActivityMs = System.currentTimeMillis()
                while (buffered.get() > maxBufferBytes && !closed) Thread.sleep(10)
                queue.put(chunk)
                buffered.addAndGet(chunk.size.toLong())
            }
        } catch (_: Exception) {
            // Peer reset / local close: treated as EOF below.
        } finally {
            eof = true
            if (pushConsumer == null) {
                try { onEof?.invoke() } catch (_: Exception) { }
            }
        }
    }.apply { isDaemon = true; name = "relay-channel-$channelId" }

    fun start(): TcpChannel { reader.start(); return this }

    /** WebSocket mode: start the pusher that streams queued chunks FIFO to [consumer]. */
    fun armPushConsumer(consumer: (ByteArray) -> Unit) {
        pushConsumer = consumer
        Thread({
            try {
                while (!closed) {
                    val c = queue.poll(200, TimeUnit.MILLISECONDS)
                    if (c != null) {
                        buffered.addAndGet(-c.size.toLong())
                        try { consumer(c) } catch (_: Exception) { break }
                    } else if (eof) {
                        break
                    }
                }
            } catch (_: Exception) { } finally {
                if (eof) try { onEof?.invoke() } catch (_: Exception) { }
            }
        }, "relay-channel-push-$channelId").apply { isDaemon = true }.start()
    }

    /** Drain up to [maxBytes] buffered bytes (HTTP-polling mode). Empty array = no data yet. */
    fun read(maxBytes: Int): ByteArray {
        lastActivityMs = System.currentTimeMillis()
        drainQueueIntoPending()
        if (pending.isEmpty()) return ByteArray(0)
        val out = java.io.ByteArrayOutputStream()
        while (out.size() < maxBytes) {
            val head = pending.peek() ?: break
            val need = maxBytes - out.size()
            if (head.size <= need) {
                pending.poll()
                out.write(head)
                buffered.addAndGet(-head.size.toLong())
            } else {
                out.write(head, 0, need)
                val rest = head.copyOfRange(need, head.size)
                pending.poll(); pending.offer(rest)
                buffered.addAndGet(-need.toLong())
            }
        }
        return out.toByteArray()
    }

    private fun drainQueueIntoPending() {
        while (true) {
            val c = queue.poll() ?: break
            pending.offer(c)
        }
    }

    fun write(data: ByteArray) {
        if (closed || eof) throw java.io.IOException("channel closed")
        val out = socket.getOutputStream()
        synchronized(out) { out.write(data); out.flush() }
        lastActivityMs = System.currentTimeMillis()
    }

    fun close() {
        if (!closeOnce.compareAndSet(false, true)) return
        closed = true
        try { socket.close() } catch (_: Exception) { }
    }
}

/** Thread-safe channel registry keyed by channel id, scoped per gateway. */
class ChannelRegistry(private val config: BrokerConfig, private val audit: AuditLog) {
    private val channels = ConcurrentHashMap<String, TcpChannel>()

    fun create(
        gateway: GatewayRecord,
        host: String, port: Int, socket: Socket,
        onEof: (() -> Unit)? = null
    ): TcpChannel? {
        if (countFor(gateway.gatewayId) >= config.maxChannelsPerGateway) return null
        val ch = TcpChannel(
            channelId = UUID.randomUUID().toString(),
            gatewayId = gateway.gatewayId,
            targetHost = host, targetPort = port, socket = socket,
            maxBufferBytes = config.maxChannelBufferBytes,
            onEof = onEof
        )
        channels[ch.channelId] = ch
        return ch.start()
    }

    fun get(channelId: String, gatewayId: String): TcpChannel? =
        channels[channelId]?.takeIf { it.gatewayId == gatewayId }

    fun close(channelId: String, gatewayId: String, reason: String = "client-close"): Boolean {
        val ch = channels.remove(channelId) ?: return false
        if (ch.gatewayId != gatewayId) { channels[channelId] = ch; return false }
        ch.close()
        audit.log(gatewayId, null, "channel-close", "${ch.targetHost}:${ch.targetPort}", "ok", reason)
        return true
    }

    fun closeAllForGateway(gatewayId: String) {
        channels.values.filter { it.gatewayId == gatewayId }.forEach { ch ->
            channels.remove(ch.channelId)
            ch.close()
            audit.log(gatewayId, null, "channel-close", "${ch.targetHost}:${ch.targetPort}", "ok", "revoke-or-shutdown")
        }
    }

    fun countFor(gatewayId: String): Int = channels.values.count { it.gatewayId == gatewayId }

    /** Reap idle/EOF channels. Returns number reaped. */
    fun reapIdle(now: Long = System.currentTimeMillis()): Int {
        var n = 0
        for ((id, ch) in channels.entries.toList()) {
            val idle = now - ch.lastActivityMs > config.channelIdleTimeoutMs
            if (idle || (ch.eof && now - ch.lastActivityMs > 5_000)) {
                if (channels.remove(id, ch)) {
                    ch.close()
                    audit.log(ch.gatewayId, null, "channel-reap", "${ch.targetHost}:${ch.targetPort}", "ok", if (idle) "idle-timeout" else "peer-eof")
                    n++
                }
            }
        }
        return n
    }

    fun closeAll() {
        channels.values.forEach { it.close() }
        channels.clear()
    }

    companion object {
        fun connect(host: String, port: Int, timeoutMs: Int, useTls: Boolean): Socket {
            val addr = java.net.InetSocketAddress(InetAddress.getByName(host.trim()), port)
            val sock = if (useTls) javax.net.ssl.SSLSocketFactory.getDefault().createSocket() else Socket()
            sock.connect(addr, timeoutMs)
            return sock
        }
    }
}
