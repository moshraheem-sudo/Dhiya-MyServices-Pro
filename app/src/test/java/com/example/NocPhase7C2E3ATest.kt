package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.engine.RemoteDeviceMapping
import com.example.noc.model.DataFreshness
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.transport.ConfigurableRelayTransport
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.DirectDeviceTransport
import com.example.noc.transport.HttpExchangeOutcome
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.RelayConnectionTracker
import com.example.noc.transport.RelayEndpointConfig
import com.example.noc.transport.RemoteOperationClient
import com.example.noc.transport.RemoteOperationParams
import com.example.noc.transport.TransportKind
import com.mysvcs.gateway.DeviceEndpointResolver
import com.mysvcs.gateway.GatewayRuntime
import com.mysvcs.gateway.OperationType
import com.mysvcs.gateway.RouterOsReadHandler
import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Phase 7C.2-E.3-A — device monitoring integration. Exercises the ACTUAL
 * production call path (LiveNetworkProbeCoordinator sweep + single-node
 * persist, the same code the ViewModel's probeCoordinator runs) with the
 * production-wired RemoteOperationClient over a real RelayBroker and a
 * real GatewayRuntime against a synthetic RouterOS device fixture.
 * Verifies: genuine telemetry persisted with REMOTE_GATEWAY_RO source /
 * MEASURED freshness; broker denial and scope mismatch fail closed with
 * NO raw-transport/LAN fallback (counting transport proves zero socket
 * activity); verified direct-LAN routing still bypasses remote entirely.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7C2E3ATest {

    private val envs = mutableListOf<Env>()
    private var db: NocDatabase? = null
    @After fun tearDown() {
        envs.forEach { runCatching { it.close() } }; envs.clear()
        db?.close(); db = null
    }

    private class CountingTransport(val delegate: DeviceTransport) : DeviceTransport {
        val socketOpens = AtomicInteger(0); val tcpCalls = AtomicInteger(0)
        override val kind: TransportKind get() = delegate.kind
        override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket? {
            socketOpens.incrementAndGet(); return delegate.openSocket(host, port, useTls, timeoutMs)
        }
        override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
            tcpCalls.incrementAndGet(); return delegate.tcpConnect(host, port, timeoutMs)
        }
        override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome =
            delegate.udpExchange(host, port, payload, timeoutMs)
        override suspend fun httpGet(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, timeoutMs: Int): ProbeOutcome =
            delegate.httpGet(host, port, path, useHttps, headers, timeoutMs)
        override suspend fun httpExchange(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, basicAuth: String?, timeoutMs: Int): HttpExchangeOutcome? =
            delegate.httpExchange(host, port, path, useHttps, headers, basicAuth, timeoutMs)
    }

    private fun newRepo(): PersistentNocRepository {
        val context: Context = ApplicationProvider.getApplicationContext()
        val database = Room.inMemoryDatabaseBuilder(context, NocDatabase::class.java)
            .allowMainThreadQueries().build()
        db = database
        return PersistentNocRepository(database.nocDao(), database)
    }

    /** Minimal RouterOS binary wire codec for the fixture (gateway's is module-internal). */
    private object RosWire {
        fun encodeSentence(words: List<String>): ByteArray {
            val out = ByteArrayOutputStream()
            for (w in words) {
                val b = w.toByteArray(Charsets.UTF_8)
                require(b.size < 0x80)
                out.write(b.size); out.write(b)
            }
            out.write(0)
            return out.toByteArray()
        }
        fun readSentence(input: java.io.InputStream): List<String>? {
            val words = mutableListOf<String>()
            while (true) {
                val len = input.read()
                if (len < 0) return if (words.isEmpty()) null else words
                if (len == 0) break
                require(len < 0x80)
                val buf = ByteArray(len)
                var read = 0
                while (read < len) {
                    val n = input.read(buf, read, len - read)
                    if (n < 0) throw java.io.EOFException()
                    read += n
                }
                words.add(String(buf, Charsets.UTF_8))
            }
            return words
        }
    }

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
                            val sentence = RosWire.readSentence(input) ?: break
                            if (sentence.firstOrNull() == "/login") {
                                logins.incrementAndGet()
                                output.write(RosWire.encodeSentence(listOf("!done")))
                                output.flush()
                            } else {
                                output.write(RosWire.encodeSentence(listOf("!re", "=version=7.15.3", "=board-name=RB5009", "=cpu-load=4", "=uptime=123456")))
                                output.write(RosWire.encodeSentence(listOf("!done")))
                                output.flush()
                                break
                            }
                        }
                    } catch (_: Exception) {
                    } finally { runCatching { client.close() } }
                }).apply { isDaemon = true }.start()
            }
        }, "e3a-ros").apply { isDaemon = true; start() }
        override fun close() { running = false; runCatching { socket.close() } }
    }

    private inner class Env : AutoCloseable {
        val ros = RosDevice()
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
                """{"companyId":"lab-co","siteId":"site-a","label":"e3a-gw",""" +
                    """"allowedOps":["routeros_read"],""" +
                    """"policyTtlMs":3600000,"maxConcurrentOps":4,"opTimeoutMs":5000,""" +
                    """"devices":[""" +
                    """{"host":"127.0.0.1","port":${ros.port},"proto":"tcp","deviceId":"dev-ros","siteId":"site-a","ops":["routeros_read"]}]}"""
            )
            assertEquals("enroll failed: $body", 201, code)
            val enrolled = org.json.JSONObject(body)
            gatewayId = enrolled.getString("gatewayId")
            token = enrolled.getString("token")

            val resolver = DeviceEndpointResolver { id -> runtimeRef.get()?.policySnapshot()?.device(id) }
            val handlers = mapOf(
                OperationType.ROUTEROS_READ to RouterOsReadHandler(
                    resolver = resolver,
                    username = "fixture-admin",
                    passwordProvider = { _ -> "fixture-pass".toCharArray() },
                    ioTimeoutMs = 3_000
                )
            )
            val rt = GatewayRuntime(
                GatewayRuntime.GatewayRuntimeConfig(
                    brokerWsUrl = "ws://127.0.0.1:${broker.actualWsPort}/ws",
                    token = token, gatewayId = gatewayId, expectedCompanyId = "lab-co",
                    label = "e3a-gw", heartbeatIntervalMs = 200, staleAfterMs = 5_000,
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

        fun coordinator(
            repo: PersistentNocRepository,
            counting: CountingTransport,
            routeVerified: Boolean,
            mappings: Map<String, RemoteDeviceMapping>
        ): LiveNetworkProbeCoordinator = LiveNetworkProbeCoordinator(
            persistentRepo = repo,
            transport = counting,
            routeVerified = { routeVerified },
            remoteOperationClientProvider = { client },
            remoteMappingsProvider = { mappings }
        )

        override fun close() { runtime?.stop(); broker.stop(); ros.close() }
    }

    private fun env(): Env = Env().also { envs.add(it) }

    private fun mapping(node: NocNode, remoteDeviceId: String = "dev-ros", companyId: String = node.companyId) =
        RemoteDeviceMapping(
            remoteDeviceId = remoteDeviceId,
            companyId = companyId,
            siteId = node.siteId,
            params = RemoteOperationParams.RouterOsRead("/system/resource")
        )

    private fun node(id: String = "node-remote-1") = NocNode(
        id = id, companyId = "lab-co", siteId = "site-a", name = "RemoteCore",
        role = NocNodeRole.CORE_ROUTER, vendor = "MikroTik", firmwareVersion = "",
        ipAddress = "10.99.0.1", managementProtocol = ManagementProtocol.ROUTEROS_API_PLAIN,
        freshness = DataFreshness.SIMULATED, lastPollMillis = System.currentTimeMillis() - 60_000
    )

    private suspend fun awaitNode(repo: PersistentNocRepository, nodeId: String, pred: (NocNode) -> Boolean): NocNode {
        return withTimeout(12_000) {
            repo.observeLiveSnapshot().first { snap ->
                snap.nodes.firstOrNull { it.id == nodeId }?.let(pred) == true
            }.nodes.first { it.id == nodeId }
        }
    }

    @Test
    fun remoteSweepPersistsGenuineMeasuredTelemetry() = runBlocking {
        val e = env(); val repo = newRepo()
        val n = node()
        repo.saveNode(n)
        val counting = CountingTransport(DirectDeviceTransport())
        val coord = e.coordinator(repo, counting, routeVerified = false, mappings = mapOf(n.id to mapping(n)))
        val res = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("sweep succeeds: $res", res.isSuccess)
        val persisted = awaitNode(repo, n.id) { it.telemetrySource == TelemetrySource.REMOTE_GATEWAY_RO }
        assertEquals(TelemetrySource.REMOTE_GATEWAY_RO, persisted.telemetrySource)
        assertEquals(DataFreshness.MEASURED, persisted.freshness)
        assertEquals("ONLINE", persisted.state.name)
        assertEquals("7.15.3", persisted.firmwareVersion)
        assertEquals(4, persisted.cpuPct)
        assertEquals(123456L, persisted.uptimeSeconds)
        assertEquals(0, persisted.consecutiveFailures)
        assertTrue("board summary persisted: ${persisted.snmpProfileSummary}", persisted.snmpProfileSummary.contains("RB5009"))
        assertEquals("device was logged into via gateway", 1, e.ros.logins.get())
        assertEquals("no raw transport socket on remote path", 0, counting.socketOpens.get())
        assertEquals("no LAN/tcp probing on remote path", 0, counting.tcpCalls.get())
    }

    @Test
    fun remoteDenialFailsClosedWithoutFallback() = runBlocking {
        val e = env(); val repo = newRepo()
        val n = node("node-remote-denied")
        repo.saveNode(n)
        val counting = CountingTransport(DirectDeviceTransport())
        // Broker/gateway record has no "dev-unknown": broker must deny.
        val coord = e.coordinator(repo, counting, routeVerified = false, mappings = mapOf(n.id to mapping(n, remoteDeviceId = "dev-unknown")))
        val res = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("sweep completes as handled failure: $res", res.isSuccess)
        val persisted = awaitNode(repo, n.id) { it.consecutiveFailures >= 1 }
        assertEquals("DEGRADED", persisted.state.name)
        assertEquals(DataFreshness.STALE, persisted.freshness)
        assertEquals("MISSING_INTERIM", persisted.telemetryQuality.name)
        assertTrue("failure count recorded", persisted.consecutiveFailures >= 1)
        assertEquals("device fixture never contacted", 0, e.ros.logins.get())
        assertEquals("no raw relay/LAN fallback socket", 0, counting.socketOpens.get())
        assertEquals("no LAN fallback probing", 0, counting.tcpCalls.get())
    }

    @Test
    fun scopeMismatchMappingNeverDispatches() = runBlocking {
        val e = env(); val repo = newRepo()
        val n = node("node-remote-scope")
        repo.saveNode(n)
        val counting = CountingTransport(DirectDeviceTransport())
        val coord = e.coordinator(repo, counting, routeVerified = false, mappings = mapOf(n.id to mapping(n, companyId = "other-co")))
        val res = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("sweep handled: $res", res.isSuccess)
        val persisted = awaitNode(repo, n.id) { it.consecutiveFailures >= 1 }
        assertEquals("DEGRADED", persisted.state.name)
        assertEquals(0, e.ros.logins.get())
        assertEquals(0, counting.socketOpens.get())
        assertEquals(0, counting.tcpCalls.get())
    }

    @Test
    fun verifiedDirectLanBypassesRemoteEntirely() = runBlocking {
        val e = env(); val repo = newRepo()
        val n = node("node-lan").copy(ipAddress = "127.0.0.1", managementProtocol = ManagementProtocol.ICMP_TCP)
        repo.saveNode(n)
        val counting = CountingTransport(DirectDeviceTransport())
        val coord = e.coordinator(repo, counting, routeVerified = true, mappings = mapOf(n.id to mapping(n)))
        val res = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("sweep handled: $res", res.isSuccess)
        val persisted = awaitNode(repo, n.id) { it.telemetrySource == TelemetrySource.LAN_ICMP_TCP }
        assertEquals(TelemetrySource.LAN_ICMP_TCP, persisted.telemetrySource)
        assertEquals("remote fixture untouched on LAN route", 0, e.ros.logins.get())
        assertTrue("LAN transport was used", counting.tcpCalls.get() > 0)
    }

    @Test
    fun singleNodeRefreshUsesRemotePath() = runBlocking {
        val e = env(); val repo = newRepo()
        val n = node("node-remote-single")
        repo.saveNode(n)
        val counting = CountingTransport(DirectDeviceTransport())
        val coord = e.coordinator(repo, counting, routeVerified = false, mappings = mapOf(n.id to mapping(n)))
        val outcome = coord.probeSingleNodeAndPersist(n, credential = null, secretOverride = null, subscribers = emptyList())
        assertEquals(TelemetrySource.REMOTE_GATEWAY_RO, outcome.node.telemetrySource)
        assertEquals(DataFreshness.MEASURED, outcome.node.freshness)
        assertEquals("7.15.3", outcome.node.firmwareVersion)
        assertTrue(outcome.summary.contains("Remote gateway OK"))
        val persisted = repo.observeLiveSnapshot().first().nodes.first { it.id == n.id }
        assertEquals(TelemetrySource.REMOTE_GATEWAY_RO, persisted.telemetrySource)
        assertEquals(0, counting.socketOpens.get())
    }
}
