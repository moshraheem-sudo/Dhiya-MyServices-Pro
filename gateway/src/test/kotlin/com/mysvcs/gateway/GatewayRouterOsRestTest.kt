package com.mysvcs.gateway

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import java.util.Base64
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory

/**
 * Phase 7C.2-D.4-C.2 — synthetic loopback RouterOS REST fixtures.
 * Plain-socket fixture (TLS bypassed by connector injection, like the CPE
 * tests) proves method/path/auth/redirect behavior; real-TLS fixture with
 * keytool certificates proves HTTPS hostname verification.
 */
class GatewayRouterOsRestTest {

    private val agents = mutableListOf<AutoCloseable>()
    @After fun cleanup() { agents.forEach { runCatching { it.close() } }; agents.clear() }

    private inner class RestFixture : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val connections = AtomicInteger(0)
        val requests = Collections.synchronizedList(mutableListOf<Triple<String, String, String?>>())
        @Volatile var status = 200
        @Volatile var body = "[{\"name\":\"ether1\",\"running\":\"true\"},{\"name\":\"ether2\",\"running\":\"false\"}]"
        @Volatile var location: String? = null
        @Volatile var silent = false
        @Volatile private var running = true

        val thread = Thread({
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                connections.incrementAndGet()
                Thread({
                    try {
                        client.soTimeout = 5_000
                        val input = client.getInputStream().bufferedReader()
                        val requestLine = input.readLine() ?: run { client.close(); return@Thread }
                        val parts = requestLine.split(" ")
                        var auth: String? = null
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.lowercase().startsWith("authorization:")) auth = line.substringAfter(':').trim()
                        }
                        requests.add(Triple(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" }, auth))
                        if (!silent) {
                            val payload = body.toByteArray(Charsets.UTF_8)
                            val head = buildString {
                                append("HTTP/1.1 $status X\r\n")
                                append("Content-Type: application/json\r\n")
                                append("Content-Length: ${payload.size}\r\n")
                                location?.let { append("Location: $it\r\n") }
                                append("Connection: close\r\n\r\n")
                            }
                            client.getOutputStream().write(head.toByteArray(Charsets.US_ASCII))
                            client.getOutputStream().write(payload)
                            client.getOutputStream().flush()
                        } else {
                            Thread.sleep(10_000)
                        }
                    } catch (_: Exception) {
                    } finally {
                        runCatching { client.close() }
                    }
                }).apply { isDaemon = true }.start()
            }
        }, "fixture-ros-rest").apply { isDaemon = true; start() }

        override fun close() { running = false; runCatching { socket.close() } }
    }

    private fun fixture(): RestFixture = RestFixture().also { agents.add(it) }

    private val plainConnector: (host: String, port: Int, useTls: Boolean, timeoutMs: Int, sslContext: SSLContext?) -> Socket =
        { h, p, _, t, _ -> Socket().apply { connect(InetSocketAddress(h, p), t.coerceAtLeast(1)) } }

    private fun handler(
        port: Int,
        sslContext: SSLContext? = null,
        connector: ((String, Int, Boolean, Int, SSLContext?) -> Socket)? = plainConnector,
        allowlists: Map<String, List<String>> = mapOf("dev-ros" to listOf("/rest/system", "/rest/ppp/active", "/rest/interface")),
        password: String? = "fixture-pass",
        proto: String = "http"
    ): RouterOsRestReadHandler = RouterOsRestReadHandler(
        resolver = DeviceEndpointResolver { id -> PolicyDevice(id, "127.0.0.1", port, proto, "site-a", setOf(OperationType.ROUTEROS_REST_READ)) },
        usernameProvider = { _ -> "fixture-admin" },
        passwordProvider = { _ -> password?.toCharArray() },
        endpointAllowlists = allowlists,
        ioTimeoutMs = 3_000,
        connectTimeoutMs = 2_000,
        sslContext = sslContext,
        httpConnector = connector ?: { h, p, u, t, ctx -> GatewayHttpSession.defaultConnect(h, p, u, t, ctx) }
    )

    private fun request(path: String, query: String? = null) = OperationRequest(
        nonce = "ros-rest-${System.nanoTime()}", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
        deviceId = "dev-ros", operation = OperationType.ROUTEROS_REST_READ,
        params = OperationParams.RouterOsRestRead(path, query),
        issuedAtMs = System.currentTimeMillis(), expiresAtMs = System.currentTimeMillis() + 60_000
    )

    private fun expectFailure(code: String, block: () -> Unit) {
        try {
            block()
            fail("expected DriverFailureException($code)")
        } catch (e: DriverFailureException) {
            assertEquals(code, e.code)
        }
    }

    @Test
    fun getSucceedsWithBasicAuthAndQuery() {
        val fx = fixture()
        val out = handler(fx.port).execute(request("/rest/interface", "name=ether1"))
        assertEquals("2", out["rows"])
        assertEquals("ether1", out["0.name"])
        assertEquals("true", out["0.running"])
        assertEquals("ether2", out["1.name"])
        assertEquals(1, fx.requests.size)
        val (method, path, auth) = fx.requests[0]
        assertEquals("GET", method)
        assertEquals("/rest/interface?name=ether1", path)
        val expected = "Basic " + Base64.getEncoder()
            .encodeToString("fixture-admin:fixture-pass".toByteArray(Charsets.UTF_8))
        assertEquals(expected, auth)
    }

    @Test
    fun singleObjectResponseFlattenedUnprefixed() {
        val fx = fixture()
        fx.body = "{\"version\":\"7.15.3\",\"cpu-load\":\"4\"}"
        val out = handler(fx.port).execute(request("/rest/system/resource"))
        assertEquals("1", out["rows"])
        assertEquals("7.15.3", out["version"])
        assertEquals("4", out["cpu-load"])
    }

    @Test
    fun nonAllowlistedPathDeniedWithoutNetwork() {
        val fx = fixture()
        expectFailure("endpoint-not-allowed") {
            handler(fx.port).execute(request("/rest/ip/firewall/filter"))
        }
        assertEquals(0, fx.connections.get())
    }

    @Test
    fun missingDeviceAllowlistFailsClosedWithoutNetwork() {
        val fx = fixture()
        expectFailure("endpoint-not-allowed") {
            handler(fx.port, allowlists = emptyMap()).execute(request("/rest/system/resource"))
        }
        assertEquals(0, fx.connections.get())
    }

    @Test
    fun segmentBoundaryAndTraversalShapesDenied() {
        assertTrue(RouterOsRestReadHandler.routerOsRestPathAllowed("/rest/system/resource", listOf("/rest/system")))
        assertTrue(!RouterOsRestReadHandler.routerOsRestPathAllowed("/rest/systemX", listOf("/rest/system")))
        assertTrue(!RouterOsRestReadHandler.routerOsRestPathAllowed("/rest/system/../ppp/active", listOf("/rest/system")))
        assertTrue(!RouterOsRestReadHandler.routerOsRestPathAllowed("/rest/system/%2e%2e/ppp", listOf("/rest/system")))
    }

    @Test
    fun redirectRefusedAndNotFollowed() {
        val fx = fixture()
        fx.status = 302
        fx.location = "https://127.0.0.1:$fx.port/rest/system/resource"
        fx.body = ""
        expectFailure("redirect-rejected") {
            handler(fx.port).execute(request("/rest/system/resource"))
        }
        assertEquals("exactly one request; redirect never followed", 1, fx.requests.size)
    }

    @Test
    fun authFailureAndHttpErrorMapped() {
        val fx = fixture()
        fx.status = 401; fx.body = "{\"detail\":\"unauthorized\"}"
        expectFailure("auth-failed") { handler(fx.port).execute(request("/rest/system/resource")) }
        fx.status = 500; fx.body = "boom"
        expectFailure("http-error") { handler(fx.port).execute(request("/rest/system/resource")) }
        fx.status = 200; fx.body = "{\"error\":\"bad command\"}"
        expectFailure("device-error") { handler(fx.port).execute(request("/rest/system/resource")) }
    }

    @Test
    fun missingCredentialAndWrongProtoFailWithoutNetwork() {
        val fx = fixture()
        expectFailure("unconfigured") {
            handler(fx.port, password = null).execute(request("/rest/system/resource"))
        }
        expectFailure("device-proto-mismatch") {
            handler(fx.port, proto = "tcp").execute(request("/rest/system/resource"))
        }
        assertEquals(0, fx.connections.get())
    }

    @Test
    fun deadlineBoundsSilentServer() {
        val fx = fixture()
        fx.silent = true
        val h = handler(fx.port)
        val started = System.currentTimeMillis()
        expectFailure("timeout") {
            h.execute(request("/rest/system/resource"), started + 500)
        }
        val elapsed = System.currentTimeMillis() - started
        assertTrue("elapsed ${elapsed}ms bounded by 500ms deadline", elapsed < 2_500)
    }

    @Test
    fun paramsValidationRejectsWriteShapes() {
        assertNull(OperationParams.RouterOsRestRead("/rest/system/resource").validate())
        assertNotNull(OperationParams.RouterOsRestRead("/system/resource").validate())
        assertNotNull(OperationParams.RouterOsRestRead("/rest/system/%2e%2e/ppp").validate())
        assertNotNull(OperationParams.RouterOsRestRead("/rest/system/resource?x=1").validate())
        assertNotNull(OperationParams.RouterOsRestRead("/rest/system/resource", "a=b\nSet-Cookie: x").validate())
    }

    @Test
    fun factoryRegistersRestSeparateFromBinary() {
        val resolver = DeviceEndpointResolver { id ->
            PolicyDevice(id, "127.0.0.1", 443, "http", "site-a", setOf(OperationType.ROUTEROS_READ, OperationType.ROUTEROS_REST_READ))
        }
        val both = GatewayDeviceDrivers.readOnlyHandlers(
            resolver = resolver,
            routerOsUsername = "admin",
            routerOsPasswordProvider = { _ -> "pw".toCharArray() },
            routerOsRestEnabled = true,
            routerOsRestUsernameProvider = { _ -> "admin" },
            routerOsRestPasswordProvider = { _ -> "pw".toCharArray() },
            routerOsRestEndpointAllowlists = mapOf("dev-ros" to listOf("/rest/system"))
        )
        assertTrue(both.containsKey(OperationType.ROUTEROS_READ))
        assertTrue(both.containsKey(OperationType.ROUTEROS_REST_READ))
        val binaryOnly = GatewayDeviceDrivers.readOnlyHandlers(
            resolver = resolver,
            routerOsUsername = "admin",
            routerOsPasswordProvider = { _ -> "pw".toCharArray() }
        )
        assertTrue(!binaryOnly.containsKey(OperationType.ROUTEROS_REST_READ))
    }

    @Test
    fun vaultScopedRouterOsRestCredentials() {
        val vault = GatewayCredentialVault.createEmpty()
        vault.put(CredentialScope("lab-co", "site-a", "dev-ros", "routeros-rest"), "rest-admin", "rest-pass".toCharArray())
        val pol = GatewayPolicy(
            gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a", policyVersion = 1,
            policyExpiresAtMs = System.currentTimeMillis() + 3_600_000,
            appliedAtMs = System.currentTimeMillis(),
            devices = listOf(PolicyDevice("dev-ros", "127.0.0.1", 443, "http", "site-a", setOf(OperationType.ROUTEROS_REST_READ))),
            allowedOps = setOf(OperationType.ROUTEROS_REST_READ),
            maxConcurrentOps = 4, opTimeoutMs = 5_000
        )
        val providers = VaultCredentialProviders(vault) { pol }
        assertEquals("rest-admin", providers.usernameProvider("routeros-rest")("dev-ros"))
        assertEquals("rest-pass", String(providers.secretProvider("routeros-rest")("dev-ros")!!))
        // No cross-protocol fallback: binary scope has no entry for this device.
        assertNull(providers.secretProvider("routeros")("dev-ros"))
    }

    // ------------------------------------------------------------ real TLS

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

    private inner class TlsRestServer(ctx: SSLContext) : AutoCloseable {
        val serverSocket: SSLServerSocket =
            (ctx.serverSocketFactory.createServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) as SSLServerSocket)
        val port: Int get() = serverSocket.localPort
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client = try { serverSocket.accept() } catch (_: Exception) { break }
                try {
                    client.soTimeout = 5_000
                    val input = client.getInputStream().bufferedReader()
                    input.readLine()
                    while (true) { val l = input.readLine() ?: break; if (l.isEmpty()) break }
                    val payload = "[{\"version\":\"7.15.3\"}]".toByteArray(Charsets.UTF_8)
                    val out = client.getOutputStream()
                    out.write("HTTP/1.1 200 X\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    out.write(payload); out.flush()
                } catch (_: Exception) {
                } finally {
                    runCatching { client.close() }
                }
            }
        }, "fixture-ros-rest-tls").apply { isDaemon = true; start() }

        override fun close() { running = false; runCatching { serverSocket.close() } }
    }

    @Test
    fun tlsRejectsTrustedCertIssuedForWrongHost() {
        val dir = Files.createTempDirectory("ros-rest-wrong").toFile()
        val p12 = makeP12(dir, "wrong.p12", "CN=wrong.example", "SAN=dns:wrong.example")
        val (serverCtx, trustCtx) = contexts(p12)
        TlsRestServer(serverCtx).use { server ->
            expectFailure("connect-failed") {
                handler(server.port, sslContext = trustCtx, connector = null)
                    .execute(request("/rest/system/resource"))
            }
        }
    }

    @Test
    fun tlsAcceptsCertWithMatchingIpSan() {
        val dir = Files.createTempDirectory("ros-rest-ok").toFile()
        val p12 = makeP12(dir, "ok.p12", "CN=127.0.0.1", "SAN=ip:127.0.0.1")
        val (serverCtx, trustCtx) = contexts(p12)
        TlsRestServer(serverCtx).use { server ->
            val out = handler(server.port, sslContext = trustCtx, connector = null)
                .execute(request("/rest/system/resource"))
            assertEquals("7.15.3", out["version"])
        }
    }
}
