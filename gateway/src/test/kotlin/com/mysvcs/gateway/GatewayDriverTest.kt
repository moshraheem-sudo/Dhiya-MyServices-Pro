package com.mysvcs.gateway

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 7C.2-D.1 lab fixtures: RouterOS binary-API and SNMPv2c read-only
 * drivers exercised through the 7C.2-C dispatcher against LOCAL synthetic
 * servers only (loopback UDP SNMP agent + loopback TCP RouterOS script
 * server). Proves: authorized reads succeed on the wire, wrong
 * credentials fail sanitized, timeouts/cancellation are bounded, secret
 * provider arrays are wiped, and unauthorized operations are denied
 * before any network connection is made.
 */
class GatewayDriverTest {

    private var now = System.currentTimeMillis()
    private var nonceSeq = 0
    private val dispatchers = mutableListOf<OperationDispatcher>()
    private val closables = mutableListOf<Closeable>()

    // ------------------------------------------------------------ SNMP agent

    private inner class SnmpAgent(private val expectedCommunity: String, private val drop: Boolean = false) {
        val socket = DatagramSocket(0, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val requests = Collections.synchronizedList(mutableListOf<Triple<Int, String, String>>()) // pduTag, community, oid
        private fun varBindFor(oid: String): SnmpBer.VarBind = when (oid) {
            ".1.3.6.1.2.1.1.5.0" -> SnmpBer.VarBind(oid, SnmpBer.TAG_OCTET_STRING, "lab-agent".toByteArray())
            ".1.3.6.1.2.1.1.3.0" -> SnmpBer.VarBind(oid, SnmpBer.TAG_TIMETICKS, SnmpBer.encodeInt(123456L))
            ".1.3.6.1.4.1.9.1" -> SnmpBer.VarBind(oid, SnmpBer.TAG_INTEGER, SnmpBer.encodeInt(11L))
            ".1.3.6.1.4.1.9.2" -> SnmpBer.VarBind(oid, SnmpBer.TAG_GAUGE32, SnmpBer.encodeInt(22L))
            ".1.3.6.1.4.1.9.3" -> SnmpBer.VarBind(oid, SnmpBer.TAG_OCTET_STRING, "third".toByteArray())
            ".1.3.6.1.4.1.10.1" -> SnmpBer.VarBind(oid, SnmpBer.TAG_INTEGER, SnmpBer.encodeInt(99L))
            else -> SnmpBer.VarBind(oid, SnmpBer.TAG_INTEGER, SnmpBer.encodeInt(0L))
        }
        private val knownOids = listOf(
            ".1.3.6.1.2.1.1.3.0", ".1.3.6.1.2.1.1.5.0",
            ".1.3.6.1.4.1.9.1", ".1.3.6.1.4.1.9.2", ".1.3.6.1.4.1.9.3", ".1.3.6.1.4.1.10.1"
        ).sortedWith(oidComparator)
        @Volatile private var running = true
        val thread = Thread({
            val buf = ByteArray(8192)
            while (running) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(pkt)
                } catch (_: Exception) {
                    break
                }
                val raw = pkt.data.copyOf(pkt.length)
                val msg = SnmpBer.parse(raw) ?: continue
                val oid = msg.varBinds.firstOrNull()?.oid ?: continue
                requests.add(Triple(msg.pduTag, msg.community, oid))
                if (drop || msg.community != expectedCommunity) continue
                val vb: SnmpBer.VarBind = if (msg.pduTag == SnmpBer.PDU_GET) {
                    if (oid in knownOids) varBindFor(oid) else SnmpBer.VarBind(oid, SnmpBer.TAG_NO_SUCH_OBJECT, ByteArray(0))
                } else {
                    val next = knownOids.firstOrNull { oidComparator.compare(it, oid) > 0 }
                    if (next == null) SnmpBer.VarBind(oid, SnmpBer.TAG_END_OF_MIB_VIEW, ByteArray(0)) else varBindFor(next)
                }
                val resp = SnmpBer.buildResponse(msg.community, msg.requestId, listOf(vb))
                try {
                    socket.send(DatagramPacket(resp, resp.size, pkt.address, pkt.port))
                } catch (_: Exception) {
                }
            }
        }, "fixture-snmp-agent").apply { isDaemon = true; start() }

        fun close() {
            running = false
            runCatching { socket.close() }
        }
    }

    // --------------------------------------------------------- RouterOS fake

    private enum class RosMode { SINGLE, CHALLENGE, AUTHFAIL, HANG }

    private inner class RouterOsServer {
        val socket = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val accepts = AtomicInteger(0)
        val loginWords = Collections.synchronizedList(mutableListOf<RouterOsWire.Sentence>())
        val commands = Collections.synchronizedList(mutableListOf<String>())
        @Volatile var mode = RosMode.SINGLE
        @Volatile var expectedPassword = "fixture-pass"
        @Volatile var responseOk = false
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client: Socket = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                accepts.incrementAndGet()
                try {
                    handle(client)
                } catch (_: Exception) {
                } finally {
                    runCatching { client.close() }
                }
            }
        }, "fixture-routeros").apply { isDaemon = true; start() }

        private fun handle(client: Socket) {
            client.soTimeout = 5_000
            val input = client.getInputStream()
            val output = client.getOutputStream()
            if (mode == RosMode.HANG) {
                Thread.sleep(10_000)
                return
            }
            while (true) {
                val sentence = RouterOsWire.readSentence(input) ?: return
                when (sentence.type) {
                    "/login" -> {
                        loginWords.add(sentence)
                        when (mode) {
                            RosMode.AUTHFAIL -> {
                                output.write(RouterOsWire.encodeSentence(listOf("!trap", "=message=invalid user name or password")))
                                output.write(RouterOsWire.encodeSentence(listOf("!done")))
                            }
                            RosMode.CHALLENGE -> {
                                if (sentence.attrs.containsKey("password")) {
                                    output.write(RouterOsWire.encodeSentence(listOf("!done", "=ret=0102030405060708")))
                                } else {
                                    val challenge = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
                                    val md5 = MessageDigest.getInstance("MD5").apply {
                                        update(0.toByte()); update(expectedPassword.toByteArray()); update(challenge)
                                    }.digest()
                                    val expected = "00" + md5.joinToString("") { "%02x".format(it) }
                                    responseOk = sentence.attrs["response"] == expected &&
                                        sentence.attrs["password"] == null
                                    output.write(RouterOsWire.encodeSentence(listOf("!done")))
                                }
                            }
                            else -> {
                                val ok = sentence.attrs["password"] == expectedPassword
                                output.write(
                                    RouterOsWire.encodeSentence(
                                        if (ok) listOf("!done") else listOf("!trap", "=message=invalid user name or password")
                                    )
                                )
                            }
                        }
                        output.flush()
                    }
                    else -> {
                        commands.add(sentence.type)
                        if (sentence.type.contains("trapme")) {
                            output.write(RouterOsWire.encodeSentence(listOf("!trap", "=message=no such command")))
                            output.write(RouterOsWire.encodeSentence(listOf("!done")))
                        } else {
                            output.write(RouterOsWire.encodeSentence(listOf("!re", "=version=7.15.3", "=cpu-load=3", "=free-memory=1000000")))
                            output.write(RouterOsWire.encodeSentence(listOf("!done")))
                        }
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

    private lateinit var snmpAgent: SnmpAgent
    private lateinit var rosServer: RouterOsServer

    @Before
    fun setUp() {
        snmpAgent = SnmpAgent(expectedCommunity = "lab-ro")
        rosServer = RouterOsServer()
        closables.add(Closeable { snmpAgent.close() })
        closables.add(Closeable { rosServer.close() })
    }

    @After
    fun tearDown() {
        dispatchers.forEach { runCatching { it.shutdown() } }
        dispatchers.clear()
        closables.forEach { runCatching { it.close() } }
        closables.clear()
    }

    companion object {
        val oidComparator = Comparator<String> { a, b ->
            val aa = a.trimStart('.').split(".").map { it.toLong() }
            val bb = b.trimStart('.').split(".").map { it.toLong() }
            var r = 0
            for (i in 0 until minOf(aa.size, bb.size)) {
                r = aa[i].compareTo(bb[i])
                if (r != 0) break
            }
            if (r == 0) r = aa.size.compareTo(bb.size)
            r
        }
    }

    // -------------------------------------------------------------- helpers

    private fun policy(
        devices: List<PolicyDevice>,
        allowedOps: Set<OperationType> = OperationType.ALL
    ) = GatewayPolicy(
        gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a", policyVersion = 1,
        policyExpiresAtMs = now + 3_600_000L, appliedAtMs = now,
        devices = devices, allowedOps = allowedOps, maxConcurrentOps = 4, opTimeoutMs = 5_000L
    )

    private fun snmpDevice() = PolicyDevice("dev-snmp", "127.0.0.1", snmpAgent.port, "udp", "site-a", OperationType.ALL)
    private fun rosDevice() = PolicyDevice("dev-router", "127.0.0.1", rosServer.port, "tcp", "site-a", OperationType.ALL)

    private fun dispatcher(p: GatewayPolicy, handlers: Map<OperationType, OperationHandler>): OperationDispatcher {
        val resolver = DeviceEndpointResolver { id -> p.device(id) }
        val realHandlers = handlers.mapValues { (_, h) -> h }
        return OperationDispatcher(
            policyProvider = { p },
            handlers = realHandlers,
            clock = { now }
        ).also { dispatchers.add(it) }.also { d ->
            // Handlers were built with the same resolver (see callers).
            check(resolver.resolve(p.devices.first().deviceId) != null)
            d
        }
    }

    private fun request(
        operation: OperationType,
        params: OperationParams,
        deviceId: String
    ) = OperationRequest(
        nonce = "drv-${++nonceSeq}", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
        deviceId = deviceId, operation = operation, params = params,
        issuedAtMs = now, expiresAtMs = now + 60_000L
    )

    private fun snmpHandler(community: String, ioTimeoutMs: Long = 2_000L): Pair<SnmpReadHandler, CharArray> {
        val communityChars = community.toCharArray()
        val handler = SnmpReadHandler(
            resolver = DeviceEndpointResolver { id -> currentPolicy?.device(id) },
            communityProvider = { communityChars },
            ioTimeoutMs = ioTimeoutMs
        )
        return handler to communityChars
    }

    @Volatile private var currentPolicy: GatewayPolicy? = null

    private fun rosHandler(passwordProvider: (deviceId: String) -> CharArray?, ioTimeoutMs: Int = 4_000) = RouterOsReadHandler(
        resolver = DeviceEndpointResolver { id -> currentPolicy?.device(id) },
        username = "fixture-admin",
        passwordProvider = passwordProvider,
        ioTimeoutMs = ioTimeoutMs,
        connectTimeoutMs = 2_000
    )

    // ---------------------------------------------------------------- SNMP

    @Test
    fun snmpGetSucceedsThroughDispatcherAndWipesCommunityArray() {
        val p = policy(listOf(snmpDevice()))
        currentPolicy = p
        val (handler, communityChars) = snmpHandler("lab-ro")
        val d = dispatcher(p, mapOf(OperationType.SNMP_GET to handler))

        val result = d.dispatch(request(OperationType.SNMP_GET, OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0"), "dev-snmp"))

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val success = result as OperationResult.Success
        assertEquals("lab-agent", success.reading["value"])
        assertEquals(".1.3.6.1.2.1.1.5.0", success.reading["oid"])
        assertEquals(1, snmpAgent.requests.size)
        assertEquals(SnmpBer.PDU_GET, snmpAgent.requests[0].first)
        assertEquals("lab-ro", snmpAgent.requests[0].second)
        assertTrue("provider secret array must be wiped by the handler", communityChars.all { it == '\u0000' })
    }

    @Test
    fun snmpWalkCollectsSubtreeAndStopsOutside() {
        val p = policy(listOf(snmpDevice()))
        currentPolicy = p
        val (handler, _) = snmpHandler("lab-ro")
        val d = dispatcher(p, mapOf(OperationType.SNMP_WALK to handler))

        val result = d.dispatch(
            request(OperationType.SNMP_WALK, OperationParams.SnmpWalk(".1.3.6.1.4.1.9", 10), "dev-snmp")
        )
        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertEquals("3", reading["count"])
        assertEquals(".1.3.6.1.4.1.9.1", reading["0.oid"])
        assertEquals("11", reading["0.value"])
        assertEquals("22", reading["1.value"])
        assertEquals("third", reading["2.value"])
        assertTrue(snmpAgent.requests.all { it.first == SnmpBer.PDU_GETNEXT })
    }

    @Test
    fun snmpWrongCommunityFailsSanitizedTimeout() {
        val p = policy(listOf(snmpDevice()))
        currentPolicy = p
        val (handler, _) = snmpHandler("wrong-community", ioTimeoutMs = 400L)
        val d = dispatcher(p, mapOf(OperationType.SNMP_GET to handler))

        val started = System.currentTimeMillis()
        val result = d.dispatch(request(OperationType.SNMP_GET, OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0"), "dev-snmp"))
        val elapsed = System.currentTimeMillis() - started

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("timeout", (result as OperationResult.Failed).detail)
        assertTrue("bounded by io timeout, elapsed=$elapsed", elapsed < 3_000)
        assertFalse(result.toString().contains("wrong-community"))
    }

    @Test
    fun snmpUnauthorizedDeniedBeforeNetwork() {
        val p = policy(listOf(snmpDevice()), allowedOps = OperationType.ALL - OperationType.SNMP_GET)
        currentPolicy = p
        val (handler, _) = snmpHandler("lab-ro")
        val d = dispatcher(p, mapOf(OperationType.SNMP_GET to handler))
        val before = snmpAgent.requests.size

        val result = d.dispatch(request(OperationType.SNMP_GET, OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0"), "dev-snmp"))

        assertTrue(result is OperationResult.Denied)
        assertEquals(DenyReason.OPERATION_NOT_ALLOWED, (result as OperationResult.Denied).reason)
        assertEquals(before, snmpAgent.requests.size)
    }

    @Test
    fun snmpCancellationViaInterruptIsPrompt() {
        val silent = SnmpAgent(expectedCommunity = "lab-ro", drop = true)
        closables.add(Closeable { silent.close() })
        val device = PolicyDevice("dev-silent", "127.0.0.1", silent.port, "udp", "site-a", OperationType.ALL)
        currentPolicy = policy(listOf(device))
        val (handler, _) = snmpHandler("lab-ro", ioTimeoutMs = 10_000L)

        var failure: DriverFailureException? = null
        var otherError: Throwable? = null
        val req = request(OperationType.SNMP_GET, OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0"), "dev-silent")
        val t = Thread({
            try {
                handler.execute(req)
            } catch (e: DriverFailureException) {
                failure = e
            } catch (e: Throwable) {
                otherError = e
            }
        })
        t.start()
        Thread.sleep(250)
        t.interrupt()
        t.join(3_000)

        assertFalse("handler thread must finish promptly after interrupt", t.isAlive)
        assertEquals("cancelled", failure?.code)
        assertEquals(null, otherError)
    }

    // -------------------------------------------------------------- RouterOS

    @Test
    fun routerOsSingleStageLoginAndPrintSucceeds() {
        val p = policy(listOf(rosDevice()))
        currentPolicy = p
        val passwordChars = "fixture-pass".toCharArray()
        val handler = rosHandler({ passwordChars.copyOf() })
        val d = dispatcher(p, mapOf(OperationType.ROUTEROS_READ to handler))

        val result = d.dispatch(
            request(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/system/resource"), "dev-router")
        )

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertEquals("7.15.3", reading["version"])
        assertEquals("1", reading["rows"])
        assertEquals(listOf("/system/resource/print"), rosServer.commands.toList())
        assertEquals("fixture-admin", rosServer.loginWords.first().attrs["name"])
        assertFalse("password must not appear in the result", result.toString().contains("fixture-pass"))
    }

    @Test
    fun routerOsLegacyChallengeLoginSucceeds() {
        rosServer.mode = RosMode.CHALLENGE
        val p = policy(listOf(rosDevice()))
        currentPolicy = p
        val handler = rosHandler({ "fixture-pass".toCharArray() })
        val d = dispatcher(p, mapOf(OperationType.ROUTEROS_READ to handler))

        val result = d.dispatch(
            request(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/system/resource"), "dev-router")
        )

        assertTrue("expected Success got $result", result is OperationResult.Success)
        assertEquals(2, rosServer.loginWords.size)
        assertTrue("server must verify the MD5 challenge response", rosServer.responseOk)
    }

    @Test
    fun routerOsAuthFailureAndTrapFailSanitized() {
        rosServer.mode = RosMode.AUTHFAIL
        val p = policy(listOf(rosDevice()))
        currentPolicy = p
        val handler = rosHandler({ "wrong-pass".toCharArray() })
        val d = dispatcher(p, mapOf(OperationType.ROUTEROS_READ to handler))

        val auth = d.dispatch(request(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/system/resource"), "dev-router"))
        assertTrue("expected Failed got $auth", auth is OperationResult.Failed)
        assertEquals("auth-failed", (auth as OperationResult.Failed).detail)
        assertFalse(auth.toString().contains("wrong-pass"))
        assertFalse(auth.toString().contains("invalid user name"))

        rosServer.mode = RosMode.SINGLE
        rosServer.expectedPassword = "fixture-pass"
        val d2 = dispatcher(p, mapOf(OperationType.ROUTEROS_READ to rosHandler({ "fixture-pass".toCharArray() })))
        val trap = d2.dispatch(request(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/interface/trapme"), "dev-router"))
        assertTrue("expected Failed got $trap", trap is OperationResult.Failed)
        assertEquals("trap", (trap as OperationResult.Failed).detail)
    }

    @Test
    fun routerOsUnauthorizedDeniedBeforeConnect() {
        val p = policy(listOf(rosDevice()), allowedOps = OperationType.ALL - OperationType.ROUTEROS_READ)
        currentPolicy = p
        val handler = rosHandler({ "fixture-pass".toCharArray() })
        val d = dispatcher(p, mapOf(OperationType.ROUTEROS_READ to handler))
        val before = rosServer.accepts.get()

        val result = d.dispatch(request(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/system/resource"), "dev-router"))

        assertTrue(result is OperationResult.Denied)
        assertEquals(DenyReason.OPERATION_NOT_ALLOWED, (result as OperationResult.Denied).reason)
        assertEquals(before, rosServer.accepts.get())
    }

    @Test
    fun routerOsTimeoutIsBounded() {
        rosServer.mode = RosMode.HANG
        val device = rosDevice()
        currentPolicy = policy(listOf(device))
        val handler = rosHandler({ "fixture-pass".toCharArray() }, ioTimeoutMs = 400)

        val started = System.nanoTime()
        try {
            handler.execute(request(OperationType.ROUTEROS_READ, OperationParams.RouterOsRead("/system/resource"), "dev-router"))
            fail("expected DriverFailureException timeout")
        } catch (e: DriverFailureException) {
            assertEquals("timeout", e.code)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("bounded read, elapsed=$elapsedMs", elapsedMs < 3_000)
    }
}
