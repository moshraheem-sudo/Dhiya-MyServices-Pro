package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.core.preferences.AppLanguage
import com.example.core.preferences.AppPreferencesRepository
import com.example.core.preferences.ThemeMode
import com.example.core.preferences.UserUiPreferences
import com.example.data.model.Company
import com.example.data.model.DeviceVendor
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.SubscriberAnalyticsEngine
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.FiberSplitter
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.PonPort
import com.example.noc.model.PppoeSession
import com.example.noc.model.SectorTechnology
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.engine.LanReachabilityMonitor
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.ui.screens.SubscriberDetailContent
import com.example.ui.screens.SubscriberWorkspaceScreen
import com.example.ui.theme.MyServicesProTheme
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Phase 7D.3 verification (synthetic fixtures only):
 * 1. Engine scoping: only the subscriber's own company CPE-node points are
 *    used — tower/AP nodes and other-company nodes are rejected; duplicate
 *    timestamps dedupe (last wins).
 * 2. Freshness derivation: SIMULATED / MEASURED / STALE.
 * 3. Consumption integration over elapsed intervals (trapezoid, 1h gap cap)
 *    and the honest session-counter fallback (no weekly fabrication).
 * 4. Optical scoping to the subscriber's own ONT + both topology chains
 *    (wireless CPE→sector→tower→router and fiber ONT→box→splitter→PON→OLT),
 *    with cross-company references resolving to unknown segments.
 * 5. Sheet (AR dark) renders analytics cards with the Simulated pill;
 *    workspace (EN light) shows explicit unavailable states and rejects
 *    cross-company telemetry.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7D3Test {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: NocDatabase
    private lateinit var repo: PersistentNocRepository
    private val vmStore = androidx.lifecycle.ViewModelStore()
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private val t0: Long = Calendar.getInstance(utc).apply {
        set(2026, 0, 5, 0, 0, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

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
                    .setApplicationId("1:123456789:android:test7d3")
                    .setApiKey("AIzaSyTestKeyForRobolectricPhase7D3")
                    .setProjectId("test-proj-7d3")
                    .build()
            )
        }
        val wmConfig = Configuration.Builder().setMinimumLoggingLevel(android.util.Log.DEBUG).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, wmConfig)

        db = Room.inMemoryDatabaseBuilder(context, NocDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = PersistentNocRepository(db.nocDao(), db)
    }

    @After
    fun tearDown() {
        vmStore.clear()
        runCatching {
            val latch = java.util.concurrent.CountDownLatch(1)
            db.queryExecutor.execute { latch.countDown() }
            latch.await(2, TimeUnit.SECONDS)
        }
        repeat(5) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    private fun createGuestViewModel(): MainErpViewModel {
        val prefs = AppPreferencesRepository(context, MutableStateFlow(UserUiPreferences()))
        return registerVm(
            MainErpViewModel(
                userId = "guest_7d3",
                isGuestMode = true,
                erpRepo = ErpRepository(context),
                finRepo = FinanceAndInventoryRepository(context),
                prefsRepo = prefs,
                persistentNocRepo = repo,
                lanMonitor = LanReachabilityMonitor(context),
                appContext = context
            )
        )
    }

    private fun syntheticSubscriber(cid: String) = Subscriber(
        id = "sub_7d3",
        companyId = cid,
        userId = "guest_7d3",
        fullName = "Synthetic Guest Subscriber",
        username = "synth7d3",
        phone = "07700000003",
        packageId = "pkg_7d3",
        packageName = "Synthetic 20M",
        status = SubscriberStatus.ACTIVE.name,
        online = true,
        deviceModel = "Synthetic CPE X3",
        downloadGb = 42.5,
        uploadGb = 7.25
    )

    private fun node(
        id: String,
        cid: String,
        role: NocNodeRole,
        parentId: String? = null,
        siteId: String = "siteA",
        sectorId: String? = null
    ) = NocNode(
        id = id,
        companyId = cid,
        siteId = siteId,
        sectorId = sectorId,
        parentNodeId = parentId,
        name = "Node-$id",
        role = role,
        vendor = "Synthetic",
        firmwareVersion = "1.0",
        ipAddress = "10.0.0.1",
        signalDbm = -60,
        ccqPercent = 91,
        latencyMs = 12L,
        telemetrySource = TelemetrySource.SYNTHETIC_DEMO
    )

    private fun point(
        ts: Long,
        nodeId: String,
        rx: Double = 8.0,
        tx: Double = 4.0,
        source: TelemetrySource = TelemetrySource.SYNTHETIC_DEMO,
        freshness: DataFreshness = DataFreshness.SIMULATED
    ) = TelemetryPoint(
        timestampMillis = ts,
        nodeId = nodeId,
        rxMbps = rx,
        txMbps = tx,
        latencyMs = 14L,
        packetLossPct = 0.2,
        signalDbm = -58,
        temperatureC = 41.0,
        source = source,
        freshness = freshness
    )

    private fun session(cid: String, sub: Subscriber) = PppoeSession(
        sessionId = "ses_7d3",
        acctUniqueId = "u7d3",
        companyId = cid,
        subscriberId = sub.id,
        subscriberName = sub.fullName,
        username = sub.username,
        nasNodeId = "nas_7d3",
        nasIpAddress = "10.9.0.1",
        siteId = "siteA",
        sectorId = null,
        framedIpAddress = "100.64.7.7",
        callingStationMac = "AA:BB:CC:77:88:99",
        startedAtMillis = t0,
        lastInterimMillis = t0 + 3_600_000L,
        uptimeSeconds = 86_400L,
        totalDownloadBytes = 45_000_000_000L,
        totalUploadBytes = 8_000_000_000L,
        dailyDownloadBytes = 5_000_000_000L,
        dailyUploadBytes = 1_000_000_000L,
        monthlyDownloadBytes = 40_000_000_000L,
        monthlyUploadBytes = 8_000_000_000L
    )

    @Test
    fun engine_scopesPointsToOwnCompanyCpeNodeAndDedupes() {
        val cid = "compA_7d3"
        val sub = syntheticSubscriber(cid)
        val cpeA = node("cpeA", cid, NocNodeRole.CPE_ONT)
        val towerA = node("towerA", cid, NocNodeRole.TOWER_ROUTER)
        val cpeB = node("cpeB", "compB_7d3", NocNodeRole.CPE_ONT)
        val binding = NocSubscriberBinding(
            id = "bind1", companyId = cid, subscriberId = sub.id, nodeId = "cpeA"
        )
        val snapshot = NocSnapshot(
            nodes = listOf(cpeA, towerA, cpeB),
            subscriberBindings = listOf(binding),
            telemetryHistory = listOf(
                point(t0, "cpeA", rx = 5.0),
                point(t0 + 300_000L, "cpeA", rx = 6.0),
                point(t0 + 300_000L, "cpeA", rx = 7.0), // duplicate timestamp — last wins
                point(t0 + 600_000L, "cpeA", rx = 9.0),
                point(t0, "towerA", rx = 900.0),        // tower total must never substitute
                point(t0, "cpeB", rx = 500.0)           // other company must never leak
            )
        )

        val data = SubscriberAnalyticsEngine.resolve(snapshot, sub, nowMillis = t0 + 600_000L, timeZone = utc)
        assertEquals("cpeA", data.cpeNode?.id)
        assertEquals(3, data.scopedPoints.size)
        assertTrue(data.scopedPoints.all { it.nodeId == "cpeA" })
        assertEquals(7.0, data.scopedPoints[1].rxMbps, 0.001)

        // Cross-company binding target: the other company's CPE node is rejected.
        val foreignBinding = binding.copy(nodeId = "cpeB")
        val foreign = SubscriberAnalyticsEngine.resolve(
            snapshot.copy(subscriberBindings = listOf(foreignBinding)),
            sub, nowMillis = t0 + 600_000L, timeZone = utc
        )
        assertNull(foreign.cpeNode)
        assertTrue(foreign.scopedPoints.isEmpty())
    }

    @Test
    fun engine_derivesFreshnessStates() {
        val cid = "compA_7d3"
        val sub = syntheticSubscriber(cid)
        val cpeA = node("cpeA", cid, NocNodeRole.CPE_ONT)
        val binding = NocSubscriberBinding(id = "bind1", companyId = cid, subscriberId = sub.id, nodeId = "cpeA")
        val now = t0 + 3_600_000L

        val simulated = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(
                nodes = listOf(cpeA), subscriberBindings = listOf(binding),
                telemetryHistory = listOf(point(t0, "cpeA"), point(t0 + 300_000L, "cpeA"))
            ),
            sub, nowMillis = now, timeZone = utc
        )
        assertEquals(DataFreshness.SIMULATED, simulated.throughputFreshness)

        val measured = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(
                nodes = listOf(cpeA), subscriberBindings = listOf(binding),
                telemetryHistory = listOf(
                    point(now - 60_000L, "cpeA", source = TelemetrySource.RADIUS_ACCT, freshness = DataFreshness.MEASURED),
                    point(now, "cpeA", source = TelemetrySource.RADIUS_ACCT, freshness = DataFreshness.MEASURED)
                )
            ),
            sub, nowMillis = now, timeZone = utc
        )
        assertEquals(DataFreshness.MEASURED, measured.throughputFreshness)

        val stale = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(
                nodes = listOf(cpeA), subscriberBindings = listOf(binding),
                telemetryHistory = listOf(
                    point(now - 7_500_000L, "cpeA", source = TelemetrySource.RADIUS_ACCT, freshness = DataFreshness.MEASURED),
                    point(now - 7_200_000L, "cpeA", source = TelemetrySource.RADIUS_ACCT, freshness = DataFreshness.MEASURED)
                )
            ),
            sub, nowMillis = now, timeZone = utc
        )
        assertEquals(DataFreshness.STALE, stale.throughputFreshness)
    }

    @Test
    fun engine_integratesConsumptionWithGapCapAndSessionFallback() {
        val cid = "compA_7d3"
        val sub = syntheticSubscriber(cid)
        val cpeA = node("cpeA", cid, NocNodeRole.CPE_ONT)
        val binding = NocSubscriberBinding(id = "bind1", companyId = cid, subscriberId = sub.id, nodeId = "cpeA")

        // 8 Mbps down / 4 Mbps up for exactly one hour → 3.6 GB / 1.8 GB.
        val integrated = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(
                nodes = listOf(cpeA), subscriberBindings = listOf(binding),
                telemetryHistory = listOf(
                    point(t0, "cpeA", rx = 8.0, tx = 4.0),
                    point(t0 + 3_600_000L, "cpeA", rx = 8.0, tx = 4.0)
                )
            ),
            sub, nowMillis = t0 + 3_600_000L, timeZone = utc
        )
        assertTrue(integrated.consumptionFromSamples)
        assertEquals(1, integrated.dailyBuckets.size)
        assertEquals(3.6, integrated.dailyBuckets.single().downloadGb, 0.001)
        assertEquals(1.8, integrated.dailyBuckets.single().uploadGb, 0.001)
        assertEquals(3.6, integrated.monthlyBuckets.single().downloadGb, 0.001)

        // A two-hour gap is missing data — nothing is invented across it.
        val gapped = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(
                nodes = listOf(cpeA), subscriberBindings = listOf(binding),
                telemetryHistory = listOf(
                    point(t0, "cpeA", rx = 8.0, tx = 4.0),
                    point(t0 + 7_200_000L, "cpeA", rx = 8.0, tx = 4.0)
                )
            ),
            sub, nowMillis = t0 + 7_200_000L, timeZone = utc
        )
        assertTrue(gapped.consumptionFromSamples)
        assertTrue(gapped.dailyBuckets.isEmpty())

        // No samples → the session's own current-period counters, weekly stays empty.
        val fallback = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(sessions = listOf(session(cid, sub))),
            sub, nowMillis = t0, timeZone = utc
        )
        assertTrue(!fallback.consumptionFromSamples)
        assertEquals(5.0, fallback.dailyBuckets.single().downloadGb, 0.001)
        assertEquals(1.0, fallback.dailyBuckets.single().uploadGb, 0.001)
        assertEquals(40.0, fallback.monthlyBuckets.single().downloadGb, 0.001)
        assertTrue(fallback.weeklyBuckets.isEmpty())
    }

    @Test
    fun engine_scopesOpticalAndBuildsBothTopologyChains() {
        val cid = "compA_7d3"
        val sub = syntheticSubscriber(cid)
        val siteA = NocSite(id = "siteA", companyId = cid, name = "Tower Alpha", code = "TA", area = "North")
        val siteB = NocSite(id = "siteB", companyId = "compB_7d3", name = "Tower Beta", code = "TB", area = "South")
        val sectorA = NocSector(id = "secA", companyId = cid, siteId = "siteA", name = "Sector Alpha", technology = SectorTechnology.WIRELESS_SECTOR)
        val routerA = node("routerA", cid, NocNodeRole.CORE_ROUTER)
        val apA = node("apA", cid, NocNodeRole.ACCESS_POINT, parentId = "routerA")
        val cpeA = node("cpeA", cid, NocNodeRole.CPE_ONT, parentId = "apA", sectorId = "secA")
        val binding = NocSubscriberBinding(
            id = "bind1", companyId = cid, subscriberId = sub.id,
            siteId = "siteA", sectorId = "secA", nodeId = "cpeA"
        )
        val wireless = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(
                sites = listOf(siteA, siteB), sectors = listOf(sectorA),
                nodes = listOf(routerA, apA, cpeA), subscriberBindings = listOf(binding)
            ),
            sub, nowMillis = t0, timeZone = utc
        )
        assertEquals(
            listOf(sub.fullName, "Node-cpeA", "Sector Alpha", "Tower Alpha", "Node-routerA"),
            wireless.topologySegments.map { it.name }
        )

        // Cross-company tower reference resolves to an unknown segment.
        val foreignSite = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(
                sites = listOf(siteA, siteB), sectors = listOf(sectorA),
                nodes = listOf(routerA, apA, cpeA),
                subscriberBindings = listOf(binding.copy(siteId = "siteB"))
            ),
            sub, nowMillis = t0, timeZone = utc
        )
        assertNull(foreignSite.topologySegments.first { it.kind == SubscriberAnalyticsEngine.TopologySegmentKind.TOWER }.name)

        // Fiber chain + own-ONT optical scoping.
        val oltA = OltDevice(
            id = "oltA", companyId = cid, name = "OLT-A", vendor = DeviceVendor.HUAWEI, host = "10.0.0.2"
        )
        val ponA = PonPort(id = "ponA", companyId = cid, oltId = "oltA", slotPortLabel = "1/1")
        val splitterA = FiberSplitter(id = "splitA", companyId = cid, oltId = "oltA", ponPortId = "ponA", name = "Splitter-A")
        val boxA = DistributionBox(id = "boxA", companyId = cid, ponPortId = "ponA", name = "Box-A")
        val onuA = OnuDevice(
            id = "onuA", companyId = cid, oltId = "oltA", ponPortId = "ponA",
            splitterId = "splitA", boxId = "boxA", boxPortNumber = 7,
            subscriberId = sub.id, serialNumber = "SN-A", name = "ONT-A"
        )
        val fiber = SubscriberAnalyticsEngine.resolve(
            NocSnapshot(
                sites = listOf(siteA), sectors = listOf(sectorA),
                nodes = listOf(routerA, apA, cpeA),
                subscriberBindings = listOf(binding.copy(onuId = "onuA")),
                olts = listOf(oltA), ponPorts = listOf(ponA),
                splitters = listOf(splitterA), distributionBoxes = listOf(boxA),
                onus = listOf(onuA),
                opticalReadings = listOf(
                    OpticalReadingSample(id = "r1", companyId = cid, oltId = "oltA", ponPortId = "ponA", onuId = "onuA", timestampMillis = t0, rxPowerDbm = -18.0),
                    OpticalReadingSample(id = "r2", companyId = cid, oltId = "oltA", ponPortId = "ponA", onuId = "onuA", timestampMillis = t0 + 300_000L, rxPowerDbm = -20.0),
                    OpticalReadingSample(id = "r3", companyId = cid, oltId = "oltA", ponPortId = "ponA", onuId = "onuA", timestampMillis = t0 + 300_000L, rxPowerDbm = -21.0),
                    OpticalReadingSample(id = "r4", companyId = "compB_7d3", oltId = "oltA", ponPortId = "ponA", onuId = "onuA", timestampMillis = t0 + 600_000L, rxPowerDbm = -30.0)
                )
            ),
            sub, nowMillis = t0 + 600_000L, timeZone = utc
        )
        assertEquals("onuA", fiber.linkedOnu?.id)
        assertEquals(2, fiber.opticalReadings.size)
        assertEquals(-21.0, fiber.opticalReadings.last().rxPowerDbm, 0.001)
        assertEquals(
            listOf(
                SubscriberAnalyticsEngine.TopologySegmentKind.SUBSCRIBER,
                SubscriberAnalyticsEngine.TopologySegmentKind.ONT,
                SubscriberAnalyticsEngine.TopologySegmentKind.DISTRIBUTION_BOX,
                SubscriberAnalyticsEngine.TopologySegmentKind.SPLITTER,
                SubscriberAnalyticsEngine.TopologySegmentKind.PON_PORT,
                SubscriberAnalyticsEngine.TopologySegmentKind.OLT
            ),
            fiber.topologySegments.map { it.kind }
        )
        assertEquals("Box-A · 7", fiber.topologySegments[2].name)
        assertEquals("1/1", fiber.topologySegments[4].name)
        assertEquals("OLT-A", fiber.topologySegments[5].name)
    }

    @Test
    fun detailSheet_rendersAnalyticsCardsArabicDark() {
        val vm = createGuestViewModel()
        val cid = "comp_7d3_sheet"
        val sub = syntheticSubscriber(cid)
        val cpe = node("cpeSheet", cid, NocNodeRole.CPE_ONT)
        val binding = NocSubscriberBinding(id = "bindSheet", companyId = cid, subscriberId = sub.id, nodeId = "cpeSheet")
        val darkRtlPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.AR, themeMode = ThemeMode.DARK)
        val state = vm.uiState.value.copy(
            prefs = darkRtlPrefs,
            activeCompany = Company(id = cid, userId = "guest_7d3", name = "Synthetic Net"),
            subscribers = listOf(sub),
            noc = NocSnapshot(
                nodes = listOf(cpe),
                subscriberBindings = listOf(binding),
                sessions = listOf(session(cid, sub)),
                telemetryHistory = listOf(
                    point(t0, "cpeSheet", rx = 6.0, tx = 3.0),
                    point(t0 + 300_000L, "cpeSheet", rx = 8.0, tx = 4.0),
                    point(t0 + 600_000L, "cpeSheet", rx = 7.0, tx = 2.0)
                )
            )
        )

        composeRule.setContent {
            MyServicesProTheme(prefs = darkRtlPrefs) {
                SubscriberDetailContent(
                    subscriber = sub,
                    state = state,
                    viewModel = vm,
                    onEdit = {},
                    onClose = {}
                )
            }
        }

        listOf(
            "subscriber_topology_chain_card",
            "subscriber_throughput_card",
            "subscriber_throughput_chart",
            "subscriber_consumption_card",
            "subscriber_consumption_period_day",
            "subscriber_consumption_period_week",
            "subscriber_consumption_period_month",
            "subscriber_wireless_card",
            "subscriber_wireless_chart"
        ).forEach { tag -> composeRule.onNodeWithTag(tag).assertExists() }
        // Synthetic demo fixtures are explicitly labeled simulated (one pill per analytics card).
        composeRule.onAllNodesWithText("محاكاة تجريبية").assertCountEquals(3)
    }

    @Test
    fun workspace_showsUnavailableStatesAndRejectsForeignTelemetryEnglishLight() {
        val vm = createGuestViewModel()
        val cid = "comp_7d3_ws"
        val sub = syntheticSubscriber(cid)
        // Binding points at another company's CPE node that has points —
        // they must be rejected, leaving honest unavailable states.
        val foreignCpe = node("cpeForeign", "compB_7d3", NocNodeRole.CPE_ONT)
        val binding = NocSubscriberBinding(id = "bindWs", companyId = cid, subscriberId = sub.id, nodeId = "cpeForeign")
        val lightPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = vm.uiState.value.copy(
            prefs = lightPrefs,
            activeCompany = Company(id = cid, userId = "guest_7d3", name = "Synthetic Net"),
            subscribers = listOf(sub),
            noc = NocSnapshot(
                nodes = listOf(foreignCpe),
                subscriberBindings = listOf(binding),
                telemetryHistory = listOf(
                    point(t0, "cpeForeign", rx = 50.0),
                    point(t0 + 300_000L, "cpeForeign", rx = 55.0),
                    point(t0 + 600_000L, "cpeForeign", rx = 52.0)
                )
            )
        )

        composeRule.setContent {
            MyServicesProTheme(prefs = lightPrefs) {
                SubscriberWorkspaceScreen(
                    subscriberId = sub.id,
                    state = state,
                    viewModel = vm,
                    onNavigate = {},
                    onBack = {},
                    onEditSubscriber = {}
                )
            }
        }

        listOf(
            "workspace_topology_chain_card",
            "workspace_throughput_card",
            "workspace_consumption_card",
            "workspace_wireless_card"
        ).forEach { tag ->
            composeRule.onNodeWithTag("subscriber_workspace_screen").performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(tag).assertExists()
        }
        // LazyColumn disposes off-screen items: re-scroll to each card before text assertions.
        composeRule.onNodeWithTag("subscriber_workspace_screen").performScrollToNode(hasTestTag("workspace_throughput_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No throughput measurements recorded for this subscriber").assertExists()
        composeRule.onAllNodesWithText("Unknown").assertCountEquals(2)
        composeRule.onNodeWithTag("subscriber_workspace_screen").performScrollToNode(hasTestTag("workspace_wireless_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No linked CPE found").assertExists()
    }
}
