package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.example.data.model.ServicePackage
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.LanReachabilityMonitor
import com.example.noc.engine.SubscriberAnalyticsEngine
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.FiberSplitter
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.PonPort
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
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
 * Phase 7D.4 final acceptance (synthetic fixtures only):
 * 1. Sheet + workspace together render all five 7D.3 analytics cards
 *    (incl. optical) over one full fixture (CPE points + session + ONT).
 * 2. Workspace renewal: tapping renew opens confirmation; Cancel leaves
 *    transactions and subscriber state untouched.
 * 3. Engine session preference: ACTIVE session wins over a more recently
 *    interim-updated CLOSED predecessor; a foreign-company binding with a
 *    colliding subscriber id is rejected entirely.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7D4Test {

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
                    .setApplicationId("1:123456789:android:test7d4")
                    .setApiKey("AIzaSyTestKeyForRobolectricPhase7D4")
                    .setProjectId("test-proj-7d4")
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
                userId = "guest_7d4",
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

    private fun syntheticSubscriber(cid: String, online: Boolean = true) = Subscriber(
        id = "sub_7d4",
        companyId = cid,
        userId = "guest_7d4",
        fullName = "Synthetic Guest Subscriber",
        username = "synth7d4",
        phone = "07700000004",
        packageId = "pkg_7d4",
        packageName = "Synthetic 20M",
        status = SubscriberStatus.ACTIVE.name,
        online = online,
        debtAmount = 15_000.0,
        remainingDays = 12L,
        deviceModel = "Synthetic CPE X4",
        downloadGb = 42.5,
        uploadGb = 7.25
    )

    private fun cpeNode(cid: String) = NocNode(
        id = "cpe74", companyId = cid, siteId = "site74", name = "CPE-74",
        role = NocNodeRole.CPE_ONT, vendor = "Synthetic", firmwareVersion = "1.0",
        ipAddress = "10.0.7.4", signalDbm = -59, ccqPercent = 93, latencyMs = 11L,
        telemetrySource = TelemetrySource.SYNTHETIC_DEMO
    )

    private fun point(ts: Long, rx: Double, tx: Double) = TelemetryPoint(
        timestampMillis = ts, nodeId = "cpe74", rxMbps = rx, txMbps = tx,
        latencyMs = 13L, packetLossPct = 0.1, signalDbm = -57, temperatureC = 40.0,
        source = TelemetrySource.SYNTHETIC_DEMO, freshness = DataFreshness.SIMULATED
    )

    private fun session(
        cid: String, sub: Subscriber, id: String,
        status: PppoeSessionStatus, lastInterim: Long, dailyDown: Long
    ) = PppoeSession(
        sessionId = id, acctUniqueId = "u-$id", companyId = cid,
        subscriberId = sub.id, subscriberName = sub.fullName, username = sub.username,
        nasNodeId = "nas74", nasIpAddress = "10.9.0.74", siteId = "site74", sectorId = null,
        framedIpAddress = "100.64.7.4", callingStationMac = "AA:BB:CC:77:88:44",
        status = status, startedAtMillis = t0, lastInterimMillis = lastInterim,
        uptimeSeconds = 86_400L, totalDownloadBytes = 45_000_000_000L,
        totalUploadBytes = 8_000_000_000L, dailyDownloadBytes = dailyDown,
        dailyUploadBytes = 1_000_000_000L, monthlyDownloadBytes = 40_000_000_000L,
        monthlyUploadBytes = 8_000_000_000L
    )

    /** Full fixture: wireless CPE telemetry + session + fiber ONT chain. */
    private fun fullNoc(cid: String, sub: Subscriber): NocSnapshot {
        val binding = NocSubscriberBinding(
            id = "bind74", companyId = cid, subscriberId = sub.id,
            siteId = "site74", nodeId = "cpe74", onuId = "onu74",
            lastMeasuredRxMbps = 12.0, lastMeasuredTxMbps = 5.0,
            lastMeasuredAtMillis = t0 + 900_000L, freshness = DataFreshness.SIMULATED
        )
        val onu = OnuDevice(
            id = "onu74", companyId = cid, oltId = "olt74", ponPortId = "pon74",
            splitterId = "split74", boxId = "box74", boxPortNumber = 3,
            subscriberId = sub.id, serialNumber = "SN74", name = "ONT-74"
        )
        return NocSnapshot(
            nodes = listOf(cpeNode(cid)),
            subscriberBindings = listOf(binding),
            sessions = listOf(session(cid, sub, "ses74", PppoeSessionStatus.ACTIVE, t0 + 1_800_000L, 5_000_000_000L)),
            telemetryHistory = listOf(
                point(t0, 6.0, 3.0),
                point(t0 + 300_000L, 9.0, 4.0),
                point(t0 + 600_000L, 12.0, 5.0),
                point(t0 + 900_000L, 10.0, 4.5)
            ),
            olts = listOf(OltDevice(id = "olt74", companyId = cid, name = "OLT-74", vendor = DeviceVendor.HUAWEI, host = "10.0.0.74")),
            ponPorts = listOf(PonPort(id = "pon74", companyId = cid, oltId = "olt74", slotPortLabel = "1/4")),
            splitters = listOf(FiberSplitter(id = "split74", companyId = cid, oltId = "olt74", ponPortId = "pon74", name = "Splitter-74")),
            distributionBoxes = listOf(DistributionBox(id = "box74", companyId = cid, ponPortId = "pon74", name = "Box-74")),
            onus = listOf(onu),
            opticalReadings = listOf(
                OpticalReadingSample(id = "or1", companyId = cid, oltId = "olt74", ponPortId = "pon74", onuId = "onu74", timestampMillis = t0, rxPowerDbm = -18.5, txPowerDbm = 2.0),
                OpticalReadingSample(id = "or2", companyId = cid, oltId = "olt74", ponPortId = "pon74", onuId = "onu74", timestampMillis = t0 + 300_000L, rxPowerDbm = -19.0, txPowerDbm = 2.1),
                OpticalReadingSample(id = "or3", companyId = cid, oltId = "olt74", ponPortId = "pon74", onuId = "onu74", timestampMillis = t0 + 600_000L, rxPowerDbm = -18.8, txPowerDbm = 2.0)
            )
        )
    }

    @Test
    fun fullStackSheet_rendersAllFiveAnalyticsCardsArabicDark() {
        val vm = createGuestViewModel()
        val cid = "comp_7d4_full"
        val sub = syntheticSubscriber(cid)
        val noc = fullNoc(cid, sub)
        val pkg = ServicePackage(id = "pkg_7d4", companyId = cid, name = "Synthetic 20M", sellingPrice = 25_000.0)

        // --- Sheet (Arabic, dark): all five cards + fiber chain end ---
        val arPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.AR, themeMode = ThemeMode.DARK)
        val sheetState = vm.uiState.value.copy(
            prefs = arPrefs,
            activeCompany = Company(id = cid, userId = "guest_7d4", name = "Synthetic Net"),
            subscribers = listOf(sub), packages = listOf(pkg), noc = noc
        )
        composeRule.setContent {
            MyServicesProTheme(prefs = arPrefs) {
                SubscriberDetailContent(
                    subscriber = sub, state = sheetState, viewModel = vm,
                    onEdit = {}, onClose = {}
                )
            }
        }
        listOf(
            "subscriber_topology_chain_card",
            "subscriber_throughput_card",
            "subscriber_consumption_card",
            "subscriber_wireless_card",
            "subscriber_optical_card",
            "subscriber_optical_chart"
        ).forEach { tag -> composeRule.onNodeWithTag(tag).assertExists() }
        composeRule.onNodeWithText("OLT-74").assertExists()
    }

    @Test
    fun fullStackWorkspace_rendersAllFiveAnalyticsCardsEnglishLight() {
        val vm = createGuestViewModel()
        val cid = "comp_7d4_full"
        val sub = syntheticSubscriber(cid)
        val noc = fullNoc(cid, sub)
        val pkg = ServicePackage(id = "pkg_7d4", companyId = cid, name = "Synthetic 20M", sellingPrice = 25_000.0)

        // --- Workspace (English, light): same five cards, scroll-asserted ---
        val enPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val wsState = vm.uiState.value.copy(
            prefs = enPrefs,
            activeCompany = Company(id = cid, userId = "guest_7d4", name = "Synthetic Net"),
            subscribers = listOf(sub), packages = listOf(pkg), noc = noc
        )
        composeRule.setContent {
            MyServicesProTheme(prefs = enPrefs) {
                SubscriberWorkspaceScreen(
                    subscriberId = sub.id, state = wsState, viewModel = vm,
                    onNavigate = {}, onBack = {}, onEditSubscriber = {}
                )
            }
        }
        listOf(
            "workspace_topology_chain_card",
            "workspace_throughput_card",
            "workspace_consumption_card",
            "workspace_wireless_card",
            "workspace_optical_card"
        ).forEach { tag ->
            composeRule.onNodeWithTag("subscriber_workspace_screen")
                .performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(tag).assertExists()
        }
        composeRule.onNodeWithTag("subscriber_workspace_screen")
            .performScrollToNode(hasTestTag("workspace_topology_chain_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("OLT-74").assertExists()
    }

    @Test
    fun workspaceRenewCancel_leavesTransactionsAndSubscriberUntouched() {
        val vm = createGuestViewModel()
        val cid = "comp_7d4_cancel"
        val sub = syntheticSubscriber(cid, online = false)
        val enPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = vm.uiState.value.copy(
            prefs = enPrefs,
            activeCompany = Company(id = cid, userId = "guest_7d4", name = "Synthetic Net"),
            subscribers = listOf(sub),
            packages = listOf(ServicePackage(id = "pkg_7d4", companyId = cid, name = "Synthetic 20M", sellingPrice = 25_000.0)),
            noc = NocSnapshot(sessions = listOf(session(cid, sub, "ses74c", PppoeSessionStatus.CLOSED, t0, 0L)))
        )
        composeRule.setContent {
            MyServicesProTheme(prefs = enPrefs) {
                SubscriberWorkspaceScreen(
                    subscriberId = sub.id, state = state, viewModel = vm,
                    onNavigate = {}, onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("subscriber_workspace_screen")
            .performScrollToNode(hasTestTag("workspace_quick_renew_btn"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("workspace_quick_renew_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("workspace_renew_confirm_btn").assertExists()

        // Cancel: dialog dismisses, nothing executes.
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("workspace_renew_confirm_btn").assertCountEquals(0)
        assertTrue(vm.guestStore?.state?.value?.transactions?.none { it.subscriberId == sub.id } == true)
        val stored = vm.guestStore?.state?.value?.subscribers?.firstOrNull { it.id == sub.id }
        if (stored != null) {
            assertEquals(sub.debtAmount, stored.debtAmount, 0.001)
            assertEquals(sub.remainingDays, stored.remainingDays)
        }
    }

    @Test
    fun engine_prefersActiveSessionAndRejectsForeignBinding() {
        val cid = "compA_7d4"
        val sub = syntheticSubscriber(cid)
        // CLOSED predecessor has the NEWER interim + huge daily counter;
        // the live ACTIVE session must win the fallback.
        val closedNewer = session(cid, sub, "sesClosed", PppoeSessionStatus.CLOSED, t0 + 7_200_000L, 99_000_000_000L)
        val activeOlder = session(cid, sub, "sesActive", PppoeSessionStatus.ACTIVE, t0 + 3_600_000L, 5_000_000_000L)
        val snapshot = NocSnapshot(
            nodes = listOf(cpeNode(cid)),
            sessions = listOf(closedNewer, activeOlder),
            telemetryHistory = listOf(point(t0, 8.0, 4.0))
        )
        val resolved = SubscriberAnalyticsEngine.resolveSession(snapshot, sub)
        assertEquals("sesActive", resolved?.sessionId)

        val data = SubscriberAnalyticsEngine.resolve(snapshot, sub, nowMillis = t0 + 3_600_000L, timeZone = utc)
        assertEquals(5.0, data.dailyBuckets.single().downloadGb, 0.001)

        // Foreign-company binding (colliding subscriber id) is rejected whole:
        // its nodeId points at our own-company CPE, yet nothing may bind.
        val foreignBinding = NocSubscriberBinding(
            id = "bindForeign", companyId = "compB_7d4", subscriberId = sub.id, nodeId = "cpe74"
        )
        val foreign = SubscriberAnalyticsEngine.resolve(
            snapshot.copy(subscriberBindings = listOf(foreignBinding)),
            sub, nowMillis = t0 + 3_600_000L, timeZone = utc
        )
        assertNull(foreign.cpeNode)
        assertTrue(foreign.scopedPoints.isEmpty())
        // ...and the session is still resolved strictly within our company.
        assertEquals("sesActive", SubscriberAnalyticsEngine.resolveSession(
            snapshot.copy(sessions = listOf(closedNewer, activeOlder, session("compB_7d4", sub, "sesForeign", PppoeSessionStatus.ACTIVE, t0 + 9_999_999L, 1L))),
            sub
        )?.sessionId)
    }
}
