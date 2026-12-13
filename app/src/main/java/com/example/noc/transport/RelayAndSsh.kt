package com.example.noc.transport

import com.example.core.security.ProductionReadOnlyGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Independent relay contracts (Phase 7A). Clean-room JSON+base64 frame shape for
 * OUR operator broker only. No MyServices hosts/profiles/tokens/paths.
 */
class HttpRelayDeviceTransport(
    private val baseUrl: String? = null,
    private val tokenProvider: () -> String? = { null },
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
) : DeviceTransport {
    override val kind: TransportKind = TransportKind.RELAY_HTTP
    fun isConfigured(): Boolean = !baseUrl.isNullOrBlank()
    private fun base(): String? = baseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }
    private fun blocked(op: String) = ProbeOutcome.Failed(
        ConnectivityState.UNSUPPORTED,
        "HTTP relay '$op' not configured: set operator broker baseUrl + token. Production remote blocked.", 0
    )

    private suspend fun post(path: String, body: JSONObject): ProbeOutcome = postJson(path, body).first

    /** Returns outcome + raw JSON body (for channel lifecycle). Cancellation cancels the OkHttp call. */
    internal suspend fun postJson(path: String, body: JSONObject): Pair<ProbeOutcome, JSONObject?> {
        val b = base() ?: return blocked(path) to null
        val raw = when (path) {
            "/pipe/operation" -> {
                if (!ProductionReadOnlyGuard.isReadOnlyRelayOperation(body.optString("operation")))
                    return blocked("operation") to null
                false
            }
            "/pipe/heartbeat", "/pipe/operation-cancel" -> false
            "/pipe/open", "/pipe/close", "/pipe/ping", "/pipe/read", "/pipe/write", "/pipe/udp", "/pipe/http" -> true
            else -> return blocked("unknown") to null
        }
        if (!ProductionReadOnlyGuard.allowsBroker(b, raw)) return blocked("policy") to null
        val token = tokenProvider()
            ?: return ProbeOutcome.Failed(ConnectivityState.AUTH_FAILED, "Relay token missing", 0) to null
        // A hand-typed malformed broker URL must fail soft, never throw
        // (Request.Builder.url throws IllegalArgumentException on bad schemes).
        val url = (b + path).toHttpUrlOrNull()
            ?: return ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, "Relay broker URL invalid", 0) to null
        val start = System.currentTimeMillis()
        return suspendCancellableCoroutine { cont ->
            val req = Request.Builder().url(url)
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val c = client.newBuilder().followRedirects(false).followSslRedirects(false).build().newCall(req)
            cont.invokeOnCancellation { runCatching { c.cancel() } }
            c.enqueue(object : Callback {
                override fun onResponse(call: Call, resp: okhttp3.Response) {
                    val result = resp.use {
                        val text = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                        val json = runCatching { if (text.isNotBlank()) JSONObject(text) else null }.getOrNull()
                        val outcome = when {
                            resp.code == 401 || resp.code == 403 -> ProbeOutcome.Failed(
                                ConnectivityState.AUTH_FAILED, "relay HTTP " + resp.code, System.currentTimeMillis() - start)
                            resp.isSuccessful -> ProbeOutcome.TcpConnected(System.currentTimeMillis() - start)
                            else -> ProbeOutcome.Failed(
                                ConnectivityState.UNREACHABLE, "relay HTTP " + resp.code, System.currentTimeMillis() - start)
                        }
                        outcome to json
                    }
                    if (cont.isActive) cont.resume(result)
                }
                override fun onFailure(call: Call, e: java.io.IOException) {
                    if (cont.isActive) cont.resume(
                        ProbeOutcome.Failed(ConnectivityState.TIMEOUT, e.localizedMessage ?: "relay failure", System.currentTimeMillis() - start) to null)
                }
            })
        }
    }

    /** Channel lifecycle (Phase 7B): open returns broker channel id, close releases it. */
    suspend fun openChannel(host: String, port: Int): Pair<ProbeOutcome, String?> {
        val (outcome, json) = postJson("/pipe/open", JSONObject().put("op", "open").put("host", host).put("port", port))
        val id = json?.optString("channel")?.takeIf { it.isNotBlank() } ?: json?.optString("id")?.takeIf { it.isNotBlank() }
        return outcome to id
    }
    suspend fun closeChannel(channelId: String): ProbeOutcome =
        post("/pipe/close", JSONObject().put("op", "close").put("channel", channelId))
    suspend fun pingChannel(channelId: String): ProbeOutcome =
        post("/pipe/ping", JSONObject().put("op", "ping").put("channel", channelId))
    /** Phase 7B.2: TCP stream payload ops over an open channel (request/response polling). */
    suspend fun writeChannel(channelId: String, data: ByteArray): ProbeOutcome =
        post("/pipe/write", JSONObject().put("op", "write").put("channel", channelId).put("data", b64(data)))
    suspend fun readChannel(channelId: String, maxBytes: Int = 65536): Pair<ProbeOutcome, ByteArray?> {
        val (outcome, json) = postJson("/pipe/read", JSONObject().put("op", "read").put("channel", channelId).put("max", maxBytes))
        val bytes = json?.optString("data")?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
        return outcome to bytes
    }

    private fun b64(data: ByteArray): String = Base64.getEncoder().encodeToString(data)

    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
        if (base() == null) return blocked("open")
        // Phase 7C.1: a reachability probe must not leak broker channels —
        // open then immediately close (broker also reaps idle channels).
        val (outcome, channelId) = openChannel(host, port)
        if (channelId != null) closeChannel(channelId)
        return outcome
    }
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome {
        if (base() == null) return blocked("udp")
        if (!DeviceAddressPolicy.isLoopback(host) &&
            com.example.noc.adapters.RealSnmpClient.authorizedPacket(host, port, payload) == null) return blocked("udp")
        return post("/pipe/udp", JSONObject().put("op", "udp").put("host", host).put("port", port).put("data", b64(payload)))
    }
    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome {
        if (!ProductionReadOnlyGuard.allowsResource(path)) return blocked("http")
        if (base() == null) return blocked("http")
        return post("/pipe/http", JSONObject().put("op", "http").put("host", host).put("port", port).put("path", path).put("https", useHttps))
    }

    /** Phase 7B.2: full REST exchange via broker. Broker replies 200 {status, body(b64)};
     *  broker-level errors map to null (fail closed). Device credentials are forwarded to
     *  the broker over this authenticated channel only; never logged. */
    override suspend fun httpExchange(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, basicAuth: String?, timeoutMs: Int
    ): HttpExchangeOutcome? {
        if (base() == null || !ProductionReadOnlyGuard.allowsResource(path)) return null
        val req = JSONObject().put("op", "http").put("host", host).put("port", port)
            .put("path", path).put("https", useHttps)
        if (headers.isNotEmpty()) req.put("headers", JSONObject(headers as Map<*, *>))
        if (!basicAuth.isNullOrBlank()) req.put("auth", basicAuth)
        val (outcome, json) = postJson("/pipe/http", req)
        if (outcome.state != ConnectivityState.MEASURED || json == null) return null
        val status = json.optInt("status", -1)
        if (status <= 0) return null
        val bodyB64 = json.optString("body").ifBlank { json.optString("data") }
        val body = if (bodyB64.isBlank()) "" else runCatching {
            String(Base64.getDecoder().decode(bodyB64), Charsets.UTF_8)
        }.getOrDefault("")
        return HttpExchangeOutcome(status, body, outcome.latencyMs)
    }
}

/** WS mux prepared as interface posture; delegates to HTTP fallback until operator broker exists. */
class WsRelayDeviceTransport(
    private val httpFallback: HttpRelayDeviceTransport = HttpRelayDeviceTransport(),
    /** wss:// or ws:// URL of the operator-owned relay mux. Blank = WS unavailable, HTTP fallback only. */
    private val wsUrl: String = "",
    private val tokenProvider: () -> String = { "" },
    private val client: okhttp3.OkHttpClient = okhttp3.OkHttpClient()
) : DeviceTransport {
    override val kind: TransportKind = TransportKind.RELAY_WS

    /** One request/response over a short-lived WebSocket: send JSON op, await first text reply. */
    private suspend fun wsRequest(json: String, timeoutMs: Int): String? {
        if (!ProductionReadOnlyGuard.allowsBroker(wsUrl, rawChannel = true)) return null
        val token = tokenProvider()
        if (token.isBlank()) return null
        val reply = kotlinx.coroutines.CompletableDeferred<String?>()
        // toHttpUrlOrNull rejects ws:// schemes OkHttp itself accepts; validate
        // by building the request (throws IllegalArgumentException if malformed).
        val request = runCatching {
            okhttp3.Request.Builder().url(wsUrl).header("Authorization", "Bearer $token").build()
        }.getOrNull() ?: return null
        val ws = client.newBuilder().followRedirects(false).followSslRedirects(false).build().newWebSocket(request, object : okhttp3.WebSocketListener() {
            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                if (!reply.isCompleted) reply.complete(text)
            }
            override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) {
                if (!reply.isCompleted) reply.complete(null)
            }
        })
        return try {
            ws.send(json)
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs.toLong()) { reply.await() }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null } finally { ws.close(1000, null) }
    }

    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
        val start = System.currentTimeMillis()
        val reply = wsRequest("{\"op\":\"ping\",\"host\":\"$host\",\"port\":$port}", timeoutMs)
        if (reply != null && reply.contains("\"pong\"")) {
            return ProbeOutcome.TcpConnected(System.currentTimeMillis() - start)
        }
        if (reply != null) return ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, "WS relay target unreachable", System.currentTimeMillis() - start)
        // WS unavailable/failed: fall back to configured HTTP relay (original-app behaviour).
        val r = httpFallback.tcpConnect(host, port, timeoutMs)
        return if (r.state == ConnectivityState.UNSUPPORTED) ProbeOutcome.Failed(
            ConnectivityState.UNSUPPORTED,
            "WS relay mux not configured; HTTP fallback also unconfigured. Production remote blocked.", r.latencyMs
        ) else r
    }
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome {
        val start = System.currentTimeMillis()
        if (!DeviceAddressPolicy.isLoopback(host) &&
            com.example.noc.adapters.RealSnmpClient.authorizedPacket(host, port, payload) == null)
            return ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, "Unverified UDP packet", 0)
        val b64 = java.util.Base64.getEncoder().encodeToString(payload)
        val reply = wsRequest("{\"op\":\"udp\",\"host\":\"$host\",\"port\":$port,\"data\":\"$b64\"}", timeoutMs)
        if (reply != null) {
            val m = Regex("\"data\"\\s*:\\s*\"([^\"]*)\"").find(reply)
            if (m != null) {
                val bytes = runCatching { java.util.Base64.getDecoder().decode(m.groupValues[1]) }.getOrNull()
                if (bytes != null) return ProbeOutcome.UdpReplied(bytes, System.currentTimeMillis() - start)
            }
            return ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, "WS relay udp reply malformed", System.currentTimeMillis() - start)
        }
        return httpFallback.udpExchange(host, port, payload, timeoutMs)
    }
    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome = httpFallback.httpGet(host, port, path, useHttps, headers, timeoutMs)

    override suspend fun httpExchange(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, basicAuth: String?, timeoutMs: Int
    ): HttpExchangeOutcome? =
        if (httpFallback.isConfigured()) httpFallback.httpExchange(host, port, path, useHttps, headers, basicAuth, timeoutMs) else null

    /** Phase 7B.2: TCP streaming socket over the WS mux. Broker protocol (clean-room):
     *  client {op:open,host,port,tls} -> broker {op:opened,channel:id};
     *  client {op:write,channel,data:b64}; broker {op:data,channel,data:b64} / {op:closed,channel};
     *  client {op:close,channel}. Returns null when WS mux/token unconfigured (fail closed). */
    override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): java.net.Socket? {
        if (!ProductionReadOnlyGuard.allowsBroker(wsUrl, rawChannel = true)) return null
        val token = tokenProvider()
        if (token.isBlank()) return null
        val socket = WsRelaySocket(host, port)
        val request = runCatching {
            okhttp3.Request.Builder().url(wsUrl).header("Authorization", "Bearer $token").build()
        }.getOrNull() ?: return null
        val ws = client.newBuilder().followRedirects(false).followSslRedirects(false).build().newWebSocket(request, socket.listener())
        socket.ws = ws
        val openReq = JSONObject().put("op", "open").put("host", host).put("port", port).put("tls", useTls)
        if (!ws.send(openReq.toString())) { runCatching { ws.close(1000, null) }; return null }
        val opened = try { socket.openLatch.await(timeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { false }
        if (!opened || socket.channelId == null) { runCatching { ws.close(1000, null) }; return null }
        return socket
    }
}

/** [java.net.Socket] backed by a WS relay channel: reads poll broker data frames
 *  honoring soTimeout; writes send base64 frames. Close sends the close op once. */
internal class WsRelaySocket(private val targetHost: String, private val targetPort: Int) : java.net.Socket() {
    @Volatile var ws: okhttp3.WebSocket? = null
    @Volatile var channelId: String? = null
    val openLatch = java.util.concurrent.CountDownLatch(1)
    private val queue = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
    private val eofMarker = ByteArray(0)
    @Volatile private var closedFlag = false
    @Volatile private var eofSeen = false

    fun listener(): okhttp3.WebSocketListener = object : okhttp3.WebSocketListener() {
        override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
            val json = runCatching { JSONObject(text) }.getOrNull() ?: return
            when (json.optString("op")) {
                "opened", "open" -> {
                    channelId = json.optString("channel").ifBlank { json.optString("id") }.takeIf { it.isNotBlank() }
                    openLatch.countDown()
                }
                "data" -> {
                    val ch = json.optString("channel")
                    if (channelId == null || ch.isBlank() || ch == channelId) {
                        val bytes = runCatching { Base64.getDecoder().decode(json.optString("data")) }.getOrNull()
                        if (bytes != null) queue.offer(bytes)
                    }
                }
                "closed" -> { queue.offer(eofMarker); openLatch.countDown() }
            }
        }
        override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) {
            queue.offer(eofMarker); openLatch.countDown()
        }
        override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
            queue.offer(eofMarker); openLatch.countDown()
        }
    }

    private val input = object : java.io.InputStream() {
        private var buf: ByteArray? = null
        private var pos = 0
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val cur = buf
            if (cur != null && pos < cur.size) {
                val n = minOf(len, cur.size - pos)
                System.arraycopy(cur, pos, b, off, n); pos += n; return n
            }
            if (eofSeen) return -1
            val timeoutMs = try { soTimeout } catch (e: Exception) { 0 }
            val deadline = if (timeoutMs > 0) System.currentTimeMillis() + timeoutMs else Long.MAX_VALUE
            while (true) {
                val waitMs = if (deadline == Long.MAX_VALUE) 50L else (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
                val chunk = try { queue.poll(waitMs.coerceAtMost(50L), java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { null }
                if (chunk === eofMarker) { eofSeen = true; return -1 }
                if (chunk != null) {
                    if (chunk.isEmpty()) continue
                    buf = chunk; pos = 0
                    val n = minOf(len, chunk.size)
                    System.arraycopy(chunk, 0, b, off, n); pos = n; return n
                }
                if (System.currentTimeMillis() >= deadline) throw java.net.SocketTimeoutException("WS relay read timeout")
                if (closedFlag) return -1
            }
        }
        override fun available(): Int = if (buf != null && pos < buf!!.size) buf!!.size - pos else 0
    }

    private val output = object : java.io.OutputStream() {
        override fun write(b: Int) { write(byteArrayOf(b.toByte())) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            val w = ws ?: throw java.io.IOException("WS relay socket not connected")
            val ch = channelId ?: throw java.io.IOException("WS relay channel not opened")
            if (closedFlag) throw java.io.IOException("WS relay socket closed")
            val data = if (off == 0 && len == b.size) b else b.copyOfRange(off, off + len)
            val msg = JSONObject().put("op", "write").put("channel", ch)
                .put("data", Base64.getEncoder().encodeToString(data)).toString()
            if (!w.send(msg)) throw java.io.IOException("WS relay send queue full/closed")
        }
    }

    override fun getInputStream(): java.io.InputStream = input
    override fun getOutputStream(): java.io.OutputStream = output
    override fun isClosed(): Boolean = closedFlag
    override fun isConnected(): Boolean = channelId != null && !closedFlag
    override fun getInetAddress(): java.net.InetAddress? = runCatching { java.net.InetAddress.getByName(targetHost) }.getOrNull()
    override fun getPort(): Int = targetPort
    override fun close() {
        if (closedFlag) return
        closedFlag = true
        val w = ws; val ch = channelId
        if (w != null && ch != null) {
            runCatching { w.send(JSONObject().put("op", "close").put("channel", ch).toString()) }
        }
        runCatching { w?.close(1000, null) }
        queue.offer(eofMarker)
    }
}

/** Remote-relay connection status for UI (Phase 7C.1). Distinct from probe outcomes. */
enum class RelayConnState(val labelEn: String, val labelAr: String) {
    UNSUPPORTED("Relay not configured", "المرحّل غير مُعدّ"),
    DISCONNECTED("Disconnected", "غير متصل"),
    CONNECTING("Connecting", "جارٍ الاتصال"),
    CONNECTED("Connected", "متصل"),
    STALE("Stale — last heartbeat old", "قديم — آخر نبضة منذ زمن"),
    UNAUTHORIZED("Unauthorized — check gateway token", "غير مصرّح — تحقق من رمز البوابة")
}

/** Live relay endpoint configuration (Phase 7C.1). Token is held only in memory here. */
data class RelayEndpointConfig(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val wsUrl: String = "",
    val token: String = ""
) {
    fun isConfigured(): Boolean =
        enabled && baseUrl.isNotBlank() && token.isNotBlank() && baseUrl.toHttpUrlOrNull() != null
}

/**
 * Pure state machine for relay heartbeat status (Phase 7C.1), separated from
 * the VM loop for testability. UNAUTHORIZED is sticky until a success or a
 * configuration reset; CONNECTED decays to STALE purely by age (tick()).
 */
class RelayConnectionTracker(private val staleAfterMs: Long = 90_000L) {
    @Volatile var state: RelayConnState = RelayConnState.UNSUPPORTED; private set
    @Volatile var lastOkAtMs: Long = 0L; private set
    @Volatile var tokenExpiresAtMs: Long = 0L; private set
    @Volatile var consecutiveFailures: Int = 0; private set
    @Volatile private var everOk: Boolean = false

    fun reset() {
        everOk = false
        lastOkAtMs = 0L
        tokenExpiresAtMs = 0L
        consecutiveFailures = 0
        state = RelayConnState.UNSUPPORTED
    }

    /** Recompute after a config observation. */
    fun onConfig(configured: Boolean, now: Long): RelayConnState {
        state = when {
            !configured -> RelayConnState.UNSUPPORTED
            state == RelayConnState.UNAUTHORIZED -> RelayConnState.UNAUTHORIZED
            everOk -> stateAt(now)
            else -> RelayConnState.CONNECTING
        }
        return state
    }

    fun onSuccess(now: Long, expiresAtMs: Long = 0L) {
        everOk = true
        lastOkAtMs = now
        consecutiveFailures = 0
        if (expiresAtMs > 0L) tokenExpiresAtMs = expiresAtMs
        state = RelayConnState.CONNECTED
    }

    fun onUnauthorized() {
        consecutiveFailures++
        state = RelayConnState.UNAUTHORIZED
    }

    fun onFailure(now: Long) {
        consecutiveFailures++
        state = if (!everOk) RelayConnState.DISCONNECTED else stateAt(now)
    }

    /** Age-based state without a network attempt (CONNECTED -> STALE decay). */
    fun stateAt(now: Long): RelayConnState = when {
        state == RelayConnState.UNAUTHORIZED -> RelayConnState.UNAUTHORIZED
        !everOk -> if (state == RelayConnState.CONNECTING) RelayConnState.CONNECTING
            else if (state == RelayConnState.UNSUPPORTED) RelayConnState.UNSUPPORTED
            else RelayConnState.DISCONNECTED
        now - lastOkAtMs <= staleAfterMs -> RelayConnState.CONNECTED
        else -> RelayConnState.STALE
    }

    fun tick(now: Long): RelayConnState {
        state = stateAt(now)
        return state
    }
}

/**
 * Relay transport whose endpoint is hot-swapped from persisted settings
 * (Phase 7C.1). Disabled/unconfigured delegates to [DisabledRelayTransport],
 * preserving the exact pre-7C.1 fail-closed behavior. Constructed once and
 * shared by RoutingDeviceTransport for the app lifetime.
 */
class ConfigurableRelayTransport(
    @Volatile var config: RelayEndpointConfig = RelayEndpointConfig()
) : DeviceTransport {
    override val kind: TransportKind
        get() = when {
            !config.enabled || config.baseUrl.isBlank() -> TransportKind.DISABLED
            config.wsUrl.isNotBlank() -> TransportKind.RELAY_WS
            else -> TransportKind.RELAY_HTTP
        }

    @Volatile private var cachedFor: RelayEndpointConfig? = null
    @Volatile private var cachedHttp: HttpRelayDeviceTransport? = null
    @Volatile private var cachedWs: WsRelayDeviceTransport? = null

    @Synchronized private fun http(): HttpRelayDeviceTransport {
        val c = config
        if (c != cachedFor || cachedHttp == null) {
            cachedHttp = HttpRelayDeviceTransport(c.baseUrl, { c.token })
            cachedWs = WsRelayDeviceTransport(cachedHttp!!, c.wsUrl, { c.token })
            cachedFor = c
        }
        return cachedHttp!!
    }

    private fun delegate(): DeviceTransport {
        val c = config
        if (!c.enabled || c.baseUrl.isBlank()) return DisabledRelayTransport()
        if (c.wsUrl.isNotBlank()) {
            http()
            return cachedWs!!
        }
        return http()
    }

    /** Broker heartbeat (POST /pipe/heartbeat). Outcome MEASURED = broker accepted the gateway token. */
    suspend fun heartbeat(): Pair<ProbeOutcome, JSONObject?> {
        val c = config
        if (!c.enabled || c.baseUrl.isBlank()) {
            return ProbeOutcome.Failed(
                ConnectivityState.UNSUPPORTED,
                "Relay disabled or no broker URL configured.", 0
            ) to null
        }
        if (c.token.isBlank()) {
            return ProbeOutcome.Failed(ConnectivityState.AUTH_FAILED, "Relay gateway token missing", 0) to null
        }
        return http().postJson("/pipe/heartbeat", JSONObject().put("op", "heartbeat"))
    }

    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome =
        delegate().tcpConnect(host, port, timeoutMs)
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome =
        delegate().udpExchange(host, port, payload, timeoutMs)
    override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): java.net.Socket? =
        delegate().openSocket(host, port, useTls, timeoutMs)
    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome = delegate().httpGet(host, port, path, useHttps, headers, timeoutMs)
    override suspend fun httpExchange(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, basicAuth: String?, timeoutMs: Int
    ): HttpExchangeOutcome? = delegate().httpExchange(host, port, path, useHttps, headers, basicAuth, timeoutMs)
}

object ReadOnlyCommandPolicy {
    private val reads = setOf(
        "/system resource print", "/system identity print", "/interface print",
        "/interface wireless registration-table print", "/interface wifi registration-table print",
        "/ppp active print", "mca-status"
    )
    fun isAllowed(command: String): Boolean = command in reads
    fun denialReason(command: String): String =
        "SSH command blocked by read-only policy."
}

interface ReadOnlySshExecutor {
    suspend fun executeReadOnly(host: String, port: Int, username: String, command: String): ProbeOutcome
}

/** No SSH library bundled: honest UNSUPPORTED, sends nothing. Inject operator SSH provider over transport. */
class UnavailableSshExecutor : ReadOnlySshExecutor {
    override suspend fun executeReadOnly(host: String, port: Int, username: String, command: String): ProbeOutcome {
        com.example.core.security.ProductionReadOnlyGuard.requireReadOnlySshCommand(command).exceptionOrNull()?.let { guardError ->
            return ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, guardError.message ?: ReadOnlyCommandPolicy.denialReason(command), 0)
        }
        return ProbeOutcome.Failed(
            ConnectivityState.UNSUPPORTED,
            "SSH client not bundled/configured; supply operator SSH provider over DeviceTransport. No command was sent.", 0
        )
    }
}
