package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import org.robolectric.Shadows
import androidx.test.core.app.ApplicationProvider
import com.example.core.preferences.AppPreferencesRepository
import com.example.core.utils.ProbeResult
import com.example.data.model.Company
import com.example.data.model.DeviceVendor
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.noc.adapters.MikroTikBinaryApiChannel
import com.example.noc.adapters.MikroTikRestTransportChannel
import com.example.noc.adapters.RealSnmpClient
import com.example.noc.adapters.SnmpV3AuthConfig
import com.example.noc.adapters.VendorSnmpMibCatalog
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.contracts.MikroTikProtocolKind
import com.example.noc.contracts.RouterOsCredentialHandle
import com.example.noc.contracts.SnmpTargetSpec
import com.example.noc.contracts.SnmpVersion
import com.example.noc.contracts.TransportMode
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.LanReachabilityMonitor
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.engine.ProbeRetryPolicy
import com.example.noc.model.DataFreshness
import com.example.noc.model.DirectionalLinkType
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocDirectionalLink
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocPop
import com.example.noc.model.NocRegion
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.SectorTechnology
import com.example.noc.model.TunnelStatus
import com.example.noc.model.TunnelType
import com.example.noc.model.SiteAgentTunnel
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.security.KeystoreCredentialVault
import com.example.ui.screens.NocScreen
import com.example.ui.screens.SubscriberDetailContent
import com.example.ui.theme.MyServicesProTheme
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Phase 3 Integration Test Suite using in-memory Room, local loopback TCP sockets,
 * controlled OkHttp/UDP fixtures, and Robolectric Compose harnesses.
 * Note: All device responses below are controlled test doubles/fixtures, not live ISP hardware.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase3IntegrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: NocDatabase
    private lateinit var repo: PersistentNocRepository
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
        db = Room.inMemoryDatabaseBuilder(context, NocDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = PersistentNocRepository(db.nocDao())
    }

    @After
    fun tearDown() {
        // Cancel VM-scoped Room collectors before closing the in-memory DB,
        // otherwise a late collect hits the closed database and Robolectric
        // surfaces it as UncaughtExceptionsBeforeTest in the next test.
        vmStore.clear()
        // Let cancelled Room collectors / in-flight queries settle before closing:
        // a query finishing after close throws into the next test's TestScope.
        runCatching {
            val latch = java.util.concurrent.CountDownLatch(1)
            db.queryExecutor.execute { latch.countDown() }
            latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
        }
        repeat(5) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    @Test
    fun persistentRoomRepository_enforcesCrud_freshnessAging_andCompanyIsolation() {
        runBlocking {
        val regA = NocRegion("reg_a", "comp_a", "Baghdad East", "BGD-E")
        val popA = NocPop("pop_a", "comp_a", "reg_a", "POP Mansour", "POP-1", "Mansour St")
        val siteA1 = NocSite("site_a1", "comp_a", "Tower Alpha", "T-A1", "Area 1", regionId = "reg_a", popId = "pop_a")
        val siteA2 = NocSite("site_a2", "comp_a", "Tower Beta", "T-A2", "Area 2", regionId = "reg_a", popId = "pop_a")
        val linkA = NocDirectionalLink(
            id = "lnk_a",
            companyId = "comp_a",
            fromSiteId = "site_a1",
            toSiteId = "site_a2",
            label = "PTP-60G",
            linkType = DirectionalLinkType.WIRELESS_BACKHAUL,
            capacityMbps = 1000
        )
        val secA = NocSector("sec_a", "comp_a", "site_a1", "Sector-N", SectorTechnology.WIRELESS_SECTOR, azimuthDeg = 30)
        val nodeFresh = NocNode(
            id = "n_fresh", companyId = "comp_a", siteId = "site_a1", sectorId = "sec_a",
            name = "NAS-A", role = NocNodeRole.TOWER_ROUTER, vendor = "MIKROTIK",
            firmwareVersion = "7.15", ipAddress = "10.10.1.1",
            rawReachable = true, state = NocNodeState.ONLINE,
            telemetrySource = TelemetrySource.LAN_ICMP_TCP,
            freshness = DataFreshness.MEASURED, lastPollMillis = System.currentTimeMillis(), staleAfterMillis = 60_000L
        )
        val nodeStale = nodeFresh.copy(
            id = "n_stale", ipAddress = "10.10.1.2",
            lastPollMillis = System.currentTimeMillis() - 600_000L, staleAfterMillis = 60_000L
        )
        val siteB = NocSite("site_b1", "comp_b", "Company B Tower", "T-B1", "Basra")

        repo.saveRegion(regA)
        repo.savePop(popA)
        repo.saveSite(siteA1)
        repo.saveSite(siteA2)
        repo.saveLink(linkA)
        repo.saveSector(secA)
        repo.saveNode(nodeFresh)
        repo.saveNode(nodeStale)
        repo.saveSite(siteB)

        val snap = repo.observeLiveSnapshot().first()
        assertEquals(NocWorkspaceMode.LIVE_PERSISTENT, snap.workspaceMode)
        assertEquals(1, snap.regions.size)
        assertEquals(1, snap.pops.size)
        assertEquals(3, snap.sites.size)
        assertEquals(1, snap.directionalLinks.size)
        assertEquals(DataFreshness.MEASURED, snap.nodes.first { it.id == "n_fresh" }.freshness)
        assertEquals(DataFreshness.STALE, snap.nodes.first { it.id == "n_stale" }.freshness)
        assertEquals(2, snap.sites.count { it.companyId == "comp_a" })
        assertEquals(1, snap.sites.count { it.companyId == "comp_b" })

        val encryptedProfile = repo.saveCredentialProfile(
            id = "", companyId = "comp_a", label = "Core RO", host = "10.10.1.1",
            port = 8729, protocol = ManagementProtocol.ROUTEROS_API_TLS, username = "noc_ro", plaintextSecret = "S3cretPass!"
        )
        assertTrue(encryptedProfile.hasStoredSecret)
        val storedEntity = db.nocDao().getCredentialById(encryptedProfile.id)!!
        assertNotEquals("S3cretPass!", storedEntity.encryptedSecret)
        assertEquals("S3cretPass!", repo.resolveDecryptedSecret(encryptedProfile.id))
        }
    }

    @Test
    fun keystoreVault_encryptsAndDecryptsRoundTrip() {
        val enc = KeystoreCredentialVault.encryptSecret("RouterRo#2026")
        assertNotEquals("RouterRo#2026", enc)
        assertEquals("RouterRo#2026", KeystoreCredentialVault.decryptSecret(enc))
        assertEquals("", KeystoreCredentialVault.decryptSecret(""))
    }

    @Test
    fun mikroTikRestChannel_parsesTelemetry_marksUnsupportedWireless_andBlocksWriteOrPublicIp() {
        runBlocking {
        val mockHttp = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val path = chain.request().url.encodedPath
            val (code, body) = when (path) {
                "/rest/system/identity" -> 200 to """{"name":"CCR-Core-01"}"""
                "/rest/system/resource" -> 200 to """{"version":"7.15.3","board-name":"CCR2004-1G-12S+2XS","cpu-load":"18","free-memory":"1073741824","total-memory":"2147483648","cpu-count":"4","uptime":"3d4h15m"}"""
                "/rest/interface" -> 200 to """[{"name":"ether1-wan","type":"ether","running":"true","disabled":"false","rx-byte":"900000","tx-byte":"450000","link-downs":"0"}]"""
                "/rest/ppp/active" -> 200 to """[{".id":"*1A","name":"ali_ftth","address":"10.20.0.14","caller-id":"AA:BB:CC:11:22:33","uptime":"1h30m"}]"""
                else -> 404 to """{"error":404}"""
            }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }).build()

        val channel = MikroTikRestTransportChannel(client = mockHttp, useHttps = false, schemeOverride = "http")
        val handle = RouterOsCredentialHandle("10.250.0.1", 80, MikroTikProtocolKind.REST_V7_HTTPS, "noc_ro", true)
        val out = channel.collectFullTelemetry(handle, "pass123")
        assertTrue(out is CompanyApiOutcome.Success)
        val bundle = (out as CompanyApiOutcome.Success).data
        assertEquals("CCR-Core-01", bundle.identity.identityName)
        assertEquals(18, bundle.identity.cpuLoadPct)
        assertEquals(1, bundle.interfaces.size)
        assertEquals(1, bundle.activeSessions.size)
        assertEquals("ali_ftth", bundle.activeSessions.first().username)
        assertEquals(DataFreshness.MEASURED, bundle.freshness)
        assertTrue(bundle.unsupportedFeatures.isNotEmpty())

        val disconnect = channel.disconnectPppoeSession(handle, "pass123", "*1A")
        assertTrue(disconnect is CompanyApiOutcome.Unauthorized && disconnect.code == 403)

        val publicReject = MikroTikRestTransportChannel(useHttps = false).readSystemIdentity(
            RouterOsCredentialHandle("8.8.8.8", 80, MikroTikProtocolKind.REST_V7_HTTPS, "noc_ro", true),
            "pass123"
        )
        assertTrue(publicReject is CompanyApiOutcome.Unauthorized && publicReject.code == 403)
        }
    }

    @Test
    fun mikroTikBinaryApi_handlesPost643_andPre643ChallengeOverLoopbackSocket() {
        runBlocking {
            runBinaryServerTest(usePre643Challenge = false)
            runBinaryServerTest(usePre643Challenge = true)
        }
    }

    private suspend fun runBinaryServerTest(usePre643Challenge: Boolean) {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = thread(start = true) {
            server.accept().use { sock ->
                val inp = sock.getInputStream()
                val out = sock.getOutputStream()
                while (true) {
                    val words = readWords(inp) ?: break
                    val cmd = words.firstOrNull().orEmpty()
                    when (cmd) {
                        "/login" -> {
                            val hasResp = words.any { it.startsWith("=response=") }
                            if (usePre643Challenge && !hasResp) {
                                writeSentence(out, listOf("!done", "=ret=0102030405060708090a0b0c0d0e0f10"))
                            } else {
                                writeSentence(out, listOf("!done"))
                            }
                        }
                        "/system/identity/print" -> {
                            writeSentence(out, listOf("!re", "=name=RB4011-Tower"))
                            writeSentence(out, listOf("!done"))
                        }
                        "/system/resource/print" -> {
                            writeSentence(out, listOf("!re", "=version=6.49.13", "=board-name=RB4011iGS+", "=cpu-load=24", "=free-memory=524288000", "=total-memory=1073741824", "=uptime=2d1h"))
                            writeSentence(out, listOf("!done"))
                        }
                        "/interface/print" -> {
                            writeSentence(out, listOf("!re", "=name=sfp-sfpplus1", "=type=ether", "=running=true", "=disabled=false", "=rx-byte=123456", "=tx-byte=654321"))
                            writeSentence(out, listOf("!done"))
                        }
                        "/ppp/active/print" -> {
                            writeSentence(out, listOf("!re", "=.id=*7", "=name=omar_pppoe", "=address=10.50.1.99", "=caller-id=CC:DD:EE:00:11:22", "=uptime=45m"))
                            writeSentence(out, listOf("!done"))
                        }
                        "/interface/wireless/registration-table/print" -> {
                            writeSentence(out, listOf("!re", "=mac-address=11:22:33:44:55:66", "=interface=wlan1", "=signal-strength=-61dBm@1Mbps", "=tx-ccq=94"))
                            writeSentence(out, listOf("!done"))
                        }
                    }
                }
            }
            server.close()
        }

        val client = MikroTikBinaryApiChannel(MikroTikProtocolKind.BINARY_API_8728)
        val handle = RouterOsCredentialHandle("127.0.0.1", port, MikroTikProtocolKind.BINARY_API_8728, "noc_ro", true)
        val outcome = client.collectFullTelemetry(handle, "secret643")
        serverThread.join(3000)

        assertTrue(outcome is CompanyApiOutcome.Success)
        val bundle = (outcome as CompanyApiOutcome.Success).data
        assertEquals("RB4011-Tower", bundle.identity.identityName)
        assertEquals("6.49.13", bundle.identity.routerOsVersion)
        assertEquals(24, bundle.identity.cpuLoadPct)
        assertEquals(1, bundle.interfaces.size)
        assertEquals("omar_pppoe", bundle.activeSessions.first().username)
        assertEquals(-61, bundle.wirelessStations.first().signalStrengthDbm)
        assertEquals(94, bundle.wirelessStations.first().txCcqPct)
    }

    @Test
    fun snmpClient_decodesV2c_V3Usm_andMarksNoSuchObjectUnsupported() {
        runBlocking {
        // 1. Controlled SNMPv2c fixture returning MikroTik sysName, temp, and 0x80 noSuchObject for voltage
        val v2Client = RealSnmpClient(maxRetries = 0) { _, _, _, _ ->
            buildBerV2cResponse(
                community = "public",
                requestId = 1001,
                varBinds = listOf(
                    VendorSnmpMibCatalog.OID_SYS_NAME to BerVal.Str("MT-Tower-South"),
                    VendorSnmpMibCatalog.OID_MT_TEMPERATURE to BerVal.IntVal(430), // 43.0 C
                    VendorSnmpMibCatalog.OID_MT_VOLTAGE to BerVal.ExceptionNoSuchObj
                )
            )
        }
        val v2Out = v2Client.probeVendorMetrics(
            SnmpTargetSpec("10.10.0.5", 161, SnmpVersion.V2C, "public"),
            DeviceVendor.MIKROTIK.name
        )
        assertTrue(v2Out is CompanyApiOutcome.Success)
        val m = (v2Out as CompanyApiOutcome.Success).data
        assertEquals("MT-Tower-South", m.sysName)
        assertEquals(43.0, m.temperatureC!!, 0.1)
        assertNull(m.voltageV)
        assertTrue(VendorSnmpMibCatalog.OID_MT_VOLTAGE in m.unsupportedOids)

        // 2. Controlled SNMPv3 USM Discovery + AES-128 encrypted response fixture
        val engineId = byteArrayOf(0x80.toByte(), 0x00, 0x13, 0x70, 0x05, 0x01, 0x02, 0x03)
        val cfg = SnmpV3AuthConfig("noc_v3", authPassword = "AuthPassword123", privPassword = "PrivPassword123", useSha256 = true, useAesPriv = true)
        var step = 0
        val v3Client = RealSnmpClient(maxRetries = 0) { _, _, _, _ ->
            step++
            if (step == 1) buildBerV3DiscoveryReport(engineId, boots = 3, time = 120)
            else buildBerV3EncryptedResponse(engineId, boots = 3, time = 120, cfg = cfg, oids = listOf(
                VendorSnmpMibCatalog.OID_SYS_NAME to BerVal.Str("OLT-Huawei-V3"),
                VendorSnmpMibCatalog.OID_ENTITY_SENSOR_VALUE to BerVal.IntVal(49)
            ))
        }.apply { registerV3Config("noc_v3", cfg) }

        val v3Out = v3Client.probeVendorMetrics(
            SnmpTargetSpec("10.10.0.10", 161, SnmpVersion.V3_AUTH_PRIV, "noc_v3"),
            DeviceVendor.HUAWEI.name
        )
        assertTrue(v3Out is CompanyApiOutcome.Success)
        val m3 = (v3Out as CompanyApiOutcome.Success).data
        assertEquals("OLT-Huawei-V3", m3.sysName)
        assertEquals(49.0, m3.temperatureC!!, 0.1)
        }
    }

    @Test
    fun lanReachabilityMonitor_classifiesDirectLan_Vpn_Outside_andUnknown_withoutHardcodingRe02Timer() {
        val directLan = LanReachabilityMonitor.classifyReachability(
            hasNetwork = true, hasVpnTransport = false, hasLanTransport = true, hasCellularTransport = false,
            localIpv4Addresses = listOf("192.168.88.54"), targetSubnetsOrHosts = listOf("192.168.88.0/24")
        )
        assertEquals(TransportMode.DIRECT_LAN, directLan.mode)
        assertTrue(directLan.isInsideTargetSubnet)
        assertNull(directLan.vpnFallbackWindowMinutes)

        val vpn = LanReachabilityMonitor.classifyReachability(
            hasNetwork = true, hasVpnTransport = true, hasLanTransport = false, hasCellularTransport = true,
            localIpv4Addresses = listOf("10.250.0.2"), targetSubnetsOrHosts = listOf("10.10.0.0/24")
        )
        assertEquals(TransportMode.VPN_TUNNEL, vpn.mode)
        assertTrue(vpn.activeVpnInterfaceDetected)

        val outside = LanReachabilityMonitor.classifyReachability(
            hasNetwork = true, hasVpnTransport = false, hasLanTransport = false, hasCellularTransport = true,
            localIpv4Addresses = listOf("100.80.1.5"), targetSubnetsOrHosts = listOf("192.168.88.0/24")
        )
        assertEquals(TransportMode.OUTSIDE_NETWORK_UNROUTED, outside.mode)
        assertFalse(outside.isInsideTargetSubnet)

        val disconnected = LanReachabilityMonitor.classifyReachability(
            hasNetwork = false, hasVpnTransport = false, hasLanTransport = false, hasCellularTransport = false,
            localIpv4Addresses = emptyList(), targetSubnetsOrHosts = listOf("192.168.88.0/24")
        )
        assertEquals(TransportMode.UNKNOWN, disconnected.mode)
    }

    @Test
    fun probeCoordinator_handlesTransientGraceDegradedBeforeOffline_andGroupsRootCauseOutage() {
        runBlocking {
        val site = NocSite("s1", "c1", "Tower 1", "T1", "Center")
        val router = NocNode("r1", "c1", "s1", parentNodeId = null, name = "Core R1", role = NocNodeRole.TOWER_ROUTER, vendor = "MIKROTIK", firmwareVersion = "7.15", ipAddress = "10.99.0.1", rawReachable = true)
        val ap = NocNode("ap1", "c1", "s1", parentNodeId = "r1", name = "AP-North", role = NocNodeRole.ACCESS_POINT, vendor = "UBIQUITI", firmwareVersion = "8.7", ipAddress = "10.99.0.2", rawReachable = true)
        val tunnel = SiteAgentTunnel("t1", "c1", "s1", "Tower 1", TunnelType.WIREGUARD, "wg:51820", "pk", "10.9.0.1/30", listOf("10.99.0.0/24"), TunnelStatus.CONNECTED, "1.0")
        repo.saveSite(site)
        repo.saveTunnel(tunnel)
        repo.saveNode(router)
        repo.saveNode(ap)

        val coordinator = LiveNetworkProbeCoordinator(
            persistentRepo = repo,
            retryPolicy = ProbeRetryPolicy(maxAttempts = 1, initialBackoffMs = 0L, failureThresholdBeforeOffline = 2),
            lanProber = { host -> ProbeResult(reachable = false, latencyMs = 900L, detail = "Timeout $host") }
        )
        assertNull(coordinator.scheduleConfig.daytimeIntervalMinutes)
        assertNull(coordinator.suppressionPolicy.cooldownWindowMinutes)

        // Sweep 1: transient single failure -> DEGRADED, 0 outages
        coordinator.runBoundedSweep("c1", listOf(router, ap), emptyList(), emptyList())
        val afterFirst = repo.observeLiveSnapshot().first()
        assertEquals(NocNodeState.DEGRADED, afterFirst.nodes.first { it.id == "r1" }.state)
        assertEquals(0, afterFirst.outages.size)

        // Sweep 2: consecutive failure reaches threshold (2) -> OFFLINE root + UNREACHABLE_PARENT downstream, 1 grouped outage
        coordinator.runBoundedSweep("c1", afterFirst.nodes, emptyList(), emptyList())
        val afterSecond = repo.observeLiveSnapshot().first()
        assertEquals(NocNodeState.OFFLINE, afterSecond.nodes.first { it.id == "r1" }.state)
        assertEquals(NocNodeState.UNREACHABLE_PARENT, afterSecond.nodes.first { it.id == "ap1" }.state)
        assertEquals(1, afterSecond.outages.size)
        assertEquals("r1", afterSecond.outages.first().rootNodeId)
        }
    }

    @Test
    fun viewModel_andComposeUi_bindLiveModeSeparatelyFromDemo_andRenderSubscriberTelemetry() {
        val prefs = AppPreferencesRepository(context)
        val vm = registerVm(MainErpViewModel(
            userId = "test_guest",
            isGuestMode = true,
            erpRepo = ErpRepository(context),
            finRepo = FinanceAndInventoryRepository(context),
            prefsRepo = prefs,
            persistentNocRepo = repo,
            lanMonitor = LanReachabilityMonitor(context)
        ))
        val comp = Company(id = "comp_noor", userId = "test_guest", name = "Noor ISP")
        val sub = Subscriber(id = "sub_1", companyId = "comp_noor", fullName = "Mustafa Ali", username = "mustafa_01", phone = "07701234567", status = SubscriberStatus.ACTIVE.name, online = true)
        runBlocking {
            repo.saveSite(NocSite("s_live", "comp_noor", "Live Tower", "LT-1", "Karrada"))
            repo.saveSector(NocSector("sec_live", "comp_noor", "s_live", "Sector-1", SectorTechnology.WIRELESS_SECTOR))
            repo.saveNode(NocNode("n_live", "comp_noor", "s_live", sectorId = "sec_live", name = "NAS-Live", role = NocNodeRole.TOWER_ROUTER, vendor = "MIKROTIK", firmwareVersion = "7.15", ipAddress = "10.10.2.1", rawReachable = true, state = NocNodeState.ONLINE, telemetrySource = TelemetrySource.LAN_ICMP_TCP, freshness = DataFreshness.MEASURED, lastPollMillis = System.currentTimeMillis()))
        }
        vm.nocSetWorkspaceMode(NocWorkspaceMode.LIVE_PERSISTENT)
        val bindJob = vm.nocSaveSubscriberBinding(
            NocSubscriberBinding("bind_sub_1", "comp_noor", "sub_1", "s_live", "sec_live", "n_live", ontSerialOrMac = "HWTC11223344", lastMeasuredRxMbps = 48.5, lastMeasuredTxMbps = 12.2, freshness = DataFreshness.MEASURED)
        )
        val deadline = System.currentTimeMillis() + 10_000L
        while (!bindJob.isCompleted && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(15)
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val liveSnap = runBlocking { repo.observeLiveSnapshot().first() }
        assertEquals(NocWorkspaceMode.LIVE_PERSISTENT, liveSnap.workspaceMode)
        assertEquals(1, liveSnap.subscriberBindings.size)

        composeRule.setContent {
            MyServicesProTheme {
                SubscriberDetailContent(
                    subscriber = sub,
                    state = vm.uiState.value.copy(activeCompany = comp, noc = liveSnap),
                    viewModel = vm,
                    onEdit = {},
                    onClose = {}
                )
            }
        }
        composeRule.onNodeWithTag("subscriber_noc_telemetry_card").assertExists()
        composeRule.onNodeWithTag("subscriber_noc_bind_btn").assertExists()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test
    fun composeNocScreen_switchesTabs_andModeChips() {
        val prefs = AppPreferencesRepository(context)
        val vm = registerVm(MainErpViewModel(
            userId = "test_guest",
            isGuestMode = true,
            erpRepo = ErpRepository(context),
            finRepo = FinanceAndInventoryRepository(context),
            prefsRepo = prefs,
            persistentNocRepo = repo,
            lanMonitor = LanReachabilityMonitor(context)
        ))
        composeRule.setContent {
            MyServicesProTheme {
                NocScreen(state = vm.uiState.value, viewModel = vm, onBack = {})
            }
        }
        composeRule.onNodeWithTag("noc_screen").assertExists()
        composeRule.onNodeWithTag("noc_mode_live_chip").assertExists()
        composeRule.onNodeWithTag("noc_mode_demo_chip").performClick()
    }

    // --- Controlled Test-Only Binary API & ASN.1 BER Packet Helpers ---

    private fun readWords(inp: InputStream): List<String>? {
        val words = mutableListOf<String>()
        while (true) {
            val len = inp.read()
            if (len < 0) return if (words.isEmpty()) null else words
            val realLen = when {
                (len and 0x80) == 0 -> len
                (len and 0xC0) == 0x80 -> ((len and 0x3F) shl 8) or (inp.read() and 0xFF)
                else -> len
            }
            if (realLen == 0) break
            val buf = ByteArray(realLen)
            var got = 0
            while (got < realLen) {
                val r = inp.read(buf, got, realLen - got)
                if (r < 0) break
                got += r
            }
            words.add(String(buf, Charsets.UTF_8))
        }
        return words
    }

    private fun writeSentence(out: OutputStream, words: List<String>) {
        val bos = ByteArrayOutputStream()
        words.forEach { w ->
            val b = w.toByteArray(Charsets.UTF_8)
            bos.write(b.size)
            bos.write(b)
        }
        bos.write(0)
        out.write(bos.toByteArray())
        out.flush()
    }

    private sealed class BerVal {
        data class Str(val v: String) : BerVal()
        data class IntVal(val v: Int) : BerVal()
        data object ExceptionNoSuchObj : BerVal()
    }

    private fun berTlv(tag: Byte, value: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        bos.write(tag.toInt())
        when {
            value.size < 0x80 -> bos.write(value.size)
            value.size <= 0xFF -> { bos.write(0x81); bos.write(value.size) }
            else -> { bos.write(0x82); bos.write((value.size shr 8) and 0xFF); bos.write(value.size and 0xFF) }
        }
        bos.write(value)
        return bos.toByteArray()
    }

    private fun berInt(value: Int): ByteArray {
        val raw = mutableListOf<Byte>()
        var v = value
        do { raw.add(0, (v and 0xFF).toByte()); v = v shr 8 } while ((v != 0 && value >= 0) || (v != -1 && value < 0))
        if (value >= 0 && (raw.first().toInt() and 0x80) != 0) raw.add(0, 0x00)
        return berTlv(0x02, raw.toByteArray())
    }

    private fun berOid(oid: String): ByteArray {
        val p = oid.split(".").map { it.toLong() }
        val bos = ByteArrayOutputStream()
        bos.write((p[0] * 40 + p[1]).toInt())
        for (i in 2 until p.size) {
            var n = p[i]
            val st = mutableListOf<Int>()
            if (n == 0L) bos.write(0) else {
                while (n > 0) { st.add((n and 0x7F).toInt()); n = n shr 7 }
                for (j in st.size - 1 downTo 0) bos.write(st[j] or if (j > 0) 0x80 else 0)
            }
        }
        return berTlv(0x06, bos.toByteArray())
    }

    private fun encodeVarBinds(varBinds: List<Pair<String, BerVal>>): ByteArray {
        val bos = ByteArrayOutputStream()
        varBinds.forEach { (oid, v) ->
            val vBytes = when (v) {
                is BerVal.Str -> berTlv(0x04, v.v.toByteArray())
                is BerVal.IntVal -> berInt(v.v)
                BerVal.ExceptionNoSuchObj -> berTlv(0x80.toByte(), ByteArray(0))
            }
            bos.write(berTlv(0x30, berOid(oid) + vBytes))
        }
        return berTlv(0x30, bos.toByteArray())
    }

    private fun buildBerV2cResponse(community: String, requestId: Int, varBinds: List<Pair<String, BerVal>>): ByteArray {
        val pdu = berTlv(0xA2.toByte(), berInt(requestId) + berInt(0) + berInt(0) + encodeVarBinds(varBinds))
        return berTlv(0x30, berInt(1) + berTlv(0x04, community.toByteArray()) + pdu)
    }

    private fun buildBerV3DiscoveryReport(engineId: ByteArray, boots: Int, time: Int): ByteArray {
        val global = berTlv(0x30, berInt(5000) + berInt(4096) + berTlv(0x04, byteArrayOf(0x00)) + berInt(3))
        val usm = berTlv(0x04, berTlv(0x30, berTlv(0x04, engineId) + berInt(boots) + berInt(time) + berTlv(0x04, ByteArray(0)) + berTlv(0x04, ByteArray(0)) + berTlv(0x04, ByteArray(0))))
        val scoped = berTlv(0x30, berTlv(0x04, engineId) + berTlv(0x04, ByteArray(0)) + berTlv(0xA8.toByte(), berInt(5000) + berInt(0) + berInt(0) + berTlv(0x30, ByteArray(0))))
        return berTlv(0x30, berInt(3) + global + usm + scoped)
    }

    private fun buildBerV3EncryptedResponse(
        engineId: ByteArray, boots: Int, time: Int, cfg: SnmpV3AuthConfig, oids: List<Pair<String, BerVal>>
    ): ByteArray {
        val salt = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val plainScoped = berTlv(0x30, berTlv(0x04, engineId) + berTlv(0x04, ByteArray(0)) + berTlv(0xA2.toByte(), berInt(5100) + berInt(0) + berInt(0) + encodeVarBinds(oids)))
        val md = MessageDigest.getInstance(if (cfg.useSha256) "SHA-256" else "SHA-1")
        val pass = cfg.privPassword.toByteArray()
        var rem = 1_048_576; var idx = 0; val buf = ByteArray(64)
        while (rem > 0) {
            for (i in buf.indices) { buf[i] = pass[idx++ % pass.size] }
            val tk = minOf(64, rem); md.update(buf, 0, tk); rem -= tk
        }
        val ku = md.digest()
        val md2 = MessageDigest.getInstance(if (cfg.useSha256) "SHA-256" else "SHA-1").apply { update(ku); update(engineId); update(ku) }.digest()
        val iv = ByteBuffer.allocate(16).putInt(boots).putInt(time).put(salt).array()
        val cipher = Cipher.getInstance("AES/CFB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(md2.copyOf(16), "AES"), IvParameterSpec(iv)) }
        val encScoped = berTlv(0x04, cipher.doFinal(plainScoped))
        val global = berTlv(0x30, berInt(5100) + berInt(4096) + berTlv(0x04, byteArrayOf(0x03)) + berInt(3))
        val usm = berTlv(0x04, berTlv(0x30, berTlv(0x04, engineId) + berInt(boots) + berInt(time) + berTlv(0x04, cfg.username.toByteArray()) + berTlv(0x04, ByteArray(12)) + berTlv(0x04, salt)))
        return berTlv(0x30, berInt(3) + global + usm + encScoped)
    }
}
