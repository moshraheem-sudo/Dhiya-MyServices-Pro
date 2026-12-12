package com.example

import com.example.noc.transport.ConfigurableRelayTransport
import com.example.noc.transport.RelayConnState
import com.example.noc.transport.RelayConnectionTracker
import com.example.noc.transport.RelayEndpointConfig
import com.example.noc.transport.RemoteOperationClient
import com.example.noc.transport.RemoteOperationOutcome
import com.example.noc.transport.RemoteOperationParams
import com.example.noc.transport.RemoteOperationRequest
import com.mysvcs.gateway.DeviceEndpointResolver
import com.mysvcs.gateway.GatewayRuntime
import com.mysvcs.gateway.OperationType
import com.mysvcs.gateway.RouterOsReadHandler
import com.mysvcs.gateway.SnmpReadHandler
import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Phase 7C.2-E.2-A — full end-to-end verification with NO mocks between the
 * client and the drivers:
 *
 *   Android RemoteOperationClient (real app code)
 *     -> real RelayBroker (:relay-server, /pipe/operation)
 *     -> real GatewayRuntime (:gateway, authenticated WS link)
 *     -> real RouterOS binary handler / SNMPv2c handler
 *     -> synthetic loopback device fixtures (RouterOS TCP + SNMP UDP agents)
 *     -> sanitized reading back in the Android outcome.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7C2E2ATest {

    private val envs = mutableListOf<Env>()
    @After fun tearDown() { envs.forEach { runCatching { it.close() } }; envs.clear() }

    // ------------------------------------------------------------- fixtures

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
                require(len < 0x80) { "fixture supports short lengths only" }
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

    /** RouterOS binary-API device fixture (login + one !re sentence). */
    private inner class RosDevice : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val logins = AtomicInteger(0)
        @Volatile private var running = true
        private val thread = Thread({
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
                                // Includes a credential-looking field on purpose:
                                // broker ingress sanitization must strip it.
                                output.write(RosWire.encodeSentence(listOf("!re", "=version=7.15.3", "=board-name=RB5009", "=password=LEAKME")))
                                output.write(RosWire.encodeSentence(listOf("!done")))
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
        }, "e2e-ros-device").apply { isDaemon = true; start() }

        override fun close() { running = false; runCatching { socket.close() } }
    }

    /** Minimal SNMPv2c UDP agent fixture: answers GET for the fixture OID. */
    private inner class SnmpAgent : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val requests = AtomicInteger(0)
        val communities = mutableListOf<String>()
        @Volatile var delayMs: Long = 0
        @Volatile private var running = true

        private fun tlv(tag: Int, content: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            require(content.size < 128)
            out.write(content.size)
            out.write(content)
            return out.toByteArray()
        }
        private fun intTlv(v: Int) = tlv(0x02, byteArrayOf(v.toByte()))
        private fun octet(s: String) = tlv(0x04, s.toByteArray(Charsets.UTF_8))

        private fun readTlv(b: ByteArray, off: Int): Triple<Int, Int, Int> { // tag, contentOff, nextOff
            val tag = b[off].toInt() and 0xFF
            val len = b[off + 1].toInt() and 0xFF
            require(len < 128)
            return Triple(tag, off + 2, off + 2 + len)
        }
        private fun children(b: ByteArray, from: Int, until: Int): List<Triple<Int, Int, Int>> {
            val out = mutableListOf<Triple<Int, Int, Int>>()
            var off = from
            while (off < until) { val t = readTlv(b, off); out.add(t); off = t.third }
            return out
        }

        private val thread = Thread({
            val buf = ByteArray(4096)
            while (running) {
                val pkt = DatagramPacket(buf, buf.size)
                try { socket.receive(pkt) } catch (_: Exception) { break }
                requests.incrementAndGet()
                val req = pkt.data.copyOf(pkt.length)
                try {
                    val top = readTlv(req, 0)
                    val parts = children(req, top.second, top.third)
                    val community = String(req.copyOfRange(parts[1].second, parts[1].third), Charsets.UTF_8)
                    synchronized(communities) { communities.add(community) }
                    val pdu = parts[2]
                    val pduParts = children(req, pdu.second, pdu.third)
                    val reqId = req.copyOfRange(pduParts[0].second, pduParts[0].third)
                    val vbList = children(req, pduParts[3].second, pduParts[3].third)
                    val vb = children(req, vbList[0].second, vbList[0].third)
                    val oidBytes = req.copyOfRange(vb[0].second, vb[0].third)
                    if (delayMs > 0) Thread.sleep(delayMs)
                    val value = octet("gw-fixture")
                    val varBind = tlv(0x30, tlv(0x06, oidBytes) + value)
                    val respPdu = tlv(0xA2, tlv(0x02, reqId) + intTlv(0) + intTlv(0) + tlv(0x30, varBind))
                    val msg = tlv(0x30, intTlv(1) + octet(community) + respPdu)
                    socket.send(DatagramPacket(msg, msg.size, pkt.address, pkt.port))
                } catch (_: Exception) {
                    // malformed fixture input: drop (client will time out)
                }
            }
        }, "e2e-snmp-agent").apply { isDaemon = true; start() }

        override fun close() { running = false; runCatching { socket.close() } }
    }

    // ------------------------------------------------------------------ env

    private inner class Env : AutoCloseable {
        val ros = RosDevice()
        val snmp = SnmpAgent()
        val broker = RelayBroker(
            BrokerConfig(bindHost = "127.0.0.1", port = 0, adminToken = "test-admin-token", auditSink = {})
        )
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
                """{"companyId":"lab-co","siteId":"site-a","label":"e2e-gw",""" +
                    """"allowedOps":["routeros_read","snmp_get"],""" +
                    """"policyTtlMs":3600000,"maxConcurrentOps":4,"opTimeoutMs":5000,""" +
                    """"devices":[""" +
                    """{"host":"127.0.0.1","port":${ros.port},"proto":"tcp","deviceId":"dev-router","siteId":"site-a","ops":["routeros_read"]},""" +
                    """{"host":"127.0.0.1","port":${snmp.port},"proto":"udp","deviceId":"dev-snmp","siteId":"site-a","ops":["snmp_get"]}]}"""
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
                ),
                OperationType.SNMP_GET to SnmpReadHandler(
                    resolver = resolver,
                    communityProvider = { _ -> "public-fixture".toCharArray() },
                    ioTimeoutMs = 1_500
                )
            )
            val rt = GatewayRuntime(
                GatewayRuntime.GatewayRuntimeConfig(
                    brokerWsUrl = "ws://127.0.0.1:${broker.actualWsPort}/ws",
                    token = token, gatewayId = gatewayId, expectedCompanyId = "lab-co",
                    label = "e2e-gw", heartbeatIntervalMs = 200, staleAfterMs = 5_000,
                    reconnectBaseMs = 50, reconnectCapMs = 200, maxReconnectAttempts = 0,
                    connectTimeoutMs = 3_000, operationHandlers = handlers
                )
            )
            runtime = rt
            runtimeRef.set(rt)
            rt.start()
            assertTrue("gateway usable", rt.awaitUsable(8_000))

            val transport = ConfigurableRelayTransport(
                RelayEndpointConfig(enabled = true, baseUrl = "http://127.0.0.1:$httpPort", token = token)
            )
            client = RemoteOperationClient(transport, tracker) { "lab-co" }
        }

        fun adminPost(path: String, json: String): Pair<Int, String> {
            val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$httpPort$path"))
                .header("Authorization", "Bearer test-admin-token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofSeconds(10))
                .build()
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            return resp.statusCode() to resp.body()
        }

        fun otherCompanyClient(): RemoteOperationClient {
            val transport = ConfigurableRelayTransport(
                RelayEndpointConfig(enabled = true, baseUrl = "http://127.0.0.1:$httpPort", token = token)
            )
            return RemoteOperationClient(transport, tracker) { "other-co" }
        }

        override fun close() {
            runtime?.stop()
            broker.stop()
            ros.close()
            snmp.close()
        }
    }

    private fun env(): Env = Env().also { envs.add(it) }

    private fun rosRequest(requestId: String = "e2e-ros-1") = RemoteOperationRequest(
        deviceId = "dev-router",
        params = RemoteOperationParams.RouterOsRead("/system/resource"),
        requestId = requestId
    )

    private fun snmpRequest(requestId: String = "e2e-snmp-1", timeoutMs: Long = 5_000) = RemoteOperationRequest(
        deviceId = "dev-snmp",
        params = RemoteOperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0"),
        timeoutMs = timeoutMs,
        requestId = requestId
    )

    // ------------------------------------------------------------------ tests

    @Test
    fun routerOsEndToEndThroughRealBrokerAndGateway() = runBlocking {
        val e = env()
        val outcome = e.client.execute(rosRequest())
        val success = outcome as? RemoteOperationOutcome.Success
            ?: throw AssertionError("expected Success, got $outcome")
        assertEquals("e2e-ros-1", success.requestId)
        assertEquals("7.15.3", success.reading["version"])
        assertEquals("RB5009", success.reading["board-name"])
        assertEquals(1, e.ros.logins.get())
        assertEquals(RelayConnState.CONNECTED, e.tracker.state)
    }

    @Test
    fun readingsSanitizedEndToEnd() = runBlocking {
        val e = env()
        val outcome = e.client.execute(rosRequest("e2e-sanitize")) as RemoteOperationOutcome.Success
        assertFalse("credential-looking device field must be stripped: ${outcome.reading}",
            outcome.reading.containsKey("password"))
        assertFalse(outcome.reading.values.any { it.contains("LEAKME") })
    }

    @Test
    fun snmpEndToEndThroughRealBrokerAndGateway() = runBlocking {
        val e = env()
        val outcome = e.client.execute(snmpRequest())
        val success = outcome as? RemoteOperationOutcome.Success
            ?: throw AssertionError("expected Success, got $outcome")
        assertEquals("gw-fixture", success.reading["value"])
        assertEquals(".1.3.6.1.2.1.1.5.0", success.reading["oid"])
        assertEquals(1, e.snmp.requests.get())
        synchronized(e.snmp.communities) {
            assertEquals(listOf("public-fixture"), e.snmp.communities.toList())
        }
    }

    @Test
    fun companyIsolationDeniedBeforeDispatch() = runBlocking {
        val e = env()
        val outcome = e.otherCompanyClient().execute(rosRequest("e2e-co"))
        assertEquals(RemoteOperationOutcome.Denied("company-mismatch", "e2e-co"), outcome)
        assertEquals("no device contact on company denial", 0, e.ros.logins.get())
    }

    @Test
    fun unauthorizedDeviceAndOperationDeniedBeforeDispatch() = runBlocking {
        val e = env()
        val unknownDevice = e.client.execute(
            RemoteOperationRequest("dev-unknown", RemoteOperationParams.RouterOsRead("/system/resource"), requestId = "e2e-dev")
        )
        assertEquals(RemoteOperationOutcome.Denied("device-not-authorized", "e2e-dev"), unknownDevice)
        val wrongOp = e.client.execute(
            RemoteOperationRequest("dev-router", RemoteOperationParams.SshRead("uptime"), requestId = "e2e-op")
        )
        assertEquals(RemoteOperationOutcome.Denied("operation-not-allowed", "e2e-op"), wrongOp)
        assertEquals(0, e.ros.logins.get())
    }

    @Test
    fun deadlineProducesTimeoutOutcome() = runBlocking {
        val e = env()
        e.snmp.delayMs = 3_000
        val started = System.currentTimeMillis()
        val outcome = e.client.execute(snmpRequest("e2e-timeout", timeoutMs = 400))
        val elapsed = System.currentTimeMillis() - started
        assertEquals(RemoteOperationOutcome.Timeout("e2e-timeout"), outcome)
        assertTrue("elapsed=${elapsed}ms must stay bounded", elapsed < 4_500)
        assertTrue(e.snmp.requests.get() >= 1)
    }

    @Test
    fun explicitCancelInterruptsGatewayOperation() = runBlocking {
        val e = env()
        e.snmp.delayMs = 6_000
        val deferred = async(Dispatchers.IO) { e.client.execute(snmpRequest("e2e-cancel")) }
        val deadline = System.currentTimeMillis() + 5_000
        while (e.snmp.requests.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(25)
        assertTrue("agent saw the request", e.snmp.requests.get() >= 1)
        assertTrue("broker cancel accepted", e.client.cancel("e2e-cancel"))
        val outcome = deferred.await()
        assertEquals(RemoteOperationOutcome.Failed("cancelled", "e2e-cancel"), outcome)
    }

    @Test
    fun correlatedSuccessStatesAndRevocation() = runBlocking {
        val e = env()
        val ok = e.client.execute(rosRequest("e2e-state-1"))
        assertTrue(ok is RemoteOperationOutcome.Success)
        assertEquals(RelayConnState.CONNECTED, e.tracker.state)
        // Revoke at the broker: the enrolled credential stops authenticating.
        val (rcode, _) = e.adminPost("/admin/revoke", """{"gatewayId":"${e.gatewayId}"}""")
        assertEquals(200, rcode)
        val after = e.client.execute(rosRequest("e2e-state-2"))
        assertTrue("expected AuthFailed after revocation, got $after", after is RemoteOperationOutcome.AuthFailed)
        assertEquals(RelayConnState.UNAUTHORIZED, e.tracker.state)
    }
}
