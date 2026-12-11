package com.mysvcs.gateway

import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import java.time.Duration
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * Phase 7C.2-B lab verification: independent gateway registration,
 * connection, config sync, heartbeat-driven status, expiry/revocation
 * fail-closed behavior, bounded reconnect, and a TLS (wss) loopback
 * fixture — all against an in-process broker with synthetic enrollment
 * data. No device traffic is forwarded in this phase.
 */
class GatewayFoundationTest {

    private val http = HttpClient.newHttpClient()
    private lateinit var broker: RelayBroker
    private var base = ""
    private val runtimes = mutableListOf<GatewayRuntime>()

    private fun newConfig(tokenTtlMs: Long = 3_600_000, tlsPath: String? = null) = BrokerConfig(
        bindHost = "127.0.0.1",
        port = 0,
        adminToken = "test-admin-token",
        tokenTtlMs = tokenTtlMs,
        staleAfterMs = 1_200,
        tlsPkcs12Path = tlsPath,
        tlsPkcs12Password = if (tlsPath != null) "testpass" else null,
        auditSink = { }
    )

    @Before
    fun setUp() {
        broker = RelayBroker(newConfig())
        val port = broker.start()
        base = "http://127.0.0.1:$port"
    }

    @After
    fun tearDown() {
        runtimes.forEach { runCatching { it.stop() } }
        runtimes.clear()
        runCatching { broker.stop() }
    }

    // ---------------------------------------------------------------- helpers

    private fun adminPost(path: String, json: String): Pair<Int, String> {
        val req = HttpRequest.newBuilder(URI.create(base + path))
            .header("Authorization", "Bearer test-admin-token")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .timeout(Duration.ofSeconds(10))
            .build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        return resp.statusCode() to resp.body()
    }

    private fun enroll(companyId: String = "lab-co", devicesJson: String = """[{"host":"127.0.0.1","port":8728,"proto":"tcp"}]"""): Pair<String, String> {
        val (code, body) = adminPost("/admin/enroll", """{"companyId":"$companyId","label":"field-gw","devices":$devicesJson}""")
        assertEquals(201, code)
        val obj = GatewayJson.asObject(GatewayJson.parse(body))!!
        return GatewayJson.str(obj, "gatewayId")!! to GatewayJson.str(obj, "token")!!
    }

    private fun runtime(
        token: String,
        gatewayId: String? = null,
        companyId: String? = "lab-co",
        maxConfigAgeMs: Long = 60_000L,
        maxReconnectAttempts: Int = 0,
        sslContext: SSLContext? = null,
        wsUrl: String = "ws://127.0.0.1:${broker.actualWsPort}/ws"
    ): GatewayRuntime {
        val rt = GatewayRuntime(
            GatewayRuntime.GatewayRuntimeConfig(
                brokerWsUrl = wsUrl,
                token = token,
                gatewayId = gatewayId,
                expectedCompanyId = companyId,
                label = "field-gw",
                heartbeatIntervalMs = 200,
                staleAfterMs = 1_500,
                maxConfigAgeMs = maxConfigAgeMs,
                reconnectBaseMs = 50,
                reconnectCapMs = 200,
                maxReconnectAttempts = maxReconnectAttempts,
                connectTimeoutMs = 3_000,
                sslContext = sslContext
            )
        )
        runtimes.add(rt)
        return rt
    }

    private fun awaitFinished(rt: GatewayRuntime, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (rt.finished) return true
            Thread.sleep(25)
        }
        return rt.finished
    }

    // ------------------------------------------------------------------ tests

    @Test
    fun connectsAppliesConfigAndReportsUsable() {
        val (gatewayId, token) = enroll()
        val rt = runtime(token, gatewayId = gatewayId)
        rt.start()

        assertTrue("gateway should become usable", rt.awaitUsable(8_000))
        assertEquals(GatewayLinkState.CONNECTED, rt.status())
        val snap = rt.configSnapshot()
        assertNotNull(snap)
        assertEquals(gatewayId, snap!!.gatewayId)
        assertEquals("lab-co", snap.companyId)
        assertEquals(1L, snap.configVersion)
        assertEquals(listOf(GatewayDevice("127.0.0.1", 8728, "tcp")), snap.devices)
        assertTrue("broker should see the live gateway link", broker.gatewayLinks.isLinked(gatewayId))
    }

    @Test
    fun badTokenFailsClosedUnauthorized() {
        val rt = runtime("not-a-real-token", gatewayId = null)
        rt.start()

        assertTrue(rt.awaitStatus(GatewayLinkState.UNAUTHORIZED, 8_000))
        assertTrue("auth failure is terminal — worker must finish", awaitFinished(rt, 5_000))
        assertNull(rt.configSnapshot())
        assertFalse(rt.isUsable())
    }

    @Test
    fun revokePushFailsClosed() {
        val (gatewayId, token) = enroll()
        val rt = runtime(token, gatewayId = gatewayId)
        rt.start()
        assertTrue(rt.awaitUsable(8_000))

        val (code, _) = adminPost("/admin/revoke", """{"gatewayId":"$gatewayId"}""")
        assertEquals(200, code)

        assertTrue(rt.awaitStatus(GatewayLinkState.REVOKED, 8_000))
        assertFalse(rt.isUsable())
        assertFalse(broker.gatewayLinks.isLinked(gatewayId))
    }

    @Test
    fun deviceAddPushesNewConfigVersion() {
        val (gatewayId, token) = enroll()
        val rt = runtime(token, gatewayId = gatewayId)
        rt.start()
        assertTrue(rt.awaitUsable(8_000))
        assertEquals(1L, rt.configSnapshot()!!.configVersion)

        val (code, _) = adminPost("/admin/devices", """{"gatewayId":"$gatewayId","host":"127.0.0.1","port":161,"proto":"udp"}""")
        assertEquals(200, code)

        val deadline = System.currentTimeMillis() + 8_000
        var pushed = false
        while (System.currentTimeMillis() < deadline) {
            val snap = rt.configSnapshot()
            if (snap != null && snap.configVersion >= 2L && snap.devices.size == 2) { pushed = true; break }
            Thread.sleep(25)
        }
        assertTrue("config v2 with 2 devices should be pushed", pushed)
        assertTrue(rt.isUsable())
    }

    @Test
    fun staleConfigFailsClosed() {
        val (_, token) = enroll()
        val rt = runtime(token, maxConfigAgeMs = 800)
        rt.start()
        assertTrue(rt.awaitUsable(8_000))

        // No config change is pushed; heartbeat-ok must NOT refresh config age.
        assertTrue(rt.awaitStatus(GatewayLinkState.CONFIG_STALE, 8_000))
        assertFalse(rt.isUsable())
    }

    @Test
    fun boundedReconnectAfterBrokerStop() {
        val (_, token) = enroll()
        val rt = runtime(token, maxReconnectAttempts = 3)
        rt.start()
        assertTrue(rt.awaitUsable(8_000))

        broker.stop()

        assertTrue("bounded reconnect must terminate", awaitFinished(rt, 15_000))
        assertEquals(GatewayLinkState.DISCONNECTED, rt.status())
        assertFalse(rt.isUsable())
    }

    @Test
    fun expiredTokenRejectedAtHandshake() {
        broker.stop()
        broker = RelayBroker(newConfig(tokenTtlMs = 400))
        val port = broker.start()
        base = "http://127.0.0.1:$port"
        val (_, token) = enroll()
        Thread.sleep(700) // past the 400ms TTL

        val rt = runtime(token)
        rt.start()
        assertTrue(rt.awaitStatus(GatewayLinkState.UNAUTHORIZED, 8_000))
        assertNull(rt.configSnapshot())
        assertFalse(rt.isUsable())
    }

    @Test
    fun tlsLoopbackFixtureConnectsOverWss() {
        val jniHome = System.getProperty("java.home") ?: ""
        val keytoolName = if (System.getProperty("os.name")?.lowercase()?.contains("win") == true) "keytool.exe" else "keytool"
        val keytool = Paths.get(jniHome, "bin", keytoolName)
        assumeTrue("keytool not available in this JDK", Files.isRegularFile(keytool))

        val dir = Files.createTempDirectory("gateway-tls-fixture").toFile()
        val p12 = File(dir, "broker.p12")
        val proc = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "broker",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650",
            "-dname", "CN=127.0.0.1",
            "-ext", "SAN=ip:127.0.0.1",
            "-keystore", p12.absolutePath, "-storetype", "PKCS12",
            "-storepass", "testpass", "-keypass", "testpass"
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.readBytes().toString(Charsets.UTF_8)
        assertEquals(0, proc.waitFor(30, java.util.concurrent.TimeUnit.SECONDS).let { if (it) proc.exitValue() else -1 })
        assertTrue(p12.isFile && p12.length() > 0)
        check(out.isNotEmpty() || true)

        broker.stop()
        broker = RelayBroker(newConfig(tlsPath = p12.absolutePath))
        val port = broker.start()
        base = "https://127.0.0.1:$port"

        // Gateway trusts the same lab PKCS12 (controlled test fixture only).
        val ks = KeyStore.getInstance("PKCS12")
        p12.inputStream().use { ks.load(it, "testpass".toCharArray()) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(ks)
        val ctx = SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }

        // Enroll over HTTPS with a trust-all client for the fixture call only.
        val tlsHttp = HttpClient.newBuilder().sslContext(ctx).build()
        val enrollReq = HttpRequest.newBuilder(URI.create("$base/admin/enroll"))
            .header("Authorization", "Bearer test-admin-token")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"companyId":"lab-co","label":"field-gw","devices":[{"host":"127.0.0.1","port":8728,"proto":"tcp"}]}"""))
            .timeout(Duration.ofSeconds(10))
            .build()
        val resp = tlsHttp.send(enrollReq, HttpResponse.BodyHandlers.ofString())
        assertEquals(201, resp.statusCode())
        val obj = GatewayJson.asObject(GatewayJson.parse(resp.body()))!!
        val gatewayId = GatewayJson.str(obj, "gatewayId")!!
        val token = GatewayJson.str(obj, "token")!!

        val rt = runtime(
            token, gatewayId = gatewayId, sslContext = ctx,
            wsUrl = "wss://127.0.0.1:${broker.actualWsPort}/ws"
        )
        rt.start()
        assertTrue("gateway should connect over wss with the lab PKCS12", rt.awaitUsable(8_000))
        assertEquals("lab-co", rt.configSnapshot()?.companyId)
    }
}
