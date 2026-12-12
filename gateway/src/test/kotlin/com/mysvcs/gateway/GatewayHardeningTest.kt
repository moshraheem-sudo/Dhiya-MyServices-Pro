package com.mysvcs.gateway

import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 7C.2-D.4-A hardening — synthetic loopback fixtures only:
 * dispatcher deadline propagation into real drivers, cancelActive on
 * revocation / policy expiry / link loss, and zero-network authorization
 * failures (handler never invoked).
 */
class GatewayHardeningTest {

    private val http = HttpClient.newHttpClient()
    private var broker: RelayBroker? = null
    private var base: String = ""
    private val runtimes = mutableListOf<GatewayRuntime>()
    private val dispatchers = mutableListOf<OperationDispatcher>()
    private var nonceSeq = 0

    @After
    fun tearDown() {
        runtimes.forEach { runCatching { it.stop() } }
        runtimes.clear()
        dispatchers.forEach { runCatching { it.shutdown() } }
        dispatchers.clear()
        runCatching { broker?.stop() }
        broker = null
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

    private fun startBroker() {
        val b = RelayBroker(
            BrokerConfig(
                bindHost = "127.0.0.1", port = 0, adminToken = "test-admin-token",
                tokenTtlMs = 3_600_000, staleAfterMs = 1_200, auditSink = { }
            )
        )
        val port = b.start()
        broker = b
        base = "http://127.0.0.1:$port"
    }

    private fun enrollWithPolicy(gatewayBodyDevices: String): Pair<String, String> {
        val (code, body) = adminPost(
            "/admin/enroll",
            """{"companyId":"lab-co","label":"field-gw","devices":$gatewayBodyDevices}"""
        )
        assertEquals(201, code)
        val obj = GatewayJson.asObject(GatewayJson.parse(body))!!
        val gatewayId = GatewayJson.str(obj, "gatewayId")!!
        val token = GatewayJson.str(obj, "token")!!
        val (pcode, _) = adminPost(
            "/admin/policy",
            """{"gatewayId":"$gatewayId","siteId":"site-a","allowedOps":["routeros_read","snmp_get"],"policyTtlMs":3600000,"maxConcurrentOps":4,"opTimeoutMs":20000}"""
        )
        assertEquals(200, pcode)
        return gatewayId to token
    }

    private fun runtime(token: String, gatewayId: String, handlers: Map<OperationType, OperationHandler>): GatewayRuntime {
        val rt = GatewayRuntime(
            GatewayRuntime.GatewayRuntimeConfig(
                brokerWsUrl = "ws://127.0.0.1:${broker!!.actualWsPort}/ws",
                token = token,
                gatewayId = gatewayId,
                expectedCompanyId = "lab-co",
                label = "field-gw",
                heartbeatIntervalMs = 200,
                staleAfterMs = 1_500,
                maxConfigAgeMs = 60_000L,
                reconnectBaseMs = 50,
                reconnectCapMs = 200,
                maxReconnectAttempts = 0,
                connectTimeoutMs = 3_000,
                operationHandlers = handlers
            )
        )
        runtimes.add(rt)
        rt.start()
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline && !rt.isUsable()) Thread.sleep(25)
        assertTrue("gateway usable", rt.isUsable())
        return rt
    }

    private fun liveRequest(gatewayId: String, nonce: String) = OperationRequest(
        nonce = nonce, gatewayId = gatewayId, companyId = "lab-co", siteId = "site-a",
        deviceId = "dev-router", operation = OperationType.ROUTEROS_READ,
        params = OperationParams.RouterOsRead("/interface/ethernet"),
        issuedAtMs = System.currentTimeMillis(), expiresAtMs = System.currentTimeMillis() + 60_000
    )

    private fun blockingHandler(entered: CountDownLatch): OperationHandler = object : OperationHandler {
        override fun execute(request: OperationRequest): Map<String, String> {
            entered.countDown()
            return execute(request, Long.MAX_VALUE)
        }

        override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
            entered.countDown()
            try {
                CountDownLatch(1).await()
            } catch (_: InterruptedException) {
                throw DriverFailureException("cancelled")
            }
            return mapOf("unreachable" to "true")
        }
    }

    // ------------------------------------------------- deadline propagation

    private fun unitPolicy(timeoutMs: Long = 5_000L, expiresAt: Long = System.currentTimeMillis() + 3_600_000L) =
        GatewayPolicy(
            gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a", policyVersion = 3,
            policyExpiresAtMs = expiresAt, appliedAtMs = System.currentTimeMillis(),
            devices = listOf(
                PolicyDevice("dev-router", "127.0.0.1", 8728, "tcp", "site-a", OperationType.ALL),
                PolicyDevice("dev-snmp", "127.0.0.1", 161, "udp", "site-a", setOf(OperationType.SNMP_GET, OperationType.SNMP_WALK))
            ),
            allowedOps = OperationType.ALL, maxConcurrentOps = 4, opTimeoutMs = timeoutMs
        )

    private fun unitRequest(
        operation: OperationType = OperationType.SNMP_GET,
        params: OperationParams = OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0"),
        deviceId: String = "dev-snmp",
        expiresAt: Long = System.currentTimeMillis() + 60_000L
    ) = OperationRequest(
        nonce = "nonce-${++nonceSeq}", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
        deviceId = deviceId, operation = operation, params = params,
        issuedAtMs = System.currentTimeMillis(), expiresAtMs = expiresAt
    )

    private fun unitDispatcher(
        policy: GatewayPolicy,
        handlers: Map<OperationType, OperationHandler>
    ): OperationDispatcher = OperationDispatcher(
        policyProvider = { policy }, handlers = handlers
    ).also { dispatchers.add(it) }

    @Test
    fun dispatcherPropagatesPolicyDeadlineIntoHandler() {
        val seenDeadline = java.util.concurrent.atomic.AtomicLong(-1L)
        val handler = object : OperationHandler {
            override fun execute(request: OperationRequest): Map<String, String> = mapOf("x" to "y")
            override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
                seenDeadline.set(deadlineMs)
                return mapOf("x" to "y")
            }
        }
        val d = unitDispatcher(unitPolicy(timeoutMs = 300L), mapOf(OperationType.SNMP_GET to handler))
        val before = System.currentTimeMillis()
        val result = d.dispatch(unitRequest())
        val after = System.currentTimeMillis()
        assertTrue(result is OperationResult.Success)
        assertTrue("deadline ${seenDeadline.get()} within [${before + 200}, ${after + 400}]",
            seenDeadline.get() in (before + 200)..(after + 400))
    }

    @Test
    fun dispatcherDeadlineCapsRealSnmpHandlerBelowItsOwnTimeout() {
        // Silent UDP port: no agent answers. Handler ioTimeout is 2000ms, but
        // the dispatcher policy deadline (400ms) must bound the whole op.
        val silent = DatagramSocket(null).apply { bind(InetSocketAddress("127.0.0.1", 0)) }
        try {
            val port = silent.localPort
            val policy = unitPolicy(timeoutMs = 400L).copy(
                devices = listOf(PolicyDevice("dev-snmp", "127.0.0.1", port, "udp", "site-a", setOf(OperationType.SNMP_GET)))
            )
            val handler = SnmpReadHandler(
                resolver = DeviceEndpointResolver { id -> policy.devices.firstOrNull { it.deviceId == id } },
                communityProvider = { "fixture-ro".toCharArray() },
                ioTimeoutMs = 2_000L
            )
            val d = unitDispatcher(policy, mapOf(OperationType.SNMP_GET to handler))
            val started = System.currentTimeMillis()
            val result = d.dispatch(unitRequest())
            val elapsed = System.currentTimeMillis() - started
            assertTrue("failed/timed out, got $result", result is OperationResult.Failed || result is OperationResult.TimedOut)
            assertTrue("elapsed ${elapsed}ms must be < 1500ms (propagated deadline)", elapsed < 1_500)
        } finally {
            silent.close()
        }
    }

    @Test
    fun dispatcherDeadlineBoundsSilentRouterOsHandler() {
        val server = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
        val acceptThread = Thread {
            try {
                val s = server.accept()
                Thread.sleep(30_000)
                s.close()
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }
        try {
            val port = server.localPort
            val policy = unitPolicy(timeoutMs = 500L).copy(
                devices = listOf(PolicyDevice("dev-router", "127.0.0.1", port, "tcp", "site-a", setOf(OperationType.ROUTEROS_READ)))
            )
            val handler = RouterOsReadHandler(
                resolver = DeviceEndpointResolver { id -> policy.devices.firstOrNull { it.deviceId == id } },
                username = "admin",
                passwordProvider = { "fixture-pass".toCharArray() },
                ioTimeoutMs = 4_000
            )
            val d = unitDispatcher(policy, mapOf(OperationType.ROUTEROS_READ to handler))
            val started = System.currentTimeMillis()
            val result = d.dispatch(
                unitRequest(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/interface/ethernet"), "dev-router")
            )
            val elapsed = System.currentTimeMillis() - started
            assertTrue("got $result", result is OperationResult.Failed || result is OperationResult.TimedOut)
            assertTrue("elapsed ${elapsed}ms must be < 2500ms", elapsed < 2_500)
        } finally {
            server.close()
            acceptThread.interrupt()
        }
    }

    // ------------------------------------------------------------- cancelActive

    @Test
    fun cancelActiveInterruptsBlockedHandlerPromptly() {
        val entered = CountDownLatch(1)
        val d = unitDispatcher(unitPolicy(), mapOf(OperationType.SNMP_GET to blockingHandler(entered)))
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<OperationResult> { d.dispatch(unitRequest()) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(1, d.activeCount())
            val started = System.nanoTime()
            d.cancelActive()
            val result = future.get(5, TimeUnit.SECONDS)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue("got $result", result is OperationResult.Failed)
            assertEquals("cancelled", (result as OperationResult.Failed).detail)
            assertTrue("cancelled in ${elapsedMs}ms", elapsedMs < 3_000)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun unauthorizedRequestNeverInvokesHandler() {
        val calls = AtomicInteger(0)
        val handler = OperationHandler { calls.incrementAndGet(); mapOf("x" to "y") }
        val d = unitDispatcher(unitPolicy(), mapOf(OperationType.SNMP_GET to handler))
        // Device not in policy.
        val r1 = d.dispatch(unitRequest(deviceId = "dev-unknown"))
        assertTrue(r1 is OperationResult.Denied)
        // Operation not allowed for this device (routeros on snmp-only device is
        // denied at scope before params/handler).
        val r2 = d.dispatch(
            unitRequest(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/interface/ethernet"), "dev-snmp")
        )
        assertTrue(r2 is OperationResult.Denied)
        assertEquals(0, calls.get())
    }

    // ------------------------------------------- live revocation / link loss

    @Test
    fun revocationCancelsInFlightOperation() {
        startBroker()
        val (gatewayId, token) = enrollWithPolicy(
            """[{"host":"127.0.0.1","port":8728,"proto":"tcp","deviceId":"dev-router","siteId":"site-a","ops":["routeros_read","snmp_get"]}]"""
        )
        val entered = CountDownLatch(1)
        val rt = runtime(token, gatewayId, mapOf(OperationType.ROUTEROS_READ to blockingHandler(entered)))
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<OperationResult> { rt.dispatchOperation(liveRequest(gatewayId, "revoke-nonce")) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val (code, _) = adminPost("/admin/revoke", """{"gatewayId":"$gatewayId"}""")
            assertEquals(200, code)
            val result = future.get(8, TimeUnit.SECONDS)
            assertTrue("got $result", result is OperationResult.Failed)
            assertEquals("cancelled", (result as OperationResult.Failed).detail)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun linkLossCancelsInFlightOperation() {
        startBroker()
        val (gatewayId, token) = enrollWithPolicy(
            """[{"host":"127.0.0.1","port":8728,"proto":"tcp","deviceId":"dev-router","siteId":"site-a","ops":["routeros_read","snmp_get"]}]"""
        )
        val entered = CountDownLatch(1)
        val rt = runtime(token, gatewayId, mapOf(OperationType.ROUTEROS_READ to blockingHandler(entered)))
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<OperationResult> { rt.dispatchOperation(liveRequest(gatewayId, "linkloss-nonce")) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            broker!!.stop() // closes gateway link sockets + listener
            val result = future.get(8, TimeUnit.SECONDS)
            assertTrue("got $result", result is OperationResult.Failed || result is OperationResult.TimedOut)
        } finally {
            pool.shutdownNow()
            broker = null
        }
    }
}
