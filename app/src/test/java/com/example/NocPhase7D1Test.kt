package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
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
import com.example.data.model.NetworkDevice
import com.example.data.model.ServicePackage
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.noc.data.local.NocDatabase
import com.example.noc.model.NocSnapshot
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.engine.LanReachabilityMonitor
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.ui.screens.SubscriberDetailContent
import com.example.ui.screens.SubscriberWorkspaceScreen
import com.example.ui.screens.formatSessionDuration
import com.example.ui.screens.subscriberClipboardText
import com.example.ui.theme.MyServicesProTheme
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Phase 7D.1 verification:
 * 1. Session-duration formatting + clipboard summary helpers.
 * 2. SubscriberDetailContent renders the reference layout in Arabic dark —
 *    toolbar (back/copy/print), green summary, debt card, five quick
 *    actions, expandable connection info, device info, primary renew —
 *    while subscription status, connection status, session status and
 *    device reachability stay independent (SUSPENDED + online + STALE
 *    session + unreachable device rendered simultaneously).
 * 3. SubscriberWorkspaceScreen renders the same sections in English light,
 *    keeps legacy tags, disables Disconnect while offline, and preserves
 *    the advanced topology/incidents sections.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7D1Test {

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
                    .setApplicationId("1:123456789:android:test7d1")
                    .setApiKey("AIzaSyTestKeyForRobolectricPhase7D1")
                    .setProjectId("test-proj-7d1")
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
            latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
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
                userId = "guest_7d1",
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

    private fun syntheticSubscriber(cid: String, status: String, online: Boolean) = Subscriber(
        id = "sub_7d1",
        companyId = cid,
        userId = "guest_7d1",
        fullName = "Synthetic Guest Subscriber",
        username = "synth7d1",
        phone = "07700000001",
        packageId = "pkg_7d1",
        packageName = "Synthetic 20M",
        status = status,
        online = online,
        debtAmount = 15_000.0,
        creditBalance = 2_000.0,
        remainingDays = 12L,
        expiryDateMillis = 1_800_000_000_000L,
        managerName = "Synthetic Manager",
        ipAddress = "100.64.7.7",
        macAddress = "AA:BB:CC:77:88:99",
        deviceModel = "Synthetic CPE X1",
        sector = "Synthetic Sector A",
        downloadGb = 42.5,
        uploadGb = 7.25
    )

    private fun syntheticSession(cid: String, sub: Subscriber, status: PppoeSessionStatus) = PppoeSession(
        sessionId = "ses_7d1",
        acctUniqueId = "u7d1",
        companyId = cid,
        subscriberId = sub.id,
        subscriberName = sub.fullName,
        username = sub.username,
        nasNodeId = "nas_7d1",
        nasIpAddress = "10.9.0.1",
        siteId = "site_7d1",
        sectorId = null,
        framedIpAddress = "100.64.7.7",
        callingStationMac = "AA:BB:CC:77:88:99",
        status = status,
        startedAtMillis = 1_000L,
        lastInterimMillis = 2_000L,
        uptimeSeconds = 90_000L,
        totalDownloadBytes = 45_000_000_000L,
        totalUploadBytes = 8_000_000_000L
    )

    @Test
    fun helpers_formatSessionDurationAndClipboardText() {
        assertEquals("0s", formatSessionDuration(0L))
        assertEquals("45s", formatSessionDuration(45L))
        assertEquals("10m 0s", formatSessionDuration(600L))
        assertEquals("1h 1m", formatSessionDuration(3_661L))
        assertEquals("1d 1h", formatSessionDuration(90_000L))
        assertEquals("0s", formatSessionDuration(-5L))

        val sub = syntheticSubscriber("comp_7d1", SubscriberStatus.ACTIVE.name, online = true)
        val en = subscriberClipboardText(sub, AppLanguage.EN)
        assertTrue(en.contains("synth7d1"))
        assertTrue(en.contains("Synthetic 20M"))
        assertTrue(en.contains("Synthetic Manager"))
        val ar = subscriberClipboardText(sub, AppLanguage.AR)
        assertTrue(ar.contains("الاسم:"))
        assertTrue(ar.contains("synth7d1"))
    }

    @Test
    fun detailSheet_rendersReferenceLayoutWithIndependentStatusesArabicDark() {
        val vm = createGuestViewModel()
        val cid = "comp_7d1_sheet"
        // Independence matrix: subscription SUSPENDED, connection online,
        // session STALE, linked device unreachable.
        val sub = syntheticSubscriber(cid, SubscriberStatus.SUSPENDED.name, online = true)
        val device = NetworkDevice(
            id = "dev_7d1",
            companyId = cid,
            name = "Synthetic CPE X1",
            model = "X1",
            ipAddress = "192.168.8.10",
            online = false,
            signalDbm = -81L,
            subscriberId = sub.id
        )
        val darkRtlPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.AR, themeMode = ThemeMode.DARK)
        val state = vm.uiState.value.copy(
            prefs = darkRtlPrefs,
            activeCompany = Company(id = cid, userId = "guest_7d1", name = "Synthetic Net"),
            subscribers = listOf(sub),
            networkDevices = listOf(device),
            packages = listOf(
                ServicePackage(id = "pkg_7d1", companyId = cid, name = "Synthetic 20M", sellingPrice = 25_000.0)
            ),
            noc = NocSnapshot(sessions = listOf(syntheticSession(cid, sub, PppoeSessionStatus.STALE)))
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
            "subscriber_detail_back_btn",
            "subscriber_detail_copy_btn",
            "subscriber_detail_print_btn",
            "subscriber_summary_card",
            "subscriber_debt_card",
            "subscriber_debt_pay_btn",
            "subscriber_debt_reminder_btn",
            "subscriber_debt_add_btn",
            "subscriber_quick_actions_row",
            "subscriber_quick_extend_btn",
            "subscriber_quick_edit_btn",
            "subscriber_quick_toggle_btn",
            "subscriber_quick_disconnect_btn",
            "subscriber_quick_more_btn",
            "subscriber_connection_info_card",
            "subscriber_device_info_card",
            "subscriber_primary_renew_btn",
            "subscriber_noc_telemetry_card"
        ).forEach { tag -> composeRule.onNodeWithTag(tag).assertExists() }

        // Independent statuses rendered simultaneously.
        composeRule.onNodeWithText(SubscriberStatus.SUSPENDED.name).assertExists()
        composeRule.onNodeWithText("متصل الآن").assertExists()
        composeRule.onNodeWithText("تحديث متأخر").assertExists()
        composeRule.onNodeWithText("غير قابل للوصول").assertExists()

        // Online subscriber => Disconnect is enabled.
        composeRule.onNodeWithTag("subscriber_quick_disconnect_btn").assertIsEnabled()
    }

    @Test
    fun workspace_rendersReferenceLayoutEnglishLightAndPreservesAdvancedSections() {
        val vm = createGuestViewModel()
        val cid = "comp_7d1_ws"
        val sub = syntheticSubscriber(cid, SubscriberStatus.ACTIVE.name, online = false)
        val lightLtrPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = vm.uiState.value.copy(
            prefs = lightLtrPrefs,
            activeCompany = Company(id = cid, userId = "guest_7d1", name = "Synthetic Net"),
            subscribers = listOf(sub),
            packages = listOf(
                ServicePackage(id = "pkg_7d1", companyId = cid, name = "Synthetic 20M", sellingPrice = 25_000.0)
            ),
            noc = NocSnapshot(sessions = listOf(syntheticSession(cid, sub, PppoeSessionStatus.ACTIVE)))
        )

        composeRule.setContent {
            MyServicesProTheme(prefs = lightLtrPrefs) {
                SubscriberWorkspaceScreen(
                    subscriberId = sub.id,
                    state = state,
                    viewModel = vm,
                    onNavigate = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("subscriber_workspace_screen").assertExists()
        composeRule.onNodeWithTag("workspace_copy_btn").assertExists()
        composeRule.onNodeWithTag("workspace_print_btn").assertExists()
        composeRule.onNodeWithTag("workspace_account_card").assertExists()
        // LazyColumn composes on demand: scroll each reference section into view first.
        listOf(
            "workspace_debt_card",
            "workspace_quick_actions_row",
            "workspace_connection_info_card",
            "workspace_device_info_card",
            "workspace_quick_renew_btn"
        ).forEach { tag ->
            composeRule.onNodeWithTag("subscriber_workspace_screen")
                .performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(tag).assertExists()
        }

        // Legacy quick-action tags preserved inside the unified row.
        composeRule.onNodeWithTag("subscriber_workspace_screen")
            .performScrollToNode(hasTestTag("workspace_quick_actions_row"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("workspace_extend_btn").assertExists()
        composeRule.onNodeWithTag("workspace_toggle_status_btn").assertExists()

        // Offline subscriber => Disconnect disabled (session action independent of subscription status).
        composeRule.onNodeWithTag("workspace_disconnect_btn").assertIsNotEnabled()
        composeRule.onNodeWithText(SubscriberStatus.ACTIVE.name).assertExists()

        // Advanced workspace sections preserved below the reference layout.
        composeRule.onNodeWithTag("subscriber_workspace_screen")
            .performScrollToNode(hasTestTag("workspace_network_topology_card"))
        composeRule.onNodeWithTag("workspace_network_topology_card").assertExists()
        composeRule.onNodeWithTag("subscriber_workspace_screen")
            .performScrollToNode(hasTestTag("workspace_incidents_card"))
        composeRule.onNodeWithTag("workspace_incidents_card").assertExists()
    }
}
