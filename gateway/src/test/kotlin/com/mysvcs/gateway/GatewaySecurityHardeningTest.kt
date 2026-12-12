package com.mysvcs.gateway

import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory

/**
 * Phase 7C.2-D.4-B.2 audit hardening — synthetic loopback fixtures only:
 * loopback-only insecure-TLS gating, strict gateway identity checks,
 * RouterOS TLS hostname verification, policy-removal cancellation of
 * in-flight operations, and vault keyId binding / permission refusals /
 * rotation recovery semantics.
 */
class GatewaySecurityHardeningTest {

    @get:Rule val tmp = TemporaryFolder()

    private val http = HttpClient.newHttpClient()
    private var broker: RelayBroker? = null
    private var base: String = ""
    private val runtimes = mutableListOf<GatewayRuntime>()
    private val dispatchers = mutableListOf<OperationDispatcher>()

    @After
    fun tearDown() {
        runtimes.forEach { runCatching { it.stop() } }
        runtimes.clear()
        dispatchers.forEach { runCatching { it.shutdown() } }
        dispatchers.clear()
        runCatching { broker?.stop() }
        broker = null
    }

    // ------------------------------------------------------------ loopback gate

    @Test
    fun insecureTlsLoopbackGate() {
        assertTrue(isLoopbackHost("127.0.0.1"))
        assertTrue(isLoopbackHost("127.0.0.53"))
        assertTrue(isLoopbackHost("localhost"))
        assertTrue(isLoopbackHost("::1"))
        assertTrue(isLoopbackHost("[::1]"))
        assertFalse(isLoopbackHost("192.168.1.10"))
        assertFalse(isLoopbackHost("broker.example.com"))
        assertFalse(isLoopbackHost("0.0.0.0"))
        assertFalse(isLoopbackHost(null))
        assertFalse(isLoopbackHost(""))
    }

    // --------------------------------------------------------------- identity

    private fun snapshot(gatewayId: String, companyId: String = "lab-co") = GatewayConfigSnapshot(
        gatewayId = gatewayId, companyId = companyId, label = "gw", configVersion = 1,
        expiresAtMs = System.currentTimeMillis() + 3_600_000, devices = emptyList(),
        appliedAtMs = System.currentTimeMillis()
    )

    @Test
    fun trackerRejectsForeignGatewayIdentity() {
        val tracker = GatewayLinkTracker(expectedCompanyId = "lab-co", expectedGatewayId = "gw-mine")
        val result = tracker.onConfigApplied(snapshot(gatewayId = "gw-other"))
        assertEquals(ConfigApplyResult.REJECTED_IDENTITY, result)
        assertEquals(GatewayLinkState.CONFIG_REJECTED, tracker.state)
        assertFalse(tracker.isUsable(System.currentTimeMillis()))
    }

    @Test
    fun trackerRejectsForeignIdentityAtHello() {
        val tracker = GatewayLinkTracker(expectedCompanyId = "lab-co", expectedGatewayId = "gw-mine")
        tracker.onHelloOk(System.currentTimeMillis(), "gw-other", "lab-co", System.currentTimeMillis() + 3_600_000)
        assertEquals(GatewayLinkState.CONFIG_REJECTED, tracker.state)
    }

    @Test
    fun trackerAcceptsOwnIdentity() {
        val tracker = GatewayLinkTracker(expectedCompanyId = "lab-co", expectedGatewayId = "gw-mine")
        assertEquals(ConfigApplyResult.APPLIED, tracker.onConfigApplied(snapshot(gatewayId = "gw-mine")))
    }

    // ------------------------------------------- dispatcher targeted cancel

    private fun unitPolicy() = GatewayPolicy(
        gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a", policyVersion = 1,
        policyExpiresAtMs = System.currentTimeMillis() + 3_600_000,
        appliedAtMs = System.currentTimeMillis(),
        devices = listOf(
            PolicyDevice("dev-a", "127.0.0.1", 8728, "tcp", "site-a", OperationType.ALL),
            PolicyDevice("dev-b", "127.0.0.1", 8728, "tcp", "site-a", OperationType.ALL)
        ),
        allowedOps = OperationType.ALL, maxConcurrentOps = 4, opTimeoutMs = 30_000
    )

    private fun blockingHandler(entered: CountDownLatch): OperationHandler = object : OperationHandler {
        override fun execute(request: OperationRequest): Map<String, String> {
            entered.countDown()
            try {
                CountDownLatch(1).await()
            } catch (_: InterruptedException) {
                throw DriverFailureException("cancelled")
            }
            return emptyMap()
        }
    }

    @Test
    fun cancelActiveWhereCancelsOnlyMatchingDevice() {
        val enteredA = CountDownLatch(1)
        val enteredB = CountDownLatch(1)
        val handler = object : OperationHandler {
            override fun execute(request: OperationRequest): Map<String, String> {
                (if (request.deviceId == "dev-a") enteredA else enteredB).countDown()
                try {
                    CountDownLatch(1).await()
                } catch (_: InterruptedException) {
                    throw DriverFailureException("cancelled")
                }
                return emptyMap()
            }
        }
        val d = OperationDispatcher(
            policyProvider = { unitPolicy() },
            handlers = mapOf(OperationType.ROUTEROS_READ to handler)
        ).also { dispatchers.add(it) }
        fun req(device: String, nonce: String) = OperationRequest(
            nonce = nonce, gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
            deviceId = device, operation = OperationType.ROUTEROS_READ,
            params = OperationParams.RouterOsRead("/interface/ethernet"),
            issuedAtMs = System.currentTimeMillis(), expiresAtMs = System.currentTimeMillis() + 60_000
        )
        val pool = Executors.newFixedThreadPool(2)
        try {
            val fa = pool.submit<OperationResult> { d.dispatch(req("dev-a", "n-a")) }
            val fb = pool.submit<OperationResult> { d.dispatch(req("dev-b", "n-b")) }
            assertTrue(enteredA.await(5, TimeUnit.SECONDS))
            assertTrue(enteredB.await(5, TimeUnit.SECONDS))
            d.cancelActiveWhere { deviceId, _ -> deviceId == "dev-a" }
            val ra = fa.get(5, TimeUnit.SECONDS)
            assertTrue("dev-a cancelled, got $ra", ra is OperationResult.Failed)
            assertEquals("cancelled", (ra as OperationResult.Failed).detail)
            assertFalse("dev-b must still be running", fb.isDone)
            d.cancelActive()
            assertTrue(fb.get(5, TimeUnit.SECONDS) is OperationResult.Failed)
        } finally {
            pool.shutdownNow()
        }
    }

    // ------------------------------------------- live policy-removal cancel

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

    @Test
    fun policyUpdateRemovingOperationCancelsInFlight() {
        val b = RelayBroker(
            BrokerConfig(
                bindHost = "127.0.0.1", port = 0, adminToken = "test-admin-token",
                tokenTtlMs = 3_600_000, staleAfterMs = 1_200, auditSink = { }
            )
        )
        val port = b.start()
        broker = b
        base = "http://127.0.0.1:$port"
        val (code, enrollBody) = adminPost(
            "/admin/enroll",
            """{"companyId":"lab-co","siteId":"site-a","label":"field-gw","allowedOps":["routeros_read"],"policyTtlMs":3600000,"maxConcurrentOps":4,"opTimeoutMs":20000,"devices":[{"host":"127.0.0.1","port":8728,"proto":"tcp","deviceId":"dev-router","siteId":"site-a","ops":["routeros_read"]}]}"""
        )
        assertEquals(201, code)
        val enroll = GatewayJson.asObject(GatewayJson.parse(enrollBody))!!
        val gatewayId = GatewayJson.str(enroll, "gatewayId")!!
        val token = GatewayJson.str(enroll, "token")!!

        val entered = CountDownLatch(1)
        val rt = GatewayRuntime(
            GatewayRuntime.GatewayRuntimeConfig(
                brokerWsUrl = "ws://127.0.0.1:${b.actualWsPort}/ws",
                token = token, gatewayId = gatewayId, expectedCompanyId = "lab-co",
                label = "field-gw", heartbeatIntervalMs = 200, staleAfterMs = 1_500,
                maxConfigAgeMs = 60_000L, reconnectBaseMs = 50, reconnectCapMs = 200,
                connectTimeoutMs = 3_000,
                operationHandlers = mapOf(OperationType.ROUTEROS_READ to blockingHandler(entered))
            )
        )
        runtimes.add(rt)
        rt.start()
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline && !rt.isUsable()) Thread.sleep(25)
        assertTrue("gateway usable", rt.isUsable())

        val pool = Executors.newSingleThreadExecutor()
        try {
            val request = OperationRequest(
                nonce = "policy-removal-nonce", gatewayId = gatewayId, companyId = "lab-co", siteId = "site-a",
                deviceId = "dev-router", operation = OperationType.ROUTEROS_READ,
                params = OperationParams.RouterOsRead("/interface/ethernet"),
                issuedAtMs = System.currentTimeMillis(), expiresAtMs = System.currentTimeMillis() + 60_000
            )
            val future = pool.submit<OperationResult> { rt.dispatchOperation(request) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            // Policy update removes routeros_read from the allowlist (device stays).
            val (pcode, _) = adminPost(
                "/admin/policy",
                """{"gatewayId":"$gatewayId","allowedOps":["snmp_get"]}"""
            )
            assertEquals(200, pcode)
            val result = future.get(10, TimeUnit.SECONDS)
            assertTrue("in-flight op must be cancelled by policy removal, got $result",
                result is OperationResult.Failed)
            assertEquals("cancelled", (result as OperationResult.Failed).detail)
        } finally {
            pool.shutdownNow()
        }
    }

    // ---------------------------------------------------------- vault hardening

    @Test
    fun vaultKeyIdMismatchRefusesLoadAfterInterruptedRotation() {
        val vaultFile = File(tmp.root, "v.json")
        val keyFile = File(tmp.root, "v.key")
        val pass = "vault-pass".toCharArray()
        val v = GatewayCredentialVault.createEmpty()
        v.put(CredentialScope("lab-co", "site-a", "dev-1", "snmp"), "", "comm-A".toCharArray())
        GatewayCredentialVault.writeWrappedKeyFile(keyFile, v, pass)
        v.save(vaultFile)

        // Simulate rotation crash: vault resealed+saved under NEW master, key file still OLD.
        v.rotateMaster()
        v.save(vaultFile)
        try {
            GatewayCredentialVault.load(vaultFile, keyFile, pass)
            fail("keyId mismatch must refuse load")
        } catch (_: Exception) {
        }
    }

    @Test
    fun vaultRotationBakPairRestoresPreRotationState() {
        val vaultFile = File(tmp.root, "v2.json")
        val keyFile = File(tmp.root, "v2.key")
        val pass = "vault-pass".toCharArray()
        val v = GatewayCredentialVault.createEmpty()
        v.put(CredentialScope("lab-co", "site-a", "dev-1", "snmp"), "", "comm-B".toCharArray())
        GatewayCredentialVault.writeWrappedKeyFile(keyFile, v, pass)
        v.save(vaultFile)
        // CLI rotate snapshots the pair before mutating.
        val vaultBak = File(tmp.root, "v2.json.bak")
        val keyBak = File(tmp.root, "v2.key.bak")
        vaultFile.copyTo(vaultBak, overwrite = true)
        keyFile.copyTo(keyBak, overwrite = true)

        v.rotateMaster()
        v.save(vaultFile)
        GatewayCredentialVault.writeWrappedKeyFile(keyFile, v, pass)
        val rotated = GatewayCredentialVault.load(vaultFile, keyFile, pass)
        assertEquals("comm-B", String(rotated.open(CredentialScope("lab-co", "site-a", "dev-1", "snmp"))!!.secret))

        // Restore pre-rotation pair.
        vaultBak.copyTo(vaultFile, overwrite = true)
        keyBak.copyTo(keyFile, overwrite = true)
        val restored = GatewayCredentialVault.load(vaultFile, keyFile, pass)
        assertEquals("comm-B", String(restored.open(CredentialScope("lab-co", "site-a", "dev-1", "snmp"))!!.secret))
    }

    @Test
    fun vaultRefusesGroupReadableFilesOnPosix() {
        val st = runCatching { Files.getPosixFilePermissions(tmp.root.toPath()) }.exceptionOrNull()
        assumeTrue("POSIX permissions unsupported here", st == null)
        val vaultFile = File(tmp.root, "v3.json")
        val keyFile = File(tmp.root, "v3.key")
        val pass = "vault-pass".toCharArray()
        val v = GatewayCredentialVault.createEmpty()
        v.put(CredentialScope("lab-co", "site-a", "dev-1", "snmp"), "", "comm-C".toCharArray())
        GatewayCredentialVault.writeWrappedKeyFile(keyFile, v, pass)
        v.save(vaultFile)
        // Make the key file group-readable: load must refuse before unwrapping.
        Files.setPosixFilePermissions(
            keyFile.toPath(),
            java.nio.file.attribute.PosixFilePermissions.fromString("rw-r-----")
        )
        try {
            GatewayCredentialVault.load(vaultFile, keyFile, pass)
            fail("group-readable key file must be refused")
        } catch (_: Exception) {
        } finally {
            Files.setPosixFilePermissions(
                keyFile.toPath(),
                java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")
            )
        }
        // Restored permissions load again.
        val loaded = GatewayCredentialVault.load(vaultFile, keyFile, pass)
        assertEquals("comm-C", String(loaded.open(CredentialScope("lab-co", "site-a", "dev-1", "snmp"))!!.secret))
    }

    // ------------------------------------------------------- RouterOS TLS host

    private fun makeP12(dir: File, name: String, dname: String, san: String): File {
        val jniHome = System.getProperty("java.home") ?: ""
        val keytoolName = if (System.getProperty("os.name")?.lowercase()?.contains("win") == true) "keytool.exe" else "keytool"
        val keytool = Paths.get(jniHome, "bin", keytoolName)
        assumeTrue("keytool not available", Files.isRegularFile(keytool))
        val p12 = File(dir, name)
        val proc = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "ros",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650",
            "-dname", dname, "-ext", san,
            "-keystore", p12.absolutePath, "-storetype", "PKCS12",
            "-storepass", "testpass", "-keypass", "testpass"
        ).redirectErrorStream(true).start()
        proc.inputStream.readBytes()
        assertTrue(proc.waitFor(30, TimeUnit.SECONDS))
        assertEquals(0, proc.exitValue())
        return p12
    }

    private fun contexts(p12: File): Pair<SSLContext, SSLContext> {
        val ks = KeyStore.getInstance("PKCS12")
        p12.inputStream().use { ks.load(it, "testpass".toCharArray()) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, "testpass".toCharArray())
        val serverCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(ks)
        val trustCtx = SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }
        return serverCtx to trustCtx
    }

    /** Minimal RouterOS-binary server behind a TLS listener. */
    private inner class TlsRosServer(ctx: SSLContext) : AutoCloseable {
        // RouterOS TLS is selected by port 8729 in the handler; bind it explicitly.
        val serverSocket: SSLServerSocket =
            (ctx.serverSocketFactory.createServerSocket(8729, 50, InetAddress.getByName("127.0.0.1")) as SSLServerSocket)
        val port: Int get() = serverSocket.localPort
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client = try { serverSocket.accept() } catch (_: Exception) { break }
                try {
                    client.soTimeout = 5_000
                    val input = client.getInputStream()
                    val output = client.getOutputStream()
                    while (true) {
                        val sentence = RouterOsWire.readSentence(input) ?: break
                        if (sentence.type == "/login") {
                            output.write(RouterOsWire.encodeSentence(listOf("!done")))
                            output.flush()
                        } else {
                            output.write(RouterOsWire.encodeSentence(listOf("!re", "=version=7.15.3")))
                            output.write(RouterOsWire.encodeSentence(listOf("!done")))
                            output.flush()
                            break
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    runCatching { client.close() }
                }
            }
        }, "fixture-ros-tls").apply { isDaemon = true; start() }

        override fun close() {
            running = false
            runCatching { serverSocket.close() }
        }
    }

    private fun rosTlsHandler(port: Int, trustCtx: SSLContext): RouterOsReadHandler =
        RouterOsReadHandler(
            resolver = DeviceEndpointResolver { id ->
                PolicyDevice(id, "127.0.0.1", 8729, "tcp", "site-a", setOf(OperationType.ROUTEROS_READ))
            },
            username = "fixture-admin",
            passwordProvider = { _ -> "fixture-pass".toCharArray() },
            ioTimeoutMs = 3_000,
            connectTimeoutMs = 2_000,
            sslContext = trustCtx
        )

    @Test
    fun routerOsTlsRejectsTrustedCertIssuedForWrongHost() {
        val dir = Files.createTempDirectory("ros-tls-wrong").toFile()
        val p12 = makeP12(dir, "wrong.p12", "CN=wrong.example", "SAN=dns:wrong.example")
        val (serverCtx, trustCtx) = contexts(p12)
        TlsRosServer(serverCtx).use { server ->
            val handler = rosTlsHandler(server.port, trustCtx)
            val request = OperationRequest(
                nonce = "ros-tls-wrong", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
                deviceId = "dev-router", operation = OperationType.ROUTEROS_READ,
                params = OperationParams.RouterOsRead("/interface/ethernet"),
                issuedAtMs = System.currentTimeMillis(), expiresAtMs = System.currentTimeMillis() + 60_000
            )
            try {
                handler.execute(request)
                fail("cert issued for wrong.example must fail hostname verification against 127.0.0.1")
            } catch (e: DriverFailureException) {
                assertEquals("connect-failed", e.code) // TLS handshake (hostname) failure at connect
            }
        }
    }

    @Test
    fun routerOsTlsAcceptsCertWithMatchingIpSan() {
        val dir = Files.createTempDirectory("ros-tls-ok").toFile()
        val p12 = makeP12(dir, "ok.p12", "CN=127.0.0.1", "SAN=ip:127.0.0.1")
        val (serverCtx, trustCtx) = contexts(p12)
        TlsRosServer(serverCtx).use { server ->
            val handler = rosTlsHandler(server.port, trustCtx)
            val request = OperationRequest(
                nonce = "ros-tls-ok", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
                deviceId = "dev-router", operation = OperationType.ROUTEROS_READ,
                params = OperationParams.RouterOsRead("/interface/ethernet"),
                issuedAtMs = System.currentTimeMillis(), expiresAtMs = System.currentTimeMillis() + 60_000
            )
            val reading = handler.execute(request)
            assertEquals("7.15.3", reading["version"])
        }
    }
}
