package com.example

import com.example.noc.transport.ConfigurableRelayTransport
import com.example.noc.transport.RelayConnectionTracker
import com.example.noc.transport.RelayEndpointConfig
import com.example.noc.transport.RemoteOperationClient
import com.example.noc.transport.RemoteOperationOutcome
import com.example.noc.transport.RemoteOperationParams
import com.example.noc.transport.RemoteOperationRequest
import com.mysvcs.gateway.DeviceEndpointResolver
import com.mysvcs.gateway.GatewayDeviceDrivers
import com.mysvcs.gateway.GatewayRuntime
import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import java.time.Duration
import java.util.Base64
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory

/**
 * Phase 7C.2-E.2-B — RouterOS REST over VERIFIED TLS, full real chain:
 * Android RemoteOperationClient -> real RelayBroker -> real GatewayRuntime
 * -> real RouterOsRestReadHandler (HTTPS endpoint identification) ->
 * synthetic TLS device fixture (keytool cert, IP SAN) -> Android outcome.
 *
 * Plain JUnit (not Robolectric): Robolectric's sandbox cannot host a TLS
 * server socket (Conscrypt module access and SunJSSE class-init both fail
 * in-sandbox). A real org.json test dependency supplies JSON parsing.
 * The non-TLS REST failure states are covered in NocPhase7C2E2BTest.
 */
class NocPhase7C2E2BRestTlsTest {

    private val envs = mutableListOf<Env>()
    @After fun tearDown() { envs.forEach { runCatching { it.close() } }; envs.clear() }

    private fun makeP12(dir: File, name: String, san: String): File {
        val keytoolName = if (System.getProperty("os.name")?.lowercase()?.contains("win") == true) "keytool.exe" else "keytool"
        val keytool = Paths.get(System.getProperty("java.home") ?: "", "bin", keytoolName)
        assumeTrue("keytool not available", Files.isRegularFile(keytool))
        val p12 = File(dir, name)
        val proc = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "ros",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650",
            "-dname", "CN=127.0.0.1", "-ext", san,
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
        val requests = Collections.synchronizedList(mutableListOf<Triple<String, String, String?>>())
        @Volatile var serverError: String? = null
        @Volatile var body = "[{\"version\":\"7.15.3\",\"cpu-load\":\"4\",\"password\":\"LEAKME\"}]"
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client = try { serverSocket.accept() } catch (_: Exception) { break }
                try {
                    client.soTimeout = 5_000
                    val input = client.getInputStream().bufferedReader()
                    val line = input.readLine() ?: run { client.close(); return@Thread }
                    val parts = line.split(" ")
                    var auth: String? = null
                    while (true) { val l = input.readLine() ?: break; if (l.isEmpty()) break
                        if (l.lowercase().startsWith("authorization:")) auth = l.substringAfter(':').trim() }
                    requests.add(Triple(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" }, auth))
                    val payload = body.toByteArray(Charsets.UTF_8)
                    val out = client.getOutputStream()
                    out.write("HTTP/1.1 200 X\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    out.write(payload); out.flush()
                    // Orderly TLS close: abrupt SSLSocket.close() right after
                    // flush can surface as a client-side transport failure
                    // under load (full-suite runs). Send close_notify, then
                    // drain until the client closes before closing here.
                    runCatching { client.shutdownOutput() }
                    runCatching { client.soTimeout = 2_000; while (input.read() >= 0) { } }
                } catch (ex: Exception) {
                    serverError = ex.toString()
                } finally { runCatching { client.close() } }
            }
        }, "e2eb-rest-tls").apply { isDaemon = true; start() }
        override fun close() { running = false; runCatching { serverSocket.close() } }
    }

    private inner class Env(trustWrong: Boolean) : AutoCloseable {
        val tmpDir: File = Files.createTempDirectory("e2eb-rest-tls").toFile()
        val deviceP12: File = makeP12(tmpDir, "device.p12", "san=ip:127.0.0.1")
        val ctxPair = contexts(deviceP12)
        val trust: SSLContext = if (trustWrong) {
            contexts(makeP12(tmpDir, "other.p12", "san=ip:127.0.0.1")).second
        } else ctxPair.second
        val rest = TlsRestServer(ctxPair.first)

        val broker = RelayBroker(BrokerConfig(bindHost = "127.0.0.1", port = 0, adminToken = "test-admin-token", auditSink = {}))
        val httpPort: Int = broker.start()
        val http = HttpClient.newHttpClient()
        lateinit var gatewayId: String
        lateinit var token: String
        val runtimeRef = AtomicReference<GatewayRuntime?>(null)
        var runtime: GatewayRuntime? = null
        val tracker = RelayConnectionTracker()
        lateinit var client: RemoteOperationClient

        init {
            val (code, body) = adminPost(
                "/admin/enroll",
                """{"companyId":"lab-co","siteId":"site-a","label":"e2eb-rest-gw",""" +
                    """"allowedOps":["routeros_rest_read"],""" +
                    """"policyTtlMs":3600000,"maxConcurrentOps":4,"opTimeoutMs":5000,""" +
                    """"devices":[""" +
                    """{"host":"127.0.0.1","port":${rest.port},"proto":"http","deviceId":"dev-rest","siteId":"site-a","ops":["routeros_rest_read"]}]}"""
            )
            assertEquals("enroll failed: $body", 201, code)
            val enrolled = org.json.JSONObject(body)
            gatewayId = enrolled.getString("gatewayId")
            token = enrolled.getString("token")

            val resolver = DeviceEndpointResolver { id -> runtimeRef.get()?.policySnapshot()?.device(id) }
            val handlers = GatewayDeviceDrivers.readOnlyHandlers(
                resolver = resolver,
                routerOsSslContext = trust,
                routerOsRestEnabled = true,
                routerOsRestUsernameProvider = { _ -> "fixture-admin" },
                routerOsRestPasswordProvider = { _ -> "fixture-pass".toCharArray() },
                routerOsRestEndpointAllowlists = mapOf("dev-rest" to listOf("/rest/system/resource"))
            )
            val rt = GatewayRuntime(
                GatewayRuntime.GatewayRuntimeConfig(
                    brokerWsUrl = "ws://127.0.0.1:${broker.actualWsPort}/ws",
                    token = token, gatewayId = gatewayId, expectedCompanyId = "lab-co",
                    label = "e2eb-rest-gw", heartbeatIntervalMs = 200, staleAfterMs = 5_000,
                    reconnectBaseMs = 50, reconnectCapMs = 200, maxReconnectAttempts = 0,
                    connectTimeoutMs = 3_000, operationHandlers = handlers
                )
            )
            runtime = rt
            runtimeRef.set(rt)
            rt.start()
            assertTrue("gateway usable", rt.awaitUsable(8_000))

            val transport = ConfigurableRelayTransport(
                RelayEndpointConfig(enabled = true, baseUrl = "http://127.0.0.1:$httpPort", token = token))
            client = RemoteOperationClient(transport, tracker) { "lab-co" }
        }

        fun adminPost(path: String, json: String): Pair<Int, String> {
            val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$httpPort$path"))
                .header("Authorization", "Bearer test-admin-token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofSeconds(10)).build()
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            return resp.statusCode() to resp.body()
        }

        override fun close() {
            runtime?.stop(); broker.stop(); rest.close()
            runCatching { tmpDir.deleteRecursively() }
        }
    }

    private fun env(trustWrong: Boolean = false): Env = Env(trustWrong).also { envs.add(it) }

    @Test
    fun routerOsRestOverVerifiedTlsEndToEnd() = runBlocking {
        val e = env()
        val outcome = e.client.execute(RemoteOperationRequest(
            "dev-rest", RemoteOperationParams.RouterOsRestRead("/rest/system/resource"), requestId = "e2eb-rest-1"))
        val ok = outcome as? RemoteOperationOutcome.Success
            ?: throw AssertionError("expected Success, got $outcome serverError=${e.rest.serverError} requests=${e.rest.requests}")
        assertEquals("e2eb-rest-1", ok.requestId)
        assertEquals("1", ok.reading["rows"])
        assertEquals("7.15.3", ok.reading["version"])
        assertEquals("4", ok.reading["cpu-load"])
        // Sanitization: credential-looking device field stripped at broker ingress.
        assertFalse("password field must be stripped: ${ok.reading}", ok.reading.containsKey("password"))
        assertFalse(ok.reading.values.any { it.contains("LEAKME") })
        assertFalse(outcome.toString().contains("fixture-pass"))
        synchronized(e.rest.requests) {
            assertEquals(1, e.rest.requests.size)
            val (method, path, auth) = e.rest.requests.single()
            assertEquals("GET", method)
            assertEquals("/rest/system/resource", path)
            val expected = "Basic " + Base64.getEncoder().encodeToString("fixture-admin:fixture-pass".toByteArray(Charsets.UTF_8))
            assertEquals(expected, auth)
        }
    }

    @Test
    fun routerOsRestUntrustedCertificateFailsBeforeRequest() = runBlocking {
        val e = env(trustWrong = true)
        val outcome = e.client.execute(RemoteOperationRequest(
            "dev-rest", RemoteOperationParams.RouterOsRestRead("/rest/system/resource"), requestId = "e2eb-rest-4"))
        val failed = outcome as? RemoteOperationOutcome.Failed
            ?: throw AssertionError("expected Failed, got $outcome")
        assertEquals("connect-failed", failed.detail)
        assertEquals("no HTTP request may arrive over an untrusted handshake", 0, e.rest.requests.size)
    }
}
