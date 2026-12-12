package com.mysvcs.gateway

import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.time.Duration
import java.util.concurrent.CompletionStage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext

/**
 * Independent gateway runtime foundation (Phase 7C.2-B).
 *
 * Dial-out only: this process connects to the operator broker's WS mux
 * with its own enrolled gateway token (`Authorization: Bearer …` +
 * `X-Mysvcs-Role: gateway`), sends `hello`, applies the broker-pushed
 * versioned config, and heartbeats. It forwards **no device traffic**
 * yet — connection, identity, config-sync, expiry/revocation handling
 * and bounded reconnect only. Fail-closed: bad/expired token, revoked
 * identity, foreign-company config, or stale config ⇒ not usable.
 */
class GatewayRuntime(
    val config: GatewayRuntimeConfig,
    private val onStatus: (GatewayLinkState) -> Unit = {}
) {
    data class GatewayRuntimeConfig(
        /** ws:// or wss:// broker mux URL (loopback ws:// is lab-only). */
        val brokerWsUrl: String,
        /** Enrolled gateway token (from broker /admin/enroll). Never logged. */
        val token: String,
        val gatewayId: String? = null,
        val expectedCompanyId: String? = null,
        val label: String = "gateway",
        val heartbeatIntervalMs: Long = 15_000L,
        val staleAfterMs: Long = 45_000L,
        val maxConfigAgeMs: Long = 30L * 60_000L,
        val reconnectBaseMs: Long = 1_000L,
        val reconnectCapMs: Long = 60_000L,
        /** 0 = retry forever (with capped backoff); >0 = bounded attempts then terminal DISCONNECTED. */
        val maxReconnectAttempts: Int = 0,
        val connectTimeoutMs: Long = 10_000L,
        /** TLS context for wss:// (verified by default). Null = JVM defaults. */
        val sslContext: SSLContext? = null,
        val clientVersion: String = "7C.2-C",
        /** Phase 7C.2-C read-only operation handlers (lab fixtures in this phase;
         *  empty = authorized requests return HANDLER_UNAVAILABLE). */
        val operationHandlers: Map<OperationType, OperationHandler> = emptyMap()
    )

    val tracker = GatewayLinkTracker(
        expectedCompanyId = config.expectedCompanyId,
        expectedGatewayId = config.gatewayId?.takeIf { it.isNotBlank() },
        staleAfterMs = config.staleAfterMs,
        maxConfigAgeMs = config.maxConfigAgeMs
    )

    /** Phase 7C.2-C: authorization gate over the broker-pushed policy.
     *  Dispatches only while the link is usable; every denial happens here,
     *  before any handler (network access) runs. */
    val operationDispatcher: OperationDispatcher = OperationDispatcher(
        policyProvider = { tracker.config?.toPolicy() },
        linkUsableProvider = { tracker.isUsable(System.currentTimeMillis()) },
        handlers = config.operationHandlers,
        maxPolicyAgeMs = config.maxConfigAgeMs
    )

    /** Authorize + dispatch one typed read-only operation request. */
    fun dispatchOperation(request: OperationRequest): OperationResult = operationDispatcher.dispatch(request)

    /** 7C.2-D.4-B.2: cancel in-flight operations whose device/operation the
     *  currently pushed policy no longer authorizes (policy updated mid-flight). */
    private fun cancelOpsNoLongerAuthorized() {
        val policy = tracker.config?.toPolicy() ?: return
        operationDispatcher.cancelActiveWhere { deviceId, operation ->
            val device = policy.devices.firstOrNull { it.deviceId == deviceId }
            device == null || operation !in policy.allowedOps || operation !in device.allowedOps
        }
    }

    /** Current broker-pushed authorization policy, or null before first config. */
    fun policySnapshot(): GatewayPolicy? = tracker.config?.toPolicy()

    @Volatile
    var finished: Boolean = false
        private set

    @Volatile
    private var stopped = false

    @Volatile
    private var ws: WebSocket? = null

    private val closeLatchRef = java.util.concurrent.atomic.AtomicReference(CountDownLatch(1))
    private var worker: Thread? = null
    private var heartbeatThread: Thread? = null
    private var tickThread: Thread? = null
    @Volatile
    private var lastNotified: GatewayLinkState = GatewayLinkState.DISCONNECTED

    private val httpClient: HttpClient by lazy {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(config.connectTimeoutMs.coerceAtLeast(100L)))
            .apply { config.sslContext?.let { sslContext(it) } }
            .build()
    }

    fun start() {
        if (worker != null) return
        worker = Thread({ runLoop() }, "gateway-link").apply { isDaemon = true; start() }
        heartbeatThread = Thread({ heartbeatLoop() }, "gateway-heartbeat").apply { isDaemon = true; start() }
        tickThread = Thread({ tickLoop() }, "gateway-tick").apply { isDaemon = true; start() }
    }

    fun stop() {
        stopped = true
        // 7C.2-D.4-A: cancel in-flight operations first so drivers unwind
        // and close their device sockets before the dispatcher shuts down.
        operationDispatcher.cancelActive()
        operationDispatcher.shutdown()
        tracker.onStopped()
        notifyStatus(GatewayLinkState.STOPPED)
        closeSocket()
        worker?.interrupt()
        heartbeatThread?.interrupt()
        tickThread?.interrupt()
    }

    fun status(): GatewayLinkState = tracker.tick(System.currentTimeMillis())

    fun isUsable(): Boolean = tracker.isUsable(System.currentTimeMillis())

    fun configSnapshot(): GatewayConfigSnapshot? = tracker.config

    /** Test/operator convenience: poll until usable or timeout. */
    fun awaitUsable(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isUsable()) return true
            if (finished) return false
            Thread.sleep(25)
        }
        return isUsable()
    }

    /** Test/operator convenience: poll until [target] or timeout. */
    fun awaitStatus(target: GatewayLinkState, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (status() == target) return true
            Thread.sleep(25)
        }
        return status() == target
    }

    // ------------------------------------------------------------ worker loop

    private fun runLoop() {
        var attempts = 0
        try {
            while (!stopped && !tracker.isTerminal()) {
                tracker.onConnecting()
                notifyStatus(GatewayLinkState.CONNECTING)
                val connected = connectOnce()
                if (tracker.isTerminal() || stopped) break
                if (!connected) {
                    attempts++
                    if (config.maxReconnectAttempts > 0 && attempts > config.maxReconnectAttempts) {
                        tracker.onTransportLost()
                        notifyStatus(GatewayLinkState.DISCONNECTED)
                        break
                    }
                    if (!sleepBackoff(attempts)) break
                    continue
                }
                attempts = 0
                try {
                    closeLatchRef.get().await()
                } catch (_: InterruptedException) {
                    break
                }
                if (tracker.isTerminal() || stopped) break
                attempts++
                if (config.maxReconnectAttempts > 0 && attempts > config.maxReconnectAttempts) {
                    tracker.onTransportLost()
                    notifyStatus(GatewayLinkState.DISCONNECTED)
                    break
                }
                if (!sleepBackoff(attempts)) break
            }
        } finally {
            finished = true
        }
    }

    private fun sleepBackoff(attempt: Int): Boolean {
        val shift = (attempt - 1).coerceIn(0, 20)
        val backoff = minOf(config.reconnectCapMs, config.reconnectBaseMs * (1L shl shift))
        return try {
            Thread.sleep(backoff.coerceAtLeast(1L))
            !stopped && !tracker.isTerminal()
        } catch (_: InterruptedException) {
            false
        }
    }

    /** One connect attempt. Returns true when the socket opened. Auth failure (401) is terminal. */
    private fun connectOnce(): Boolean {
        closeLatchRef.set(CountDownLatch(1))
        val listener = LinkListener()
        val future = try {
            httpClient.newWebSocketBuilder()
                .header("Authorization", "Bearer ${config.token}")
                .header("X-Mysvcs-Role", "gateway")
                .buildAsync(URI.create(config.brokerWsUrl.trim()), listener)
        } catch (e: Exception) {
            return false
        }
        return try {
            val socket = future.get(config.connectTimeoutMs.coerceAtLeast(100L), TimeUnit.MILLISECONDS)
            ws = socket
            true
        } catch (e: Exception) {
            if (isAuthFailure(e)) {
                tracker.onUnauthorized()
                notifyStatus(GatewayLinkState.UNAUTHORIZED)
            }
            false
        }
    }

    private fun isAuthFailure(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is java.net.http.WebSocketHandshakeException) {
                return cur.response?.statusCode() == 401 || cur.response?.statusCode() == 403
            }
            cur = cur.cause
        }
        return false
    }

    private fun closeSocket() {
        val s = ws
        ws = null
        try {
            s?.sendClose(WebSocket.NORMAL_CLOSURE, "gateway-stop")?.get(2, TimeUnit.SECONDS)
        } catch (_: Exception) {
            try { s?.abort() } catch (_: Exception) { }
        }
    }

    private fun heartbeatLoop() {
        while (!stopped && !tracker.isTerminal()) {
            try {
                Thread.sleep(config.heartbeatIntervalMs.coerceAtLeast(10L))
            } catch (_: InterruptedException) {
                return
            }
            if (stopped || tracker.isTerminal()) return
            val s = ws ?: continue
            try {
                s.sendText(GatewayJson.obj("op" to "heartbeat"), true)
            } catch (_: Exception) {
                // Socket loss is handled by the listener/worker; keep ticking.
            }
        }
    }

    private fun tickLoop() {
        while (!stopped) {
            try {
                Thread.sleep(200)
            } catch (_: InterruptedException) {
                return
            }
            if (stopped) return
            val s = tracker.tick(System.currentTimeMillis())
            // 7C.2-D.4-A: link unusable (revoked/unauthorized/rejected/stale)
            // or policy expired => cancel in-flight operations immediately.
            val nowMs = System.currentTimeMillis()
            val policyExpired = tracker.config?.let { it.policyExpiresAtMs > 0 && nowMs >= it.policyExpiresAtMs } == true
            if (!tracker.isUsable(nowMs) || policyExpired) operationDispatcher.cancelActive()
            else cancelOpsNoLongerAuthorized() // policy shrank mid-flight (7C.2-D.4-B.2)
            notifyStatus(s)
            if (s == GatewayLinkState.UNAUTHORIZED && !tracker.isTerminal()) {
                // Expiry-derived UNAUTHORIZED already set terminal in tracker; defensive close.
                closeSocket()
            }
        }
    }

    private fun notifyStatus(s: GatewayLinkState) {
        if (s == lastNotified && s != GatewayLinkState.CONNECTING) return
        lastNotified = s
        try {
            onStatus(s)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------- WS frames

    private inner class LinkListener : WebSocket.Listener {
        private val acc = StringBuilder()

        override fun onOpen(webSocket: WebSocket) {
            ws = webSocket
            tracker.onSocketOpen(System.currentTimeMillis())
            notifyStatus(tracker.tick(System.currentTimeMillis()))
            webSocket.request(1)
            val hello = GatewayJson.obj(
                "op" to "hello",
                "gatewayId" to (config.gatewayId ?: ""),
                "label" to config.label,
                "version" to config.clientVersion
            )
            try {
                webSocket.sendText(hello, true)
            } catch (_: Exception) {
            }
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            acc.append(data)
            webSocket.request(1)
            if (last) {
                val msg = acc.toString()
                acc.setLength(0)
                handleFrame(msg)
            }
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String?): CompletionStage<*>? {
            if (ws === webSocket) ws = null
            operationDispatcher.cancelActive() // link loss: unwind in-flight device operations
            if (!tracker.isTerminal() && !stopped) tracker.onTransportLost()
            notifyStatus(tracker.state)
            closeLatchRef.get().countDown()
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable?) {
            if (ws === webSocket) ws = null
            operationDispatcher.cancelActive() // link failure: unwind in-flight device operations
            if (!tracker.isTerminal() && !stopped) {
                if (isAuthFailure(error ?: Exception("ws error"))) {
                    tracker.onUnauthorized()
                    notifyStatus(GatewayLinkState.UNAUTHORIZED)
                } else {
                    tracker.onTransportLost()
                    notifyStatus(tracker.state)
                }
            }
            closeLatchRef.get().countDown()
        }
    }

    private fun handleFrame(text: String) {
        val body = GatewayJson.asObject(GatewayJson.parse(text)) ?: return
        when (GatewayJson.str(body, "op")) {
            "hello-ok" -> {
                val gid = GatewayJson.str(body, "gatewayId")
                val company = GatewayJson.str(body, "companyId")
                if (config.gatewayId != null && gid != null && gid != config.gatewayId) {
                    // Identity mismatch: the broker authenticated a different gateway.
                    tracker.onUnauthorized()
                    notifyStatus(GatewayLinkState.UNAUTHORIZED)
                    closeSocket()
                    return
                }
                tracker.onHelloOk(
                    System.currentTimeMillis(), gid, company,
                    GatewayJson.long(body, "expiresAtMs")
                )
                notifyStatus(tracker.state)
            }
            "heartbeat-ok" -> {
                tracker.onHeartbeatOk(System.currentTimeMillis(), GatewayJson.long(body, "expiresAtMs"))
                notifyStatus(tracker.state)
            }
            "config" -> {
                val snapshot = parseConfigSnapshot(body) ?: return
                val result = tracker.onConfigApplied(snapshot)
                if (result == ConfigApplyResult.REJECTED_COMPANY || result == ConfigApplyResult.REJECTED_IDENTITY) {
                    operationDispatcher.cancelActive() // policy invalidation: cancel before closing
                    notifyStatus(GatewayLinkState.CONFIG_REJECTED)
                    closeSocket()
                    return
                }
                if (result == ConfigApplyResult.APPLIED) cancelOpsNoLongerAuthorized()
                notifyStatus(tracker.state)
            }
            "operation-cancel" -> {
                // 7C.2-E.1-A: broker/app cancellation of one in-flight operation.
                // The dispatch unwinds and reports failed/cancelled on its own.
                val reqId = GatewayJson.str(body, "requestId")
                if (reqId != null) operationDispatcher.cancelRequest(reqId)
            }
            "operation-request" -> {
                // 7C.2-E.1-A: dispatch OFF the WS listener thread. handleFrame
                // runs inside onText; blocking here would starve every later
                // frame — including operation-cancel — until the policy
                // timeout. Each request runs on its own daemon thread and
                // replies when its dispatch completes.
                val frameBody = body
                Thread({
                    val req = parseOperationRequestFrame(frameBody)
                    val result: OperationResult = if (req == null) {
                        OperationResult.Denied(GatewayJson.str(frameBody, "requestId") ?: "-", DenyReason.INVALID_PARAMS, "malformed")
                    } else {
                        dispatchOperation(req)
                    }
                    try {
                        ws?.sendText(result.toFrameJson(), true)
                    } catch (_: Exception) {
                    }
                }, "gateway-op-frame").apply { isDaemon = true }.start()
            }
            "revoke" -> {
                operationDispatcher.cancelActive() // revocation: cancel before closing the link
                tracker.onRevoked()
                notifyStatus(GatewayLinkState.REVOKED)
                closeSocket()
            }
            "error" -> {
                // Broker-side gateway-session errors are non-fatal protocol noise here.
            }
        }
    }

    private fun parseConfigSnapshot(body: Map<String, Any?>): GatewayConfigSnapshot? {
        val gatewayId = GatewayJson.str(body, "gatewayId") ?: return null
        val companyId = GatewayJson.str(body, "companyId") ?: return null
        fun opsOf(v: Any?): Set<String> =
            (v as? List<*>)?.mapNotNull { (it as? String)?.trim()?.lowercase()?.takeIf { s -> OperationType.fromWire(s) != null } }?.toSet()
                ?: emptySet()
        val devicesRaw = body["devices"] as? List<*> ?: emptyList<Any?>()
        val devices = devicesRaw.mapNotNull { item ->
            val d = GatewayJson.asObject(item) ?: return@mapNotNull null
            val host = GatewayJson.str(d, "host") ?: return@mapNotNull null
            val port = GatewayJson.long(d, "port").toInt()
            if (port !in 1..65535) return@mapNotNull null
            val proto = GatewayJson.str(d, "proto") ?: "tcp"
            GatewayDevice(
                host, port, proto.lowercase(),
                deviceId = GatewayJson.str(d, "deviceId") ?: "",
                siteId = GatewayJson.str(d, "siteId") ?: "",
                ops = opsOf(d["ops"])
            )
        }
        return GatewayConfigSnapshot(
            gatewayId = gatewayId,
            companyId = companyId,
            label = GatewayJson.str(body, "label") ?: "",
            configVersion = GatewayJson.long(body, "configVersion", 1L),
            expiresAtMs = GatewayJson.long(body, "expiresAtMs"),
            devices = devices,
            appliedAtMs = System.currentTimeMillis(),
            siteId = GatewayJson.str(body, "siteId") ?: "",
            policyExpiresAtMs = GatewayJson.long(body, "policyExpiresAtMs"),
            allowedOps = opsOf(body["allowedOps"]),
            maxConcurrentOps = GatewayJson.long(body, "maxConcurrentOps", 4L).toInt().coerceIn(1, 16),
            opTimeoutMs = GatewayJson.long(body, "opTimeoutMs", 10_000L).coerceAtLeast(1L)
        )
    }
}
