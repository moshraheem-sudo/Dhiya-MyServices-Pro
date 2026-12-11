package com.mysvcs.relay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.BeforeClass
import org.junit.AfterClass
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CompletionStage

/**
 * End-to-end broker tests against the synthetic lab devices.
 * The JSON exercised here is exactly what the Android HttpRelayDeviceTransport /
 * WsRelayDeviceTransport (Phase 7B.2/7C.1) send.
 */
class BrokerE2ETest {

    companion object {
        private lateinit var tcpEcho: LabDevices.TcpEcho
        private lateinit var tcpBanner: LabDevices.TcpBanner
        private lateinit var httpGet: LabDevices.HttpGet
        private lateinit var http401: LabDevices.HttpGet
        private lateinit var udpEcho: LabDevices.UdpEcho
        private lateinit var probeSink: LabDevices.TcpProbeSink

        @JvmStatic @BeforeClass
        fun startFixtures() {
            tcpEcho = LabDevices.TcpEcho().start()
            tcpBanner = LabDevices.TcpBanner().start()
            httpGet = LabDevices.HttpGet().start()
            http401 = LabDevices.HttpGet(status = 401, body = "{}").start()
            udpEcho = LabDevices.UdpEcho().start()
            probeSink = LabDevices.TcpProbeSink().start()
        }

        @JvmStatic @AfterClass
        fun stopFixtures() {
            tcpEcho.close(); tcpBanner.close(); httpGet.close(); http401.close(); udpEcho.close(); probeSink.close()
        }
    }

    private val http = HttpClient.newHttpClient()
    private val auditLines: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private lateinit var broker: RelayBroker
    private var base = ""

    private fun newConfig(ttlMs: Long = 3_600_000, staleMs: Long = 1_200) = BrokerConfig(
        bindHost = "127.0.0.1",
        port = 0,
        adminToken = "test-admin-token",
        tokenTtlMs = ttlMs,
        staleAfterMs = staleMs,
        maxChannelsPerGateway = 2,
        auditSink = { auditLines.add(it) }
    )

    @Before
    fun setUp() {
        auditLines.clear()
        broker = RelayBroker(newConfig())
        val port = broker.start()
        base = "http://127.0.0.1:$port"
    }

    @After
    fun tearDown() {
        broker.stop()
    }

    // ------------------------------------------------------------- helpers

    private fun b64(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray())
    private fun unb64(s: String): String = String(Base64.getDecoder().decode(s))

    private fun post(path: String, json: String, bearer: String?): Pair<Int, String> {
        val b = HttpRequest.newBuilder(URI("$base$path"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
        if (bearer != null) b.header("Authorization", "Bearer $bearer")
        val r = http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        return r.statusCode() to r.body()
    }

    private fun get(path: String, bearer: String?): Pair<Int, String> {
        val b = HttpRequest.newBuilder(URI("$base$path")).GET()
        if (bearer != null) b.header("Authorization", "Bearer $bearer")
        val r = http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        return r.statusCode() to r.body()
    }

    private fun parse(body: String): Map<String, Any?> = JsonMini.asObject(JsonMini.parse(body))

    private fun enroll(company: String = "lab-co", devicesJson: String = "[]"): Pair<String, String> {
        val (code, body) = post(
            "/admin/enroll",
            "{\"companyId\":\"$company\",\"label\":\"gw-1\",\"devices\":$devicesJson}",
            "test-admin-token"
        )
        assertEquals(201, code)
        val m = parse(body)
        return (m["gatewayId"] as String) to (m["token"] as String)
    }

    private fun dev(host: String, port: Int, proto: String) = "{\"host\":\"$host\",\"port\":$port,\"proto\":\"$proto\"}"

    private fun tcpDevs() = "[" + dev("127.0.0.1", tcpEcho.actualPort, "tcp") + "]"

    private fun openChannel(token: String, host: String = "127.0.0.1", port: Int = tcpEcho.actualPort): Pair<Int, String> {
        val (code, body) = post("/pipe/open", "{\"op\":\"open\",\"host\":\"$host\",\"port\":$port}", token)
        return code to body
    }

    private fun readUntil(token: String, channel: String, needle: String, timeoutMs: Long = 4000): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        val acc = StringBuilder()
        while (System.currentTimeMillis() < deadline) {
            val (code, body) = post("/pipe/read", "{\"op\":\"read\",\"channel\":\"$channel\",\"max\":65536}", token)
            assertEquals(200, code)
            val dataB64 = (parse(body)["data"] as? String) ?: ""
            if (dataB64.isNotBlank()) acc.append(unb64(dataB64))
            if (acc.contains(needle)) break
            Thread.sleep(60)
        }
        return acc.toString()
    }

    private fun await(timeoutMs: Long = 5000, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(50)
        }
        return cond()
    }

    // ------------------------------------------------------------- tests

    @Test
    fun enrollAndHeartbeat() {
        val (_, token) = enroll()
        val (code, body) = post("/pipe/heartbeat", "{\"op\":\"heartbeat\"}", token)
        assertEquals(200, code)
        val m = parse(body)
        assertEquals("CONNECTED", m["status"])
        assertTrue((m["expiresAtMs"] as Double) > System.currentTimeMillis().toDouble())
    }

    @Test
    fun adminEndpointsRequireAdminToken() {
        val (c1, _) = post("/admin/enroll", "{\"companyId\":\"x\"}", null)
        assertEquals(401, c1)
        val (c2, _) = post("/admin/enroll", "{\"companyId\":\"x\"}", "wrong-token")
        assertEquals(401, c2)
        val (c3, _) = get("/admin/status", null)
        assertEquals(401, c3)
    }

    @Test
    fun pipeRequiresGatewayToken() {
        val (code, _) = openChannel("no-such-token")
        assertEquals(401, code)
        val (code2, _) = post("/pipe/heartbeat", "{}", null)
        assertEquals(401, code2)
    }

    @Test
    fun tcpChannelOpenWriteReadClose() {
        val (_, token) = enroll(devicesJson = tcpDevs())
        val (code, body) = openChannel(token)
        assertEquals(200, code)
        val channel = parse(body)["channel"] as String

        val (pc, pbody) = post("/pipe/ping", "{\"op\":\"ping\",\"channel\":\"$channel\"}", token)
        assertEquals(200, pc)
        assertTrue(pbody.contains("\"pong\":true"))

        val (wc, _) = post("/pipe/write", "{\"op\":\"write\",\"channel\":\"$channel\",\"data\":\"${b64("hello-fixture")}\"}", token)
        assertEquals(200, wc)
        assertEquals("hello-fixture", readUntil(token, channel, "hello-fixture"))

        val (cc, _) = post("/pipe/close", "{\"op\":\"close\",\"channel\":\"$channel\"}", token)
        assertEquals(200, cc)
        val (pc2, _) = post("/pipe/ping", "{\"op\":\"ping\",\"channel\":\"$channel\"}", token)
        assertEquals(404, pc2)
    }

    @Test
    fun tcpAllowlistEnforcedWithoutDeviceConnection() {
        val before = tcpEcho.connections.get()
        val (_, token) = enroll(devicesJson = "[]")
        val (code, _) = openChannel(token)
        assertEquals(403, code)
        assertEquals(before, tcpEcho.connections.get())

        // Enrolled for 8728/tcp only: 8729 (banner) must also be denied.
        val (_, token2) = enroll(company = "other-co", devicesJson = tcpDevs())
        val (code2, _) = openChannel(token2, port = tcpBanner.actualPort)
        assertEquals(403, code2)
    }

    @Test
    fun companyIsolationBetweenGateways() {
        val (_, tokenA) = enroll(company = "co-a", devicesJson = tcpDevs())
        val (_, tokenB) = enroll(company = "co-b", devicesJson = "[]")
        val (codeB, _) = openChannel(tokenB)
        assertEquals(403, codeB)
        val (codeA, _) = openChannel(tokenA)
        assertEquals(200, codeA)
    }

    @Test
    fun revokeInvalidatesTokenAndClosesChannels() {
        val (gid, token) = enroll(devicesJson = tcpDevs())
        val (oc, obody) = openChannel(token)
        assertEquals(200, oc)
        val channel = parse(obody)["channel"] as String

        val (rc, _) = post("/admin/revoke", "{\"gatewayId\":\"$gid\"}", "test-admin-token")
        assertEquals(200, rc)

        val (wc, _) = post("/pipe/write", "{\"op\":\"write\",\"channel\":\"$channel\",\"data\":\"${b64("x")}\"}", token)
        assertEquals(401, wc)

        val (_, statusBody) = get("/admin/status", "test-admin-token")
        assertFalse(statusBody.contains(gid))
    }

    @Test
    fun adminAddRemoveDevice() {
        val (gid, token) = enroll(devicesJson = "[]")
        assertEquals(403, openChannel(token).first)
        val (ac, _) = post("/admin/devices", "{\"gatewayId\":\"$gid\",\"host\":\"127.0.0.1\",\"port\":${tcpEcho.actualPort},\"proto\":\"tcp\"}", "test-admin-token")
        assertEquals(200, ac)
        assertEquals(200, openChannel(token).first)
        val (rc, _) = post("/admin/devices/remove", "{\"gatewayId\":\"$gid\",\"host\":\"127.0.0.1\",\"port\":${tcpEcho.actualPort},\"proto\":\"tcp\"}", "test-admin-token")
        assertEquals(200, rc)
        assertEquals(403, openChannel(token).first)
    }

    @Test
    fun channelLimit429ThenSlotFrees() {
        val (_, token) = enroll(devicesJson = tcpDevs())
        val c1 = parse(openChannel(token).second)["channel"] as String
        val c2 = parse(openChannel(token).second)["channel"] as String
        assertEquals(429, openChannel(token).first)
        post("/pipe/close", "{\"op\":\"close\",\"channel\":\"$c1\"}", token)
        assertEquals(200, openChannel(token).first)
        post("/pipe/close", "{\"op\":\"close\",\"channel\":\"$c2\"}", token)
    }

    @Test
    fun httpProxyForwardsGetAuthAndBody() {
        val devices = "[" + dev("127.0.0.1", httpGet.actualPort, "http") + "]"
        val (_, token) = enroll(devicesJson = devices)
        val basic = "Basic " + b64("admin:SuperSecret123")
        val (code, body) = post(
            "/pipe/http",
            "{\"op\":\"http\",\"host\":\"127.0.0.1\",\"port\":${httpGet.actualPort},\"path\":\"/rest/system/resource\",\"https\":false,\"auth\":\"$basic\"}",
            token
        )
        assertEquals(200, code)
        val m = parse(body)
        assertEquals(200.0, m["status"])
        assertTrue(unb64(m["body"] as String).contains("LabRouter"))
        assertTrue(await { httpGet.lastRequestLine?.startsWith("GET /rest/system/resource") == true })
        assertTrue(httpGet.headerLines.any { it.equals("Authorization: $basic", ignoreCase = true) })
    }

    @Test
    fun httpDeviceAuthStatusPassesThroughBroker200() {
        val devices = "[" + dev("127.0.0.1", http401.actualPort, "http") + "]"
        val (_, token) = enroll(devicesJson = devices)
        val (code, body) = post(
            "/pipe/http",
            "{\"op\":\"http\",\"host\":\"127.0.0.1\",\"port\":${http401.actualPort},\"path\":\"/rest/\",\"https\":false}",
            token
        )
        assertEquals(200, code)
        assertEquals(401.0, parse(body)["status"])
    }

    @Test
    fun httpRejectsUnsafePathAndNonAllowlisted() {
        val devices = "[" + dev("127.0.0.1", httpGet.actualPort, "http") + "]"
        val (_, token) = enroll(devicesJson = devices)
        val (c1, _) = post("/pipe/http", "{\"op\":\"http\",\"host\":\"127.0.0.1\",\"port\":${httpGet.actualPort},\"path\":\"/x y\",\"https\":false}", token)
        assertEquals(400, c1)
        val before = httpGet.connections.get()
        val (c2, _) = post("/pipe/http", "{\"op\":\"http\",\"host\":\"127.0.0.1\",\"port\":${http401.actualPort},\"path\":\"/\",\"https\":false}", token)
        assertEquals(403, c2)
        assertEquals(before, httpGet.connections.get())
    }

    @Test
    fun udpRelayEchoAndAllowlist() {
        val devices = "[" + dev("127.0.0.1", udpEcho.actualPort, "udp") + "]"
        val (_, token) = enroll(devicesJson = devices)
        val payload = byteArrayOf(0x30, 0x26, 0x02, 0x01, 0x00, 0x04, 0x06) // SNMP-shaped bytes
        val (code, body) = post(
            "/pipe/udp",
            "{\"op\":\"udp\",\"host\":\"127.0.0.1\",\"port\":${udpEcho.actualPort},\"data\":\"${Base64.getEncoder().encodeToString(payload)}\"}",
            token
        )
        assertEquals(200, code)
        val reply = Base64.getDecoder().decode(parse(body)["data"] as String)
        assertTrue(payload.contentEquals(reply))

        val (_, token2) = enroll(company = "no-udp", devicesJson = "[]")
        val (c2, _) = post("/pipe/udp", "{\"op\":\"udp\",\"host\":\"127.0.0.1\",\"port\":${udpEcho.actualPort},\"data\":\"${b64("x")}\"}", token2)
        assertEquals(403, c2)
    }

    @Test
    fun unknownChannelReadWrite404() {
        val (_, token) = enroll(devicesJson = tcpDevs())
        val (rc, _) = post("/pipe/read", "{\"op\":\"read\",\"channel\":\"nope\",\"max\":10}", token)
        assertEquals(404, rc)
        val (wc, _) = post("/pipe/write", "{\"op\":\"write\",\"channel\":\"nope\",\"data\":\"${b64("x")}\"}", token)
        assertEquals(404, wc)
    }

    @Test
    fun heartbeatStaleTransition() {
        val (gid, token) = enroll()
        fun statusOf(): String {
            val (_, body) = get("/admin/status", "test-admin-token")
            val arr = JsonMini.parse(body) as Map<*, *>
            val gws = arr["gateways"] as List<*>
            val mine = gws.filterIsInstance<Map<*, *>>().first { it["gatewayId"] == gid }
            return mine["status"] as String
        }
        assertEquals("DISCONNECTED", statusOf())
        post("/pipe/heartbeat", "{}", token)
        assertEquals("CONNECTED", statusOf())
        Thread.sleep(1_600)
        assertEquals("STALE", statusOf())
    }

    @Test
    fun tokenExpiryRejects() {
        val shortBroker = RelayBroker(newConfig(ttlMs = 400))
        val port = shortBroker.start()
        val savedBase = base
        base = "http://127.0.0.1:$port"
        try {
            val (_, token) = enroll()
            assertEquals(200, post("/pipe/heartbeat", "{}", token).first)
            Thread.sleep(650)
            assertEquals(401, post("/pipe/heartbeat", "{}", token).first)
        } finally {
            shortBroker.stop()
            base = savedBase
        }
    }

    @Test
    fun auditLogContainsNoSecrets() {
        val secretB64 = b64("admin:SuperSecret123")
        val devices = "[" + dev("127.0.0.1", tcpEcho.actualPort, "tcp") + "," + dev("127.0.0.1", httpGet.actualPort, "http") + "]"
        val (_, token) = enroll(devicesJson = devices)
        val channel = parse(openChannel(token).second)["channel"] as String
        post("/pipe/write", "{\"op\":\"write\",\"channel\":\"$channel\",\"data\":\"${b64("TOPSECRET-PAYLOAD")}\"}", token)
        post("/pipe/http", "{\"op\":\"http\",\"host\":\"127.0.0.1\",\"port\":${httpGet.actualPort},\"path\":\"/\",\"https\":false,\"auth\":\"Basic $secretB64\"}", token)
        post("/pipe/close", "{\"op\":\"close\",\"channel\":\"$channel\"}", token)

        val joined = synchronized(auditLines) { auditLines.joinToString("\n") }
        assertFalse("gateway token leaked to audit", joined.contains(token))
        assertFalse("payload leaked to audit", joined.contains("TOPSECRET"))
        assertFalse("device password base64 leaked to audit", joined.contains(secretB64))
        assertFalse("device password leaked to audit", joined.contains("SuperSecret123"))
        assertTrue(joined.contains("action=open"))
        assertTrue(joined.contains("action=http"))
    }

    @Test
    fun peerEofChannelReadStill200ThenReapedOrClosed() {
        val devices = "[" + dev("127.0.0.1", probeSink.actualPort, "tcp") + "]"
        val (_, token) = enroll(devicesJson = devices)
        val (code, body) = openChannel(token, port = probeSink.actualPort)
        assertEquals(200, code)
        val channel = parse(body)["channel"] as String
        var eofSeen = false
        val deadline = System.currentTimeMillis() + 4000
        while (System.currentTimeMillis() < deadline && !eofSeen) {
            val (rc, rb) = post("/pipe/read", "{\"op\":\"read\",\"channel\":\"$channel\",\"max\":100}", token)
            if (rc == 200 && parse(rb)["eof"] == true) eofSeen = true
            Thread.sleep(80)
        }
        assertTrue("expected broker to report eof after peer close", eofSeen)
    }

    // ------------------------------------------------------------- WebSocket

    private class WsCollector : WebSocket.Listener {
        val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val errors: MutableList<String> = Collections.synchronizedList(mutableListOf())
        // java.net.http.WebSocket is demand-driven: without request() only the first message arrives.
        override fun onOpen(webSocket: WebSocket) {
            webSocket.request(Long.MAX_VALUE)
        }
        override fun onText(ws: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            texts.add(data.toString())
            ws.request(1)
            return null
        }
        override fun onError(ws: WebSocket, error: Throwable) {
            errors.add(error.message ?: "ws-error")
        }
    }

    @Test
    fun wsPingUdpAndStreamingChannel() {
        val devices = "[" + dev("127.0.0.1", tcpEcho.actualPort, "tcp") + "," + dev("127.0.0.1", udpEcho.actualPort, "udp") + "]"
        val (_, token) = enroll(devicesJson = devices)
        val portNum = broker.actualWsPort
        val collector = WsCollector()
        val ws = http.newWebSocketBuilder()
            .header("Authorization", "Bearer $token")
            .buildAsync(URI("ws://127.0.0.1:$portNum/ws"), collector)
            .join()

        fun has(needle: String) = synchronized(collector.texts) { collector.texts.any { it.contains(needle) } }

        // ping allowed device -> pong
        ws.sendText("{\"op\":\"ping\",\"host\":\"127.0.0.1\",\"port\":${tcpEcho.actualPort}}", true).join()
        assertTrue("expected pong, got ${collector.texts}", await { has("\"pong\"") })

        // ping non-allowlisted port -> error (not pong)
        ws.sendText("{\"op\":\"ping\",\"host\":\"127.0.0.1\",\"port\":${tcpBanner.actualPort}}", true).join()
        assertTrue("expected unauthorized error", await { has("\"unauthorized\"") })

        // udp echo
        val payload = "snmp-via-ws".toByteArray()
        ws.sendText("{\"op\":\"udp\",\"host\":\"127.0.0.1\",\"port\":${udpEcho.actualPort},\"data\":\"${Base64.getEncoder().encodeToString(payload)}\"}", true).join()
        assertTrue("expected udp echo", await { has(b64("snmp-via-ws")) })

        // TCP streaming: open -> opened; banner device not needed, echo device:
        ws.sendText("{\"op\":\"open\",\"host\":\"127.0.0.1\",\"port\":${tcpEcho.actualPort},\"tls\":false}", true).join()
        var channel: String? = null
        val openedOk = await {
            val hit = synchronized(collector.texts) { collector.texts.firstOrNull { it.contains("\"opened\"") } }
            if (hit != null) {
                channel = parse(hit)["channel"] as? String
                channel != null
            } else false
        }
        assertTrue("expected opened frame, got ${collector.texts}", openedOk)
        val ch = channel!!

        ws.sendText("{\"op\":\"write\",\"channel\":\"$ch\",\"data\":\"${b64("ws-hello")}\"}", true).join()
        assertTrue("expected streamed echo data", await { has(b64("ws-hello")) })

        ws.sendText("{\"op\":\"close\",\"channel\":\"$ch\"}", true).join()
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").join()
    }

    @Test
    fun wsBadTokenRejectedAtHandshake() {
        val portNum = broker.actualWsPort
        val collector = WsCollector()
        var connected = false
        try {
            val ws = http.newWebSocketBuilder()
                .header("Authorization", "Bearer wrong-token")
                .buildAsync(URI("ws://127.0.0.1:$portNum/ws"), collector)
                .join()
            connected = !ws.isOutputClosed
        } catch (_: Exception) {
            connected = false
        }
        assertFalse("bad token must not complete a WS handshake", connected)
    }

    @Test
    fun wsBannerBytesDeliveredAsDataFrames() {
        val devices = "[" + dev("127.0.0.1", tcpBanner.actualPort, "tcp") + "]"
        val (_, token) = enroll(devicesJson = devices)
        val collector = WsCollector()
        val ws = http.newWebSocketBuilder()
            .header("Authorization", "Bearer $token")
            .buildAsync(URI("ws://127.0.0.1:${broker.actualWsPort}/ws"), collector)
            .join()
        ws.sendText("{\"op\":\"open\",\"host\":\"127.0.0.1\",\"port\":${tcpBanner.actualPort},\"tls\":false}", true).join()
        assertTrue(
            "expected banner data frame, got ${collector.texts}",
            await { synchronized(collector.texts) { collector.texts.any { it.contains(b64("banner\n")) } } }
        )
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").join()
    }
}
