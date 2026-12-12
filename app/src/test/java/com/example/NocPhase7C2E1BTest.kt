package com.example

import com.example.noc.transport.ConfigurableRelayTransport
import com.example.noc.transport.RelayConnState
import com.example.noc.transport.RelayConnectionTracker
import com.example.noc.transport.RelayEndpointConfig
import com.example.noc.transport.RemoteOperationClient
import com.example.noc.transport.RemoteOperationOutcome
import com.example.noc.transport.RemoteOperationParams
import com.example.noc.transport.RemoteOperationRequest
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 7C.2-E.1-B app-client tests against a loopback broker double:
 * typed success + correlation, accurate outcome mapping (denied/offline/
 * stale/auth/timeout/handler-unavailable/failed), client-side validation
 * with zero network, company scoping, unconfigured fail-closed, explicit
 * cancel, and coroutine-cancellation propagation to the broker.
 * The broker/gateway side is covered by :gateway/:relay-server tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7C2E1BTest {

    private inner class BrokerDouble : AutoCloseable {
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port: Int get() = server.address.port
        val hits = AtomicInteger(0)
        val bodies = Collections.synchronizedList(mutableListOf<String>())
        val paths = Collections.synchronizedList(mutableListOf<String>())
        val authHeaders = Collections.synchronizedList(mutableListOf<String?>())
        @Volatile var responder: (path: String, body: String) -> Pair<Int, String> =
            { _, _ -> 200 to """{"result":"ok","operation":"routeros_read","durationMs":12,"reading":{"version":"7.15.3","rows":"1"}}""" }
        @Volatile var delayMs: Long = 0

        init {
            server.executor = Executors.newCachedThreadPool()
            server.createContext("/pipe/") { ex ->
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                hits.incrementAndGet()
                bodies.add(body)
                paths.add(ex.requestURI.path)
                authHeaders.add(ex.requestHeaders.getFirst("Authorization"))
                if (delayMs > 0) Thread.sleep(delayMs)
                val (code, text) = responder(ex.requestURI.path, body)
                val bytes = text.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "application/json")
                ex.sendResponseHeaders(code, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        override fun close() { server.stop(0) }
    }

    private lateinit var broker: BrokerDouble
    private lateinit var tracker: RelayConnectionTracker
    private lateinit var transport: ConfigurableRelayTransport
    private lateinit var client: RemoteOperationClient

    @Before fun setUp() {
        broker = BrokerDouble()
        tracker = RelayConnectionTracker()
        transport = ConfigurableRelayTransport(
            RelayEndpointConfig(enabled = true, baseUrl = "http://127.0.0.1:${broker.port}", token = "fixture-token")
        )
        client = RemoteOperationClient(transport, tracker) { "co-1" }
    }

    @After fun tearDown() { broker.close() }

    private fun request(
        params: RemoteOperationParams = RemoteOperationParams.RouterOsRead("/system/resource"),
        requestId: String = "req-1",
        timeoutMs: Long = 5_000
    ) = RemoteOperationRequest(
        deviceId = "dev-router", params = params, timeoutMs = timeoutMs, requestId = requestId
    )

    @Test
    fun typedSuccessWithCorrelationCompanyAndAuth() = runBlocking {
        broker.responder = { _, _ ->
            200 to """{"requestId":"req-1","result":"ok","operation":"routeros_read","durationMs":12,"reading":{"version":"7.15.3","rows":"1"}}"""
        }
        val outcome = client.execute(request())
        val success = outcome as? RemoteOperationOutcome.Success ?: fail("expected Success, got $outcome").let { throw AssertionError() }
        assertEquals("7.15.3", success.reading["version"])
        assertEquals(12L, success.durationMs)
        assertEquals(RelayConnState.CONNECTED, tracker.state)
        val sent = broker.bodies.single()
        assertTrue("company scoped: $sent", sent.contains("\"companyId\":\"co-1\""))
        assertTrue(sent.contains("\"operation\":\"routeros_read\""))
        assertTrue(sent.contains("\"deviceId\":\"dev-router\""))
        // No credential-shaped field can be sent by this API.
        assertFalse(sent.lowercase().contains("password"))
        assertFalse(sent.lowercase().contains("\"token\""))
        assertEquals("Bearer fixture-token", broker.authHeaders.single())
    }

    @Test
    fun correlationMismatchDiscardsReading() = runBlocking {
        broker.responder = { _, _ ->
            200 to """{"requestId":"OTHER","result":"ok","operation":"routeros_read","reading":{"version":"7.15.3"}}"""
        }
        val outcome = client.execute(request())
        assertTrue("got $outcome", outcome is RemoteOperationOutcome.ProtocolError)
    }

    @Test
    fun accurateBrokerOutcomeMapping() = runBlocking {
        fun case(status: Int, body: String): RemoteOperationOutcome {
            broker.responder = { _, _ -> status to body }
            return runBlocking { client.execute(request()) }
        }
        assertEquals(
            RemoteOperationOutcome.Denied("device_not_authorized", "req-1"),
            case(403, """{"error":"denied","reason":"device_not_authorized","requestId":"req-1"}""")
        )
        assertEquals(
            RemoteOperationOutcome.Denied("company-mismatch", "req-1"),
            case(403, """{"error":"company-mismatch"}""")
        )
        assertTrue(case(503, """{"error":"gateway-offline"}""") is RemoteOperationOutcome.GatewayOffline)
        assertTrue(case(503, """{"error":"gateway-stale"}""") is RemoteOperationOutcome.GatewayStale)
        assertTrue(case(503, """{"error":"handler-unavailable"}""") is RemoteOperationOutcome.HandlerUnavailable)
        assertEquals(RemoteOperationOutcome.Timeout("req-1"), case(504, """{"error":"timeout"}"""))
        assertEquals(
            RemoteOperationOutcome.Failed("auth-failed", "req-1"),
            case(502, """{"error":"failed","detail":"auth-failed"}""")
        )
        assertTrue(case(409, """{"error":"duplicate-request"}""") is RemoteOperationOutcome.DuplicateRequest)
        assertTrue(case(400, """{"error":"bad params"}""") is RemoteOperationOutcome.InvalidRequest)
    }

    @Test
    fun authFailureFeedsTracker() = runBlocking {
        broker.responder = { _, _ -> 401 to """{"error":"unauthorized"}""" }
        val outcome = client.execute(request())
        assertTrue(outcome is RemoteOperationOutcome.AuthFailed)
        assertEquals(RelayConnState.UNAUTHORIZED, tracker.state)
    }

    @Test
    fun clientValidationRefusesBeforeNetwork() = runBlocking {
        val bad = client.execute(
            request(params = RemoteOperationParams.SnmpGet("not-an-oid"))
        )
        assertTrue(bad is RemoteOperationOutcome.InvalidRequest)
        val arbitrary = client.execute(
            request(params = RemoteOperationParams.SshRead("system reboot"))
        )
        assertTrue(arbitrary is RemoteOperationOutcome.InvalidRequest)
        val restWrite = client.execute(
            request(params = RemoteOperationParams.RouterOsRestRead("/system/resource"))
        )
        assertTrue(restWrite is RemoteOperationOutcome.InvalidRequest)
        val traversal = client.execute(
            request(params = RemoteOperationParams.RouterOsRestRead("/rest/system/../ppp/active"))
        )
        assertTrue(traversal is RemoteOperationOutcome.InvalidRequest)
        assertEquals("zero network calls on validation failure", 0, broker.hits.get())
    }

    @Test
    fun unconfiguredFailsClosed() = runBlocking {
        val disabled = ConfigurableRelayTransport(RelayEndpointConfig(enabled = false))
        val c = RemoteOperationClient(disabled, RelayConnectionTracker()) { "co-1" }
        val outcome = c.execute(request())
        assertTrue("got $outcome", outcome is RemoteOperationOutcome.Unconfigured)
        assertEquals(0, broker.hits.get())
    }

    @Test
    fun explicitCancelHitsBrokerEndpoint() = runBlocking {
        broker.responder = { path, _ ->
            if (path.endsWith("operation-cancel")) 200 to """{"cancelled":true,"requestId":"req-9"}"""
            else 200 to "{}"
        }
        assertTrue(client.cancel("req-9"))
        assertTrue(broker.paths.any { it.endsWith("/pipe/operation-cancel") })
        assertFalse(client.cancel("bad id!"))
    }

    @Test
    fun coroutineCancellationSendsBrokerCancel() = runBlocking {
        broker.delayMs = 4_000
        broker.responder = { path, _ ->
            if (path.endsWith("operation-cancel")) 200 to """{"cancelled":true}"""
            else 200 to """{"result":"ok","operation":"routeros_read","reading":{}}"""
        }
        val deferred = async(Dispatchers.IO) { client.execute(request(requestId = "req-slow")) }
        Thread.sleep(400)
        deferred.cancel()
        try {
            deferred.await()
            fail("expected CancellationException")
        } catch (_: CancellationException) {
            // expected
        }
        val deadline = System.currentTimeMillis() + 4_000
        var sawCancel = false
        while (System.currentTimeMillis() < deadline) {
            if (broker.paths.any { it.endsWith("/pipe/operation-cancel") }) { sawCancel = true; break }
            Thread.sleep(50)
        }
        assertTrue("broker must receive operation-cancel; paths=${broker.paths} bodies=${broker.bodies}", sawCancel)
    }

    @Test
    fun snmpWalkParamsSerializeTyped() = runBlocking {
        broker.responder = { _, _ ->
            200 to """{"requestId":"req-1","result":"ok","operation":"snmp_walk","reading":{"count":"1","0.oid":".1.3.6.1.2.1.1.5.0","0.value":"gw-1"}}"""
        }
        val outcome = client.execute(
            request(params = RemoteOperationParams.SnmpWalk(".1.3.6.1.2.1.1", 25))
        )
        val success = outcome as RemoteOperationOutcome.Success
        assertEquals("gw-1", success.reading["0.value"])
        val sent = broker.bodies.single()
        assertTrue(sent.contains("\"operation\":\"snmp_walk\""))
        assertTrue(sent.contains("\"rootOid\":\".1.3.6.1.2.1.1\""))
        assertTrue(sent.contains("\"maxEntries\":25"))
    }
}
