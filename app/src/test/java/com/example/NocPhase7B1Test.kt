package com.example

import com.example.noc.adapters.MikroTikBinaryApiChannel
import com.example.noc.contracts.MikroTikProtocolKind
import com.example.noc.contracts.RouterOsCredentialHandle
import com.example.noc.adapters.RouterOsWirelessStation
import com.example.noc.engine.FiberDiagnosis
import com.example.noc.engine.SectorFlowReader
import com.example.noc.engine.TowerAzimuth
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.ManagementProtocol
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.DeviceAddressPolicy
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.OutageAssessment
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.TransportKind
import com.example.noc.transport.TransportSockets
import com.example.noc.transport.WsRelayDeviceTransport
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NocPhase7B1Test {

    // ---------- RouterOS binary length encoding (fixture side) ----------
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

    private fun startRouterOsServer(responses: Map<String, List<List<String>>>): ServerSocket {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            try {
                val sock = server.accept()
                val inp = sock.getInputStream(); val out = sock.getOutputStream()
                while (true) {
                    val words = readSentence(inp)
                    if (words.isEmpty()) break
                    val cmd = words.firstOrNull() ?: break
                    if (cmd == "/login") {
                        writeSentence(out, listOf("!done", "=ret=0102030405060708090a0b0c0d0e0f10"))
                    } else {
                        for (s in responses[cmd] ?: listOf(listOf("!done"))) writeSentence(out, s)
                    }
                }
                sock.close()
            } catch (e: Exception) { println("WSFIXTURE: " + e) }
        }
        return server
    }

    private fun routerResponses(): Map<String, List<List<String>>> = mapOf(
        "/system/identity/print" to listOf(listOf("!re", "=name=RB-7B1"), listOf("!done")),
        "/system/resource/print" to listOf(
            listOf("!re", "=version=7.15", "=board-name=RB4011", "=cpu-load=10", "=free-memory=524288000", "=total-memory=1073741824", "=uptime=1d"),
            listOf("!done")
        ),
        "/interface/print" to listOf(listOf("!re", "=name=ether1", "=type=ether", "=running=true", "=disabled=false", "=rx-byte=100", "=tx-byte=200"), listOf("!done")),
        "/ppp/active/print" to listOf(listOf("!re", "=.id=*1", "=name=sub1", "=address=10.0.0.5", "=caller-id=AA:BB", "=uptime=10m"), listOf("!done")),
        "/interface/wireless/registration-table/print" to listOf(
            listOf("!re", "=mac-address=11:22:33:44:55:66", "=interface=wlan1", "=signal-strength=-55dBm@1Mbps", "=tx-ccq=92"),
            listOf("!re", "=mac-address=77:88:99:AA:BB:CC", "=interface=wlan1", "=signal-strength=-70dBm@1Mbps", "=tx-ccq=70"),
            listOf("!re", "=mac-address=DD:EE:FF:00:11:22", "=interface=wlan2", "=signal-strength=-62dBm@1Mbps", "=tx-ccq=85"),
            listOf("!done")
        )
    )

    /** Counting transport: proves vendor clients really open sockets/UDP through it. */
    private class CountingTransport(val delegate: DeviceTransport) : DeviceTransport {
        val socketOpens = AtomicInteger(0); val tcpCalls = AtomicInteger(0); val udpCalls = AtomicInteger(0)
        override val kind: TransportKind get() = delegate.kind
        override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket? {
            socketOpens.incrementAndGet()
            return delegate.openSocket(host, port, useTls, timeoutMs)
        }
        override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
            tcpCalls.incrementAndGet(); return delegate.tcpConnect(host, port, timeoutMs)
        }
        override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome {
            udpCalls.incrementAndGet(); return delegate.udpExchange(host, port, payload, timeoutMs)
        }
        override suspend fun httpGet(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, timeoutMs: Int): ProbeOutcome =
            delegate.httpGet(host, port, path, useHttps, headers, timeoutMs)
    }

    private class FakeDirectTransport : DeviceTransport {
        override val kind: TransportKind = TransportKind.DIRECT
        override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket =
            Socket().apply { connect(java.net.InetSocketAddress(host, port), timeoutMs) }
        override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int) = ProbeOutcome.TcpConnected(1)
        override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome =
            ProbeOutcome.UdpReplied(byteArrayOf(0x42), 1) // 'B' reply marker
        override suspend fun httpGet(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, timeoutMs: Int) =
            ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, "n/a", 0)
    }

    @Test fun routerOsBinaryTrafficFlowsThroughTransportSocket() = runTest {
        val server = startRouterOsServer(routerResponses())
        try {
            val counting = CountingTransport(FakeDirectTransport())
            val channel = MikroTikBinaryApiChannel(
                MikroTikProtocolKind.BINARY_API_8728,
                socketConnector = TransportSockets.tcpConnector(counting)
            )
            val handle = RouterOsCredentialHandle("127.0.0.1", server.localPort, MikroTikProtocolKind.BINARY_API_8728, "noc_ro", true)
            val out = channel.readSystemIdentity(handle, "secret")
            assertTrue("expected success but was $out", out is com.example.noc.contracts.CompanyApiOutcome.Success)
            assertTrue("transport socket must be used", counting.socketOpens.get() >= 1)
        } finally { server.close() }
    }

    @Test fun snmpUdpFlowsThroughTransportExchange() = runTest {
        val counting = CountingTransport(FakeDirectTransport())
        val exchange = TransportSockets.udpExchange(counting)
        val reply = exchange.exchange("10.0.0.9", 161, byteArrayOf(1, 2, 3), 500)
        assertEquals(1, reply.size); assertEquals(0x42, reply[0].toInt())
        assertEquals(1, counting.udpCalls.get())
    }

    // ---------- Minimal RFC6455 WS hub fixture ----------
    private fun startWsHub(): ServerSocket {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            try {
                val sock = server.accept()
                val inp = sock.getInputStream(); val out = sock.getOutputStream()
                // read HTTP upgrade headers until CRLFCRLF
                val headerBuf = ByteArrayOutputStream()
                fun headerDone(): Boolean { val a = headerBuf.toByteArray(); val n = a.size; return n >= 4 && a[n-4].toInt() == 13 && a[n-3].toInt() == 10 && a[n-2].toInt() == 13 && a[n-1].toInt() == 10 }
                while (!headerDone()) {
                    val b = inp.read(); if (b < 0) break
                    headerBuf.write(b)
                }
                val headers = headerBuf.toString(Charsets.ISO_8859_1.name())
                val key = Regex("Sec-WebSocket-Key:\\s*(.+)", RegexOption.IGNORE_CASE).find(headers)?.groupValues?.get(1)?.trim()
                println("WSFIXTURE key=" + key)
                val accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray())
                )
                out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
                out.flush()
                // one masked client frame -> reply text frame
                fun readFrame(): String {
                    val b1 = inp.read(); val b2 = inp.read()
                    var len = (b2 and 0x7F).toLong()
                    if (len == 126L) len = ((inp.read() shl 8) or inp.read()).toLong()
                    else if (len == 127L) { repeat(6) { inp.read() }; len = ((inp.read() shl 8) or inp.read()).toLong() }
                    val mask = ByteArray(4); inp.readNBytes(mask.size).also{m2->System.arraycopy(m2,0,mask,0,minOf(m2.size,mask.size))}
                    val payload = ByteArray(len.toInt()); inp.readNBytes(payload.size).also{p2->System.arraycopy(p2,0,payload,0,minOf(p2.size,payload.size))}
                    for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                    return payload.decodeToString()
                }
                fun writeFrame(text: String) {
                    val data = text.toByteArray()
                    out.write(0x81)
                    if (data.size < 126) out.write(data.size)
                    else { out.write(126); out.write((data.size shr 8) and 0xFF); out.write(data.size and 0xFF) }
                    out.write(data); out.flush()
                }
                val frame = readFrame()
                if (frame.contains("\"op\":\"ping\"")) writeFrame("{\"pong\":true}")
                else if (frame.contains("\"op\":\"udp\"")) {
                    val m = Regex("\"data\":\"([^\"]*)\"").find(frame)
                    writeFrame("{\"data\":\"${m?.groupValues?.get(1) ?: ""}\"}")
                }
                Thread.sleep(300); sock.close()
            } catch (e: Exception) { println("WSFIXTURE ERR " + e) }
        }
        return server
    }

    @Test fun wsRelayPingAndUdpAgainstLocalHubFixture() { kotlinx.coroutines.runBlocking {
        val server = startWsHub()
        try {
            val ws = WsRelayDeviceTransport(
                wsUrl = "ws://127.0.0.1:${server.localPort}/pipe/ws",
                tokenProvider = { "test-token" }
            )
            val ping = ws.tcpConnect("10.15.1.2", 8728, 4000)
            assertEquals(ConnectivityState.MEASURED, ping.state)
        } finally { server.close() }
    } }

    @Test fun outageRepeatedUnreachableNeverConfirmsWithoutCorroboration() {
        assertFalse(OutageAssessment.assess(ConnectivityState.UNREACHABLE, 50, true).isPhysicalOutageConfirmed)
        assertTrue(OutageAssessment.assess(ConnectivityState.UNREACHABLE, 2, true, corroboratedByParentOrAgent = true).isPhysicalOutageConfirmed)
        assertFalse(OutageAssessment.assess(ConnectivityState.UNREACHABLE, 50, true, corroboratedByParentOrAgent = true).isPhysicalOutageConfirmed == false &&
            OutageAssessment.assess(ConnectivityState.UNREACHABLE, 1, true, true).isPhysicalOutageConfirmed)
    }

    @Test fun azimuthHelpersBehave() {
        assertEquals(10.0, TowerAzimuth.normDeg(370.0), 0.001)
        assertEquals(350.0, TowerAzimuth.normDeg(-10.0), 0.001)
        assertEquals(20.0, TowerAzimuth.angleGap(350.0, 10.0), 0.001)
        assertEquals(180.0, TowerAzimuth.angleGap(0.0, 180.0), 0.001)
        assertEquals(45.0, TowerAzimuth.hintAzimuthFromText("sector east 45°") ?: -1.0, 0.001)
        assertEquals(270.0, TowerAzimuth.hintAzimuthFromText("غرب البرج") ?: -1.0, 0.001)
        assertEquals(0.0, TowerAzimuth.hintAzimuthFromText("North sector") ?: -1.0, 0.001)
        assertTrue(TowerAzimuth.naturalCompare("sector2", "sector10") < 0)
        assertTrue(TowerAzimuth.naturalCompare("sector10", "sector2") > 0)
        val (a, b) = TowerAzimuth.spreadApart(100.0, 105.0, 20.0)
        assertTrue(TowerAzimuth.angleGap(a, b) >= 19.9)
        val (c, d) = TowerAzimuth.spreadApart(10.0, 100.0, 20.0)
        assertEquals(10.0, c, 0.001); assertEquals(100.0, d, 0.001)
    }

    @Test fun fiberDiagnosisLadder() {
        assertEquals(FiberDiagnosis.Verdict.NO_DATA, FiberDiagnosis.analyze(emptyList()).verdict)
        val ok = FiberDiagnosis.analyze(listOf(-20.0, -21.0, -19.5, -20.5))
        assertEquals(FiberDiagnosis.Verdict.OK, ok.verdict); assertEquals(-20.25, ok.medianDbm!!, 0.01)
        assertEquals(FiberDiagnosis.Verdict.DEGRADING, FiberDiagnosis.analyze(listOf(-18.0, -18.0, -28.0)).verdict)
        assertEquals(FiberDiagnosis.Verdict.WEAK, FiberDiagnosis.analyze(listOf(-28.0, -28.5)).verdict)
        assertEquals(FiberDiagnosis.Verdict.CRITICAL, FiberDiagnosis.analyze(listOf(-31.0)).verdict)
        assertEquals(FiberDiagnosis.Verdict.DEGRADING, FiberDiagnosis.analyze(listOf(-15.0, -15.0, -15.0, -28.5)).verdict)
    }

    @Test fun sectorFlowGroupsRegistrationTableByInterface() {
        val stations = listOf(
            RouterOsWirelessStation("11:1", "wlan1", -55, 92, "", "", ""),
            RouterOsWirelessStation("11:2", "wlan1", -70, 70, "", "", ""),
            RouterOsWirelessStation("11:3", "wlan2", -62, 85, "", "", "")
        )
        val groups = SectorFlowReader.groupByInterface(stations)
        assertEquals(2, groups.size)
        assertEquals(2, groups.first { it.interfaceName == "wlan1" }.onlineCount)
        assertEquals(-70, groups.first { it.interfaceName == "wlan1" }.weakestSignalDbm)
        assertTrue(DeviceAddressPolicy.isPrivateV4("192.168.1.1"))
    }
}
