package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.preferences.AppPreferencesRepository
import com.example.core.preferences.UserUiPreferences
import com.example.noc.transport.ConfigurableRelayTransport
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.RelayConnState
import com.example.noc.transport.RelayConnectionTracker
import com.example.noc.transport.RelayEndpointConfig
import com.example.noc.transport.RoutingDeviceTransport
import com.example.noc.transport.TransportKind
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowLooper
import android.os.Looper
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 7C.1 app-side tests: relay config defaults (disabled), encrypted
 * token storage, hot-swappable transport behavior, RoutingDeviceTransport
 * selection, heartbeat status state machine, and VM wiring.
 * The broker itself is covered end-to-end by :relay-server tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7C1Test {

    private lateinit var context: Context
    private val vmStore = androidx.lifecycle.ViewModelStore()

    private fun registerVm(vm: MainErpViewModel): MainErpViewModel {
        vmStore.put("vm-" + System.nanoTime(), vm)
        return vm
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:123456789:android:test")
                    .setApiKey("AIzaSyTestKeyForRobolectric00000000")
                    .setProjectId("test-proj")
                    .build()
            )
        }
    }

    @After
    fun tearDown() {
        vmStore.clear()
        repeat(3) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(30)
        }
    }

    /** Minimal contract-faithful broker double for the app client. */
    private class FixtureBroker {
        val opens = AtomicInteger(0)
        val closes = AtomicInteger(0)
        val unauthorized = AtomicBoolean(false)
        lateinit var server: HttpServer
        var port: Int = 0

        fun start(): FixtureBroker {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/pipe/heartbeat") { ex ->
                ex.requestBody.readBytes()
                if (unauthorized.get()) reply(ex, 401, "{\"error\":\"unauthorized\"}")
                else reply(ex, 200, "{\"ok\":true,\"status\":\"CONNECTED\",\"expiresAtMs\":9999999999999}")
            }
            server.createContext("/pipe/open") { ex ->
                ex.requestBody.readBytes()
                opens.incrementAndGet()
                reply(ex, 200, "{\"channel\":\"fixture-channel\",\"op\":\"opened\"}")
            }
            server.createContext("/pipe/close") { ex ->
                ex.requestBody.readBytes()
                closes.incrementAndGet()
                reply(ex, 200, "{\"ok\":true}")
            }
            server.start()
            port = server.address.port
            return this
        }

        private fun reply(ex: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        fun stop() = server.stop(0)
    }

    // ------------------------------------------------------------ tracker

    @Test
    fun trackerLifecycleStates() {
        val t = RelayConnectionTracker(staleAfterMs = 90_000)
        assertEquals(RelayConnState.UNSUPPORTED, t.state)
        assertEquals(RelayConnState.UNSUPPORTED, t.onConfig(false, 1_000))
        assertEquals(RelayConnState.CONNECTING, t.onConfig(true, 1_000))
        t.onFailure(2_000)
        assertEquals(RelayConnState.DISCONNECTED, t.state)
        assertEquals(RelayConnState.CONNECTING, t.onConfig(true, 3_000))
        t.onSuccess(5_000, expiresAtMs = 123_456)
        assertEquals(RelayConnState.CONNECTED, t.state)
        assertEquals(123_456L, t.tokenExpiresAtMs)
        assertEquals(0, t.consecutiveFailures)
        // Age decay without a network attempt.
        assertEquals(RelayConnState.CONNECTED, t.tick(5_000 + 90_000))
        assertEquals(RelayConnState.STALE, t.tick(5_000 + 90_001))
        // Unauthorized is sticky.
        t.onUnauthorized()
        assertEquals(RelayConnState.UNAUTHORIZED, t.tick(5_000 + 10_000_000))
        assertEquals(RelayConnState.UNAUTHORIZED, t.onConfig(true, 5_000 + 10_000_000))
        // Success clears it; reset returns to UNSUPPORTED.
        t.onSuccess(9_000_000)
        assertEquals(RelayConnState.CONNECTED, t.state)
        t.reset()
        assertEquals(RelayConnState.UNSUPPORTED, t.state)
        assertEquals(0L, t.lastOkAtMs)
    }

    // ------------------------------------------------------------ transport

    @Test
    fun configurableRelayDisabledByDefault() = runBlocking {
        val transport = ConfigurableRelayTransport()
        assertEquals(TransportKind.DISABLED, transport.kind)
        assertEquals(ConnectivityState.UNSUPPORTED, transport.tcpConnect("192.168.1.1", 8728).state)
        assertEquals(ConnectivityState.UNSUPPORTED, transport.udpExchange("192.168.1.1", 161, byteArrayOf(1)).state)
        assertNull(transport.openSocket("192.168.1.1", 8728, false))
        assertEquals(ConnectivityState.UNSUPPORTED, transport.heartbeat().first.state)
        // Enabled flag without URL/token is still fail-closed.
        transport.config = RelayEndpointConfig(enabled = true, baseUrl = "", token = "t")
        assertEquals(TransportKind.DISABLED, transport.kind)
        assertEquals(ConnectivityState.UNSUPPORTED, transport.heartbeat().first.state)
    }

    @Test
    fun configurableRelayAgainstFixtureBroker() = runBlocking {
        val fixture = FixtureBroker().start()
        try {
            val transport = ConfigurableRelayTransport(
                RelayEndpointConfig(
                    enabled = true,
                    baseUrl = "http://127.0.0.1:${fixture.port}",
                    token = "gw-token-1"
                )
            )
            assertEquals(TransportKind.RELAY_HTTP, transport.kind)
            val (outcome, json) = transport.heartbeat()
            assertEquals(ConnectivityState.MEASURED, outcome.state)
            assertEquals(9999999999999L, json?.optLong("expiresAtMs", 0L))

            // tcpConnect opens AND closes its probe channel (no leaked channels).
            val tcp = transport.tcpConnect("192.168.88.1", 8728)
            assertEquals(ConnectivityState.MEASURED, tcp.state)
            assertEquals(1, fixture.opens.get())
            assertEquals(1, fixture.closes.get())

            fixture.unauthorized.set(true)
            assertEquals(ConnectivityState.AUTH_FAILED, transport.heartbeat().first.state)
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun malformedRelayUrlsNeverThrow() = runBlocking {
        // Regression (on-device crash 2026-12-11): a hand-mangled broker URL
        // ("tp://...") made Request.Builder.url throw IllegalArgumentException
        // inside the heartbeat loop and crashed the process. Malformed URLs
        // must fail soft everywhere.
        val bad = ConfigurableRelayTransport(
            RelayEndpointConfig(enabled = true, baseUrl = "tp://127.0.0.1:18765", token = "tok")
        )
        assertFalse(RelayEndpointConfig(enabled = true, baseUrl = "tp://x", token = "tok").isConfigured())
        val hb = bad.heartbeat().first
        assertEquals(ConnectivityState.UNREACHABLE, hb.state)
        val tcp = bad.tcpConnect("192.168.88.1", 8728)
        assertFalse(tcp.state == ConnectivityState.MEASURED)
        assertEquals(ConnectivityState.UNREACHABLE, bad.udpExchange("192.168.88.1", 161, byteArrayOf(1)).state)

        val direct = com.example.noc.transport.HttpRelayDeviceTransport(
            baseUrl = "tp://127.0.0.1:18765", tokenProvider = { "tok" }
        )
        assertEquals(ConnectivityState.UNREACHABLE, direct.tcpConnect("192.168.88.1", 8728).state)

        val ws = com.example.noc.transport.WsRelayDeviceTransport(
            wsUrl = "tp://bad ws url", tokenProvider = { "tok" }
        )
        assertNull(ws.openSocket("192.168.88.1", 8728, false))
    }

    @Test
    fun routingTransportSelectsRelayOffLan() = runBlocking {
        val fixture = FixtureBroker().start()
        try {
            val relay = ConfigurableRelayTransport(
                RelayEndpointConfig(enabled = true, baseUrl = "http://127.0.0.1:${fixture.port}", token = "gw-token-2")
            )
            val routing = RoutingDeviceTransport(relay = relay, isOnTargetLan = { false })
            val outcome = routing.tcpConnect("203.0.113.10", 8728)
            assertEquals(ConnectivityState.MEASURED, outcome.state)
            assertEquals(1, fixture.opens.get())

            // Relay disabled (default): public host is UNSUPPORTED, zero traffic.
            val disabledRouting = RoutingDeviceTransport(isOnTargetLan = { false })
            assertEquals(
                ConnectivityState.UNSUPPORTED,
                disabledRouting.tcpConnect("203.0.113.10", 8728).state
            )
            assertEquals(1, fixture.opens.get())
        } finally {
            fixture.stop()
        }
    }

    // ------------------------------------------------------------ preferences

    @Test
    fun relayPrefsDefaultsAndEncryptedToken() = runBlocking {
        val flow = MutableStateFlow(UserUiPreferences())
        val repo = AppPreferencesRepository(context, flow)

        val initial = flow.first()
        assertFalse(initial.relayEnabled)
        assertEquals("", initial.relayBaseUrl)
        assertEquals("", initial.relayWsUrl)
        assertEquals("", initial.relayTokenCipher)

        repo.updateRelaySettings(enabled = true, baseUrl = " http://127.0.0.1:8765 ", wsUrl = "ws://127.0.0.1:8766/ws")
        val after = flow.first()
        assertTrue(after.relayEnabled)
        assertEquals("http://127.0.0.1:8765", after.relayBaseUrl)
        assertEquals("ws://127.0.0.1:8766/ws", after.relayWsUrl)

        repo.updateRelayToken("GWSECRET-xyz-987")
        val withToken = flow.first()
        assertTrue(withToken.relayTokenCipher.isNotBlank())
        assertFalse(withToken.relayTokenCipher.contains("GWSECRET"))
        assertEquals("GWSECRET-xyz-987", repo.decryptRelayToken(withToken.relayTokenCipher))
        assertEquals("GWSECRET-xyz-987", repo.relayTokenPlaintext())

        repo.updateRelayToken("")
        assertEquals("", flow.first().relayTokenCipher)
    }

    // ------------------------------------------------------------ VM wiring

    @Test
    fun vmRelayStatusDisabledThenDisconnected() {
        val flow = MutableStateFlow(UserUiPreferences())
        val prefs = AppPreferencesRepository(context, flow)
        val vm = registerVm(
            MainErpViewModel(
                userId = "guest_developer",
                isGuestMode = true,
                erpRepo = ErpRepository(context),
                finRepo = FinanceAndInventoryRepository(context),
                prefsRepo = prefs
            )
        )
        fun pump(times: Int = 10) {
            // viewModelScope delays run on Robolectric's virtual clock: advance
            // virtual time so delay() slices complete, then drain real-thread
            // OkHttp callbacks resuming on Main.
            repeat(times) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(600, java.util.concurrent.TimeUnit.MILLISECONDS)
                ShadowLooper.idleMainLooper()
                Thread.sleep(20)
            }
        }
        pump()
        assertEquals(RelayConnState.UNSUPPORTED, vm.uiState.value.relayConnState)

        // Enable with an unreachable loopback broker + token: attempt -> DISCONNECTED.
        vm.updateRelaySettings(enabled = true, baseUrl = "http://127.0.0.1:1", wsUrl = "")
        vm.updateRelayToken("GWSECRET-vm-987")
        var state = vm.uiState.value.relayConnState
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline && state != RelayConnState.DISCONNECTED) {
            pump(5)
            state = vm.uiState.value.relayConnState
        }
        assertEquals("expected DISCONNECTED against unreachable broker, got $state", RelayConnState.DISCONNECTED, state)

        // Plaintext token must never appear in UI state (ciphertext only in prefs).
        val snapshot = vm.uiState.value.toString()
        assertFalse(snapshot.contains("GWSECRET-vm-987"))
        val uiState: MainErpUiState = vm.uiState.value
        assertFalse(uiState.prefs.relayTokenCipher.contains("GWSECRET"))

        // Disabling returns to UNSUPPORTED.
        vm.updateRelaySettings(enabled = false, baseUrl = "http://127.0.0.1:1", wsUrl = "")
        state = vm.uiState.value.relayConnState
        val deadline2 = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline2 && state != RelayConnState.UNSUPPORTED) {
            pump(5)
            state = vm.uiState.value.relayConnState
        }
        assertEquals(RelayConnState.UNSUPPORTED, state)
    }
}
