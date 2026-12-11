package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.preferences.AppPreferencesRepository
import com.example.noc.adapters.CpeReadOutcome
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.CpeDeviceInfoService
import com.example.noc.engine.CpeFetchStatus
import com.example.noc.engine.CpeFetchTarget
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.model.CpeCredentialFamily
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
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.TransportKind
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Phase 7B.5 — CPE runtime acceptance:
 * service call-graph (Devices/Subscriber/Tower -> resolver -> drivers ->
 * RoutingDeviceTransport-shaped transport), evidence-based driver
 * enhancements (Huawei x.X_HW_Token/stOpticInfo, Ubiquiti status fields,
 * Tenda getWifi without Wi-Fi passwords), guards (approval, company
 * isolation, Archer unsupported, deleted/foreign profiles), secret hygiene
 * (results/logs), timeout-vs-unreachable-vs-auth distinction, and the
 * coordinator's measured-loss preservation (task 7).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NocPhase7B5Test {

    private var db: NocDatabase? = null
    private var server: HttpServer? = null
    private val huaweiLoginForm = AtomicReference<Map<String, String>>(emptyMap())
    private val huaweiLoginCookie = AtomicReference<String?>()

    @After
    fun tearDown() {
        server?.stop(0); server = null
        db?.close(); db = null
    }

    private fun newRepo(): PersistentNocRepository {
        val context: Context = ApplicationProvider.getApplicationContext()
        val database = Room.inMemoryDatabaseBuilder(context, NocDatabase::class.java)
            .allowMainThreadQueries().build()
        db = database
        return PersistentNocRepository(database.nocDao(), database)
    }

    private class CountingTransport(val delegate: DeviceTransport) : DeviceTransport {
        val tcpCalls = AtomicInteger(0); val socketOpens = AtomicInteger(0)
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

    /** Transport whose TCP gate always fails with a chosen state (coordinator task-7 tests). */
    private class GateFailTransport(private val gateState: ConnectivityState) : DeviceTransport {
        override val kind: TransportKind = TransportKind.LOOPBACK_FIXTURE
        override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome =
            ProbeOutcome.Failed(gateState, "stub gate ${gateState.name}")
        override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome =
            ProbeOutcome.Failed(ConnectivityState.UNMEASURED, "stub")
        override suspend fun httpGet(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, timeoutMs: Int): ProbeOutcome =
            ProbeOutcome.Failed(ConnectivityState.UNMEASURED, "stub")
    }

    // ---------- fixture server ----------
    private fun formOf(ex: HttpExchange): Map<String, String> {
        val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
        if (body.isBlank()) return emptyMap()
        return body.split("&").mapNotNull { kv ->
            val i = kv.indexOf('='); if (i < 0) null else
                URLDecoder.decode(kv.substring(0, i), "UTF-8") to URLDecoder.decode(kv.substring(i + 1), "UTF-8")
        }.toMap()
    }

    private fun reply(ex: HttpExchange, code: Int, body: String, cookie: String? = null) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "text/html")
        if (cookie != null) ex.responseHeaders.add("Set-Cookie", cookie)
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun startFixture(sleepPreLoginMs: Long = 0): Int {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/asp/GetRandCount.asp") { ex ->
            if (sleepPreLoginMs > 0) Thread.sleep(sleepPreLoginMs)
            reply(ex, 200, "<html><input type=\"hidden\" name=\"onttoken\" value=\"abc123def456\" /></html>")
        }
        s.createContext("/login.cgi") { ex ->
            val f = formOf(ex)
            when {
                f.containsKey("UserName") -> {
                    huaweiLoginForm.set(f)
                    huaweiLoginCookie.set(ex.requestHeaders.getFirst("Cookie"))
                    if (f["UserName"] == "ont-user" && f["PassWord"] == "ont-pass" && f["onttoken"] == "abc123def456") {
                        reply(ex, 200, "<html>welcome</html>", "sid=fixture-sid-1; path=/")
                    } else reply(ex, 401, "<html>login failed</html>")
                }
                f["username"] == "ubnt-user" && f["password"] == "ubnt-pass" ->
                    reply(ex, 200, "ok", "SESSIONID=fixture-session; path=/")
                else -> reply(ex, 401, "<html>login failed</html>")
            }
        }
        s.createContext("/html/amp/opticinfo/opticinfo.asp") { ex ->
            // stOpticInfo args are unlabeled in evidence; driver must surface them
            // neutrally and pick the negative-decimal RX candidate (-19.5 here).
            reply(
                ex, 200,
                "<html><script>new stSendStatus(\"Sending\")</script>" +
                    "<script>new stOpticInfo(\"25.1\",\"-19.5\",\"-24.0\",\"3.3\",\"12\")</script></html>"
            )
        }
        // ZTE flow
        s.createContext("/start.ghtml") { ex ->
            reply(ex, 200, "<html><input type=\"hidden\" name=\"sessionid\" value=\"zte-session-1\" /></html>")
        }
        s.createContext("/login.gch") { ex ->
            val f = formOf(ex)
            if (f["username"] == "zte-user" && f["password"] == "zte-pass") reply(ex, 200, "ok")
            else reply(ex, 401, "denied")
        }
        s.createContext("/getpage.gch") { ex ->
            reply(ex, 200, "<html><td>Optical RX Power: -21.25 dBm</td></html>")
        }
        // Ubiquiti status
        s.createContext("/index.cgi") { ex ->
            reply(ex, 200, "{\"ssid\":\"TowerAP\",\"signal\":-62,\"ccq\":93,\"tx_ccq\":88,\"fwVersion\":\"v8.5.1\",\"uptime\":123456}")
        }
        // Tenda
        s.createContext("/login.html") { ex -> reply(ex, 200, "<html>tenda login</html>") }
        s.createContext("/login/Auth") { ex ->
            val f = formOf(ex)
            if (f["password"] == "tenda-pass") reply(ex, 200, "{\"errCode\":0}", "tenda=s1; path=/")
            else reply(ex, 401, "{\"errCode\":1}")
        }
        s.createContext("/goform/getStatus") { ex ->
            reply(ex, 200, "{\"ssid\":\"HomeWiFi\",\"signal\":-55}")
        }
        s.createContext("/goform/getWifi") { ex ->
            reply(
                ex, 200,
                "{\"wifiSSID\":\"HomeWiFi\",\"wifiSSID_5G\":\"HomeWiFi-5G\",\"wifiEn\":\"true\",\"wifiEn_5G\":\"false\"," +
                    "\"wifiSecurityMode\":\"WPA2PSK\",\"wifiSecurityMode_5G\":\"WPA3PSK\"," +
                    "\"wifiPwd\":\"fixture-wifi-secret-1\",\"wifiPwd_5G\":\"fixture-wifi-secret-2\"}"
            )
        }
        s.executor = null
        s.start()
        server = s
        return s.address.port
    }

    private fun target(cid: String, vendor: String, model: String = "", host: String = "127.0.0.1") =
        CpeFetchTarget(companyId = cid, label = "Dev-$vendor", host = host, vendorLabel = vendor, modelLabel = model)

    // ---------- 1. Happy paths through the service (call-graph integration) ----------
    @Test fun serviceHuaweiZteUbiquitiTendaHappyPaths() = runBlocking {
        val repo = newRepo()
        val cid = "comp7b5"
        val port = startFixture()
        val ont = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "ont-user", "ont-pass")
        val zteProf = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "zte-user", "zte-pass")
        val ubnt = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.UBIQUITI, "ubnt-user", "ubnt-pass")
        val tenda = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.TPLINK_ARCHER_TENDA, "", "tenda-pass")

        // Huawei: token fields + pre-login cookie (evidence) + stOpticInfo parse.
        // portOverride exists only for loopback fixtures; production uses port 80.
        val hw = CpeDeviceInfoService.fetch(repo, DirectDeviceTransport(), target(cid, "HUAWEI"), cid, ont.id, approved = true, portOverride = port)
        assertEquals(CpeFetchStatus.SUCCESS, hw.status)
        assertEquals(-19.5, hw.rxDbm!!, 0.001)
        assertEquals("Sending", hw.fields["sendStatus"])
        assertTrue(hw.fields["opticInfo"]?.contains("-19.5") == true)
        val form = huaweiLoginForm.get()
        assertEquals("abc123def456", form["x.X_HW_Token"])
        assertEquals("abc123def456", form["onttoken"])
        assertTrue("pre-login language cookie expected, was ${huaweiLoginCookie.get()}",
            huaweiLoginCookie.get()?.contains("body:Language:english:id=-1") == true)
        assertFalse(hw.toString().contains("ont-pass"))

        // ZTE vendor dispatch -> ZTE service flow.
        val zte = CpeDeviceInfoService.fetch(repo, DirectDeviceTransport(), target(cid, "ZTE"), cid, zteProf.id, approved = true, portOverride = port)
        assertEquals(CpeFetchStatus.SUCCESS, zte.status)
        assertEquals(-21.25, zte.rxDbm!!, 0.001)

        // Ubiquiti evidence fields from the same status payload.
        val ub = CpeDeviceInfoService.fetch(repo, DirectDeviceTransport(), target(cid, "UBIQUITI"), cid, ubnt.id, approved = true, portOverride = port)
        assertEquals(CpeFetchStatus.SUCCESS, ub.status)
        assertEquals(-62, ub.signalDbm)
        assertEquals("93", ub.fields["ccq"])
        assertEquals("88", ub.fields["txCcq"])
        assertEquals("v8.5.1", ub.fields["firmware"])
        assertEquals("123456", ub.fields["uptime"])

        // Tenda getWifi: SSIDs/security surfaced, Wi-Fi passwords NEVER surfaced.
        val te = CpeDeviceInfoService.fetch(repo, DirectDeviceTransport(), target(cid, "TENDA"), cid, tenda.id, approved = true, portOverride = port)
        assertEquals(CpeFetchStatus.SUCCESS, te.status)
        assertEquals("HomeWiFi-5G", te.fields["ssid5g"])
        assertEquals("WPA3PSK", te.fields["security5g"])
        assertFalse("wifiPwd must never leak: ${te.fields}", te.toString().contains("fixture-wifi-secret-1"))
        assertFalse(te.toString().contains("fixture-wifi-secret-2"))
        assertFalse(te.toString().contains("tenda-pass"))
    }

    // ---------- 2. Service guards: approval, isolation, Archer, foreign/deleted profiles ----------
    @Test fun serviceGuardsFailClosedWithZeroTraffic() = runBlocking {
        val repo = newRepo()
        val cid = "comp7b5g"
        repo.saveSite(NocSite("s7b5", cid, "Tower", "T", "X"))
        val counting = CountingTransport(DirectDeviceTransport())
        val ont = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "u", "s3cr3t-value")
        val foreign = repo.saveCpeCredentialProfile("", "comp-other", CpeCredentialFamily.ONT_HUAWEI_ZTE, "u2", "s3cr3t-other")
        val deleted = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "u3", "s3cr3t-del")
        repo.deleteCpeCredentialProfile(deleted.id, cid)
        val archerProf = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.TPLINK_ARCHER_TENDA, "", "archer-pass")
        val mtOff = repo.saveCpeCredentialProfile(
            "", cid, CpeCredentialFamily.MIKROTIK_CPE, "adm", "mt-pass",
            apiEnabled = false, apiPort = 8728, apiUseTls = false
        )

        fun check(desc: String, result: com.example.noc.engine.CpeFetchResult, status: CpeFetchStatus) {
            assertEquals("$desc status", status, result.status)
            assertEquals("$desc sockets", 0, counting.socketOpens.get())
            assertFalse("$desc secret leak", result.toString().contains("s3cr3t"))
        }

        check("unapproved",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "HUAWEI"), cid, ont.id, approved = false),
            CpeFetchStatus.FAILED)
        check("wrong active company",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "HUAWEI"), "comp-other-active", ont.id, approved = true),
            CpeFetchStatus.FAILED)
        check("blank host",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "HUAWEI", host = ""), cid, ont.id, approved = true),
            CpeFetchStatus.FAILED)
        check("archer unsupported (no network, no claim)",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "TP-LINK", model = "Archer C6"), cid, archerProf.id, approved = true),
            CpeFetchStatus.UNSUPPORTED)
        check("archer even with bogus profile id",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "TP-LINK", model = "Archer AX21"), cid, "no-such-profile", approved = true),
            CpeFetchStatus.UNSUPPORTED)
        check("unsupported vendor",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "MIMOSA"), cid, ont.id, approved = true),
            CpeFetchStatus.UNSUPPORTED)
        check("bogus profile",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "HUAWEI"), cid, "missing-id", approved = true),
            CpeFetchStatus.FAILED)
        check("foreign company profile",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "HUAWEI"), cid, foreign.id, approved = true),
            CpeFetchStatus.FAILED)
        check("deleted profile",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "HUAWEI"), cid, deleted.id, approved = true),
            CpeFetchStatus.FAILED)
        check("mikrotik api disabled in profile",
            CpeDeviceInfoService.fetch(repo, counting, target(cid, "MIKROTIK"), cid, mtOff.id, approved = true),
            CpeFetchStatus.UNSUPPORTED)
    }

    // ---------- 3. Distinct outcomes: auth vs unreachable vs timeout; secret hygiene ----------
    @Test fun serviceOutcomeTaxonomyAndSecretHygiene() = runBlocking {
        val repo = newRepo()
        val cid = "comp7b5o"
        val port = startFixture()
        val wrong = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "ont-user", "wrong-secret-7b5")
        val result = CpeDeviceInfoService.fetch(repo, DirectDeviceTransport(), target(cid, "HUAWEI"), cid, wrong.id, approved = true, portOverride = port)
        assertEquals(CpeFetchStatus.AUTH_FAILED, result.status)
        assertFalse(result.toString().contains("wrong-secret-7b5"))
        assertTrue("no log line may contain the secret",
            ShadowLog.getLogs().none { it.msg.contains("wrong-secret-7b5") })

        // Unreachable: closed loopback port through the real service (port 80 is not
        // fixture-bound here; use driver outcome via service on a refused target is
        // covered by GateFail coordinator tests — here assert driver-level mapping).
        val closedPort = ServerSocket(0).use { it.localPort }
        val unreach = com.example.noc.adapters.CpeDeviceDrivers.readDevice(
            CpeCredentialFamily.ONT_HUAWEI_ZTE, DirectDeviceTransport(), "127.0.0.1", closedPort, "u", "p"
        )
        assertTrue("closed port must be Unreachable (not AuthFailed): $unreach", unreach is CpeReadOutcome.Unreachable)
    }

    @Test fun driverTimeoutIsDistinctFromUnreachable() = runBlocking {
        val repo = newRepo()
        val cid = "comp7b5to"
        val port = startFixture(sleepPreLoginMs = 9_000)
        val ont = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "ont-user", "ont-pass")
        val timed = CpeDeviceInfoService.fetch(repo, DirectDeviceTransport(), target(cid, "HUAWEI"), cid, ont.id, approved = true, portOverride = port)
        assertEquals("socket timeout must map to TIMED_OUT, was $timed", CpeFetchStatus.TIMED_OUT, timed.status)
        assertFalse(timed.toString().contains("ont-pass"))
    }

    // ---------- 4. Coordinator (task 7): timeout/unreachable keep MEASURED loss ----------
    private suspend fun awaitNodeState(repo: PersistentNocRepository, nodeId: String, state: String): NocNode? {
        var found: NocNode? = null
        try {
            kotlinx.coroutines.withTimeout(8000) {
                repo.observeLiveSnapshot().first { snap ->
                    found = snap.nodes.firstOrNull { it.id == nodeId }
                    found?.state?.name == state
                }
            }
        } catch (_: Exception) { }
        return found
    }

    private suspend fun gateLossCase(gate: ConnectivityState, nodeId: String) {
        val repo = newRepo()
        val cid = "comp7b5t-$nodeId"
        repo.saveSite(NocSite("s-$nodeId", cid, "Tower", "T", "X"))
        val closedPort = ServerSocket(0).use { it.localPort }
        repo.saveNode(
            NocNode(
                nodeId, cid, "s-$nodeId", name = "GateNode", role = NocNodeRole.CORE_ROUTER,
                vendor = "MikroTik", firmwareVersion = "7.15", ipAddress = "127.0.0.1",
                managementProtocol = ManagementProtocol.SSH, freshness = DataFreshness.MEASURED,
                packetLossPct = 12.0
            )
        )
        repo.saveCredentialProfile(
            id = "cred-$nodeId", companyId = cid, label = "SSH gate case",
            host = "127.0.0.1", port = closedPort, protocol = ManagementProtocol.SSH,
            username = "noc_ro", plaintextSecret = "secret", sshHostKeyPin = "SHA256:fixture"
        )
        val coord = LiveNetworkProbeCoordinator(repo, GateFailTransport(gate), routeVerified = { true })
        val res = coord.triggerCoordinatorSweep(cid)
        assertTrue("sweep completes: $res", res.isSuccess)
        val node = awaitNodeState(repo, nodeId, "DEGRADED")
        assertEquals("DEGRADED", node?.state?.name)
        assertEquals(
            "gate $gate must NOT synthesize loss=100; last MEASURED loss (12.0) is kept",
            12.0, node!!.packetLossPct, 0.001
        )
        assertTrue("failures incremented", node.consecutiveFailures >= 1)
        assertEquals(com.example.noc.model.TelemetryQuality.MISSING_INTERIM, node.telemetryQuality)
    }

    @Test fun coordinatorTimeoutKeepsMeasuredLoss() = runBlocking {
        gateLossCase(ConnectivityState.TIMEOUT, "nGateTimeout")
    }

    @Test fun coordinatorUnreachableKeepsMeasuredLoss() = runBlocking {
        gateLossCase(ConnectivityState.UNREACHABLE, "nGateUnreach")
    }

    // ---------- 5. Legacy purge smoke (real DataStore path under Robolectric) ----------
    @Test fun legacyPurgeExecutesCleanly() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        // No legacy setters exist anymore; purge must be a harmless no-op sweep.
        AppPreferencesRepository(context).purgeLegacyPlaintextCpeCredentials()
    }
}
