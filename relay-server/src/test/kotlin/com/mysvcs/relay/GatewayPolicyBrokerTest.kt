package com.mysvcs.relay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.time.Duration
import java.util.Collections
import java.util.concurrent.CompletionStage

/**
 * Phase 7C.2-C broker-side checks: versioned company/site/device
 * authorization policy is carried in the gateway config frames, policy
 * updates bump the version and push, unknown operations are rejected at
 * enrollment, and application/gateway role separation is enforced
 * (gateway-role credential cannot drive the application HTTP pipe, and
 * application ops sent on a gateway link are refused).
 * Synthetic enrollment data only; no devices are contacted.
 */
class GatewayPolicyBrokerTest {

    private val http = HttpClient.newHttpClient()
    private lateinit var broker: RelayBroker
    private var base = ""
    private val auditLines = Collections.synchronizedList(mutableListOf<String>())

    @Before
    fun setUp() {
        auditLines.clear()
        broker = RelayBroker(
            BrokerConfig(
                bindHost = "127.0.0.1", port = 0, adminToken = "test-admin-token",
                staleAfterMs = 1_200, auditSink = { auditLines.add(it) }
            )
        )
        val port = broker.start()
        base = "http://127.0.0.1:$port"
    }

    @After
    fun tearDown() {
        runCatching { broker.stop() }
    }

    private class Collector : WebSocket.Listener {
        val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile var closed: Boolean = false
        override fun onOpen(webSocket: WebSocket) { webSocket.request(Long.MAX_VALUE) }
        override fun onText(ws: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            texts.add(data.toString()); ws.request(1); return null
        }
        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String?): CompletionStage<*>? {
            closed = true; return null
        }
    }

    private fun await(timeoutMs: Long = 8_000, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(25)
        }
        return cond()
    }

    private fun post(path: String, json: String, token: String?, role: String? = null): Pair<Int, String> {
        val b = HttpRequest.newBuilder(URI.create(base + path))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(10))
            .POST(HttpRequest.BodyPublishers.ofString(json))
        if (token != null) b.header("Authorization", "Bearer $token")
        if (role != null) b.header("X-Mysvcs-Role", role)
        val resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        return resp.statusCode() to resp.body()
    }

    private fun enrollWithPolicy(): Triple<String, String, Pair<Int, String>> {
        val (code, body) = post(
            "/admin/enroll",
            """{"companyId":"lab-co","siteId":"site-a","label":"field-gw",""" +
                """"allowedOps":["routeros_read","snmp_get"],"policyTtlMs":3600000,""" +
                """"maxConcurrentOps":3,"opTimeoutMs":7000,""" +
                """"devices":[{"host":"127.0.0.1","port":8728,"proto":"tcp","deviceId":"dev-router","siteId":"site-a","ops":["routeros_read"]}]}""",
            "test-admin-token"
        )
        assertEquals(201, code)
        val obj = JsonMini.asObject(JsonMini.parse(body))
        return Triple(JsonMini.str(obj, "gatewayId")!!, JsonMini.str(obj, "token")!!, code to body)
    }

    private fun connectGateway(token: String, collector: Collector): WebSocket =
        http.newWebSocketBuilder()
            .header("Authorization", "Bearer $token")
            .header("X-Mysvcs-Role", "gateway")
            .buildAsync(URI("ws://127.0.0.1:${broker.actualWsPort}/ws"), collector)
            .join()

    private fun configFrames(collector: Collector): List<String> =
        synchronized(collector.texts) { collector.texts.filter { it.contains("\"op\":\"config\"") } }

    @Test
    fun configFrameCarriesVersionedPolicyFields() {
        val (gatewayId, token, _) = enrollWithPolicy()
        val collector = Collector()
        val ws = connectGateway(token, collector)
        try {
            assertTrue(await { configFrames(collector).isNotEmpty() })
            val frame = configFrames(collector).single()
            assertTrue(frame.contains("\"siteId\":\"site-a\""))
            assertTrue(frame.contains("\"policyVersion\":1") || frame.contains("\"policyVersion\":\"1\""))
            assertTrue(frame.contains("\"allowedOps\":[\"routeros_read\",\"snmp_get\"]"))
            assertTrue(frame.contains("\"maxConcurrentOps\":3"))
            assertTrue(frame.contains("\"deviceId\":\"dev-router\""))
            assertTrue(frame.contains("\"ops\":[\"routeros_read\"]"))
            val obj = JsonMini.asObject(JsonMini.parse(frame))
            val policyExp = JsonMini.long(obj, "policyExpiresAtMs")
            assertTrue("policy expiry should be ~1h out", policyExp > System.currentTimeMillis() + 3_000_000L)
            assertEquals(gatewayId, JsonMini.str(obj, "gatewayId"))
        } finally {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "done")
        }
    }

    @Test
    fun adminPolicyUpdateBumpsVersionAndPushesConfig() {
        val (gatewayId, token, _) = enrollWithPolicy()
        val collector = Collector()
        val ws = connectGateway(token, collector)
        try {
            assertTrue(await { configFrames(collector).size == 1 })
            val (code, body) = post(
                "/admin/policy",
                """{"gatewayId":"$gatewayId","siteId":"site-b","policyTtlMs":3600000}""",
                "test-admin-token"
            )
            assertEquals(200, code)
            assertTrue(body.contains("\"policyVersion\":2") || body.contains("\"policyVersion\":\"2\""))
            assertTrue(body.contains("\"pushed\":true"))
            assertTrue(await { configFrames(collector).size >= 2 })
            val latest = configFrames(collector).last()
            assertTrue(latest.contains("\"configVersion\":2"))
            assertTrue(latest.contains("\"siteId\":\"site-b\""))
        } finally {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "done")
        }
    }

    @Test
    fun unknownOperationRejectedAtEnrollAndPolicyUpdate() {
        val (badCode, _) = post(
            "/admin/enroll",
            """{"companyId":"lab-co","allowedOps":["snmp_set"],"devices":[]}""",
            "test-admin-token"
        )
        assertEquals(400, badCode)

        val (gatewayId, _, _) = enrollWithPolicy()
        val (code, _) = post(
            "/admin/policy",
            """{"gatewayId":"$gatewayId","allowedOps":["bogus_op"]}""",
            "test-admin-token"
        )
        assertEquals(400, code)
    }

    @Test
    fun gatewayRoleForbiddenOnApplicationPipe() {
        val (_, token, _) = enrollWithPolicy()
        // Same valid token, gateway role: the app pipe must refuse (403) before any op.
        val (code, _) = post("/pipe/heartbeat", "{}", token, role = "gateway")
        assertEquals(403, code)
        // App role (no header) still authenticates on the pipe.
        val (okCode, _) = post("/pipe/heartbeat", "{}", token)
        assertEquals(200, okCode)
    }

    @Test
    fun gatewaySessionRejectsApplicationOpsAndAcceptsOperationResults() {
        val (_, token, _) = enrollWithPolicy()
        val collector = Collector()
        val ws = connectGateway(token, collector)
        try {
            assertTrue(await { configFrames(collector).isNotEmpty() })
            // Application device op over the gateway link: refused.
            ws.sendText("""{"op":"open","host":"127.0.0.1","port":8728}""", true).join()
            assertTrue(await { synchronized(collector.texts) { collector.texts.any { it.contains("unknown-gateway-op") } } })
            // Operation result report: accepted silently (audited), no error frame.
            val before = synchronized(collector.texts) { collector.texts.count { it.contains("\"error\"") } }
            ws.sendText("""{"op":"operation-result","requestId":"req-123","result":"ok","reading":{"secret":"must-not-be-audited"}}""", true).join()
            assertTrue(await { synchronized(auditLines) { auditLines.any { it.contains("action=gateway-operation") && it.contains("req-123") } } })
            Thread.sleep(150)
            val after = synchronized(collector.texts) { collector.texts.count { it.contains("\"error\"") } }
            assertEquals(before, after)
            val joinedAudit = synchronized(auditLines) { auditLines.joinToString("\n") }
            assertFalse("operation payloads must never reach the audit log", joinedAudit.contains("must-not-be-audited"))
        } finally {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "done")
        }
    }

    @Test
    fun gatewayRoleForbiddenOnRawChannelOpen() {
        val (_, token, _) = enrollWithPolicy()
        // Raw relay channel open with the gateway role must be refused (403)
        // before any channel/device handling — no raw fallback for gateway identity.
        val (code, gwBody) = post("/pipe/open", """{"host":"127.0.0.1","port":9}""", token, role = "gateway")
        assertEquals(403, code)
        assertTrue(gwBody.contains("gateway role forbidden"))
        val (udpCode, udpBody) = post("/pipe/udp", """{"host":"127.0.0.1","port":9,"payload":""}""", token, role = "gateway")
        assertEquals(403, udpCode)
        assertTrue(udpBody.contains("gateway role forbidden"))
        // App role passes the role gate (enrolled device below avoids the
        // separate device-authorization refusal; role body must not appear).
        val (_, appBody) = post("/pipe/open", """{"host":"127.0.0.1","port":8728}""", token)
        assertFalse("app role must not be role-refused: $appBody", appBody.contains("gateway role forbidden"))
    }

    @Test
    fun brokerStopClosesEstablishedClientSockets() {
        val (_, token, _) = enrollWithPolicy()
        val collector = Collector()
        val ws = http.newWebSocketBuilder()
            .header("Authorization", "Bearer $token")
            .buildAsync(URI("ws://127.0.0.1:${broker.actualWsPort}/ws"), collector)
            .join()
        assertTrue(!ws.isOutputClosed)
        Thread.sleep(200)
        broker.stop() // 7C.2-D.4-A: established WS sessions must be closed, not leaked
        assertTrue("client socket observed broker shutdown", await { collector.closed || ws.isOutputClosed || ws.isInputClosed })
    }

    @Test
    fun insecureTlsLoopbackGate() {
        assertTrue(isLoopbackHost("127.0.0.1"))
        assertTrue(isLoopbackHost("localhost"))
        assertTrue(isLoopbackHost("::1"))
        assertFalse(isLoopbackHost("0.0.0.0"))
        assertFalse(isLoopbackHost("192.168.1.5"))
        assertFalse(isLoopbackHost(null))
    }

    @Test
    fun adminStatusExposesPolicyState() {
        val (gatewayId, _, _) = enrollWithPolicy()
        val (code, body) = post("/admin/status", "{}", "test-admin-token") // GET-only endpoint: POST -> 405 expected below
        assertEquals(405, code)
        val req = HttpRequest.newBuilder(URI.create("$base/admin/status"))
            .header("Authorization", "Bearer test-admin-token")
            .GET().timeout(Duration.ofSeconds(10)).build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, resp.statusCode())
        assertTrue(resp.body().contains(gatewayId))
        assertTrue(resp.body().contains("\"siteId\":\"site-a\""))
        assertTrue(resp.body().contains("\"policyExpired\":false") || resp.body().contains("\"policyExpired\":\"false\""))
    }
}
