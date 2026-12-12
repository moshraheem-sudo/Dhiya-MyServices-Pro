package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.engine.RemoteDeviceMapping
import com.example.noc.engine.SubscriberAnalyticsEngine
import com.example.noc.model.DataFreshness
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OnuDevice
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.transport.ConfigurableRelayTransport
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.DirectDeviceTransport
import com.example.noc.transport.HttpExchangeOutcome
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.RelayConnectionTracker
import com.example.noc.transport.RelayEndpointConfig
import com.example.noc.transport.RemoteOperationClient
import com.example.noc.transport.RemoteOperationParams
import com.example.noc.transport.TransportKind
import com.mysvcs.gateway.CpeProfile
import com.mysvcs.gateway.CpeVendor
import com.mysvcs.gateway.DeviceCredential
import com.mysvcs.gateway.DeviceEndpointResolver
import com.mysvcs.gateway.GatewayCpeDrivers
import com.mysvcs.gateway.GatewayRuntime
import com.mysvcs.gateway.OntProfile
import com.mysvcs.gateway.OntVendor
import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Phase 7C.2-E.3-B — subscriber telemetry & analytics integration.
 * Production path: coordinator sweep (remote CPE/ONT mappings) -> Room
 * persistence -> NocSnapshot -> SubscriberAnalyticsEngine.resolve (the
 * same data the subscriber detail/analytics UI renders), against a real
 * RelayBroker + GatewayRuntime + synthetic Ubiquiti/Huawei fixtures.
 * Verifies genuine signal/CCQ/optical values reach analytics, last valid
 * readings survive later remote failures, and subscription / session /
 * reachability / remote-failure states stay distinct.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7C2E3BTest {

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

    /** Route-based plain-HTTP fixture (Ubiquiti CPE + Huawei ONT flows). */
    private inner class HttpFixture : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val requests = Collections.synchronizedList(mutableListOf<Triple<String, String, String>>())
        @Volatile var handler: (method: String, path: String, body: String) ->
            Triple<Int, Map<String, String>, String> = { _, _, _ -> Triple(404, emptyMap(), "") }
        /** When true, connections are dropped without any HTTP response
         *  (gateway handler sees a transport failure, not an empty 200/500). */
        @Volatile var dropResponses = false
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                Thread({
                    if (dropResponses) { runCatching { client.close() }; return@Thread }
                    try {
                        client.soTimeout = 5_000
                        val input = client.getInputStream().bufferedReader()
                        val line = input.readLine() ?: run { client.close(); return@Thread }
                        val parts = line.split(" ")
                        var len = 0
                        while (true) { val l = input.readLine() ?: break; if (l.isEmpty()) break
                            if (l.lowercase().startsWith("content-length:")) len = l.substringAfter(':').trim().toIntOrNull() ?: 0 }
                        val reqBody = if (len > 0) { val buf = CharArray(len); var read = 0
                            while (read < len) { val n = input.read(buf, read, len - read); if (n < 0) break; read += n }
                            String(buf, 0, read) } else ""
                        val method = parts.getOrElse(0) { "" }; val path = parts.getOrElse(1) { "" }
                        requests.add(Triple(method, path, reqBody))
                        val (status, headers, body) = handler(method, path, reqBody)
                        val payload = body.toByteArray(Charsets.UTF_8)
                        val head = buildString {
                            append("HTTP/1.1 $status X\r\n"); append("Content-Length: ${payload.size}\r\n")
                            headers.forEach { (k, v) -> append("$k: $v\r\n") }
                            append("Connection: close\r\n\r\n") }
                        client.getOutputStream().write(head.toByteArray(Charsets.US_ASCII))
                        client.getOutputStream().write(payload); client.getOutputStream().flush()
                    } catch (_: Exception) {
                    } finally { runCatching { client.close() } }
                }).apply { isDaemon = true }.start()
            }
        }, "e3b-http").apply { isDaemon = true; start() }
        override fun close() { running = false; runCatching { socket.close() } }
    }

    private inner class Env : AutoCloseable {
        val cpeHttp = HttpFixture()
        val ontHttp = HttpFixture()
        var failMode: Boolean
            get() = cpeHttp.dropResponses
            set(v) { cpeHttp.dropResponses = v; ontHttp.dropResponses = v }
        /** E.3-B.1: devices answer HTTP 500 pages (not dropped connections). */
        @Volatile var http500Mode = false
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
            cpeHttp.handler = { method, path, _ ->
                when {
                    http500Mode && path.startsWith("/index.cgi") -> Triple(500, emptyMap(), "boom")
                    method == "POST" && path == "/login.cgi" ->
                        Triple(200, mapOf("Set-Cookie" to "SESSIONID=fixture-session"), "ok")
                    method == "GET" && path.startsWith("/index.cgi") ->
                        Triple(200, emptyMap(), """{"ssid":"CPE-LINK","ccq":92,"fwVersion":"v8.7.0","uptime":123456,"signal":-58}""")
                    else -> Triple(404, emptyMap(), "")
                }
            }
            ontHttp.handler = { method, path, _ ->
                when {
                    http500Mode && path == "/html/amp/opticinfo/opticinfo.asp" -> Triple(500, emptyMap(), "boom")
                    method == "GET" && path == "/asp/GetRandCount.asp" ->
                        Triple(200, emptyMap(), """<input name="onttoken" value="0123456789abcdef"/>""")
                    method == "POST" && path == "/login.cgi" ->
                        Triple(200, mapOf("Set-Cookie" to "sid=fixture-sid"), "ok")
                    method == "GET" && path == "/html/amp/opticinfo/opticinfo.asp" ->
                        Triple(200, emptyMap(), """<html>RxPower -22.5 dBm</html>""")
                    else -> Triple(404, emptyMap(), "")
                }
            }
            val (code, body) = adminPost(
                "/admin/enroll",
                """{"companyId":"lab-co","siteId":"site-a","label":"e3b-gw",""" +
                    """"allowedOps":["cpe_telemetry_read","ont_optical_read"],""" +
                    """"policyTtlMs":3600000,"maxConcurrentOps":4,"opTimeoutMs":5000,""" +
                    """"devices":[""" +
                    """{"host":"127.0.0.1","port":${cpeHttp.port},"proto":"tcp","deviceId":"dev-cpe","siteId":"site-a","ops":["cpe_telemetry_read"]},""" +
                    """{"host":"127.0.0.1","port":${ontHttp.port},"proto":"tcp","deviceId":"dev-ont","siteId":"site-a","ops":["ont_optical_read"]}]}"""
            )
            assertEquals("enroll failed: $body", 201, code)
            val enrolled = org.json.JSONObject(body)
            gatewayId = enrolled.getString("gatewayId")
            token = enrolled.getString("token")

            val resolver = DeviceEndpointResolver { id -> runtimeRef.get()?.policySnapshot()?.device(id) }
            val handlers = GatewayCpeDrivers.readOnlyHandlers(
                resolver = resolver,
                ontProfiles = mapOf("dev-ont" to OntProfile(OntVendor.HUAWEI)),
                cpeProfiles = mapOf("dev-cpe" to CpeProfile(CpeVendor.UBIQUITI)),
                credentialProvider = { id -> when (id) {
                    "dev-cpe" -> DeviceCredential("e2euser", "e2e-cpe-pass".toCharArray())
                    "dev-ont" -> DeviceCredential("e2eont", "e2e-ont-pass".toCharArray())
                    else -> null } }
            )
            val rt = GatewayRuntime(
                GatewayRuntime.GatewayRuntimeConfig(
                    brokerWsUrl = "ws://127.0.0.1:${broker.actualWsPort}/ws",
                    token = token, gatewayId = gatewayId, expectedCompanyId = "lab-co",
                    label = "e3b-gw", heartbeatIntervalMs = 200, staleAfterMs = 5_000,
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

        fun coordinator(repo: PersistentNocRepository, counting: CountingTransport): LiveNetworkProbeCoordinator =
            LiveNetworkProbeCoordinator(
                persistentRepo = repo,
                transport = counting,
                routeVerified = { false },
                remoteOperationClientProvider = { client },
                remoteMappingsProvider = {
                    mapOf(
                        "node-cpe-e3b" to RemoteDeviceMapping(
                            remoteDeviceId = "dev-cpe", companyId = "lab-co", siteId = "site-a",
                            params = RemoteOperationParams.CpeTelemetry("all")
                        ),
                        "node-ont-e3b" to RemoteDeviceMapping(
                            remoteDeviceId = "dev-ont", companyId = "lab-co", siteId = "site-a",
                            onuId = "onu-e3b", params = RemoteOperationParams.OntOptical
                        )
                    )
                }
            )

        override fun close() { runtime?.stop(); broker.stop(); cpeHttp.close(); ontHttp.close() }
    }

    private fun env(): Env = Env().also { envs.add(it) }

    private suspend fun seed(repo: PersistentNocRepository): Subscriber {
        val sub = Subscriber(
            id = "sub-e3b", companyId = "lab-co", fullName = "Synthetic Guest Subscriber",
            username = "guest-e3b", status = SubscriberStatus.ACTIVE.name
        )
        repo.saveNode(NocNode(
            id = "node-cpe-e3b", companyId = "lab-co", siteId = "site-a", name = "GuestCPE",
            role = NocNodeRole.CPE_ONT, vendor = "Ubiquiti", firmwareVersion = "",
            ipAddress = "10.99.0.2", managementProtocol = ManagementProtocol.ICMP_TCP,
            signalDbm = -70, ccqPercent = 50,
            freshness = DataFreshness.SIMULATED, lastPollMillis = System.currentTimeMillis() - 60_000
        ))
        repo.saveNode(NocNode(
            id = "node-ont-e3b", companyId = "lab-co", siteId = "site-a", name = "GuestONT",
            role = NocNodeRole.CPE_ONT, vendor = "Huawei", firmwareVersion = "",
            ipAddress = "10.99.0.3", managementProtocol = ManagementProtocol.ICMP_TCP,
            freshness = DataFreshness.SIMULATED, lastPollMillis = System.currentTimeMillis() - 60_000
        ))
        repo.saveSubscriberBinding(NocSubscriberBinding(
            id = "bind-e3b", companyId = "lab-co", subscriberId = sub.id, nodeId = "node-cpe-e3b"
        ))
        repo.saveOnu(OnuDevice(
            id = "onu-e3b", companyId = "lab-co", oltId = "olt1", ponPortId = "pon1",
            subscriberId = sub.id, serialNumber = "SN-E3B", rxPowerDbm = -19.5,
            freshness = DataFreshness.UNKNOWN, lastPollMillis = 0L
        ))
        val now = System.currentTimeMillis()
        repo.recordMeasuredTelemetry(
            companyId = "lab-co",
            updatedNodes = emptyList(),
            points = emptyList(),
            measuredSessions = listOf(PppoeSession(
                sessionId = "ses-e3b", acctUniqueId = "u-e3b", companyId = "lab-co",
                subscriberId = sub.id, subscriberName = sub.fullName, username = sub.username,
                nasNodeId = "node-cpe-e3b", nasIpAddress = "10.99.1.1", siteId = "site-a", sectorId = null,
                framedIpAddress = "100.64.3.3", callingStationMac = "AA:BB:CC:03:03:03",
                startedAtMillis = now - 3_600_000L, lastInterimMillis = now - 60_000L,
                uptimeSeconds = 3_600L, totalDownloadBytes = 5_000_000_000L, totalUploadBytes = 1_000_000_000L,
                dailyDownloadBytes = 500_000_000L, dailyUploadBytes = 100_000_000L,
                monthlyDownloadBytes = 5_000_000_000L, monthlyUploadBytes = 1_000_000_000L
            )),
            companySubscribers = listOf(sub)
        )
        return sub
    }

    private suspend fun analytics(repo: PersistentNocRepository, sub: Subscriber) =
        SubscriberAnalyticsEngine.resolve(repo.observeLiveSnapshot().first(), sub)

    @Test
    fun remoteCpeOntTelemetryReachesSubscriberAnalytics() = runBlocking {
        val e = env(); val repo = newRepo()
        val sub = seed(repo)
        val counting = CountingTransport(DirectDeviceTransport())
        val coord = e.coordinator(repo, counting)
        val res = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("sweep succeeds: $res", res.isSuccess)

        withTimeout(12_000) {
            repo.observeLiveSnapshot().first { snap ->
                snap.nodes.firstOrNull { it.id == "node-cpe-e3b" }?.telemetrySource == TelemetrySource.REMOTE_GATEWAY_RO
            }
        }
        val data = analytics(repo, sub)
        assertEquals("node-cpe-e3b", data.cpeNode?.id)
        assertEquals(-58, data.latestSignalDbm)
        assertEquals(92, data.latestCcqPercent)
        assertEquals(DataFreshness.MEASURED, data.opticalFreshness)
        assertEquals(1, data.opticalReadings.size)
        assertEquals(-22.5, data.opticalReadings.single().rxPowerDbm, 0.001)
        assertEquals(TelemetrySource.REMOTE_GATEWAY_RO, data.opticalReadings.single().source)
        assertEquals(-22.5, data.linkedOnu?.rxPowerDbm ?: Double.NaN, 0.001)
        // Distinct states: subscription + session healthy, device reachable via remote.
        assertEquals(SubscriberStatus.ACTIVE.name, data.subscriptionStatus)
        assertEquals(PppoeSessionStatus.ACTIVE, data.sessionStatus)
        assertEquals(SubscriberAnalyticsEngine.DeviceReachability.ONLINE, data.deviceReachability)
        assertEquals(SubscriberAnalyticsEngine.RemoteLinkState.MEASURED, data.remoteLinkState)
        assertNull(data.remoteFailureDetail)
        assertEquals("no raw transport sockets on remote path", 0, counting.socketOpens.get())
        assertEquals(0, counting.tcpCalls.get())

        // Company isolation: another company's subscriber sees none of this.
        val foreign = sub.copy(id = "sub-other", companyId = "other-co", username = "other")
        val foreignData = SubscriberAnalyticsEngine.resolve(repo.observeLiveSnapshot().first(), foreign)
        assertNull(foreignData.cpeNode)
        assertTrue(foreignData.opticalReadings.isEmpty())
        assertEquals(SubscriberAnalyticsEngine.DeviceReachability.UNKNOWN, foreignData.deviceReachability)
    }

    @Test
    fun remoteFailurePreservesLastValidReadingsWithAccurateStates() = runBlocking {
        val e = env(); val repo = newRepo()
        val sub = seed(repo)
        val counting = CountingTransport(DirectDeviceTransport())
        val coord = e.coordinator(repo, counting)
        val ok = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("first sweep succeeds: $ok", ok.isSuccess)
        withTimeout(12_000) {
            repo.observeLiveSnapshot().first { snap ->
                snap.nodes.firstOrNull { it.id == "node-cpe-e3b" }?.telemetrySource == TelemetrySource.REMOTE_GATEWAY_RO
            }
        }

        // Devices now fail at the fixture; gateway reports handler failures.
        e.failMode = true
        val failed = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("second sweep handled: $failed", failed.isSuccess)

        val snap = withTimeout(12_000) {
            repo.observeLiveSnapshot().first { s ->
                s.nodes.firstOrNull { it.id == "node-cpe-e3b" }?.telemetryQuality?.name == "MISSING_INTERIM"
            }
        }
        val data = SubscriberAnalyticsEngine.resolve(snap, sub)
        // Last valid readings preserved — never fabricated or zeroed.
        assertEquals(-58, data.latestSignalDbm)
        assertEquals(92, data.latestCcqPercent)
        assertEquals(1, data.opticalReadings.size)
        assertEquals(-22.5, data.opticalReadings.single().rxPowerDbm, 0.001)
        assertEquals(-22.5, data.linkedOnu?.rxPowerDbm ?: Double.NaN, 0.001)
        assertEquals(DataFreshness.STALE, data.linkedOnu?.freshness)
        // States stay distinct: subscription/session still ACTIVE, device failing remotely.
        assertEquals(SubscriberStatus.ACTIVE.name, data.subscriptionStatus)
        assertEquals(PppoeSessionStatus.ACTIVE, data.sessionStatus)
        assertTrue(
            "reachability reflects device failure: ${data.deviceReachability}",
            data.deviceReachability == SubscriberAnalyticsEngine.DeviceReachability.OFFLINE ||
                data.deviceReachability == SubscriberAnalyticsEngine.DeviceReachability.DEGRADED
        )
        assertEquals(SubscriberAnalyticsEngine.RemoteLinkState.FAILING, data.remoteLinkState)
        assertTrue(
            "failure detail persisted: ${data.remoteFailureDetail}",
            (data.remoteFailureDetail ?: "").startsWith("Remote gateway probe failed:")
        )
        assertEquals("no raw fallback sockets", 0, counting.socketOpens.get())
        assertEquals("no LAN fallback probing", 0, counting.tcpCalls.get())
        e.failMode = false
    }

    @Test
    fun http500PagesDoNotRenewFreshnessOrCreateSamples() = runBlocking {
        val e = env(); val repo = newRepo()
        val sub = seed(repo)
        val counting = CountingTransport(DirectDeviceTransport())
        val coord = e.coordinator(repo, counting)
        val ok = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("first sweep succeeds: $ok", ok.isSuccess)
        withTimeout(12_000) {
            repo.observeLiveSnapshot().first { snap ->
                snap.nodes.firstOrNull { it.id == "node-cpe-e3b" }?.telemetrySource == TelemetrySource.REMOTE_GATEWAY_RO
            }
        }
        val before = analytics(repo, sub)
        assertEquals(1, before.opticalReadings.size)
        val ontBefore = before.opticalReadings.single()

        // Devices now serve HTTP 500 error pages (gateway must reject, app
        // must not renew freshness or fabricate a new sample).
        e.http500Mode = true
        val failed = coord.triggerCoordinatorSweep("lab-co")
        assertTrue("second sweep handled: $failed", failed.isSuccess)

        val snap = withTimeout(12_000) {
            repo.observeLiveSnapshot().first { s ->
                s.nodes.firstOrNull { it.id == "node-cpe-e3b" }?.telemetryQuality?.name == "MISSING_INTERIM"
            }
        }
        val data = SubscriberAnalyticsEngine.resolve(snap, sub)
        // Last genuine values + original optical sample preserved verbatim.
        assertEquals(-58, data.latestSignalDbm)
        assertEquals(92, data.latestCcqPercent)
        assertEquals(1, data.opticalReadings.size)
        assertEquals(ontBefore.timestampMillis, data.opticalReadings.single().timestampMillis)
        assertEquals(-22.5, data.opticalReadings.single().rxPowerDbm, 0.001)
        assertEquals(DataFreshness.STALE, data.linkedOnu?.freshness)
        assertEquals(SubscriberAnalyticsEngine.RemoteLinkState.FAILING, data.remoteLinkState)
        assertTrue(
            "http-500 failure detail: ${data.remoteFailureDetail}",
            (data.remoteFailureDetail ?: "").contains("http-500")
        )
        assertEquals("no raw fallback sockets", 0, counting.socketOpens.get())
        assertEquals("no LAN fallback probing", 0, counting.tcpCalls.get())
        e.http500Mode = false
    }
}
