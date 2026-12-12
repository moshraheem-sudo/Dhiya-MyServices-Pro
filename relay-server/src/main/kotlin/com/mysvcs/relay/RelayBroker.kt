package com.mysvcs.relay

import com.sun.net.httpserver.Headers
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Independent operator-owned relay broker (Phase 7C.1).
 *
 * Serves exactly the JSON contracts the Android client already speaks
 * (clean-room, ours): HTTP pipe ops /pipe/open|write|read|close|ping|udp|http
 * and the WebSocket mux ops ping/udp/open/write/close. Gateway tokens are
 * enrolled/revoked by an admin token; every proxied target must be on the
 * gateway's per-company allowlist. Audit lines never contain secrets.
 */
class RelayBroker(val config: BrokerConfig) {

    val audit = AuditLog(config.auditFile, config.auditSink ?: { println(it) })
    val store = GatewayStore(config, audit)
    val registry = ChannelRegistry(config, audit)
    /** Phase 7C.2-B: live outbound gateway links (foundation: identity/config/heartbeat only). */
    val gatewayLinks = GatewayLinkRegistry(audit)

    private var server: HttpServer? = null
    private var executor = Executors.newFixedThreadPool(32)
    @Volatile private var reaper: Thread? = null
    @Volatile var actualPort: Int = config.port; private set
    @Volatile var actualWsPort: Int = config.wsPort; private set
    private var wsListener: java.net.ServerSocket? = null
    // 7C.2-D.4-A: live WS session sockets (app + gateway) so stop() can
    // close established sessions instead of leaking them until GC/process exit.
    private val wsSessionSockets = java.util.concurrent.ConcurrentHashMap.newKeySet<java.net.Socket>()

    fun start(): Int {
        val addr = InetSocketAddress(InetAddress.getByName(config.bindHost), config.port)
        val srv: HttpServer = if (config.tlsPkcs12Path != null) {
            val ctx = tlsContext(config.tlsPkcs12Path, config.tlsPkcs12Password)
            HttpsServer.create(addr, 0).apply {
                httpsConfigurator = object : HttpsConfigurator(ctx) {
                    override fun configure(p: com.sun.net.httpserver.HttpsParameters) {
                        p.needClientAuth = false
                        // Cipher suites / protocols stay at the SSLContext defaults.
                    }
                }
            }
        } else {
            HttpServer.create(addr, 0)
        }
        srv.createContext("/") { ex -> handle(ex) }
        executor = Executors.newFixedThreadPool(32)
        srv.executor = executor
        srv.start()
        server = srv
        actualPort = srv.address.port
        // Dedicated raw-socket WebSocket listener (HttpServer cannot carry upgrades; see WsSession).
        // With TLS configured the WS listener is wrapped in TLS as well (wss).
        val wsl: java.net.ServerSocket = if (config.tlsPkcs12Path != null) {
            val ctx = tlsContext(config.tlsPkcs12Path, config.tlsPkcs12Password)
            (ctx.serverSocketFactory.createServerSocket() as java.net.ServerSocket).apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName(config.bindHost), config.wsPort))
            }
        } else {
            val s = java.net.ServerSocket()
            s.reuseAddress = true
            s.bind(InetSocketAddress(InetAddress.getByName(config.bindHost), config.wsPort))
            s
        }
        wsListener = wsl
        actualWsPort = wsl.localPort
        Thread({
            while (!Thread.currentThread().isInterrupted) {
                val s = try { wsl.accept() } catch (_: Exception) { break }
                wsSessionSockets.add(s)
                Thread({
                    try { handleWsSocket(s) } finally { wsSessionSockets.remove(s) }
                }).apply { isDaemon = true; name = "relay-ws-session" }.start()
            }
        }, "relay-ws-accept").apply { isDaemon = true; start() }
        reaper = Thread({
            while (!Thread.currentThread().isInterrupted) {
                try { registry.reapIdle() } catch (_: Exception) { }
                try { Thread.sleep(15_000) } catch (_: InterruptedException) { break }
            }
        }, "relay-reaper").apply { isDaemon = true; start() }
        audit.log(null, null, "broker-start", "${config.bindHost}:$actualPort", "ok",
            if (config.tlsPkcs12Path != null) "tls" else "plain-http-dev-only")
        return actualPort
    }

    fun stop() {
        try { wsListener?.close() } catch (_: Exception) { }
        wsListener = null
        reaper?.interrupt()
        // 7C.2-D.4-A: close every established WS session socket (app clients
        // and gateway links) so peers observe the shutdown immediately.
        wsSessionSockets.forEach { s -> try { s.close() } catch (_: Exception) { } }
        gatewayLinks.closeAll()
        registry.closeAll()
        try { server?.stop(0) } catch (_: Exception) { }
        server = null
        executor.shutdownNow()
        audit.close()
    }

    // ------------------------------------------------------------------ routing

    private fun handle(ex: HttpExchange) {
        val path = ex.requestURI.path ?: "/"
        try {
            when {
                path == "/health" && ex.requestMethod == "GET" ->
                    sendJson(ex, 200, "{\"ok\":true,\"service\":\"mysvcs-relay\",\"version\":\"1.0.0\",\"wsPort\":$actualWsPort,\"tls\":${config.tlsPkcs12Path != null}}")
                path == "/ws" || path == "/pipe/ws" ->
                    sendJson(ex, 426, errJson("websocket mux listens on the ws port; see /health"))
                path.startsWith("/admin/") -> handleAdmin(ex, path)
                path.startsWith("/pipe/") -> handlePipe(ex, path)
                else -> sendJson(ex, 404, errJson("not found"))
            }
        } catch (e: Exception) {
            try { sendJson(ex, 500, errJson("internal error")) } catch (_: Exception) { }
        } finally {
            try { ex.close() } catch (_: Exception) { }
        }
    }

    private fun handleAdmin(ex: HttpExchange, path: String) {
        if (!isAdmin(ex)) {
            audit.log(null, null, "admin-auth", path, "denied")
            return sendJson(ex, 401, errJson("unauthorized"))
        }
        when (path) {
            "/admin/enroll" -> {
                if (ex.requestMethod != "POST") return sendJson(ex, 405, errJson("method not allowed"))
                val body = readJson(ex) ?: return sendJson(ex, 400, errJson("bad json"))
                val companyId = JsonMini.str(body, "companyId")?.takeIf { it.isNotBlank() }
                    ?: return sendJson(ex, 400, errJson("companyId required"))
                val label = JsonMini.str(body, "label") ?: ""
                val devices = parseDevices(body["devices"]) ?: return sendJson(ex, 400, errJson("bad devices"))
                val siteId = JsonMini.str(body, "siteId") ?: ""
                val allowedOps = if (body.containsKey("allowedOps")) parseOps(body["allowedOps"]) ?: return sendJson(ex, 400, errJson("bad allowedOps")) else null
                val policyTtlMs = if (body.containsKey("policyTtlMs")) JsonMini.long(body, "policyTtlMs") else config.tokenTtlMs
                if (policyTtlMs <= 0L) return sendJson(ex, 400, errJson("bad policyTtlMs"))
                val maxConcurrentOps = if (body.containsKey("maxConcurrentOps")) JsonMini.int(body, "maxConcurrentOps") else 4
                val opTimeoutMs = if (body.containsKey("opTimeoutMs")) JsonMini.long(body, "opTimeoutMs") else 10_000L
                val (rec, token) = store.enroll(
                    companyId, label, devices,
                    siteId = siteId,
                    allowedOps = allowedOps ?: GatewayOperationTypes.ALL,
                    policyTtlMs = policyTtlMs,
                    maxConcurrentOps = maxConcurrentOps,
                    opTimeoutMs = opTimeoutMs
                )
                sendJson(ex, 201, JsonMini.objJson(
                    "gatewayId" to JsonMini.strField(rec.gatewayId),
                    "token" to JsonMini.strField(token),
                    "companyId" to JsonMini.strField(rec.companyId),
                    "expiresAtMs" to rec.expiresAtMs.toString()
                ))
            }
            "/admin/revoke" -> {
                if (ex.requestMethod != "POST") return sendJson(ex, 405, errJson("method not allowed"))
                val body = readJson(ex) ?: return sendJson(ex, 400, errJson("bad json"))
                val gid = JsonMini.str(body, "gatewayId") ?: return sendJson(ex, 400, errJson("gatewayId required"))
                val existed = store.byId(gid) != null
                val recBefore = store.byId(gid)
                if (store.revoke(gid)) {
                    registry.closeAllForGateway(gid)
                    // Phase 7C.2-B: terminal revoke frame so the gateway fails closed.
                    gatewayLinks.notifyRevoked(gid, recBefore?.companyId)
                }
                sendJson(ex, if (existed) 200 else 404, "{\"ok\":$existed}")
            }
            "/admin/policy" -> {
                if (ex.requestMethod != "POST") return sendJson(ex, 405, errJson("method not allowed"))
                val body = readJson(ex) ?: return sendJson(ex, 400, errJson("bad json"))
                val gid = JsonMini.str(body, "gatewayId") ?: return sendJson(ex, 400, errJson("gatewayId required"))
                val allowedOps = if (body.containsKey("allowedOps")) parseOps(body["allowedOps"]) ?: return sendJson(ex, 400, errJson("bad allowedOps")) else null
                val rec = store.updatePolicy(
                    gid,
                    siteId = JsonMini.str(body, "siteId"),
                    allowedOps = allowedOps,
                    maxConcurrentOps = if (body.containsKey("maxConcurrentOps")) JsonMini.int(body, "maxConcurrentOps") else null,
                    opTimeoutMs = if (body.containsKey("opTimeoutMs")) JsonMini.long(body, "opTimeoutMs") else null,
                    policyTtlMs = if (body.containsKey("policyTtlMs")) JsonMini.long(body, "policyTtlMs") else null
                ) ?: return sendJson(ex, 404, errJson("unknown gateway"))
                val pushed = gatewayLinks.pushConfig(rec)
                sendJson(ex, 200, JsonMini.objJson(
                    "ok" to "true",
                    "policyVersion" to rec.policyVersion.toString(),
                    "pushed" to pushed.toString()
                ))
            }
            "/admin/status" -> {
                if (ex.requestMethod != "GET") return sendJson(ex, 405, errJson("method not allowed"))
                val now = System.currentTimeMillis()
                val arr = store.all(now).joinToString(",", "[", "]") { rec ->
                    JsonMini.objJson(
                        "gatewayId" to JsonMini.strField(rec.gatewayId),
                        "companyId" to JsonMini.strField(rec.companyId),
                        "label" to JsonMini.strField(rec.label),
                        "status" to JsonMini.strField(rec.statusAt(now, config.staleAfterMs).name),
                        "lastHeartbeatMs" to rec.lastHeartbeatMs.toString(),
                        "expiresAtMs" to rec.expiresAtMs.toString(),
                        "siteId" to JsonMini.strField(rec.siteId),
                        "policyVersion" to rec.policyVersion.toString(),
                        "policyExpiresAtMs" to rec.policyExpiresAtMs.toString(),
                        "policyExpired" to rec.isPolicyExpired(now).toString(),
                        "channels" to registry.countFor(rec.gatewayId).toString(),
                        "devices" to rec.devices.size.toString()
                    )
                }
                sendJson(ex, 200, "{\"gateways\":$arr}")
            }
            "/admin/devices", "/admin/devices/remove" -> {
                if (ex.requestMethod != "POST") return sendJson(ex, 405, errJson("method not allowed"))
                val body = readJson(ex) ?: return sendJson(ex, 400, errJson("bad json"))
                val gid = JsonMini.str(body, "gatewayId") ?: return sendJson(ex, 400, errJson("gatewayId required"))
                val dev = parseDevice(body) ?: return sendJson(ex, 400, errJson("bad device"))
                val ok = if (path.endsWith("/remove")) store.removeDevice(gid, dev) else store.addDevice(gid, dev)
                if (ok) store.byId(gid)?.let { gatewayLinks.pushConfig(it) }
                sendJson(ex, if (ok) 200 else 404, "{\"ok\":$ok}")
            }
            else -> sendJson(ex, 404, errJson("not found"))
        }
    }

    private fun handlePipe(ex: HttpExchange, path: String) {
        val now = System.currentTimeMillis()
        // Phase 7C.2-C role separation: a gateway-role credential may only use the
        // gateway link (hello/heartbeat/config/operation frames). It must never
        // drive the application pipe (device channels) with the same token.
        val role = ex.requestHeaders.getFirst("X-Mysvcs-Role")
        if (role != null && role.equals("gateway", ignoreCase = true)) {
            audit.log(null, null, "pipe-role", path, "denied", "gateway-role-on-app-pipe")
            return sendJson(ex, 403, errJson("gateway role forbidden on application pipe"))
        }
        val gw = store.authenticate(bearer(ex), now)
        if (gw == null) {
            audit.log(null, null, "pipe-auth", path, "denied")
            return sendJson(ex, 401, errJson("unauthorized"))
        }
        store.touch(gw, now)
        if (ex.requestMethod != "POST") return sendJson(ex, 405, errJson("method not allowed"))
        val body = readJson(ex) ?: return sendJson(ex, 400, errJson("bad json"))
        when (path) {
            "/pipe/heartbeat" -> {
                store.heartbeat(gw, now)
                audit.log(gw.gatewayId, gw.companyId, "heartbeat", null, "ok")
                sendJson(ex, 200, JsonMini.objJson(
                    "ok" to "true",
                    "status" to JsonMini.strField(GatewayStatus.CONNECTED.name),
                    "expiresAtMs" to gw.expiresAtMs.toString(),
                    "serverTimeMs" to now.toString()
                ))
            }
            "/pipe/ping" -> {
                val chId = JsonMini.str(body, "channel")
                val ch = chId?.let { registry.get(it, gw.gatewayId) }
                if (ch != null && !ch.closed) {
                    audit.log(gw.gatewayId, gw.companyId, "ping", "${ch.targetHost}:${ch.targetPort}", "ok")
                    sendJson(ex, 200, "{\"pong\":true}")
                } else {
                    sendJson(ex, 404, errJson("unknown channel"))
                }
            }
            "/pipe/open" -> pipeOpen(ex, gw, body)
            "/pipe/write" -> pipeWrite(ex, gw, body)
            "/pipe/read" -> pipeRead(ex, gw, body)
            "/pipe/close" -> {
                val chId = JsonMini.str(body, "channel") ?: return sendJson(ex, 400, errJson("channel required"))
                registry.close(chId, gw.gatewayId)
                sendJson(ex, 200, "{\"ok\":true}")
            }
            "/pipe/udp" -> pipeUdp(ex, gw, body)
            "/pipe/http" -> pipeHttp(ex, gw, body)
            // Phase 7C.2-E.1-A: typed operation routing app -> broker -> gateway.
            // These endpoints NEVER dial devices directly (no raw fallback).
            "/pipe/operation" -> pipeOperation(ex, gw, body)
            "/pipe/operation-cancel" -> pipeOperationCancel(ex, gw, body)
            else -> sendJson(ex, 404, errJson("not found"))
        }
    }

    /**
     * Phase 7C.2-E.1-A: submit one typed read-only operation to the connected
     * independent gateway and await its correlated result.
     *
     * Authority is derived from the authenticated enrollment record — client
     * supplied gatewayId/companyId/siteId may only MATCH it, never set it.
     * Denials (unknown device/operation, policy expired, gateway offline or
     * heartbeat-stale) happen before any frame is forwarded. The forwarded
     * params are rebuilt field-by-field (allowlist), the reading is
     * field-sanitized at gateway-result ingress, and a broker-side timeout
     * sends `operation-cancel` to the gateway instead of waiting forever.
     */
    private fun pipeOperation(ex: HttpExchange, gw: GatewayRecord, body: Map<String, Any?>) {
        val now = System.currentTimeMillis()
        val deny = { code: Int, msg: String ->
            audit.log(gw.gatewayId, gw.companyId, "operation-submit", JsonMini.str(body, "deviceId"), "denied", msg)
            sendJson(ex, code, errJson(msg))
        }
        JsonMini.str(body, "gatewayId")?.let { if (it != gw.gatewayId) return deny(403, "gateway-mismatch") }
        JsonMini.str(body, "companyId")?.let { if (it != gw.companyId) return deny(403, "company-mismatch") }
        val operation = JsonMini.str(body, "operation")?.trim()?.lowercase()
            ?: return sendJson(ex, 400, errJson("operation required"))
        if (!GatewayOperationTypes.isKnown(operation)) return sendJson(ex, 400, errJson("unknown-operation"))
        if (operation !in gw.allowedOps) return deny(403, "operation-not-allowed")
        val deviceId = JsonMini.str(body, "deviceId")?.trim()?.takeIf { it.isNotBlank() }
            ?: return sendJson(ex, 400, errJson("deviceId required"))
        val device = gw.devices.firstOrNull { (it.deviceId.ifBlank { "${it.host}:${it.port}" }) == deviceId }
            ?: return deny(403, "device-not-authorized")
        if (device.ops.isNotEmpty() && operation !in device.ops) return deny(403, "operation-not-allowed")
        val clientSite = JsonMini.str(body, "siteId")?.trim()
        if (clientSite != null && gw.siteId.isNotBlank() && clientSite != gw.siteId) return deny(403, "site-mismatch")
        if (clientSite != null && device.siteId.isNotBlank() && clientSite != device.siteId) return deny(403, "site-mismatch")
        val effectiveSite = when {
            gw.siteId.isNotBlank() -> gw.siteId
            device.siteId.isNotBlank() -> device.siteId
            else -> clientSite ?: ""
        }
        if (gw.isPolicyExpired(now)) return deny(403, "policy-expired")
        if (!gatewayLinks.isLinked(gw.gatewayId)) {
            audit.log(gw.gatewayId, gw.companyId, "operation-submit", deviceId, "denied", "gateway-offline")
            return sendJson(ex, 503, errJson("gateway-offline"))
        }
        if (gw.lastHeartbeatMs <= 0L || now - gw.lastHeartbeatMs > config.staleAfterMs) {
            audit.log(gw.gatewayId, gw.companyId, "operation-submit", deviceId, "denied", "gateway-stale")
            return sendJson(ex, 503, errJson("gateway-stale"))
        }
        val paramsObj = JsonMini.asObject(body["params"])
        val paramsJson = normalizedOperationParams(operation, paramsObj)
            ?: return sendJson(ex, 400, errJson("bad params"))
        val clientRequestId = JsonMini.str(body, "requestId") ?: JsonMini.str(body, "clientRequestId")
        if (clientRequestId != null && !Regex("^[A-Za-z0-9._-]{1,128}$").matches(clientRequestId)) {
            return sendJson(ex, 400, errJson("bad requestId"))
        }
        val requestId = clientRequestId ?: java.util.UUID.randomUUID().toString()
        val requestedTimeout = if (body.containsKey("timeoutMs")) JsonMini.long(body, "timeoutMs") else null
        if (requestedTimeout != null && requestedTimeout !in 100L..120_000L) return sendJson(ex, 400, errJson("bad timeoutMs"))
        val effectiveTimeoutMs = minOf(requestedTimeout ?: gw.opTimeoutMs, gw.opTimeoutMs).coerceIn(100L, 60_000L)
        val frame = JsonMini.objJson(
            "op" to JsonMini.strField("operation-request"),
            "requestId" to JsonMini.strField(requestId),
            "nonce" to JsonMini.strField(java.util.UUID.randomUUID().toString()),
            "gatewayId" to JsonMini.strField(gw.gatewayId),
            "companyId" to JsonMini.strField(gw.companyId),
            "siteId" to JsonMini.strField(effectiveSite),
            "deviceId" to JsonMini.strField(deviceId),
            "operation" to JsonMini.strField(operation),
            "params" to paramsJson,
            "issuedAtMs" to now.toString(),
            "expiresAtMs" to (now + effectiveTimeoutMs).toString(),
            "origin" to JsonMini.strField("app"),
            "protocolVersion" to "1"
        )
        val submitted = when (val outcome = gatewayLinks.submitOperation(gw, frame, requestId, operation)) {
            is OperationSubmitOutcome.Accepted -> outcome.pending
            OperationSubmitOutcome.NoLink -> return sendJson(ex, 503, errJson("gateway-offline"))
            OperationSubmitOutcome.Duplicate -> return sendJson(ex, 409, errJson("duplicate-request"))
            OperationSubmitOutcome.LimitExceeded -> return sendJson(ex, 429, errJson("operation-limit"))
        }
        val result = try {
            submitted.future.get(effectiveTimeoutMs + 1_500L, TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            gatewayLinks.cancelOperation(gw.gatewayId, requestId)
            audit.log(gw.gatewayId, gw.companyId, "operation-complete", requestId.take(64), "error", "timeout")
            return sendJson(ex, 504, JsonMini.objJson(
                "error" to JsonMini.strField("timeout"),
                "requestId" to JsonMini.strField(requestId),
                "operation" to JsonMini.strField(operation)
            ))
        } catch (e: InterruptedException) {
            gatewayLinks.cancelOperation(gw.gatewayId, requestId)
            Thread.currentThread().interrupt()
            return sendJson(ex, 503, errJson("interrupted"))
        }
        val resultWire = result["result"] as? String ?: "failed"
        val reading = (result["reading"] as? Map<*, *>)?.entries?.joinToString(",", "{", "}") {
            "${JsonMini.strField(it.key.toString())}:${JsonMini.strField(it.value.toString())}"
        } ?: "{}"
        audit.log(gw.gatewayId, gw.companyId, "operation-complete", requestId.take(64), "ok", resultWire.take(32))
        when {
            resultWire == "ok" -> {
                val respOp = result["operation"] as? String
                if (respOp != null && respOp != operation) {
                    return sendJson(ex, 502, errJson("protocol-error"))
                }
                sendJson(ex, 200, JsonMini.objJson(
                    "requestId" to JsonMini.strField(requestId),
                    "operation" to JsonMini.strField(operation),
                    "result" to JsonMini.strField("ok"),
                    "durationMs" to ((result["durationMs"] as? Number)?.toLong() ?: 0L).toString(),
                    "reading" to reading
                ))
            }
            resultWire.startsWith("denied") -> sendJson(ex, 403, JsonMini.objJson(
                "error" to JsonMini.strField("denied"),
                "reason" to JsonMini.strField((result["reason"] as? String) ?: resultWire.removePrefix("denied:")),
                "requestId" to JsonMini.strField(requestId)
            ))
            resultWire == "handler-unavailable" -> sendJson(ex, 503, JsonMini.objJson(
                "error" to JsonMini.strField("handler-unavailable"),
                "requestId" to JsonMini.strField(requestId)
            ))
            resultWire == "timeout" -> sendJson(ex, 504, JsonMini.objJson(
                "error" to JsonMini.strField("timeout"),
                "requestId" to JsonMini.strField(requestId)
            ))
            else -> sendJson(ex, 502, JsonMini.objJson(
                "error" to JsonMini.strField("failed"),
                "detail" to JsonMini.strField((result["detail"] as? String) ?: "failed"),
                "requestId" to JsonMini.strField(requestId)
            ))
        }
    }

    /** 7C.2-E.1-A: application-requested cancellation of one in-flight operation. */
    private fun pipeOperationCancel(ex: HttpExchange, gw: GatewayRecord, body: Map<String, Any?>) {
        JsonMini.str(body, "gatewayId")?.let {
            if (it != gw.gatewayId) return sendJson(ex, 403, errJson("gateway-mismatch"))
        }
        val requestId = JsonMini.str(body, "requestId") ?: return sendJson(ex, 400, errJson("requestId required"))
        if (gatewayLinks.cancelOperation(gw.gatewayId, requestId)) {
            sendJson(ex, 200, JsonMini.objJson("cancelled" to "true", "requestId" to JsonMini.strField(requestId)))
        } else {
            sendJson(ex, 404, errJson("unknown-request"))
        }
    }

    /** Rebuild forwarded params field-by-field (allowlist) with coarse shape
     *  validation mirroring the gateway contract. null = bad params. Unknown
     *  fields are DROPPED, never forwarded. */
    private fun normalizedOperationParams(operation: String, params: Map<String, Any?>): String? {
        fun strField(key: String): String? = (params[key] as? String)
        fun pathOk(p: String): Boolean =
            p.length in 1..256 && p.startsWith("/") && !p.startsWith("//") && !p.contains("..") &&
                p.none { it.code <= 0x20 || it.code == 0x7F }
        fun queryOk(q: String?): Boolean =
            q == null || (q.length <= 256 && q.none { it == '\n' || it == '\r' || it == '#' || it.code == 0x7F })
        return when (operation) {
            GatewayOperationTypes.ROUTEROS_READ -> {
                val path = strField("path") ?: return null
                if (!pathOk(path) || !queryOk(strField("query"))) return null
                JsonMini.objJson("path" to JsonMini.strField(path), "query" to JsonMini.strField(strField("query") ?: ""))
            }
            GatewayOperationTypes.ROUTEROS_REST_READ -> {
                val path = strField("path") ?: return null
                if (!pathOk(path) || !path.startsWith("/rest/") || path == "/rest/" || path.contains('%') || path.contains('\\') || path.contains('?') || path.contains('#') || !queryOk(strField("query"))) return null
                JsonMini.objJson("path" to JsonMini.strField(path), "query" to JsonMini.strField(strField("query") ?: ""))
            }
            GatewayOperationTypes.SNMP_GET -> {
                val oid = strField("oid") ?: return null
                if (oid.length > 128 || !Regex("""^(\.\d+)+$""").matches(oid)) return null
                JsonMini.objJson("oid" to JsonMini.strField(oid))
            }
            GatewayOperationTypes.SNMP_WALK -> {
                val root = strField("rootOid") ?: return null
                if (root.length > 128 || !Regex("""^(\.\d+)+$""").matches(root)) return null
                val maxEntries = JsonMini.int(params, "maxEntries", 100)
                if (maxEntries !in 1..1000) return null
                JsonMini.objJson("rootOid" to JsonMini.strField(root), "maxEntries" to maxEntries.toString())
            }
            GatewayOperationTypes.SSH_READ -> {
                val key = strField("readingKey") ?: return null
                if (!Regex("^[a-z0-9][a-z0-9_-]{1,63}$").matches(key)) return null
                JsonMini.objJson("readingKey" to JsonMini.strField(key))
            }
            GatewayOperationTypes.CPE_TELEMETRY_READ -> {
                val section = strField("section") ?: "all"
                if (!Regex("^[a-z0-9][a-z0-9_-]{1,63}$").matches(section)) return null
                JsonMini.objJson("section" to JsonMini.strField(section))
            }
            GatewayOperationTypes.ONT_OPTICAL_READ -> "{}"
            else -> null
        }
    }

    private fun pipeOpen(ex: HttpExchange, gw: GatewayRecord, body: Map<String, Any?>) {
        val host = JsonMini.str(body, "host")?.trim()?.takeIf { it.isNotBlank() }
            ?: return sendJson(ex, 400, errJson("host required"))
        val port = JsonMini.int(body, "port")
        if (port !in 1..65535) return sendJson(ex, 400, errJson("bad port"))
        if (!store.isAuthorized(gw, host, port, DeviceProto.TCP)) {
            audit.log(gw.gatewayId, gw.companyId, "open", "$host:$port", "denied", "not-allowlisted")
            return sendJson(ex, 403, errJson("device not authorized"))
        }
        if (registry.countFor(gw.gatewayId) >= config.maxChannelsPerGateway) {
            audit.log(gw.gatewayId, gw.companyId, "open", "$host:$port", "error", "channel-limit")
            return sendJson(ex, 429, errJson("channel limit"))
        }
        val socket = try {
            ChannelRegistry.connect(host, port, config.tcpConnectTimeoutMs, useTls = false)
        } catch (e: Exception) {
            audit.log(gw.gatewayId, gw.companyId, "open", "$host:$port", "error", "connect-failed")
            return sendJson(ex, 502, errJson("connect failed"))
        }
        val ch = registry.create(gw, host, port, socket)
        if (ch == null) {
            try { socket.close() } catch (_: Exception) { }
            return sendJson(ex, 429, errJson("channel limit"))
        }
        audit.log(gw.gatewayId, gw.companyId, "open", "$host:$port", "ok")
        sendJson(ex, 200, JsonMini.objJson(
            "channel" to JsonMini.strField(ch.channelId),
            "op" to JsonMini.strField("opened")
        ))
    }

    private fun pipeWrite(ex: HttpExchange, gw: GatewayRecord, body: Map<String, Any?>) {
        val chId = JsonMini.str(body, "channel") ?: return sendJson(ex, 400, errJson("channel required"))
        val ch = registry.get(chId, gw.gatewayId) ?: return sendJson(ex, 404, errJson("unknown channel"))
        val data = decodeB64(JsonMini.str(body, "data") ?: return sendJson(ex, 400, errJson("data required")))
            ?: return sendJson(ex, 400, errJson("bad base64"))
        if (data.size > config.maxMessageBytes) return sendJson(ex, 413, errJson("message too large"))
        try {
            ch.write(data)
            audit.log(gw.gatewayId, gw.companyId, "write", "${ch.targetHost}:${ch.targetPort}", "ok", "bytes=${data.size}")
            sendJson(ex, 200, "{\"ok\":true}")
        } catch (e: Exception) {
            audit.log(gw.gatewayId, gw.companyId, "write", "${ch.targetHost}:${ch.targetPort}", "error", "write-failed")
            sendJson(ex, 502, errJson("write failed"))
        }
    }

    private fun pipeRead(ex: HttpExchange, gw: GatewayRecord, body: Map<String, Any?>) {
        val chId = JsonMini.str(body, "channel") ?: return sendJson(ex, 400, errJson("channel required"))
        val ch = registry.get(chId, gw.gatewayId) ?: return sendJson(ex, 404, errJson("unknown channel"))
        val max = JsonMini.int(body, "max", 65536).coerceIn(0, 65_536)
        val data = ch.read(max)
        sendJson(ex, 200, JsonMini.objJson(
            "data" to JsonMini.strField(Base64.getEncoder().encodeToString(data)),
            "eof" to ch.eof.toString()
        ))
    }

    private fun pipeUdp(ex: HttpExchange, gw: GatewayRecord, body: Map<String, Any?>) {
        val host = JsonMini.str(body, "host")?.trim()?.takeIf { it.isNotBlank() }
            ?: return sendJson(ex, 400, errJson("host required"))
        val port = JsonMini.int(body, "port")
        if (port !in 1..65535) return sendJson(ex, 400, errJson("bad port"))
        if (!store.isAuthorized(gw, host, port, DeviceProto.UDP)) {
            audit.log(gw.gatewayId, gw.companyId, "udp", "$host:$port", "denied", "not-allowlisted")
            return sendJson(ex, 403, errJson("device not authorized"))
        }
        val payload = decodeB64(JsonMini.str(body, "data") ?: return sendJson(ex, 400, errJson("data required")))
            ?: return sendJson(ex, 400, errJson("bad base64"))
        if (payload.size > config.maxMessageBytes) return sendJson(ex, 413, errJson("message too large"))
        val timeoutMs = JsonMini.int(body, "timeoutMs", config.udpTimeoutMs).coerceIn(100, 10_000)
        try {
            val reply = udpExchange(host, port, payload, timeoutMs)
            audit.log(gw.gatewayId, gw.companyId, "udp", "$host:$port", "ok", "bytes=${reply.size}")
            sendJson(ex, 200, JsonMini.objJson("data" to JsonMini.strField(Base64.getEncoder().encodeToString(reply))))
        } catch (e: SocketTimeoutException) {
            audit.log(gw.gatewayId, gw.companyId, "udp", "$host:$port", "ok", "timeout-empty")
            sendJson(ex, 200, JsonMini.objJson("data" to JsonMini.strField("")))
        } catch (e: Exception) {
            audit.log(gw.gatewayId, gw.companyId, "udp", "$host:$port", "error", "io-failed")
            sendJson(ex, 502, errJson("udp failed"))
        }
    }

    private fun pipeHttp(ex: HttpExchange, gw: GatewayRecord, body: Map<String, Any?>) {
        val host = JsonMini.str(body, "host")?.trim()?.takeIf { it.isNotBlank() }
            ?: return sendJson(ex, 400, errJson("host required"))
        val port = JsonMini.int(body, "port")
        if (port !in 1..65535) return sendJson(ex, 400, errJson("bad port"))
        if (!store.isAuthorized(gw, host, port, DeviceProto.HTTP)) {
            audit.log(gw.gatewayId, gw.companyId, "http", "$host:$port", "denied", "not-allowlisted")
            return sendJson(ex, 403, errJson("device not authorized"))
        }
        val path = JsonMini.str(body, "path") ?: "/"
        if (!isSafePath(path)) return sendJson(ex, 400, errJson("unsafe path"))
        val useHttps = JsonMini.bool(body, "https")
        val headers = body["headers"]?.let { JsonMini.asObject(it) } ?: emptyMap()
        val auth = JsonMini.str(body, "auth")
        try {
            val (status, respBody) = httpGetOnce(host, port, path, useHttps, headers, auth)
            audit.log(gw.gatewayId, gw.companyId, "http", "$host:$port", "ok", "status=$status")
            sendJson(ex, 200, JsonMini.objJson(
                "status" to status.toString(),
                "body" to JsonMini.strField(Base64.getEncoder().encodeToString(respBody))
            ))
        } catch (e: Exception) {
            audit.log(gw.gatewayId, gw.companyId, "http", "$host:$port", "error", "io-failed")
            sendJson(ex, 502, errJson("http failed"))
        }
    }

    // ------------------------------------------------------------- WS upgrade

    private fun handleWsSocket(s: java.net.Socket) {
        try {
            WsSession.serveSocket(s, config, store, registry, audit, gatewayLinks) { bearer ->
                val gw = store.authenticate(bearer)
                if (gw != null) store.touch(gw)
                gw
            }
        } catch (_: Exception) {
            try { s.close() } catch (_: Exception) { }
        }
    }

    // ------------------------------------------------------------------ helpers

    internal fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ByteArray =
        udpExchangeOnce(host, port, payload, timeoutMs)

    /** One read-only GET against an allowlisted device. Method is forced to GET. */
    internal fun httpGetOnce(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, Any?>, auth: String?
    ): Pair<Int, ByteArray> {
        val socket = if (useHttps) {
            val factory: SSLSocketFactory = if (config.insecureLabTlsToDevices) {
                SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(object : X509TrustManager {
                        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) { }
                        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) { }
                        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
                    }), java.security.SecureRandom())
                }.socketFactory
            } else SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
            val s = factory.createSocket() as javax.net.ssl.SSLSocket
            if (!config.insecureLabTlsToDevices) {
                // Verified mode (7C.2-D.4-B.2): HTTPS endpoint identification + SNI.
                // The trust-all lab mode above is loopback-only (enforced in Main)
                // and deliberately skips endpoint identification.
                val params = s.sslParameters
                params.endpointIdentificationAlgorithm = "HTTPS"
                val trimmed = host.trim()
                if (!trimmed.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) && !trimmed.contains(':')) {
                    params.serverNames = listOf(javax.net.ssl.SNIHostName(trimmed))
                }
                s.sslParameters = params
            }
            s.connect(java.net.InetSocketAddress(InetAddress.getByName(host.trim()), port), config.tcpConnectTimeoutMs)
            s.startHandshake()
            s
        } else {
            val s = java.net.Socket()
            s.connect(java.net.InetSocketAddress(InetAddress.getByName(host.trim()), port), config.tcpConnectTimeoutMs)
            s
        }
        socket.soTimeout = 8_000
        socket.use { s ->
            val req = StringBuilder()
            req.append("GET ").append(path).append(" HTTP/1.1\r\n")
            req.append("Host: ").append(host).append(':').append(port).append("\r\n")
            req.append("Connection: close\r\n")
            val skip = setOf("host", "connection", "content-length", "authorization", "transfer-encoding")
            for ((k, v) in headers) {
                if (k.lowercase() in skip) continue
                val value = v?.toString() ?: continue
                if (k.contains('\r') || k.contains('\n') || value.contains('\r') || value.contains('\n')) continue
                req.append(k).append(": ").append(value).append("\r\n")
            }
            if (!auth.isNullOrBlank()) {
                val header = if (auth.startsWith("Basic ", ignoreCase = true)) auth
                else "Basic " + Base64.getEncoder().encodeToString(auth.toByteArray(Charsets.UTF_8))
                req.append("Authorization: ").append(header).append("\r\n")
            }
            req.append("\r\n")
            s.getOutputStream().apply { write(req.toString().toByteArray(Charsets.ISO_8859_1)); flush() }
            val raw = readCapped(s.getInputStream(), config.maxHttpResponseBytes + 65_536)
            return parseHttpResponse(raw, config.maxHttpResponseBytes)
        }
    }

    private fun readCapped(input: java.io.InputStream, cap: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    internal fun parseHttpResponse(raw: ByteArray, maxBody: Int): Pair<Int, ByteArray> {
        val headerEnd = indexOfHeaderEnd(raw)
        if (headerEnd < 0) throw java.io.IOException("malformed http response")
        val headerText = String(raw, 0, headerEnd, Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        val parts = lines[0].split(" ")
        val status = parts.getOrNull(1)?.toIntOrNull() ?: throw java.io.IOException("bad status line")
        if (status in 100..199 && status != 101) {
            val rest = raw.copyOfRange(headerEnd + 4, raw.size)
            if (rest.isNotEmpty()) return parseHttpResponse(rest, maxBody)
            throw java.io.IOException("no final http response")
        }
        var body = raw.copyOfRange(headerEnd + 4, raw.size)
        val chunked = lines.any { it.lowercase().startsWith("transfer-encoding:") && it.contains("chunked", ignoreCase = true) }
        if (chunked) body = dechunk(body)
        if (body.size > maxBody) body = body.copyOf(maxBody)
        return status to body
    }

    private fun indexOfHeaderEnd(raw: ByteArray): Int {
        for (i in 0 until raw.size - 3) {
            if (raw[i] == '\r'.code.toByte() && raw[i + 1] == '\n'.code.toByte() &&
                raw[i + 2] == '\r'.code.toByte() && raw[i + 3] == '\n'.code.toByte()) return i
        }
        return -1
    }

    private fun dechunk(body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var pos = 0
        val text = String(body, Charsets.ISO_8859_1)
        while (pos < text.length) {
            val eol = text.indexOf("\r\n", pos)
            if (eol < 0) break
            val size = text.substring(pos, eol).trim().toIntOrNull(16) ?: break
            if (size == 0) break
            val start = eol + 2
            if (start + size > text.length) { out.write(text.substring(start).toByteArray(Charsets.ISO_8859_1)); break }
            out.write(text.substring(start, start + size).toByteArray(Charsets.ISO_8859_1))
            pos = start + size + 2
        }
        return if (out.size() > 0) out.toByteArray() else body
    }

    internal fun isSafePath(path: String): Boolean {
        if (!path.startsWith("/") || path.startsWith("//")) return false
        return path.none { it.code <= 0x20 || it.code == 0x7F }
    }

    internal fun decodeB64(s: String): ByteArray? =
        try { Base64.getDecoder().decode(s) } catch (_: Exception) { null }

    private fun parseDevice(obj: Map<String, Any?>): AuthorizedDevice? {
        val host = JsonMini.str(obj, "host")?.takeIf { it.isNotBlank() } ?: return null
        val port = JsonMini.int(obj, "port")
        if (port !in 1..65535) return null
        val proto = when ((JsonMini.str(obj, "proto") ?: JsonMini.str(obj, "protocol") ?: "tcp").lowercase()) {
            "tcp" -> DeviceProto.TCP
            "udp" -> DeviceProto.UDP
            "http" -> DeviceProto.HTTP
            else -> return null
        }
        val deviceId = JsonMini.str(obj, "deviceId") ?: ""
        val siteId = JsonMini.str(obj, "siteId") ?: ""
        val opsRaw = obj["ops"]
        val ops = if (opsRaw == null) emptySet()
        else (opsRaw as? List<*>)?.mapNotNull { (it as? String)?.lowercase() }?.toSet()
            ?: return null
        if (ops.any { !GatewayOperationTypes.isKnown(it) }) return null
        if (deviceId.length > 128 || siteId.length > 128) return null
        return AuthorizedDevice(host, port, proto, deviceId, siteId, ops)
    }

    /** Parse an ops allowlist; null = malformed, empty set = caller default (all). */
    private fun parseOps(v: Any?): Set<String>? {
        if (v == null) return null
        val arr = v as? List<*> ?: return null
        val out = arr.mapNotNull { (it as? String)?.trim()?.lowercase()?.takeIf { s -> GatewayOperationTypes.isKnown(s) } }.toSet()
        if (out.size != arr.size) return null // unknown operation names rejected, never silently dropped
        return out
    }

    private fun parseDevices(v: Any?): List<AuthorizedDevice>? {
        if (v == null) return emptyList()
        val arr = v as? List<*> ?: return null
        if (arr.size > 64) return null
        val out = ArrayList<AuthorizedDevice>()
        for (item in arr) {
            @Suppress("UNCHECKED_CAST")
            val dev = parseDevice(item as? Map<String, Any?> ?: return null) ?: return null
            out.add(dev)
        }
        return out
    }

    private fun bearer(ex: HttpExchange): String? {
        val h = ex.requestHeaders.getFirst("Authorization") ?: return null
        return h.removePrefix("Bearer ").trim().takeIf { it.isNotBlank() }
    }

    private fun isAdmin(ex: HttpExchange): Boolean {
        val given = bearer(ex) ?: return false
        return MessageDigest.isEqual(
            given.toByteArray(Charsets.UTF_8),
            config.adminToken.toByteArray(Charsets.UTF_8)
        )
    }

    internal fun readJson(ex: HttpExchange): Map<String, Any?>? {
        val bytes = readCapped(ex.requestBody, 512 * 1024)
        return try {
            val parsed = JsonMini.parse(String(bytes, Charsets.UTF_8))
            JsonMini.asObject(parsed)
        } catch (_: Exception) { null }
    }

    internal fun sendJson(ex: HttpExchange, code: Int, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val h: Headers = ex.responseHeaders
        h.set("Content-Type", "application/json")
        h.set("Cache-Control", "no-store")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    internal fun errJson(msg: String): String =
        JsonMini.objJson("error" to JsonMini.strField(msg))

    private fun tlsContext(p12Path: String, password: String?): SSLContext {
        val ks = KeyStore.getInstance("PKCS12")
        FileInputStream(p12Path).use { ks.load(it, (password ?: "").toCharArray()) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, (password ?: "").toCharArray())
        return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
    }

}

/** One stateless UDP request/response against an allowlisted device. */
fun udpExchangeOnce(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ByteArray {
    DatagramSocket().use { s ->
        s.soTimeout = timeoutMs.coerceAtLeast(100)
        val addr = InetAddress.getByName(host.trim())
        s.send(DatagramPacket(payload, payload.size, addr, port))
        val buf = ByteArray(65535)
        val resp = DatagramPacket(buf, buf.size)
        s.receive(resp)
        return resp.data.copyOf(resp.length)
    }
}
