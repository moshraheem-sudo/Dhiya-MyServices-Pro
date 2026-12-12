package com.mysvcs.gateway

import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * Phase 7C.2-D.3 loopback fixtures: scripted vendor HTTP(S) servers and a
 * RouterOS binary fixture. Proves the Huawei/ZTE ONT optical flows, the
 * Ubiquiti/TP-Link-legacy/Tenda/MikroTik CPE telemetry flows, TLS
 * validation (lab PKCS12), secret-free whitelisted readings (Tenda
 * wifiPwd never surfaces), Archer unsupported-by-design, and
 * pre-connect denials. Synthetic credentials only.
 */
class GatewayCpeDriverTest {

    private var now = System.currentTimeMillis()
    private var nonceSeq = 0
    private val dispatchers = mutableListOf<OperationDispatcher>()
    private val closables = mutableListOf<Closeable>()

    data class Recorded(val method: String, val uri: String, val cookie: String?, val body: String)

    private inner class VendorHttpFixture(https: Boolean = false, httpsConfigurator: HttpsConfigurator? = null) {
        val records = Collections.synchronizedList(mutableListOf<Recorded>())
        @Volatile var huaweiPasswordOk = true
        // Phase 7C.2-E.3-B.1 failure-injection flags.
        @Volatile var ubiquiti500 = false
        @Volatile var huaweiInfo500 = false
        @Volatile var zteNoRx = false
        val server: HttpServer = if (https) HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        else HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port: Int get() = server.address.port

        init {
            server.createContext("/") { ex ->
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val cookie = ex.requestHeaders.getFirst("Cookie")
                val uri = ex.requestURI.toString()
                records.add(Recorded(ex.requestMethod, uri, cookie, body))
                val path = ex.requestURI.path
                fun send(code: Int, text: String, setCookie: String? = null) {
                    if (setCookie != null) ex.responseHeaders.set("Set-Cookie", setCookie)
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(code, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
                fun formField(name: String): String? {
                    val decoded = runCatching { URLDecoder.decode(body, "UTF-8") }.getOrDefault(body)
                    return decoded.split("&").firstOrNull { it.startsWith("$name=") }?.substringAfter("=")
                }
                when (path) {
                    "/asp/GetRandCount.asp" -> send(200, "<html><input type=\"hidden\" name=\"onttoken\" value=\"a1b2c3d4e5f60718\"></html>")
                    "/login.cgi" -> {
                        val isUbiquiti = formField("username") != null
                        if (formField("PassWord") == "fixture-pass" || formField("password") == "fixture-pass") {
                            if (isUbiquiti) send(200, "ok", "SESSIONID=abc123; path=/")
                            else send(200, "ok", "sid=fixture-sid; path=/")
                        } else {
                            send(200, "login page failed")
                        }
                    }
                    "/html/amp/opticinfo/opticinfo.asp" -> {
                        if (huaweiInfo500) send(500, "boom")
                        else if (cookie?.contains("sid=fixture-sid") != true) send(401, "login required")
                        else send(200, "<script>new stOpticInfo(\"-21.5 dBm\",\"3.3\",\"0.52\",\"-19.0 dBm\",\"34\"); new stSendStatus(\"0\");</script>")
                    }
                    "/start.ghtml" -> send(200, "<html><input name=\"sessionid\" value=\"zTok123\"></html>")
                    "/login.gch" -> {
                        if (formField("password") == "fixture-pass") send(200, "ok") else send(401, "denied")
                    }
                    "/getpage.gch" -> if (zteNoRx) send(200, "<html>no data</html>") else send(200, "<html>Received optical power -19.25 dBm</html>")
                    "/index.cgi" -> {
                        if (ubiquiti500) send(500, "boom")
                        else if (cookie?.contains("SESSIONID=abc123") != true) send(401, "no session")
                        else send(200, """{"ssid":"LabAP","signal":-58,"ccq":92.5,"tx_ccq":88.0,"fwVersion":"v8.7.0","uptime":12345}""")
                    }
                    "/login.html" -> send(200, "<html>login</html>")
                    "/login/Auth" -> {
                        if (formField("password") == "fixture-pass") send(200, """{"errCode":0}""") else send(200, """{"errCode":1}""")
                    }
                    "/goform/getStatus" -> send(200, """{"signal":-61,"ssid":"TendaLab","uptime":999}""")
                    "/goform/getWifi" -> send(
                        200,
                        """{"wifiSSID":"TendaLab","wifiSSID_5G":"TendaLab5G","wifiEn":"1","wifiEn_5G":"1","wifiSecurityMode":"WPA2-PSK","wifiSecurityMode_5G":"WPA2-PSK","wifiPwd":"must-not-leak","wifiPwd_5G":"also-not-leak"}"""
                    )
                    "/userRpm/LoginRpm.htm" -> {
                        if (formField("Password") == "fixture-pass") send(200, "ok", "tpSocialIcon=xy; path=/") else send(200, "login")
                    }
                    "/userRpm/StatusRpm.htm" -> send(200, "<html>Uptime: 3 days 04:12:33 signal -55 dBm</html>")
                    else -> send(404, "nf")
                }
            }
            if (httpsConfigurator != null) (server as HttpsServer).httpsConfigurator = httpsConfigurator
            server.executor = null
            server.start()
            closables.add(Closeable { runCatching { server.stop(0) } })
        }
    }

    private inner class RosFixture {
        val socket = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val commands = Collections.synchronizedList(mutableListOf<String>())
        val accepts = AtomicInteger(0)
        @Volatile var running = true
        val thread = Thread({
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                accepts.incrementAndGet()
                try { handle(client) } catch (_: Exception) { } finally { runCatching { client.close() } }
            }
        }, "fixture-ros-cpe").apply { isDaemon = true; start() }

        private fun handle(client: Socket) {
            client.soTimeout = 5_000
            val input = client.getInputStream()
            val output = client.getOutputStream()
            while (true) {
                val sentence = RouterOsWire.readSentence(input) ?: return
                when (sentence.type) {
                    "/login" -> {
                        val ok = sentence.attrs["password"] == "fixture-pass"
                        output.write(RouterOsWire.encodeSentence(if (ok) listOf("!done") else listOf("!trap", "=message=bad")))
                        output.flush()
                    }
                    else -> {
                        commands.add(sentence.type)
                        val words = when (sentence.type) {
                            "/interface/wireless/print" -> listOf(
                                listOf("!re", "=name=wlan1", "=signal-strength=-57", "=frequency=2412"),
                                listOf("!done")
                            )
                            "/system/identity/print" -> listOf(listOf("!re", "=name=LabCPE"), listOf("!done"))
                            else -> listOf(
                                listOf("!re", "=version=7.15.3", "=board-name=RB911G"),
                                listOf("!done")
                            )
                        }
                        words.forEach { output.write(RouterOsWire.encodeSentence(it)) }
                        output.flush()
                        return
                    }
                }
            }
        }

        fun close() {
            running = false
            runCatching { socket.close() }
        }
    }

    @After
    fun tearDown() {
        dispatchers.forEach { runCatching { it.shutdown() } }
        dispatchers.clear()
        closables.forEach { runCatching { it.close() } }
        closables.clear()
    }

    // -------------------------------------------------------------- helpers

    private fun creds(user: String = "admin", pass: String = "fixture-pass"): (String) -> DeviceCredential? =
        { DeviceCredential(user, pass.toCharArray()) }

    private fun policyFor(device: PolicyDevice, ops: Set<OperationType> = OperationType.ALL) = GatewayPolicy(
        gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a", policyVersion = 1,
        policyExpiresAtMs = now + 3_600_000L, appliedAtMs = now,
        devices = listOf(device), allowedOps = ops, maxConcurrentOps = 4, opTimeoutMs = 10_000L
    )

    private fun dispatcher(p: GatewayPolicy, handlers: Map<OperationType, OperationHandler>) = OperationDispatcher(
        policyProvider = { p }, handlers = handlers, clock = { now }
    ).also { dispatchers.add(it) }

    private fun ontRequest(deviceId: String) = OperationRequest(
        nonce = "ont-${++nonceSeq}", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
        deviceId = deviceId, operation = OperationType.ONT_OPTICAL_READ, params = OperationParams.OntOptical,
        issuedAtMs = now, expiresAtMs = now + 60_000L
    )

    private fun cpeRequest(deviceId: String, section: String = "all") = OperationRequest(
        nonce = "cpe-${++nonceSeq}", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
        deviceId = deviceId, operation = OperationType.CPE_TELEMETRY_READ, params = OperationParams.CpeTelemetry(section),
        issuedAtMs = now, expiresAtMs = now + 60_000L
    )

    private fun httpDevice(id: String, port: Int) =
        PolicyDevice(id, "127.0.0.1", port, "http", "site-a", OperationType.ALL)

    // ------------------------------------------------------------------ ONT

    @Test
    fun huaweiOpticalFlowSucceedsWithTokenEcho() {
        val fx = VendorHttpFixture()
        val device = httpDevice("ont-huawei", fx.port)
        val p = policyFor(device)
        val handler = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-huawei" to OntProfile(OntVendor.HUAWEI)),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to handler)).dispatch(ontRequest("ont-huawei"))

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertEquals("-21.5", reading["rxDbm"])
        assertEquals("huawei", reading["vendor"])
        assertTrue("token must be echoed into the login form", fx.records.any { it.uri == "/login.cgi" && it.body.contains("onttoken=a1b2c3d4e5f60718") })
        assertFalse("secret must not leak", result.toString().contains("fixture-pass"))
    }

    @Test
    fun huaweiAuthFailureSanitized() {
        val fx = VendorHttpFixture()
        val device = httpDevice("ont-huawei", fx.port)
        val p = policyFor(device)
        val handler = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-huawei" to OntProfile(OntVendor.HUAWEI)),
            credentialProvider = creds(pass = "wrong-pass")
        )
        val result = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to handler)).dispatch(ontRequest("ont-huawei"))

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("auth-failed", (result as OperationResult.Failed).detail)
        assertFalse(result.toString().contains("wrong-pass"))
    }

    @Test
    fun zteOpticalFlowSucceeds() {
        val fx = VendorHttpFixture()
        val device = httpDevice("ont-zte", fx.port)
        val p = policyFor(device)
        val handler = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-zte" to OntProfile(OntVendor.ZTE)),
            credentialProvider = { id -> if (id == "ont-zte") DeviceCredential("admin", "fixture-pass".toCharArray()) else null }
        )
        val result = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to handler)).dispatch(ontRequest("ont-zte"))

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertEquals("-19.25", reading["rxDbm"])
        assertEquals("zte", reading["vendor"])
        assertTrue(fx.records.any { it.uri.startsWith("/login.gch") && it.body.contains("sessionid=zTok123") })
    }

    @Test
    fun ontWithoutProfileUnsupportedBeforeConnect() {
        val fx = VendorHttpFixture()
        val device = httpDevice("ont-unknown", fx.port)
        val p = policyFor(device)
        val handler = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = emptyMap(),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to handler)).dispatch(ontRequest("ont-unknown"))

        assertTrue(result is OperationResult.Failed)
        assertEquals("unsupported-model", (result as OperationResult.Failed).detail)
        assertTrue("no HTTP request may be made", fx.records.isEmpty())
    }

    @Test
    fun ontUnauthorizedDeniedBeforeConnect() {
        val fx = VendorHttpFixture()
        val device = httpDevice("ont-huawei", fx.port)
        val p = policyFor(device, ops = OperationType.ALL - OperationType.ONT_OPTICAL_READ)
        val handler = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-huawei" to OntProfile(OntVendor.HUAWEI)),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to handler)).dispatch(ontRequest("ont-huawei"))

        assertTrue(result is OperationResult.Denied)
        assertEquals(DenyReason.OPERATION_NOT_ALLOWED, (result as OperationResult.Denied).reason)
        assertTrue(fx.records.isEmpty())
    }

    // ------------------------------------------------------------------ CPE

    @Test
    fun ubiquitiTelemetrySucceeds() {
        val fx = VendorHttpFixture()
        val device = httpDevice("cpe-ubnt", fx.port)
        val p = policyFor(device)
        val handler = CpeTelemetryHandler(
            resolver = { p.device(it) },
            profiles = mapOf("cpe-ubnt" to CpeProfile(CpeVendor.UBIQUITI)),
            credentialProvider = creds(user = "admin")
        )
        val result = dispatcher(p, mapOf(OperationType.CPE_TELEMETRY_READ to handler)).dispatch(cpeRequest("cpe-ubnt"))

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertEquals("LabAP", reading["ssid"])
        assertEquals("-58", reading["signalDbm"])
        assertEquals("92.5", reading["ccq"])
        assertEquals("v8.7.0", reading["firmware"])
        assertFalse(result.toString().contains("fixture-pass"))
    }

    @Test
    fun tendaTelemetryWhitelistsAndNeverSurfacesWifiPassword() {
        val fx = VendorHttpFixture()
        val device = httpDevice("cpe-tenda", fx.port)
        val p = policyFor(device)
        val handler = CpeTelemetryHandler(
            resolver = { p.device(it) },
            profiles = mapOf("cpe-tenda" to CpeProfile(CpeVendor.TENDA)),
            credentialProvider = { DeviceCredential("", "fixture-pass".toCharArray()) }
        )
        val result = dispatcher(p, mapOf(OperationType.CPE_TELEMETRY_READ to handler)).dispatch(cpeRequest("cpe-tenda"))

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertEquals("TendaLab5G", reading["ssid5g"])
        assertEquals("WPA2-PSK", reading["security"])
        val joined = result.toString()
        assertFalse("wifiPwd value must never surface", joined.contains("must-not-leak"))
        assertFalse("wifiPwd_5G value must never surface", joined.contains("also-not-leak"))
        assertFalse("wifiPwd key must not be extracted", reading.keys.any { it.contains("Pwd", true) })
    }

    @Test
    fun tpLinkLegacyTelemetrySucceeds() {
        val fx = VendorHttpFixture()
        val device = httpDevice("cpe-tplink", fx.port)
        val p = policyFor(device)
        val handler = CpeTelemetryHandler(
            resolver = { p.device(it) },
            profiles = mapOf("cpe-tplink" to CpeProfile(CpeVendor.TPLINK_LEGACY)),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.CPE_TELEMETRY_READ to handler)).dispatch(cpeRequest("cpe-tplink"))

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertTrue("uptime expected in $reading", reading["uptime"]?.startsWith("3 days") == true)
        assertEquals("-55", reading["signalDbm"])
    }

    @Test
    fun mikrotikCpeWirelessSectionUsesBinaryPrint() {
        val ros = RosFixture()
        closables.add(Closeable { ros.close() })
        val device = PolicyDevice("cpe-mt", "127.0.0.1", ros.port, "tcp", "site-a", OperationType.ALL)
        val p = policyFor(device)
        val handler = CpeTelemetryHandler(
            resolver = { p.device(it) },
            profiles = mapOf("cpe-mt" to CpeProfile(CpeVendor.MIKROTIK)),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.CPE_TELEMETRY_READ to handler)).dispatch(cpeRequest("cpe-mt", "wireless"))

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertEquals(listOf("/interface/wireless/print"), ros.commands.toList())
        assertEquals("-57", reading["signal-strength"])
        assertEquals("2412", reading["frequency"])
    }

    @Test
    fun archerProfileUnsupportedBeforeConnect() {
        val fx = VendorHttpFixture()
        val device = httpDevice("cpe-archer", fx.port)
        val p = policyFor(device)
        val handler = CpeTelemetryHandler(
            resolver = { p.device(it) },
            profiles = mapOf("cpe-archer" to CpeProfile(CpeVendor.TPLINK_ARCHER)),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.CPE_TELEMETRY_READ to handler)).dispatch(cpeRequest("cpe-archer"))

        assertTrue(result is OperationResult.Failed)
        assertEquals("unsupported-model", (result as OperationResult.Failed).detail)
        assertTrue("Archer RSA/AES protocol must never be attempted", fx.records.isEmpty())
    }

    @Test
    fun cpeUnauthorizedDeniedBeforeConnect() {
        val fx = VendorHttpFixture()
        val device = httpDevice("cpe-ubnt", fx.port)
        val p = policyFor(device, ops = OperationType.ALL - OperationType.CPE_TELEMETRY_READ)
        val handler = CpeTelemetryHandler(
            resolver = { p.device(it) },
            profiles = mapOf("cpe-ubnt" to CpeProfile(CpeVendor.UBIQUITI)),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.CPE_TELEMETRY_READ to handler)).dispatch(cpeRequest("cpe-ubnt"))

        assertTrue(result is OperationResult.Denied)
        assertEquals(DenyReason.OPERATION_NOT_ALLOWED, (result as OperationResult.Denied).reason)
        assertTrue(fx.records.isEmpty())
    }

    @Test
    fun silentHttpServerTimesOutBounded() {
        val silent = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        closables.add(Closeable { runCatching { silent.close() } })
        val acceptor = Thread({
            try {
                while (true) {
                    val c = silent.accept()
                    Thread.sleep(10_000)
                    runCatching { c.close() }
                }
            } catch (_: Exception) {
            }
        }, "silent-http").apply { isDaemon = true; start() }
        @Suppress("UNUSED_EXPRESSION") acceptor

        val device = httpDevice("ont-huawei", silent.localPort)
        val p = policyFor(device)
        val handler = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-huawei" to OntProfile(OntVendor.HUAWEI)),
            credentialProvider = creds(),
            ioTimeoutMs = 500L
        )
        val started = System.nanoTime()
        try {
            handler.execute(ontRequest("ont-huawei"))
            fail("expected DriverFailureException timeout")
        } catch (e: DriverFailureException) {
            assertEquals("timeout", e.code)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("bounded by deadline, elapsed=$elapsedMs", elapsedMs < 4_000)
    }

    // ------------------------------------------------------------------ TLS

    @Test
    fun huaweiOverVerifiedTlsLoopbackSucceedsAndUntrustedFails() {
        val jniHome = System.getProperty("java.home") ?: ""
        val keytoolName = if (System.getProperty("os.name")?.lowercase()?.contains("win") == true) "keytool.exe" else "keytool"
        val keytool = Paths.get(jniHome, "bin", keytoolName)
        assumeTrue("keytool not available", Files.isRegularFile(keytool))

        val dir = Files.createTempDirectory("cpe-tls-fixture").toFile()
        val p12 = File(dir, "ont.p12")
        val proc = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "ont",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650",
            "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1",
            "-keystore", p12.absolutePath, "-storetype", "PKCS12",
            "-storepass", "testpass", "-keypass", "testpass"
        ).redirectErrorStream(true).start()
        proc.inputStream.readBytes()
        assertTrue(proc.waitFor(30, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, proc.exitValue())

        val ks = KeyStore.getInstance("PKCS12")
        p12.inputStream().use { ks.load(it, "testpass".toCharArray()) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, "testpass".toCharArray())
        val serverCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(ks)
        val trustCtx = SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }

        val fx = VendorHttpFixture(https = true, httpsConfigurator = HttpsConfigurator(serverCtx))
        val device = httpDevice("ont-huawei", fx.port)
        val p = policyFor(device)

        val trusted = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-huawei" to OntProfile(OntVendor.HUAWEI, useTls = true)),
            credentialProvider = creds(),
            sslContext = trustCtx
        )
        val ok = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to trusted)).dispatch(ontRequest("ont-huawei"))
        assertTrue("expected TLS Success got $ok", ok is OperationResult.Success)
        assertEquals("-21.5", (ok as OperationResult.Success).reading["rxDbm"])

        val untrusted = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-huawei" to OntProfile(OntVendor.HUAWEI, useTls = true)),
            credentialProvider = creds(),
            sslContext = null
        )
        val bad = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to untrusted))
            .dispatch(ontRequest("ont-huawei").copy(nonce = "ont-${++nonceSeq}"))
        assertTrue("untrusted cert must fail, got $bad", bad is OperationResult.Failed)
    }

    // --------------------------------------------------------------- parsers

    @Test
    fun profileAndCredentialEnvParsers() {
        val ont = parseOntProfiles("ont1=huawei, ont2=zte:tls, junk, ont3=bogus")
        assertEquals(2, ont.size)
        assertEquals(OntVendor.HUAWEI, ont["ont1"]?.vendor)
        assertEquals(true, ont["ont2"]?.useTls)
        val cpe = parseCpeProfiles("a=ubiquiti,b=archer:plain,c=mikrotik")
        assertEquals(CpeVendor.UBIQUITI, cpe["a"]?.vendor)
        assertEquals(CpeVendor.TPLINK_ARCHER, cpe["b"]?.vendor)
        assertEquals(false, cpe["b"]?.useTls)
        val credsParsed = parseCpeCredentials("ont1=admin:pw:with:colons,cpe1=:onlypass")
        assertEquals("admin" to "pw:with:colons", credsParsed["ont1"])
        assertEquals("" to "onlypass", credsParsed["cpe1"])
    }

    // ------------------------------------------------- E.3-B.1 false-success guards

    @Test
    fun ubiquitiHttp500StatusPageFailsNotEmptySuccess() {
        val fx = VendorHttpFixture()
        fx.ubiquiti500 = true
        val device = httpDevice("cpe-ubnt", fx.port)
        val p = policyFor(device)
        val handler = CpeTelemetryHandler(
            resolver = { p.device(it) },
            profiles = mapOf("cpe-ubnt" to CpeProfile(CpeVendor.UBIQUITI)),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.CPE_TELEMETRY_READ to handler)).dispatch(cpeRequest("cpe-ubnt"))
        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("http-500", (result as OperationResult.Failed).detail)
    }

    @Test
    fun huaweiOpticInfo500FailsNotEmptySuccess() {
        val fx = VendorHttpFixture()
        fx.huaweiInfo500 = true
        val device = httpDevice("ont-huawei", fx.port)
        val p = policyFor(device)
        val handler = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-huawei" to OntProfile(OntVendor.HUAWEI)),
            credentialProvider = creds()
        )
        val result = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to handler)).dispatch(ontRequest("ont-huawei"))
        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("http-500", (result as OperationResult.Failed).detail)
    }

    @Test
    fun ztePageWithoutRxFailsEmptyReading() {
        val fx = VendorHttpFixture()
        fx.zteNoRx = true
        val device = httpDevice("ont-zte", fx.port)
        val p = policyFor(device)
        val handler = OntOpticalHandler(
            resolver = { p.device(it) },
            profiles = mapOf("ont-zte" to OntProfile(OntVendor.ZTE)),
            credentialProvider = { id -> if (id == "ont-zte") DeviceCredential("admin", "fixture-pass".toCharArray()) else null }
        )
        val result = dispatcher(p, mapOf(OperationType.ONT_OPTICAL_READ to handler)).dispatch(ontRequest("ont-zte"))
        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("empty-reading", (result as OperationResult.Failed).detail)
    }
}
