package com.mysvcs.gateway

import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 7C.2-C lab fixtures: synthetic operation dispatch against the
 * typed read-only contract. Authorized requests reach the synthetic
 * handler; foreign-company, foreign-site, stale/expired-policy,
 * unauthorized-operation, replayed and gateway-originated requests are
 * denied BEFORE any handler runs (handler counters stay at zero).
 * No real devices are contacted; handlers are in-process fixtures.
 */
class GatewayContractTest {

    private var now = 1_700_000_000_000L
    private var nonceSeq = 0
    private val handlerCalls = AtomicInteger(0)
    private val dispatchers = mutableListOf<OperationDispatcher>()
    private var liveBroker: RelayBroker? = null
    private var liveBase = ""
    private val liveRuntimes = mutableListOf<GatewayRuntime>()

    @After
    fun tearDown() {
        dispatchers.forEach { runCatching { it.shutdown() } }
        dispatchers.clear()
        liveRuntimes.forEach { runCatching { it.stop() } }
        liveRuntimes.clear()
        runCatching { liveBroker?.stop() }
        liveBroker = null
    }

    private fun fixtureHandler(): OperationHandler = OperationHandler {
        handlerCalls.incrementAndGet()
        mapOf("fixture" to it.operation.wire, "device" to it.deviceId)
    }

    private fun allHandlers(): Map<OperationType, OperationHandler> =
        OperationType.ALL.associateWith { fixtureHandler() }

    private fun policy(
        allowedOps: Set<OperationType> = OperationType.ALL,
        expiresAt: Long = now + 3_600_000L,
        appliedAt: Long = now,
        maxConcurrent: Int = 4,
        timeoutMs: Long = 5_000L
    ) = GatewayPolicy(
        gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
        policyVersion = 3, policyExpiresAtMs = expiresAt, appliedAtMs = appliedAt,
        devices = listOf(
            PolicyDevice("dev-router", "127.0.0.1", 8728, "tcp", "site-a", OperationType.ALL),
            PolicyDevice("dev-snmp", "127.0.0.1", 161, "udp", "site-a", setOf(OperationType.SNMP_GET, OperationType.SNMP_WALK)),
            PolicyDevice("dev-other-site", "127.0.0.1", 8729, "tcp", "site-b", OperationType.ALL)
        ),
        allowedOps = allowedOps, maxConcurrentOps = maxConcurrent, opTimeoutMs = timeoutMs
    )

    private fun dispatcher(
        p: GatewayPolicy? = policy(),
        handlers: Map<OperationType, OperationHandler> = allHandlers(),
        maxPolicyAgeMs: Long = 1_800_000L
    ): OperationDispatcher = OperationDispatcher(
        policyProvider = { p },
        handlers = handlers,
        maxPolicyAgeMs = maxPolicyAgeMs,
        clock = { now }
    ).also { dispatchers.add(it) }

    private fun request(
        operation: OperationType = OperationType.SNMP_GET,
        params: OperationParams = OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0"),
        deviceId: String = "dev-router",
        companyId: String = "lab-co",
        siteId: String = "site-a",
        gatewayId: String = "gw-1",
        nonce: String = "nonce-${++nonceSeq}",
        issuedAt: Long = now,
        expiresAt: Long = now + 60_000L,
        origin: RequestOrigin = RequestOrigin.APP
    ) = OperationRequest(
        nonce = nonce, gatewayId = gatewayId, companyId = companyId, siteId = siteId,
        deviceId = deviceId, operation = operation, params = params,
        issuedAtMs = issuedAt, expiresAtMs = expiresAt, origin = origin
    )

    private fun deniedReason(result: OperationResult): DenyReason? = (result as? OperationResult.Denied)?.reason

    // -------------------------------------------------------------- fixtures

    @Test
    fun authorizedDispatchSucceedsForEveryReadOperation() {
        val d = dispatcher()
        val cases = listOf(
            OperationType.ROUTEROS_READ to OperationParams.RouterOsRead("/interface/ethernet"),
            OperationType.SNMP_GET to OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0"),
            OperationType.SNMP_WALK to OperationParams.SnmpWalk(".1.3.6.1.4.1", 25),
            OperationType.SSH_READ to OperationParams.SshRead("system-resources"),
            OperationType.CPE_TELEMETRY_READ to OperationParams.CpeTelemetry("wireless"),
            OperationType.ONT_OPTICAL_READ to OperationParams.OntOptical
        )
        for ((op, params) in cases) {
            val result = d.dispatch(request(operation = op, params = params))
            assertTrue("expected success for $op, got $result", result is OperationResult.Success)
            assertEquals(op.wire, (result as OperationResult.Success).reading["fixture"])
        }
        assertEquals(6, handlerCalls.get())
    }

    @Test
    fun foreignCompanyAndGatewayDeniedBeforeHandler() {
        val d = dispatcher()
        assertEquals(DenyReason.COMPANY_MISMATCH, deniedReason(d.dispatch(request(companyId = "other-co"))))
        assertEquals(DenyReason.GATEWAY_MISMATCH, deniedReason(d.dispatch(request(gatewayId = "gw-2"))))
        assertEquals(0, handlerCalls.get())
    }

    @Test
    fun foreignSiteDeniedBeforeHandler() {
        val d = dispatcher()
        assertEquals(DenyReason.SITE_MISMATCH, deniedReason(d.dispatch(request(siteId = "site-b"))))
        // Correct request site, but the device belongs to another site.
        assertEquals(
            DenyReason.SITE_MISMATCH,
            deniedReason(d.dispatch(request(deviceId = "dev-other-site")))
        )
        assertEquals(0, handlerCalls.get())
    }

    @Test
    fun expiredAndStalePolicyDeniedBeforeHandler() {
        val expired = dispatcher(policy(expiresAt = now - 1))
        assertEquals(DenyReason.POLICY_EXPIRED, deniedReason(expired.dispatch(request())))

        val stale = dispatcher(policy(appliedAt = now - 3_600_000L), maxPolicyAgeMs = 1_800_000L)
        assertEquals(DenyReason.POLICY_STALE, deniedReason(stale.dispatch(request(nonce = "stale-1"))))

        val noPolicy = dispatcher(null)
        assertEquals(DenyReason.NO_POLICY, deniedReason(noPolicy.dispatch(request(nonce = "none-1"))))
        assertEquals(0, handlerCalls.get())
    }

    @Test
    fun unauthorizedOperationDeniedBeforeHandler() {
        val noSsh = dispatcher(policy(allowedOps = OperationType.ALL - OperationType.SSH_READ))
        assertEquals(
            DenyReason.OPERATION_NOT_ALLOWED,
            deniedReason(noSsh.dispatch(request(operation = OperationType.SSH_READ, params = OperationParams.SshRead("uptime"))))
        )
        // Device-scoped: dev-snmp may not run RouterOS reads.
        val d = dispatcher()
        assertEquals(
            DenyReason.OPERATION_NOT_ALLOWED,
            deniedReason(
                d.dispatch(
                    request(
                        operation = OperationType.ROUTEROS_READ,
                        params = OperationParams.RouterOsRead("/system/resource"),
                        deviceId = "dev-snmp"
                    )
                )
            )
        )
        assertEquals(DenyReason.DEVICE_NOT_AUTHORIZED, deniedReason(d.dispatch(request(deviceId = "dev-unknown"))))
        assertEquals(0, handlerCalls.get())
    }

    @Test
    fun replayedNonceDeniedSecondTime() {
        val d = dispatcher()
        val first = request(nonce = "single-use-1")
        assertTrue(d.dispatch(first) is OperationResult.Success)
        assertEquals(DenyReason.REPLAYED_REQUEST, deniedReason(d.dispatch(first)))
        assertEquals(1, handlerCalls.get())
        // A fresh nonce is a new request.
        assertTrue(d.dispatch(request()) is OperationResult.Success)
        assertEquals(2, handlerCalls.get())
    }

    @Test
    fun expiredSkewedAndGatewayOriginatedRequestsDenied() {
        val d = dispatcher()
        assertEquals(
            DenyReason.REQUEST_EXPIRED,
            deniedReason(d.dispatch(request(issuedAt = now - 120_000, expiresAt = now - 60_000)))
        )
        assertEquals(
            DenyReason.CLOCK_SKEW,
            deniedReason(d.dispatch(request(issuedAt = now + 120_000, expiresAt = now + 180_000)))
        )
        assertEquals(
            DenyReason.ORIGIN_NOT_ALLOWED,
            deniedReason(d.dispatch(request(origin = RequestOrigin.GATEWAY)))
        )
        assertEquals(0, handlerCalls.get())
    }

    @Test
    fun invalidParamsDeniedBeforeHandler() {
        val d = dispatcher()
        assertEquals(
            DenyReason.INVALID_PARAMS,
            deniedReason(d.dispatch(request(params = OperationParams.SnmpGet("not-an-oid"))))
        )
        assertEquals(
            DenyReason.INVALID_PARAMS,
            deniedReason(
                d.dispatch(
                    request(
                        operation = OperationType.ROUTEROS_READ,
                        params = OperationParams.RouterOsRead("/system/../identity")
                    )
                )
            )
        )
        assertEquals(
            DenyReason.INVALID_PARAMS,
            deniedReason(
                d.dispatch(request(operation = OperationType.SSH_READ, params = OperationParams.SshRead("rm -rf /")))
            )
        )
        // Params/operation pairing is contractual.
        assertEquals(
            DenyReason.INVALID_PARAMS,
            deniedReason(
                d.dispatch(request(operation = OperationType.SNMP_GET, params = OperationParams.SshRead("uptime")))
            )
        )
        assertEquals(0, handlerCalls.get())
    }

    @Test
    fun authorizedWithoutHandlerIsUnavailableNotDispatched() {
        val d = dispatcher(handlers = emptyMap())
        val result = d.dispatch(request())
        assertTrue("expected HandlerUnavailable, got $result", result is OperationResult.HandlerUnavailable)
        assertEquals(0, handlerCalls.get())
    }

    @Test
    fun concurrencyLimitRefusesBeforeHandlerAndTimeoutBoundsExecution() {
        val gate = CountDownLatch(1)
        val blocking = OperationHandler { _ ->
            handlerCalls.incrementAndGet()
            gate.await(5, TimeUnit.SECONDS)
            mapOf("fixture" to "cpe_telemetry_read")
        }
        val handlers = allHandlers() + (OperationType.CPE_TELEMETRY_READ to blocking)
        val d = dispatcher(policy(maxConcurrent = 1), handlers = handlers)

        var firstResult: OperationResult? = null
        val t = Thread({ firstResult = d.dispatch(request(operation = OperationType.CPE_TELEMETRY_READ, params = OperationParams.CpeTelemetry())) })
        t.start()
        val deadline = System.currentTimeMillis() + 5_000
        while (handlerCalls.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(10)

        // The single slot is busy: a second authorized request is refused pre-handler.
        assertEquals(DenyReason.RESOURCE_LIMIT, deniedReason(d.dispatch(request())))
        gate.countDown()
        t.join(5_000)
        assertTrue("first dispatch should succeed, got $firstResult", firstResult is OperationResult.Success)
        assertEquals(1, handlerCalls.get())

        // Timeout: handler runs (authorized) but is bounded by the policy timeout.
        val slow = OperationHandler { _ -> handlerCalls.incrementAndGet(); Thread.sleep(3_000); mapOf("fixture" to "slow") }
        val d2 = dispatcher(policy(timeoutMs = 150), handlers = mapOf(OperationType.SNMP_GET to slow))
        val timed = d2.dispatch(request(nonce = "timeout-1"))
        assertTrue("expected TimedOut, got $timed", timed is OperationResult.TimedOut)
        assertEquals(2, handlerCalls.get())
    }

    // ------------------------------------------------------- live broker sync

    @Test
    fun liveBrokerPolicySyncDrivesDispatchDecisions() {
        val broker = RelayBroker(
            BrokerConfig(bindHost = "127.0.0.1", port = 0, adminToken = "test-admin-token", auditSink = {})
        )
        liveBroker = broker
        val port = broker.start()
        liveBase = "http://127.0.0.1:$port"
        val http = HttpClient.newHttpClient()

        fun adminPost(path: String, json: String): Pair<Int, String> {
            val req = HttpRequest.newBuilder(URI.create(liveBase + path))
                .header("Authorization", "Bearer test-admin-token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofSeconds(10))
                .build()
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            return resp.statusCode() to resp.body()
        }

        val (code, body) = adminPost(
            "/admin/enroll",
            """{"companyId":"lab-co","siteId":"site-a","label":"field-gw",""" +
                """"allowedOps":["routeros_read","snmp_get","cpe_telemetry_read","ont_optical_read"],""" +
                """"policyTtlMs":3600000,"maxConcurrentOps":2,"opTimeoutMs":5000,""" +
                """"devices":[{"host":"127.0.0.1","port":8728,"proto":"tcp","deviceId":"dev-router","siteId":"site-a","ops":["routeros_read","snmp_get"]}]}"""
        )
        assertEquals(201, code)
        val enrolled = GatewayJson.asObject(GatewayJson.parse(body))!!
        val gatewayId = GatewayJson.str(enrolled, "gatewayId")!!
        val token = GatewayJson.str(enrolled, "token")!!

        val rt = GatewayRuntime(
            GatewayRuntime.GatewayRuntimeConfig(
                brokerWsUrl = "ws://127.0.0.1:${broker.actualWsPort}/ws",
                token = token, gatewayId = gatewayId, expectedCompanyId = "lab-co",
                label = "field-gw", heartbeatIntervalMs = 200, staleAfterMs = 1_500,
                reconnectBaseMs = 50, reconnectCapMs = 200, maxReconnectAttempts = 0,
                connectTimeoutMs = 3_000, operationHandlers = allHandlers()
            )
        )
        liveRuntimes.add(rt)
        rt.start()
        assertTrue("gateway should become usable", rt.awaitUsable(8_000))

        val pol = rt.policySnapshot()
        assertNotNull(pol)
        assertEquals("site-a", pol!!.siteId)
        assertEquals(1L, pol.policyVersion)
        assertEquals("dev-router", pol.devices.single().deviceId)
        assertEquals(setOf(OperationType.ROUTEROS_READ, OperationType.SNMP_GET), pol.devices.single().allowedOps)
        assertEquals(2, pol.maxConcurrentOps)
        assertTrue(pol.policyExpiresAtMs > System.currentTimeMillis())

        fun liveRequest(op: OperationType, params: OperationParams, nonce: String) = OperationRequest(
            nonce = nonce, gatewayId = gatewayId, companyId = "lab-co", siteId = "site-a",
            deviceId = "dev-router", operation = op, params = params,
            issuedAtMs = System.currentTimeMillis(), expiresAtMs = System.currentTimeMillis() + 60_000
        )

        val ok = rt.dispatchOperation(
            liveRequest(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/system/resource"), "live-1")
        )
        assertTrue("expected live success, got $ok", ok is OperationResult.Success)
        assertEquals(1, handlerCalls.get())

        // SSH is not in the enrolled ops / device ops: denied before the handler.
        val denied = rt.dispatchOperation(
            liveRequest(OperationType.SSH_READ, OperationParams.SshRead("uptime"), "live-2")
        )
        assertEquals(DenyReason.OPERATION_NOT_ALLOWED, deniedReason(denied))
        assertEquals(1, handlerCalls.get())

        // Policy update bumps the version and pushes a new snapshot; SSH becomes allowed.
        val (pcode, pbody) = adminPost(
            "/admin/policy",
            """{"gatewayId":"$gatewayId","allowedOps":["routeros_read","snmp_get","ssh_read"],"policyTtlMs":3600000}"""
        )
        assertEquals(200, pcode)
        assertTrue(pbody.contains("\"pushed\":true"))

        val deadline = System.currentTimeMillis() + 8_000
        var v2 = false
        while (System.currentTimeMillis() < deadline) {
            if (rt.policySnapshot()?.policyVersion == 2L) { v2 = true; break }
            Thread.sleep(25)
        }
        assertTrue("policy v2 should be pushed to the live gateway", v2)
        // Device-level ops still exclude SSH, so broaden the device via /admin/devices replace.
        val (dcode, _) = adminPost(
            "/admin/devices",
            """{"gatewayId":"$gatewayId","host":"127.0.0.1","port":8728,"proto":"tcp","deviceId":"dev-router","siteId":"site-a","ops":["routeros_read","snmp_get","ssh_read"]}"""
        )
        assertEquals(200, dcode)
        val deadline2 = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline2) {
            val dev = rt.policySnapshot()?.devices?.singleOrNull()
            if (dev != null && OperationType.SSH_READ in dev.allowedOps) break
            Thread.sleep(25)
        }
        val ok2 = rt.dispatchOperation(
            liveRequest(OperationType.SSH_READ, OperationParams.SshRead("uptime"), "live-3")
        )
        assertTrue("expected ssh success after policy v3 device update, got $ok2", ok2 is OperationResult.Success)
        assertEquals(2, handlerCalls.get())
    }
}
