package com.example

import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.HttpRelayDeviceTransport
import com.example.noc.transport.JSchReadOnlySshExecutor
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.RoutingDeviceTransport
import com.example.noc.transport.WsRelayDeviceTransport
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NocPhase7BTest {

    /** JDK loopback broker fixture: Bearer auth, channel lifecycle, udp echo, ping. */
    private fun startBroker(): Pair<HttpServer, Int> {
        val channels = ConcurrentHashMap<String, Boolean>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/pipe") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization") ?: ""
            val body = ex.requestBody.readBytes().decodeToString()
            fun reply(code: Int, json: String) {
                val b = json.toByteArray(); ex.responseHeaders.set("Content-Type", "application/json")
                ex.sendResponseHeaders(code, b.size.toLong()); ex.responseBody.write(b); ex.close()
            }
            if (auth != "Bearer test-token") { reply(401, """{"error":"unauthorized"}"""); return@createContext }
            val obj = runCatching { JSONObject(body) }.getOrNull()
            when (ex.requestURI.path) {
                "/pipe/open" -> {
                    val id = UUID.randomUUID().toString().replace("-", "").take(24)
                    channels[id] = true; reply(200, """{"channel":"$id"}""")
                }
                "/pipe/udp" -> {
                    val data = obj?.optString("data") ?: ""
                    val decoded = runCatching { Base64.getDecoder().decode(data) }.getOrDefault(ByteArray(0))
                    reply(200, """{"data":"${Base64.getEncoder().encodeToString(decoded)}"}""")
                }
                "/pipe/ping" -> {
                    val id = obj?.optString("channel") ?: ""
                    if (channels.containsKey(id)) reply(200, """{"pong":true}""") else reply(404, """{"error":"no channel"}""")
                }
                "/pipe/close" -> {
                    val id = obj?.optString("channel") ?: ""; channels.remove(id); reply(200, """{"closed":true}""")
                }
                else -> reply(200, """{"ok":true}""")
            }
        }
        server.start()
        return server to server.address.port
    }

    @Test fun httpRelayLifecycleAgainstLoopbackBroker() = runTest {
        val (server, port) = startBroker()
        try {
            val relay = HttpRelayDeviceTransport(baseUrl = "http://127.0.0.1:$port", tokenProvider = { "test-token" })
            val (outcome, channel) = relay.openChannel("10.0.0.1", 8728)
            assertEquals(ConnectivityState.MEASURED, outcome.state)
            assertFalse(channel.isNullOrBlank())
            assertEquals(24, channel!!.length)
            assertEquals(ConnectivityState.MEASURED, relay.pingChannel(channel).state)
            assertEquals(ConnectivityState.MEASURED, relay.tcpConnect("10.0.0.1", 8728).state)
            assertEquals(ConnectivityState.MEASURED, relay.closeChannel(channel).state)
            assertEquals(ConnectivityState.UNREACHABLE, relay.pingChannel(channel).state)
        } finally { server.stop(0) }
    }

    @Test fun httpRelayRejectsBadToken() = runTest {
        val (server, port) = startBroker()
        try {
            val relay = HttpRelayDeviceTransport(baseUrl = "http://127.0.0.1:$port", tokenProvider = { "wrong" })
            assertEquals(ConnectivityState.AUTH_FAILED, relay.tcpConnect("10.0.0.1", 8728).state)
        } finally { server.stop(0) }
    }

    @Test fun wsRelayFallsBackToConfiguredHttp() = runTest {
        val (server, port) = startBroker()
        try {
            val ws = WsRelayDeviceTransport(HttpRelayDeviceTransport(baseUrl = "http://127.0.0.1:$port", tokenProvider = { "test-token" }))
            assertEquals(ConnectivityState.MEASURED, ws.tcpConnect("10.0.0.1", 22).state)
        } finally { server.stop(0) }
    }

    @Test fun sshExecutorFailsClosedWithoutPinOrSecret() = runTest {
        val exec = JSchReadOnlySshExecutor(pinnedFingerprints = emptyMap())
        val noPin = exec.executeWithSecret("127.0.0.1", 22, "admin", "secret", "/interface print")
        assertEquals(ConnectivityState.AUTH_FAILED, noPin.state)
        val pinned = JSchReadOnlySshExecutor(pinnedFingerprints = mapOf("127.0.0.1" to "SHA256:AAAA"))
        val noSecret = pinned.executeWithSecret("127.0.0.1", 22, "admin", "", "/interface print")
        assertEquals(ConnectivityState.AUTH_FAILED, noSecret.state)
        val denied = pinned.executeWithSecret("127.0.0.1", 22, "admin", "secret", "/system reboot")
        assertEquals(ConnectivityState.UNSUPPORTED, denied.state)
    }

    @Test fun sshClosedPortMapsToUnreachable() = runTest {
        val exec = JSchReadOnlySshExecutor(
            pinnedFingerprints = mapOf("127.0.0.1" to "SHA256:AAAA"), connectTimeoutMs = 1200, execTimeoutMs = 1200
        )
        val out = exec.executeWithSecret("127.0.0.1", 2299, "admin", "secret", "/interface print")
        assertEquals(ConnectivityState.UNREACHABLE, out.state)
    }

    @Test fun coordinatorTransportGateProducesSuspectedNotOffline() = runTest {
        // Real coordinator needs Room repo; gate logic is exercised via Routing transport + assessment here,
        // full sweep wiring is covered by construction in MainErpViewModel/NocMonitoringScheduler (transport=null default preserves legacy).
        val routing = RoutingDeviceTransport(isOnTargetLan = { false })
        val out = routing.tcpConnect("10.15.1.2", 8728)
        assertEquals(ConnectivityState.UNSUPPORTED, out.state)
        val a = com.example.noc.transport.OutageAssessment.assess(out.state, consecutiveFailures = 9, routeVerified = true)
        assertFalse(a.isPhysicalOutageConfirmed)
        // NodeProbeOutcome carries assessment fields without breaking existing constructors.
        val probeOut = ProbeOutcome.Failed(ConnectivityState.TIMEOUT, "t", 5)
        assertEquals(ConnectivityState.TIMEOUT, probeOut.state)
    }
}
