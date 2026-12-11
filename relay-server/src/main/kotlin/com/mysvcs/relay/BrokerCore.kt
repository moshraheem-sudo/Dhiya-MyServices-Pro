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

data class AuthorizedDevice(val host: String, val port: Int, val proto: DeviceProto) {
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
    val devices: MutableSet<AuthorizedDevice> = ConcurrentHashMap.newKeySet()
) {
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

    fun enroll(companyId: String, label: String, devices: List<AuthorizedDevice>, now: Long = System.currentTimeMillis()): Pair<GatewayRecord, String> {
        val tokenBytes = ByteArray(32).also { rng.nextBytes(it) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        val rec = GatewayRecord(
            gatewayId = UUID.randomUUID().toString(),
            companyId = companyId,
            label = label,
            tokenHash = sha256Hex(token),
            createdAtMs = now,
            expiresAtMs = now + config.tokenTtlMs,
            devices = ConcurrentHashMap.newKeySet<AuthorizedDevice>().apply { addAll(devices) }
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
        if (rec.devices.add(device)) rec.configVersion++
        audit.log(rec.gatewayId, rec.companyId, "device-add", "${device.host}:${device.port}/${device.proto}", "ok")
        return true
    }

    fun removeDevice(gatewayId: String, device: AuthorizedDevice): Boolean {
        val rec = byId[gatewayId] ?: return false
        val removed = rec.devices.remove(device)
        if (removed) rec.configVersion++
        audit.log(rec.gatewayId, rec.companyId, "device-remove", "${device.host}:${device.port}/${device.proto}", if (removed) "ok" else "noop")
        return true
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

class GatewayLinkRegistry(private val audit: AuditLog) {
    private val links = ConcurrentHashMap<String, GatewayLink>()

    fun register(link: GatewayLink) {
        links.put(link.gatewayId, link)
        audit.log(link.gatewayId, link.companyId, "gateway-link", null, "ok", "connected")
    }

    fun unregister(gatewayId: String) {
        links.remove(gatewayId)
    }

    fun get(gatewayId: String): GatewayLink? = links[gatewayId]

    fun isLinked(gatewayId: String): Boolean = links.containsKey(gatewayId)

    /** Broker shutdown: drop every gateway link socket (sessions unregister themselves). */
    fun closeAll() {
        val snapshot = links.values.toList()
        links.clear()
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
        val link = links.remove(gatewayId) ?: return
        link.send("{\"op\":\"revoke\",\"gatewayId\":${JsonMini.strField(gatewayId)}}")
        audit.log(gatewayId, companyId, "gateway-link", null, "ok", "revoked")
        link.close()
    }

    companion object {
        fun configFrame(rec: GatewayRecord): String {
            val devs = rec.devices.sortedWith(compareBy({ it.host.lowercase() }, { it.port }, { it.proto.name }))
                .joinToString(",") { dev ->
                    JsonMini.objJson(
                        "host" to JsonMini.strField(dev.host),
                        "port" to dev.port.toString(),
                        "proto" to JsonMini.strField(dev.proto.name.lowercase())
                    )
                }
            return JsonMini.objJson(
                "op" to JsonMini.strField("config"),
                "gatewayId" to JsonMini.strField(rec.gatewayId),
                "companyId" to JsonMini.strField(rec.companyId),
                "label" to JsonMini.strField(rec.label),
                "configVersion" to rec.configVersion.toString(),
                "expiresAtMs" to rec.expiresAtMs.toString(),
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
