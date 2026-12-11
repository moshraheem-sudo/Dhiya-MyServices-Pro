package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.noc.adapters.MikroTikBinaryApiChannel
import com.example.noc.adapters.MikroTikRestTransportChannel
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.contracts.MikroTikProtocolKind
import com.example.noc.contracts.RouterOsCredentialHandle
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.model.DataFreshness
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocSite
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.DirectDeviceTransport
import com.example.noc.transport.HttpExchangeOutcome
import com.example.noc.transport.HttpRelayDeviceTransport
import com.example.noc.transport.JSchReadOnlySshExecutor
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.TransportKind
import com.example.noc.transport.TransportSockets
import com.example.noc.transport.WsRelayDeviceTransport
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Phase 7B.2 runtime-acceptance fixtures:
 * RouterOS/SNMP/SSH/HTTP ops through the selected transport (full lifecycle);
 * WS relay TCP streaming (proxy hub), auth header, cancellation, cleanup;
 * HTTP relay channel streaming + cancellation + close cleanup.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NocPhase7B2Test {

    private val servers = mutableListOf<ServerSocket>()
    private var httpServer: HttpServer? = null
    private var db: NocDatabase? = null

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
        servers.clear()
        httpServer?.stop(0)
        httpServer = null
        db?.close()
        db = null
    }

    // ---------- RouterOS binary fixture (accept loop; gate + data connections) ----------
    private fun writeLen(out: OutputStream, len: Int) {
        when {
            len < 0x80 -> out.write(len)
            len < 0x4000 -> { out.write((len shr 8) or 0x80); out.write(len and 0xFF) }
            else -> { out.write(0x80 or 0x80); out.write((len shr 8) and 0xFF); out.write(len and 0xFF) }
        }
    }
    private fun writeSentence(out: OutputStream, words: List<String>) {
        words.forEach { val b = it.toByteArray(Charsets.UTF_8); writeLen(out, b.size); out.write(b) }
        out.write(0); out.flush()
    }
    private fun readLen(inp: InputStream): Int {
        val first = inp.read(); if (first < 0) return -1
        return when {
            first and 0x80 == 0 -> first
            first and 0xC0 == 0x80 -> ((first and 0x3F) shl 8) or inp.read()
            first and 0xE0 == 0xC0 -> ((first and 0x1F) shl 16) or (inp.read() shl 8) or inp.read()
            else -> inp.read()
        }
    }
    private fun readSentence(inp: InputStream): List<String> {
        val words = mutableListOf<String>()
        while (true) {
            val len = readLen(inp); if (len <= 0) break
            val buf = ByteArray(len); var off = 0
            while (off < len) { val r = inp.read(buf, off, len - off); if (r < 0) break; off += r }
            words += buf.decodeToString()
        }
        return words
    }
    private val loginCount = AtomicInteger(0)
    private fun startRouterOsServer(): ServerSocket {
        val responses = mapOf(
            "/system/identity/print" to listOf(listOf("!re", "=name=RB-7B2"), listOf("!done")),
            "/system/resource/print" to listOf(
                listOf("!re", "=version=7.15", "=board-name=RB4011", "=cpu-load=10", "=free-memory=524288000", "=total-memory=1073741824", "=uptime=1d"),
                listOf("!done")
            ),
            "/interface/print" to listOf(listOf("!re", "=name=ether1", "=type=ether", "=running=true", "=disabled=false", "=rx-byte=100", "=tx-byte=200"), listOf("!done")),
            "/ppp/active/print" to listOf(listOf("!re", "=.id=*1", "=name=sub1", "=address=10.0.0.5", "=caller-id=AA:BB", "=uptime=10m"), listOf("!done")),
            "/interface/wireless/registration-table/print" to listOf(
                listOf("!re", "=mac-address=11:22:33:44:55:66", "=interface=wlan1", "=signal-strength=-55dBm@1Mbps", "=tx-ccq=92"),
                listOf("!done")
            )
        )
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        servers.add(server)
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) {
                    try {
                        sock.use {
                            val inp = it.getInputStream(); val out = it.getOutputStream()
                            while (true) {
                                val words = readSentence(inp)
                                if (words.isEmpty()) break
                                val cmd = words.firstOrNull() ?: break
                                if (cmd == "/login") {
                                    loginCount.incrementAndGet()
                                    writeSentence(out, listOf("!done", "=ret=0102030405060708090a0b0c0d0e0f10"))
                                } else {
                                    for (s in responses[cmd] ?: listOf(listOf("!done"))) writeSentence(out, s)
                                }
                            }
                        }
                    } catch (_: Exception) { }
                }
            }
        }
        return server
    }

    private class CountingTransport(val delegate: DeviceTransport) : DeviceTransport {
        val socketOpens = AtomicInteger(0); val tcpCalls = AtomicInteger(0)
        val udpCalls = AtomicInteger(0); val httpCalls = AtomicInteger(0)
        override val kind: TransportKind get() = delegate.kind
        override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket? {
            socketOpens.incrementAndGet(); return delegate.openSocket(host, port, useTls, timeoutMs)
        }
        override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
            tcpCalls.incrementAndGet(); return delegate.tcpConnect(host, port, timeoutMs)
        }
        override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome {
            udpCalls.incrementAndGet(); return delegate.udpExchange(host, port, payload, timeoutMs)
        }
        override suspend fun httpGet(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, timeoutMs: Int): ProbeOutcome =
            delegate.httpGet(host, port, path, useHttps, headers, timeoutMs)
        override suspend fun httpExchange(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, basicAuth: String?, timeoutMs: Int): HttpExchangeOutcome? {
            httpCalls.incrementAndGet(); return delegate.httpExchange(host, port, path, useHttps, headers, basicAuth, timeoutMs)
        }
    }

    // ---------- WS hub fixture with proxy streaming + auth capture + delayed pong ----------
    private val wsAuthHeader = AtomicReference<String?>(null)
    private val wsCloseOps = AtomicInteger(0)
    private val wsOpenOps = AtomicInteger(0)
    @Volatile private var wsDelayPongMs: Long = 0

    private fun startWsHub(): ServerSocket {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        servers.add(server)
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) {
                    try { handleWsConnection(sock) } catch (_: Exception) { }
                }
            }
        }
        return server
    }

    private fun handleWsConnection(sock: Socket) {
        val inp = sock.getInputStream(); val out = sock.getOutputStream()
        val headerBuf = ByteArrayOutputStream()
        fun headerDone(): Boolean { val a = headerBuf.toByteArray(); val n = a.size; return n >= 4 && a[n-4].toInt() == 13 && a[n-3].toInt() == 10 && a[n-2].toInt() == 13 && a[n-1].toInt() == 10 }
        while (!headerDone()) { val b = inp.read(); if (b < 0) return; headerBuf.write(b) }
        val headers = headerBuf.toString(Charsets.ISO_8859_1.name())
        wsAuthHeader.set(Regex("Authorization:\\s*(.+)", RegexOption.IGNORE_CASE).find(headers)?.groupValues?.get(1)?.trim())
        val key = Regex("Sec-WebSocket-Key:\\s*(.+)", RegexOption.IGNORE_CASE).find(headers)?.groupValues?.get(1)?.trim()
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray())
        )
        out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
        out.flush()
        val writeLock = Any()
        fun writeFrame(text: String) {
            synchronized(writeLock) {
                val data = text.toByteArray()
                out.write(0x81)
                if (data.size < 126) out.write(data.size)
                else { out.write(126); out.write((data.size shr 8) and 0xFF); out.write(data.size and 0xFF) }
                out.write(data); out.flush()
            }
        }
        fun readFrame(): String? {
            val b1 = inp.read(); if (b1 < 0) return null
            val b2 = inp.read(); if (b2 < 0) return null
            if (b1 and 0x0F == 8) return "CLOSE"
            var len = (b2 and 0x7F).toLong()
            if (len == 126L) len = ((inp.read() shl 8) or inp.read()).toLong()
            else if (len == 127L) { repeat(6) { inp.read() }; len = ((inp.read() shl 8) or inp.read()).toLong() }
            val mask = ByteArray(4); var mRead = 0
            while (mRead < 4) { val r = inp.read(mask, mRead, 4 - mRead); if (r < 0) break; mRead += r }
            val payload = ByteArray(len.toInt()); var pRead = 0
            while (pRead < payload.size) { val r = inp.read(payload, pRead, payload.size - pRead); if (r < 0) break; pRead += r }
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            return payload.decodeToString()
        }
        var proxy: Socket? = null
        var proxyOut: OutputStream? = null
        var channelId: String? = null
        while (true) {
            val frame = readFrame() ?: break
            if (frame == "CLOSE") break
            val json = runCatching { JSONObject(frame) }.getOrNull() ?: continue
            when (json.optString("op")) {
                "ping" -> {
                    if (wsDelayPongMs > 0) Thread.sleep(wsDelayPongMs)
                    writeFrame("{\"pong\":true}")
                }
                "udp" -> {
                    val m = Regex("\"data\"\\s*:\\s*\"([^\"]*)\"").find(frame)
                    writeFrame("{\"data\":\"${m?.groupValues?.get(1) ?: ""}\"}")
                }
                "open" -> {
                    wsOpenOps.incrementAndGet()
                    val host = json.optString("host", "127.0.0.1")
                    val port = json.optInt("port")
                    val target = Socket().apply { connect(InetSocketAddress(InetAddress.getByName(host), port), 3000) }
                    proxy = target; proxyOut = target.getOutputStream()
                    channelId = "ch-" + System.nanoTime()
                    val ch = channelId!!
                    writeFrame(JSONObject().put("op", "opened").put("channel", ch).toString())
                    val tInp = target.getInputStream()
                    thread(isDaemon = true) {
                        try {
                            val buf = ByteArray(8192)
                            while (true) {
                                val n = tInp.read(buf); if (n < 0) break
                                val chunk = buf.copyOf(n)
                                writeFrame(JSONObject().put("op", "data").put("channel", ch)
                                    .put("data", Base64.getEncoder().encodeToString(chunk)).toString())
                            }
                        } catch (_: Exception) { }
                        runCatching { writeFrame(JSONObject().put("op", "closed").put("channel", ch).toString()) }
                    }
                }
                "write" -> {
                    val bytes = Base64.getDecoder().decode(json.optString("data"))
                    proxyOut?.write(bytes); proxyOut?.flush()
                }
                "close" -> {
                    wsCloseOps.incrementAndGet()
                    runCatching { proxy?.close() }
                    proxy = null; proxyOut = null
                }
            }
        }
        runCatching { proxy?.close() }
        runCatching { sock.close() }
    }

    // ---------- 1. WS relay TCP streaming: RouterOS binary over proxy hub ----------
    @Test fun wsRelaySocketStreamsRouterOsBinaryThroughProxyHub() = runBlocking {
        val router = startRouterOsServer()
        val hub = startWsHub()
        try {
            val ws = WsRelayDeviceTransport(
                wsUrl = "ws://127.0.0.1:${hub.localPort}/pipe/ws",
                tokenProvider = { "test-token-7b2" }
            )
            val channel = MikroTikBinaryApiChannel(
                MikroTikProtocolKind.BINARY_API_8728,
                socketConnector = TransportSockets.tcpConnector(ws)
            )
            val handle = RouterOsCredentialHandle("127.0.0.1", router.localPort, MikroTikProtocolKind.BINARY_API_8728, "noc_ro", true)
            val out = channel.readSystemIdentity(handle, "secret")
            assertTrue("expected success but was $out", out is CompanyApiOutcome.Success)
            assertEquals("RB-7B2", (out as CompanyApiOutcome.Success).data.identityName)
            assertTrue("hub must have seen an open op", wsOpenOps.get() >= 1)
            // Socket close by the binary client must send the channel close op (cleanup).
            val deadline = System.currentTimeMillis() + 3000
            while (wsCloseOps.get() < 1 && System.currentTimeMillis() < deadline) delay(50)
            assertTrue("hub must receive close op for channel cleanup", wsCloseOps.get() >= 1)
            assertTrue("RouterOS fixture must have seen the login", loginCount.get() >= 1)
        } finally { }
    }

    @Test fun wsRelaySendsAuthorizationHeader() = runBlocking {
        val hub = startWsHub()
        try {
            val ws = WsRelayDeviceTransport(
                wsUrl = "ws://127.0.0.1:${hub.localPort}/pipe/ws",
                tokenProvider = { "test-token-7b2" }
            )
            val ping = ws.tcpConnect("10.15.1.2", 8728, 4000)
            assertEquals(ConnectivityState.MEASURED, ping.state)
            val deadline = System.currentTimeMillis() + 2000
            while (wsAuthHeader.get() == null && System.currentTimeMillis() < deadline) delay(50)
            assertEquals("Bearer test-token-7b2", wsAuthHeader.get())
        } finally { }
    }

    @Test fun wsRelayCancellationPropagatesPromptly() = runBlocking {
        val hub = startWsHub()
        wsDelayPongMs = 5000
        try {
            val ws = WsRelayDeviceTransport(
                wsUrl = "ws://127.0.0.1:${hub.localPort}/pipe/ws",
                tokenProvider = { "test-token-7b2" }
            )
            val start = System.currentTimeMillis()
            val deferred = async { ws.tcpConnect("10.15.1.2", 8728, 15000) }
            delay(250)
            deferred.cancel()
            try {
                deferred.await()
                fail("expected CancellationException")
            } catch (e: CancellationException) { }
            val elapsed = System.currentTimeMillis() - start
            assertTrue("cancellation must be prompt, took ${elapsed}ms", elapsed < 3000)
        } finally { wsDelayPongMs = 0 }
    }

    // ---------- HTTP relay broker fixture (channel streaming + slow ping) ----------
    private val brokerChannels = mutableMapOf<String, ByteArray>()
    @Volatile private var brokerSlowMs: Long = 0

    private fun startHttpBroker(): Int {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/pipe/open") { ex ->
            val body = ex.requestBody.readBytes().decodeToString()
            val ch = "chan-" + System.nanoTime()
            brokerChannels[ch] = ByteArray(0)
            replyJson(ex, 200, JSONObject().put("channel", ch).put("echo", body).toString())
        }
        server.createContext("/pipe/write") { ex ->
            val json = JSONObject(ex.requestBody.readBytes().decodeToString())
            val ch = json.optString("channel")
            if (!brokerChannels.containsKey(ch)) { replyJson(ex, 404, "{}"); return@createContext }
            brokerChannels[ch] = brokerChannels[ch]!! + Base64.getDecoder().decode(json.optString("data"))
            replyJson(ex, 200, "{\"ok\":true}")
        }
        server.createContext("/pipe/read") { ex ->
            val json = JSONObject(ex.requestBody.readBytes().decodeToString())
            val ch = json.optString("channel")
            val data = brokerChannels[ch]
            if (data == null) { replyJson(ex, 404, "{}"); return@createContext }
            replyJson(ex, 200, JSONObject().put("data", Base64.getEncoder().encodeToString(data)).toString())
        }
        server.createContext("/pipe/close") { ex ->
            val json = JSONObject(ex.requestBody.readBytes().decodeToString())
            brokerChannels.remove(json.optString("channel"))
            replyJson(ex, 200, "{\"ok\":true}")
        }
        server.createContext("/pipe/ping") { ex ->
            if (brokerSlowMs > 0) Thread.sleep(brokerSlowMs)
            replyJson(ex, 200, "{\"pong\":true}")
        }
        server.createContext("/pipe/http") { ex ->
            val json = JSONObject(ex.requestBody.readBytes().decodeToString())
            val path = json.optString("path")
            val payload = when (path) {
                "/rest/system/resource" -> "{\"version\":\"7.15\",\"board-name\":\"RB4011\",\"cpu-load\":\"10\",\"free-memory\":\"524288000\",\"total-memory\":\"1073741824\",\"uptime\":\"1d\"}"
                "/rest/system/identity" -> "{\"name\":\"RB-RELAY\"}"
                else -> "{}"
            }
            replyJson(ex, 200, JSONObject().put("status", 200)
                .put("body", Base64.getEncoder().encodeToString(payload.toByteArray())).toString())
        }
        server.executor = null
        server.start()
        httpServer = server
        return server.address.port
    }

    private fun replyJson(ex: com.sun.net.httpserver.HttpExchange, code: Int, text: String) {
        val bytes = text.toByteArray()
        ex.responseHeaders.set("Content-Type", "application/json")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    @Test fun httpRelayChannelStreamingEchoAndCleanup() = runBlocking {
        val port = startHttpBroker()
        val relay = HttpRelayDeviceTransport(
            baseUrl = "http://127.0.0.1:$port",
            tokenProvider = { "relay-token" }
        )
        val (openOutcome, channelId) = relay.openChannel("10.0.0.5", 8728)
        assertEquals(ConnectivityState.MEASURED, openOutcome.state)
        assertNotNull(channelId)
        val ch = channelId!!
        val w = relay.writeChannel(ch, "hello-stream".toByteArray())
        assertEquals(ConnectivityState.MEASURED, w.state)
        val (readOutcome, bytes) = relay.readChannel(ch)
        assertEquals(ConnectivityState.MEASURED, readOutcome.state)
        assertEquals("hello-stream", bytes?.decodeToString())
        val close = relay.closeChannel(ch)
        assertEquals(ConnectivityState.MEASURED, close.state)
        val (afterOutcome, afterBytes) = relay.readChannel(ch)
        assertTrue("read after close must not succeed", afterOutcome.state != ConnectivityState.MEASURED || afterBytes == null)
    }

    @Test fun httpRelayCancellationCancelsInFlightCall() = runBlocking {
        val port = startHttpBroker()
        brokerSlowMs = 4000
        try {
            val relay = HttpRelayDeviceTransport(
                baseUrl = "http://127.0.0.1:$port",
                tokenProvider = { "relay-token" }
            )
            val start = System.currentTimeMillis()
            val deferred = async { relay.pingChannel("chan-x") }
            delay(250)
            deferred.cancel()
            try {
                deferred.await()
                fail("expected CancellationException")
            } catch (e: CancellationException) { }
            val elapsed = System.currentTimeMillis() - start
            assertTrue("cancellation must be prompt, took ${elapsed}ms", elapsed < 3000)
        } finally { brokerSlowMs = 0 }
    }

    // ---------- 2. RouterOS REST through selected transport (direct + relay) ----------
    private fun startRestServer(): Int {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/rest/system/resource") { ex ->
            replyJson(ex, 200, "{\"version\":\"7.15\",\"board-name\":\"RB4011\",\"cpu-load\":\"10\",\"free-memory\":\"524288000\",\"total-memory\":\"1073741824\",\"uptime\":\"1d\"}")
        }
        server.createContext("/rest/system/identity") { ex ->
            replyJson(ex, 200, "{\"name\":\"RB-REST\"}")
        }
        server.executor = null
        server.start()
        httpServer = server
        return server.address.port
    }

    @Test fun restFlowsThroughDirectTransport() = runBlocking {
        val port = startRestServer()
        val counting = CountingTransport(DirectDeviceTransport())
        val rest = MikroTikRestTransportChannel(useHttps = false, schemeOverride = "http", transport = counting)
        val handle = RouterOsCredentialHandle("127.0.0.1", port, MikroTikProtocolKind.REST_V7_HTTPS, "noc_ro", true)
        val out = rest.readSystemIdentity(handle, "secret")
        assertTrue("expected success but was $out", out is CompanyApiOutcome.Success)
        assertTrue("REST must flow through transport.httpExchange", counting.httpCalls.get() >= 2)
    }

    @Test fun restFlowsThroughHttpRelayTransport() = runBlocking {
        val brokerPort = startHttpBroker()
        val counting = CountingTransport(
            HttpRelayDeviceTransport(baseUrl = "http://127.0.0.1:$brokerPort", tokenProvider = { "relay-token" })
        )
        val rest = MikroTikRestTransportChannel(useHttps = false, schemeOverride = "http", transport = counting)
        val handle = RouterOsCredentialHandle("10.9.9.9", 443, MikroTikProtocolKind.REST_V7_HTTPS, "noc_ro", true)
        val out = rest.readSystemIdentity(handle, "secret")
        assertTrue("expected success via relay but was $out", out is CompanyApiOutcome.Success)
        assertTrue("REST must flow through relay httpExchange", counting.httpCalls.get() >= 2)
    }

    // ---------- 3. SSH connection opened through transport socket provider ----------
    @Test fun sshConnectionOpenedThroughTransportSocketProvider() = runBlocking {
        val closedPort = ServerSocket(0).use { it.localPort }
        val counting = CountingTransport(DirectDeviceTransport())
        val exec = JSchReadOnlySshExecutor.fromTransport(
            counting,
            pinnedFingerprints = mapOf("127.0.0.1" to "SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
        )
        val out = exec.executeWithSecret("127.0.0.1", closedPort, "noc_ro", "secret", "/system resource print")
        assertTrue("closed port must fail, was $out", out is ProbeOutcome.Failed)
        assertEquals("SSH TCP must be opened via transport socket provider", 1, counting.socketOpens.get())
    }

    // ---------- 4. Coordinator sweep lifecycle: gate + binary socket through transport ----------
    @Test fun coordinatorSweepBinaryLifecycleThroughTransport() = runBlocking {
        val router = startRouterOsServer()
        val context: Context = ApplicationProvider.getApplicationContext()
        val database = Room.inMemoryDatabaseBuilder(context, NocDatabase::class.java)
            .allowMainThreadQueries().build()
        db = database
        val repo = PersistentNocRepository(database.nocDao(), database)
        val cid = "comp7b2"
        repo.saveSite(NocSite("s7b2", cid, "Tower 7B2", "T7", "Karrada"))
        repo.saveNode(
            NocNode(
                "n7b2", cid, "s7b2", name = "Core-7B2", role = NocNodeRole.CORE_ROUTER,
                vendor = "MikroTik", firmwareVersion = "7.15", ipAddress = "127.0.0.1",
                managementProtocol = ManagementProtocol.ROUTEROS_API_PLAIN,
                freshness = DataFreshness.MEASURED
            )
        )
        repo.saveCredentialProfile(
            id = "cred7b2", companyId = cid, label = "MikroTik RO",
            host = "127.0.0.1", port = router.localPort,
            protocol = ManagementProtocol.ROUTEROS_API_PLAIN,
            username = "noc_ro", plaintextSecret = "secret"
        )
        val counting = CountingTransport(DirectDeviceTransport())
        val coordinator = LiveNetworkProbeCoordinator(
            persistentRepo = repo,
            transport = counting,
            routeVerified = { true }
        )
        val result = coordinator.triggerCoordinatorSweep(cid)
        assertTrue("sweep must succeed: $result", result.isSuccess)
        assertTrue("transport gate must be probed", counting.tcpCalls.get() >= 1)
        assertTrue("binary API socket must flow through transport", counting.socketOpens.get() >= 1)
        assertTrue("RouterOS must have seen login", loginCount.get() >= 1)
        val snap = repo.observeLiveSnapshot().first()
        val node = snap.nodes.first { it.id == "n7b2" }
        assertEquals("node must be ONLINE after measured sweep", "ONLINE", node.state.name)
    }
}
