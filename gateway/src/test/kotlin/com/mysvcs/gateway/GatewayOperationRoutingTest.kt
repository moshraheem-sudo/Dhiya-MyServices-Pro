package com.mysvcs.gateway

import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Phase 7C.2-E.1-A — end-to-end typed operation routing:
 * synthetic application client -> RelayBroker (/pipe/operation) ->
 * independent GatewayRuntime -> real RouterOS binary handler against a
 * loopback device fixture. Denials, offline/stale/revoked gateways,
 * timeout + app cancellation, duplicate correlation ids, and broker-side
 * response-field filtering are all exercised over the wire.
 */
class GatewayOperationRoutingTest {

    private val envs = mutableListOf<Env>()

    @After fun cleanup() { envs.forEach { runCatching { it.close() } }; envs.clear() }

    /** Minimal RouterOS binary fixture device. */
    private inner class RosDevice : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val logins = AtomicInteger(0)
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                Thread({
                    try {
                        client.soTimeout = 5_000
                        val input = client.getInputStream()
                        val output = client.getOutputStream()
                        while (true) {
                            val sentence = RouterOsWire.readSentence(input) ?: break
                            if (sentence.type == "/login") {
                                logins.incrementAndGet()
                                output.write(RouterOsWire.encodeSentence(listOf("!done")))
                                output.flush()
                            } else {
                                output.write(RouterOsWire.encodeSentence(listOf("!re", "=version=7.15.3", "=board-name=RB5009")))
                                output.write(RouterOsWire.encodeSentence(listOf("!done")))
                                output.flush()
                                break
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        runCatching { client.close() }
                    }
                }).apply { isDaemon = true }.start()
            }
        }, "fixture-ros-device").apply { isDaemon = true; start() }

        override fun close() { running = false; runCatching { socket.close() } }
    }

    private inner class Env(
        brokerStaleAfterMs: Long = 90_000,
        opTimeoutMs: Long = 5_000,
        heartbeatMs: Long = 200,
        connectGateway: Boolean = true
    ) : AutoCloseable {
        val device = RosDevice()
        val broker = RelayBroker(
            BrokerConfig(bindHost = "127.0.0.1", port = 0, adminToken = "test-admin-token", staleAfterMs = brokerStaleAfterMs, auditSink = {})
        )
        val http = HttpClient.newHttpClient()
        val handlerCalls = AtomicInteger(0)
        @Volatile var snmpSlow = false
        val snmpInterrupted = AtomicBoolean(false)
        val slowStarted = AtomicBoolean(false)

        lateinit var gatewayId: String
        lateinit var token: String
        var runtime: GatewayRuntime? = null
        val runtimeRef = AtomicReference<GatewayRuntime?>(null)
        val port: Int

        init {
            port = broker.start()
            val (code, body) = adminPost(
                "/admin/enroll",
                """{"companyId":"lab-co","siteId":"site-a","label":"routing-gw",""" +
                    """"allowedOps":["routeros_read","snmp_get","cpe_telemetry_read"],""" +
                    """"policyTtlMs":3600000,"maxConcurrentOps":4,"opTimeoutMs":$opTimeoutMs,""" +
                    """"devices":[{"host":"127.0.0.1","port":${device.port},"proto":"tcp","deviceId":"dev-router","siteId":"site-a","ops":["routeros_read","snmp_get","cpe_telemetry_read"]}]}"""
            )
            assertEquals(201, code)
            val enrolled = GatewayJson.asObject(GatewayJson.parse(body))!!
            gatewayId = GatewayJson.str(enrolled, "gatewayId")!!
            token = GatewayJson.str(enrolled, "token")!!
            if (connectGateway) {
                val resolver = DeviceEndpointResolver { id -> runtimeRef.get()?.policySnapshot()?.device(id) }
                val handlers = mapOf<OperationType, OperationHandler>(
                    OperationType.ROUTEROS_READ to RouterOsReadHandler(
                        resolver = resolver,
                        username = "fixture-admin",
                        passwordProvider = { _ -> "fixture-pass".toCharArray() },
                        ioTimeoutMs = 3_000
                    ),
                    OperationType.SNMP_GET to OperationHandler { req ->
                        handlerCalls.incrementAndGet()
                        if (snmpSlow) {
                            slowStarted.set(true)
                            try {
                                Thread.sleep(30_000)
                            } catch (e: InterruptedException) {
                                snmpInterrupted.set(true)
                                throw e
                            }
                        }
                        mapOf(
                            "oid" to ".1.3.6.1.2.1.1.5.0",
                            "value" to "gw-1",
                            "password" to "LEAK-MUST-BE-FILTERED",
                            "auth_token" to "LEAK2",
                            "bad key!" to "LEAK3"
                        )
                    }
                    // cpe_telemetry_read intentionally has NO handler (handler-unavailable probe).
                )
                val rt = GatewayRuntime(
                    GatewayRuntime.GatewayRuntimeConfig(
                        brokerWsUrl = "ws://127.0.0.1:${broker.actualWsPort}/ws",
                        token = token, gatewayId = gatewayId, expectedCompanyId = "lab-co",
                        label = "routing-gw", heartbeatIntervalMs = heartbeatMs, staleAfterMs = 5_000,
                        reconnectBaseMs = 50, reconnectCapMs = 200, maxReconnectAttempts = 0,
                        connectTimeoutMs = 3_000, operationHandlers = handlers
                    )
                )
                runtime = rt
                runtimeRef.set(rt)
                rt.start()
                assertTrue("gateway usable", rt.awaitUsable(8_000))
            }
        }

        fun adminPost(path: String, json: String): Pair<Int, String> {
            val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header("Authorization", "Bearer test-admin-token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofSeconds(15))
                .build()
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            return resp.statusCode() to resp.body()
        }

        fun appPost(path: String, json: String, bearer: String = token): Pair<Int, String> {
            val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header("Authorization", "Bearer $bearer")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofSeconds(20))
                .build()
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            return resp.statusCode() to resp.body()
        }

        fun operationJson(
            op: String = "routeros_read",
            params: String = """{"path":"/system/resource"}""",
            requestId: String? = null,
            timeoutMs: Long? = null,
            companyId: String? = null,
            gatewayId: String? = null,
            siteId: String? = null
        ): String {
            val parts = mutableListOf<String>()
            if (requestId != null) parts.add("\"requestId\":\"$requestId\"")
            parts.add("\"deviceId\":\"dev-router\"")
            if (companyId != null) parts.add("\"companyId\":\"$companyId\"")
            if (gatewayId != null) parts.add("\"gatewayId\":\"$gatewayId\"")
            if (siteId != null) parts.add("\"siteId\":\"$siteId\"")
            if (timeoutMs != null) parts.add("\"timeoutMs\":$timeoutMs")
            parts.add("\"operation\":\"$op\"")
            parts.add("\"params\":$params")
            return parts.joinToString(",", "{", "}")
        }

        override fun close() {
            runtime?.stop()
            broker.stop()
            device.close()
        }
    }

    private fun env(
        brokerStaleAfterMs: Long = 90_000,
        opTimeoutMs: Long = 5_000,
        heartbeatMs: Long = 200,
        connectGateway: Boolean = true
    ): Env {
        val e = Env(
            brokerStaleAfterMs = brokerStaleAfterMs,
            opTimeoutMs = opTimeoutMs,
            heartbeatMs = heartbeatMs,
            connectGateway = connectGateway
        )
        envs.add(e)
        return e
    }

    private fun awaitFlag(flag: AtomicBoolean, timeoutMs: Long = 5_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (flag.get()) return true
            Thread.sleep(25)
        }
        return flag.get()
    }

    // ------------------------------------------------------------------ tests

    @Test
    fun endToEndRouterOsReadViaBroker() {
        val e = env()
        val (code, body) = e.appPost("/pipe/operation", e.operationJson(requestId = "req-e2e-1"))
        assertEquals("body=$body", 200, code)
        val resp = GatewayJson.asObject(GatewayJson.parse(body))!!
        assertEquals("ok", GatewayJson.str(resp, "result"))
        assertEquals("req-e2e-1", GatewayJson.str(resp, "requestId"))
        val reading = GatewayJson.asObject(resp["reading"])!!
        assertEquals("7.15.3", GatewayJson.str(reading, "version"))
        assertEquals("RB5009", GatewayJson.str(reading, "board-name"))
        assertEquals(1, e.device.logins.get())
    }

    @Test
    fun denialsHappenBeforeGatewayDispatch() {
        val e = env()
        val (c1, b1) = e.appPost("/pipe/operation", e.operationJson().replace("dev-router", "dev-unknown"))
        assertEquals("b1=$b1", 403, c1); assertTrue(b1.contains("device-not-authorized"))
        val (c2, b2) = e.appPost("/pipe/operation", e.operationJson(op = "ssh_read", params = """{"readingKey":"uptime"}"""))
        assertEquals("b2=$b2", 403, c2); assertTrue(b2.contains("operation-not-allowed"))
        val (c3, b3) = e.appPost("/pipe/operation", e.operationJson(companyId = "other-co"))
        assertEquals("b3=$b3", 403, c3); assertTrue(b3.contains("company-mismatch"))
        val (c4, b4) = e.appPost("/pipe/operation", e.operationJson(gatewayId = "other-gw"))
        assertEquals("b4=$b4", 403, c4); assertTrue(b4.contains("gateway-mismatch"))
        val (c5, b5) = e.appPost("/pipe/operation", e.operationJson(op = "snmp_get", params = """{"oid":"not-an-oid"}"""))
        assertEquals("b5=$b5", 400, c5); assertTrue(b5.contains("bad params"))
        val (c6, b6) = e.appPost("/pipe/operation", e.operationJson(op = "firewall_set", params = "{}"))
        assertEquals("b6=$b6", 400, c6); assertTrue(b6.contains("unknown-operation"))
        assertEquals("handler never invoked on broker denials", 0, e.device.logins.get())
        assertEquals(0, e.handlerCalls.get())
    }

    @Test
    fun responseFieldsFilteredAtBrokerIngress() {
        val e = env()
        val (code, body) = e.appPost(
            "/pipe/operation",
            e.operationJson(op = "snmp_get", params = """{"oid":".1.3.6.1.2.1.1.5.0"}""")
        )
        assertEquals("body=$body", 200, code)
        assertTrue(body.contains("\"value\":\"gw-1\""))
        assertTrue("secret-ish fields must be filtered: $body", !body.contains("LEAK"))
        assertTrue("malformed keys must be filtered: $body", !body.contains("bad key"))
    }

    @Test
    fun handlerUnavailableSurfaced() {
        val e = env()
        val (code, body) = e.appPost(
            "/pipe/operation",
            e.operationJson(op = "cpe_telemetry_read", params = """{"section":"all"}""")
        )
        assertEquals(503, code)
        assertTrue(body.contains("handler-unavailable"))
    }

    @Test
    fun offlineGatewayRejected() {
        val e = env(connectGateway = false)
        val (code, body) = e.appPost("/pipe/operation", e.operationJson())
        assertEquals(503, code)
        assertTrue(body.contains("gateway-offline"))
    }

    @Test
    fun staleGatewayRejected() {
        val e = env(brokerStaleAfterMs = 1_200, heartbeatMs = 60_000)
        // Gateway connected (broker recorded an initial heartbeat) but will not
        // heartbeat again within the broker stale window.
        Thread.sleep(1_800)
        val (code, body) = e.appPost("/pipe/operation", e.operationJson())
        assertEquals("body=$body", 503, code)
        assertTrue(body.contains("gateway-stale"))
    }

    @Test
    fun brokerTimeoutCancelsGatewayHandler() {
        val e = env()
        e.snmpSlow = true
        val started = System.currentTimeMillis()
        val (code, body) = e.appPost(
            "/pipe/operation",
            e.operationJson(op = "snmp_get", params = """{"oid":".1.3.6.1.2.1.1.5.0"}""", timeoutMs = 300)
        )
        val elapsed = System.currentTimeMillis() - started
        assertEquals("body=$body", 504, code)
        assertTrue(body.contains("\"timeout\""))
        assertTrue("elapsed=${elapsed}ms must be bounded", elapsed < 5_000)
        assertTrue("gateway handler must be interrupted by cancel", awaitFlag(e.snmpInterrupted, 5_000))
    }

    @Test
    fun applicationCancelInterruptsInFlightOperation() {
        val e = env(opTimeoutMs = 8_000)
        e.snmpSlow = true
        val future = CompletableFuture<Pair<Int, String>>()
        Thread({
            try {
                future.complete(
                    e.appPost(
                        "/pipe/operation",
                        e.operationJson(op = "snmp_get", params = """{"oid":".1.3.6.1.2.1.1.5.0"}""", requestId = "req-cancel-1")
                    )
                )
            } catch (err: Exception) {
                future.completeExceptionally(err)
            }
        }).apply { isDaemon = true }.start()
        assertTrue("slow handler started", awaitFlag(e.slowStarted, 5_000))
        val (ccode, cbody) = e.appPost("/pipe/operation-cancel", """{"requestId":"req-cancel-1"}""")
        assertEquals(200, ccode)
        assertTrue("cbody=$cbody", cbody.contains("\"cancelled\":true"))
        val (code, body) = future.get(8, TimeUnit.SECONDS)
        assertEquals("body=$body", 502, code)
        assertTrue("body=$body", body.contains("cancelled"))
        assertTrue("handler interrupted", awaitFlag(e.snmpInterrupted, 5_000))
        // Second cancel for the same id: nothing pending anymore.
        val (c2, _) = e.appPost("/pipe/operation-cancel", """{"requestId":"req-cancel-1"}""")
        assertEquals(404, c2)
    }

    @Test
    fun duplicateRequestIdRejectedWhileInFlight() {
        val e = env(opTimeoutMs = 8_000)
        e.snmpSlow = true
        val future = CompletableFuture<Pair<Int, String>>()
        Thread({
            try {
                future.complete(
                    e.appPost(
                        "/pipe/operation",
                        e.operationJson(op = "snmp_get", params = """{"oid":".1.3.6.1.2.1.1.5.0"}""", requestId = "req-dup-1")
                    )
                )
            } catch (err: Exception) {
                future.completeExceptionally(err)
            }
        }).apply { isDaemon = true }.start()
        assertTrue(awaitFlag(e.slowStarted, 5_000))
        val (code, body) = e.appPost(
            "/pipe/operation",
            e.operationJson(op = "snmp_get", params = """{"oid":".1.3.6.1.2.1.1.5.0"}""", requestId = "req-dup-1")
        )
        assertEquals(409, code)
        assertTrue(body.contains("duplicate-request"))
        e.appPost("/pipe/operation-cancel", """{"requestId":"req-dup-1"}""")
        future.get(8, TimeUnit.SECONDS)
    }

    @Test
    fun revocationFailsPendingAndBlocksNewOperations() {
        val e = env(opTimeoutMs = 8_000)
        e.snmpSlow = true
        val future = CompletableFuture<Pair<Int, String>>()
        Thread({
            try {
                future.complete(
                    e.appPost(
                        "/pipe/operation",
                        e.operationJson(op = "snmp_get", params = """{"oid":".1.3.6.1.2.1.1.5.0"}""", requestId = "req-revoke-1")
                    )
                )
            } catch (err: Exception) {
                future.completeExceptionally(err)
            }
        }).apply { isDaemon = true }.start()
        assertTrue(awaitFlag(e.slowStarted, 5_000))
        val (rcode, _) = e.adminPost("/admin/revoke", """{"gatewayId":"${e.gatewayId}"}""")
        assertEquals(200, rcode)
        val (code, body) = future.get(8, TimeUnit.SECONDS)
        assertEquals("body=$body", 502, code)
        assertTrue(body.contains("gateway-revoked"))
        // The revoked credential no longer authenticates at all.
        val (c2, _) = e.appPost("/pipe/operation", e.operationJson())
        assertEquals(401, c2)
    }
}
