package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.preferences.UserUiPreferences
import com.example.noc.adapters.CpeDeviceDrivers
import com.example.noc.adapters.CpeReadOutcome
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.RootCauseAnalyzer
import com.example.noc.engine.SafeDiagnosticRunner
import com.example.noc.model.CpeCredentialFamily
import com.example.noc.model.DataFreshness
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocSite
import com.example.noc.model.TelemetryQuality
import com.example.noc.repository.PersistentNocRepository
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 7B.4 — CPE credential profiles (Room v5 + Keystore), driver fixtures
 * (Huawei/Ubiquiti/Tenda/TP-Link legacy over loopback HTTP), explicit-approval
 * diagnostics for private targets, auth-failure vs packet-loss separation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NocPhase7B4Test {

    private var db: NocDatabase? = null
    private var server: HttpServer? = null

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

    // ---------- 1. Family schema + legacy prefs removal ----------
    @Test fun familySchemaAndLegacyRemoval() {
        assertTrue(CpeCredentialFamily.ONT_HUAWEI_ZTE.needsUsername)
        assertTrue(CpeCredentialFamily.UBIQUITI.needsUsername)
        assertTrue(CpeCredentialFamily.TPLINK_LEGACY.needsUsername)
        assertFalse(CpeCredentialFamily.TPLINK_ARCHER_TENDA.needsUsername)
        assertTrue(CpeCredentialFamily.TPLINK_ARCHER_TENDA.isPasswordOnly)
        assertTrue(CpeCredentialFamily.MIKROTIK_CPE.supportsApiConnection)
        assertFalse(CpeCredentialFamily.ONT_HUAWEI_ZTE.supportsApiConnection)
        // Legacy plaintext DataStore credential fields are gone (no defaults shipped).
        val legacyFields = UserUiPreferences::class.java.declaredFields.map { it.name.lowercase() }
            .filter { it.contains("cpetplink") || it.contains("cpeubiquiti") || it.contains("cpeonu") }
        assertTrue("legacy cpe fields must be removed: $legacyFields", legacyFields.isEmpty())
    }

    // ---------- 2. Profile CRUD, ordering, explicit-only resolution ----------
    @Test fun cpeProfileCrudReorderAndExplicitResolution() = runBlocking {
        val repo = newRepo()
        val cid = "comp7b4"
        repo.saveSite(NocSite("s7b4", cid, "Tower 7B4", "T7B4", "Karrada"))

        val ont1 = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "ont-user-1", "secret-one")
        val ont2 = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "ont-user-2", "secret-two")
        val tenda = repo.saveCpeCredentialProfile("", cid, CpeCredentialFamily.TPLINK_ARCHER_TENDA, "ignored-user", "tenda-secret")
        val mt = repo.saveCpeCredentialProfile(
            "", cid, CpeCredentialFamily.MIKROTIK_CPE, "mt-user", "mt-secret",
            apiEnabled = true, apiPort = 8729, apiUseTls = true
        )

        // Password-only family: username forced empty.
        assertEquals("", tenda.username)
        assertTrue(ont1.hasStoredSecret && ont2.hasStoredSecret && tenda.hasStoredSecret)
        // MikroTik API connection config persisted.
        assertEquals(8729, mt.apiPort); assertTrue(mt.apiEnabled); assertTrue(mt.apiUseTls)
        // Auto order assigned ascending within family.
        assertTrue(ont2.sortOrder > ont1.sortOrder)

        // Reorder: ont2 first.
        repo.reorderCpeCredentialProfiles(cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, listOf(ont2.id, ont1.id))
        val snap = repo.observeLiveSnapshot().first()
        val orderedOnt = snap.cpeCredentialProfiles.filter { it.companyId == cid && it.family == CpeCredentialFamily.ONT_HUAWEI_ZTE }.sortedBy { it.sortOrder }
        assertEquals(listOf(ont2.id, ont1.id), orderedOnt.map { it.id })

        // Edit with blank secret preserves stored secret + order.
        val orderBeforeEdit = repo.observeLiveSnapshot().first().cpeCredentialProfiles.first { it.id == ont1.id }.sortOrder
        repo.saveCpeCredentialProfile(ont1.id, cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "ont-user-1b", "")
        assertEquals("secret-one", repo.resolveCpeSecret(ont1.id))
        val edited = repo.observeLiveSnapshot().first().cpeCredentialProfiles.first { it.id == ont1.id }
        assertEquals("ont-user-1b", edited.username)
        assertEquals(orderBeforeEdit, edited.sortOrder)

        // Explicit resolution: correct id+family+company only. No cycling/fallback exists.
        val ok = repo.resolveExplicitCpeProfile(cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, ont1.id)
        assertNotNull(ok); assertEquals("secret-one", ok!!.second)
        assertNull(repo.resolveExplicitCpeProfile(cid, CpeCredentialFamily.UBIQUITI, ont1.id)) // wrong family
        assertNull(repo.resolveExplicitCpeProfile("other-company", CpeCredentialFamily.ONT_HUAWEI_ZTE, ont1.id)) // wrong company
        assertNull(repo.resolveExplicitCpeProfile(cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, "")) // blank -> never guess

        // Foreign reorder rejected.
        var rejected = false
        try {
            repo.reorderCpeCredentialProfiles(cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, listOf(ont1.id, tenda.id))
        } catch (e: IllegalArgumentException) { rejected = true }
        assertTrue(rejected)

        // Delete.
        repo.deleteCpeCredentialProfile(ont2.id, cid)
        assertNull(repo.resolveExplicitCpeProfile(cid, CpeCredentialFamily.ONT_HUAWEI_ZTE, ont2.id))
        assertEquals("", repo.resolveCpeSecret(ont2.id))
    }

    // ---------- 3. HTTP fixture server for CPE web drivers ----------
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

    private fun startCpeFixture(): Int {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        // Huawei ONT
        s.createContext("/asp/GetRandCount.asp") { ex ->
            reply(ex, 200, "<html><input type=\"hidden\" name=\"onttoken\" value=\"abc123def456\" /></html>")
        }
        // One /login.cgi serves both fixtures (Huawei + Ubiquiti), keyed by form fields.
        s.createContext("/login.cgi") { ex ->
            val f = formOf(ex)
            when {
                f["UserName"] == "ont-user" && f["PassWord"] == "ont-pass" && f["onttoken"] == "abc123def456" ->
                    reply(ex, 200, "<html>welcome</html>", "sid=fixture-sid-1; path=/")
                f["username"] == "ubnt-user" && f["password"] == "ubnt-pass" ->
                    reply(ex, 200, "ok", "SESSIONID=fixture-session; path=/")
                else -> reply(ex, 401, "<html>login failed</html>")
            }
        }
        s.createContext("/html/amp/opticinfo/opticinfo.asp") { ex ->
            reply(ex, 200, "<html><td id=\"tdRxpwr\">-19.5 dBm</td></html>")
        }
        // Ubiquiti airOS (login handled by shared /login.cgi above)
        s.createContext("/index.cgi") { ex ->
            reply(ex, 200, "{\"ssid\":\"TowerAP\",\"signal\":-62,\"ccq\":95}")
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
        // TP-Link legacy
        s.createContext("/userRpm/LoginRpm.htm") { ex ->
            val f = formOf(ex)
            if (f["Username"] == "tp-user" && f["Password"] == "tp-pass") {
                reply(ex, 200, "<html>ok</html>", "Cookie=fixture-tp; path=/")
            } else reply(ex, 401, "<html>login</html>")
        }
        s.createContext("/userRpm/StatusRpm.htm") { ex ->
            reply(ex, 200, "<html>Uptime: 3 Days 4 Hours</html>")
        }
        s.executor = null
        s.start()
        server = s
        return s.address.port
    }

    @Test fun huaweiOntDriverFixture() = runBlocking {
        val port = startCpeFixture()
        val ok = CpeDeviceDrivers.readDevice(
            CpeCredentialFamily.ONT_HUAWEI_ZTE, DirectDeviceTransport(), "127.0.0.1", port, "ont-user", "ont-pass"
        )
        assertTrue("expected Success but was $ok", ok is CpeReadOutcome.Success)
        assertEquals(-19.5, (ok as CpeReadOutcome.Success).rxDbm!!, 0.001)

        val bad = CpeDeviceDrivers.readDevice(
            CpeCredentialFamily.ONT_HUAWEI_ZTE, DirectDeviceTransport(), "127.0.0.1", port, "ont-user", "wrong-pass"
        )
        assertTrue("wrong password must be AuthFailed (distinct), was $bad", bad is CpeReadOutcome.AuthFailed)
        assertFalse(bad.toString().contains("wrong-pass"))
    }

    @Test fun ubiquitiTendaTpLinkDriversFixture() = runBlocking {
        val port = startCpeFixture()
        val ub = CpeDeviceDrivers.readDevice(
            CpeCredentialFamily.UBIQUITI, DirectDeviceTransport(), "127.0.0.1", port, "ubnt-user", "ubnt-pass"
        )
        assertTrue("ubiquiti: $ub", ub is CpeReadOutcome.Success)
        assertEquals(-62, (ub as CpeReadOutcome.Success).signalDbm)
        assertEquals("TowerAP", ub.fields["ssid"])

        val ubBad = CpeDeviceDrivers.readDevice(
            CpeCredentialFamily.UBIQUITI, DirectDeviceTransport(), "127.0.0.1", port, "ubnt-user", "nope"
        )
        assertTrue("ubiquiti bad creds must be AuthFailed, was $ubBad", ubBad is CpeReadOutcome.AuthFailed)

        val tenda = CpeDeviceDrivers.readDevice(
            CpeCredentialFamily.TPLINK_ARCHER_TENDA, DirectDeviceTransport(), "127.0.0.1", port, "", "tenda-pass"
        )
        assertTrue("tenda: $tenda", tenda is CpeReadOutcome.Success)
        assertEquals(-55, (tenda as CpeReadOutcome.Success).signalDbm)

        val tp = CpeDeviceDrivers.readDevice(
            CpeCredentialFamily.TPLINK_LEGACY, DirectDeviceTransport(), "127.0.0.1", port, "tp-user", "tp-pass"
        )
        assertTrue("tplink legacy: $tp", tp is CpeReadOutcome.Success)
        assertTrue((tp as CpeReadOutcome.Success).fields["uptime"]?.contains("3 Days") == true)
    }

    // ---------- 4. Diagnostic: approval required even for private targets ----------
    @Test fun diagnosticRequiresApprovalForPrivateTargets() = runBlocking {
        val counting = CountingTransport(DirectDeviceTransport())
        val runner = SafeDiagnosticRunner(transport = counting, minIntervalMs = 0)
        val target = SafeDiagnosticRunner.Target("192.168.88.1", 8728, ManagementProtocol.ROUTEROS_API_PLAIN, "u", "s")
        val denied = runner.run(target, approved = false)
        assertFalse(denied.allowed)
        assertEquals("unapproved private target must produce ZERO traffic", 0, counting.tcpCalls.get())
        assertEquals("unapproved private target must open ZERO sockets", 0, counting.socketOpens.get())
    }

    // ---------- 5. Auth failure != packet loss (RCA separation) ----------
    @Test fun authFailureKeepsDegradedWithoutInventedLoss() {
        fun node(id: String, loss: Double, failures: Int, quality: TelemetryQuality) = NocNode(
            id, "comp7b4", "s7b4", name = id, role = NocNodeRole.CORE_ROUTER, vendor = "MikroTik",
            firmwareVersion = "7.15", ipAddress = "192.168.88.9", managementProtocol = ManagementProtocol.SSH,
            rawReachable = true, packetLossPct = loss, telemetryQuality = quality,
            consecutiveFailures = failures, freshness = DataFreshness.MEASURED
        )
        val site = NocSite("s7b4", "comp7b4", "Tower", "T", "X")
        // Auth-type failure: stale loss 0.0 preserved, failures=1, MISSING_INTERIM -> DEGRADED (not ONLINE, not loss-driven)
        val auth = RootCauseAnalyzer.evaluate(
            sites = listOf(site), sectors = emptyList(),
            nodes = listOf(node("nAuth", loss = 0.0, failures = 1, quality = TelemetryQuality.MISSING_INTERIM)),
            tunnels = emptyList(), subscribers = emptyList(), sessions = emptyList()
        )
        val authNode = auth.evaluatedNodes.first { it.id == "nAuth" }
        assertEquals("DEGRADED", authNode.state.name)
        assertEquals(0.0, authNode.packetLossPct, 0.001)

        // Reachability failure: loss=100 -> DEGRADED via loss rule.
        val reach = RootCauseAnalyzer.evaluate(
            sites = listOf(site), sectors = emptyList(),
            nodes = listOf(node("nReach", loss = 100.0, failures = 1, quality = TelemetryQuality.MISSING_INTERIM)),
            tunnels = emptyList(), subscribers = emptyList(), sessions = emptyList()
        )
        assertEquals("DEGRADED", reach.evaluatedNodes.first { it.id == "nReach" }.state.name)
    }
}
