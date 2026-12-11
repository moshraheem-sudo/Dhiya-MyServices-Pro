package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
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
import com.example.data.model.ServicePackage
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.LanReachabilityMonitor
import com.example.noc.model.NocSnapshot
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.repository.PersistentNocRepository
import com.example.ui.screens.AddEditSubscriberDialog
import com.example.ui.screens.SubscriberWorkspaceScreen
import com.example.ui.theme.MyServicesProTheme
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Phase 7D.2 verification:
 * 1. Workspace Edit invokes onEditSubscriber with the selected id (direct
 *    prefilled-editor entry point); Disconnect is labeled local-only with
 *    an explicit honesty caption; the connection card shows session freshness.
 * 2. The reorganized editor renders all sections prefilled (AR dark),
 *    Save persists profile edits while preserving debt and companyId
 *    (financial separation + company isolation), Cancel leaves data untouched.
 * 3. Pricing changes in edit mode require explicit confirmation; without
 *    the pricing permission the fields render read-only.
 * 4. Workspace renewal executes only after explicit confirmation
 *    (no financial transaction before confirm; one after).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7D2Test {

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
                    .setApplicationId("1:123456789:android:test7d2")
                    .setApiKey("AIzaSyTestKeyForRobolectricPhase7D2")
                    .setProjectId("test-proj-7d2")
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
                userId = "guest_7d2",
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
        id = "sub_7d2",
        companyId = cid,
        userId = "guest_7d2",
        fullName = "Synthetic Guest Subscriber",
        username = "synth7d2",
        phone = "07700000002",
        packageId = "pkg_7d2",
        packageName = "Synthetic 20M",
        packagePrice = 25_000.0,
        status = SubscriberStatus.ACTIVE.name,
        online = online,
        debtAmount = 15_000.0,
        creditBalance = 2_000.0,
        remainingDays = 12L,
        expiryDateMillis = 1_800_000_000_000L,
        managerName = "Synthetic Manager",
        area = "Synthetic Area",
        deviceModel = "Synthetic CPE X1",
        notes = "Synthetic note for 7D2",
        latitude = 33.3152,
        longitude = 44.3661
    )

    private fun syntheticSession(cid: String, sub: Subscriber) = PppoeSession(
        sessionId = "ses_7d2",
        acctUniqueId = "u7d2",
        companyId = cid,
        subscriberId = sub.id,
        subscriberName = sub.fullName,
        username = sub.username,
        nasNodeId = "nas_7d2",
        nasIpAddress = "10.9.0.1",
        siteId = "site_7d2",
        sectorId = null,
        framedIpAddress = "100.64.7.7",
        callingStationMac = "AA:BB:CC:77:88:99",
        status = PppoeSessionStatus.ACTIVE,
        startedAtMillis = 1_000L,
        lastInterimMillis = 1_700_000_000_000L,
        uptimeSeconds = 7_200L
    )

    private fun baseState(vm: MainErpViewModel, sub: Subscriber, prefs: UserUiPreferences): MainErpUiState =
        vm.uiState.value.copy(
            prefs = prefs,
            activeCompany = Company(id = sub.companyId, userId = "guest_7d2", name = "Synthetic Net"),
            subscribers = listOf(sub),
            packages = listOf(
                ServicePackage(id = "pkg_7d2", companyId = sub.companyId, name = "Synthetic 20M", sellingPrice = 25_000.0)
            ),
            noc = NocSnapshot(sessions = listOf(syntheticSession(sub.companyId, sub)))
        )

    @Test
    fun workspaceEdit_invokesDirectEditorAndDisconnectIsLabeledLocal() {
        val vm = createGuestViewModel()
        val sub = syntheticSubscriber("comp_7d2_ws", online = true)
        val prefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = baseState(vm, sub, prefs)
        var editedId: String? = null

        composeRule.setContent {
            MyServicesProTheme(prefs = prefs) {
                SubscriberWorkspaceScreen(
                    subscriberId = sub.id,
                    state = state,
                    viewModel = vm,
                    onNavigate = {},
                    onBack = {},
                    onEditSubscriber = { editedId = it }
                )
            }
        }

        composeRule.onNodeWithTag("subscriber_workspace_screen")
            .performScrollToNode(hasTestTag("workspace_quick_actions_row"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Disconnect (local)").assertExists()
        composeRule.onNodeWithText(
            "Disconnect changes the local flag only; it does not terminate the provider session."
        ).assertExists()

        composeRule.onNodeWithTag("workspace_quick_edit_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(sub.id, editedId)

        // Session freshness row inside the expandable connection card.
        composeRule.onNodeWithTag("subscriber_workspace_screen")
            .performScrollToNode(hasTestTag("workspace_connection_info_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Last Session Update").assertExists()
    }

    @Test
    fun editor_sectionsPrefilledAndSavePreservesDebtAndCompany() {
        val vm = createGuestViewModel()
        val sub = syntheticSubscriber("comp_7d2_owner")
        val prefs = vm.uiState.value.prefs.copy(language = AppLanguage.AR, themeMode = ThemeMode.DARK)
        // Active company differs from the subscriber's company on purpose:
        // saving must preserve the subscriber's own companyId (isolation).
        val state = baseState(vm, sub, prefs).copy(
            activeCompany = Company(id = "comp_7d2_other", userId = "guest_7d2", name = "Other Net")
        )
        var dismissed = false

        composeRule.setContent {
            MyServicesProTheme(prefs = prefs) {
                AddEditSubscriberDialog(
                    initial = sub,
                    state = state,
                    viewModel = vm,
                    onDismiss = { dismissed = true }
                )
            }
        }

        listOf(
            "subscriber_editor_personal_section",
            "subscriber_editor_account_section",
            "subscriber_editor_pricing_section",
            "subscriber_editor_associations_section",
            "subscriber_editor_location_section",
            "subscriber_editor_notes_section"
        ).forEach { tag -> composeRule.onNodeWithTag(tag).assertExists() }

        // Prefilled values.
        composeRule.onNodeWithText("Synthetic Guest Subscriber").assertExists()
        composeRule.onNodeWithText("synth7d2").assertExists()
        composeRule.onNodeWithText("Synthetic note for 7D2").assertExists()

        // Profile edit -> Save (no pricing change => no confirmation step).
        composeRule.onNodeWithText("Synthetic Guest Subscriber").performTextReplacement("Renamed Guest 7D2")
        composeRule.onNodeWithText("حفظ").performClick()
        composeRule.waitForIdle()

        // The guest store is the persistence layer behind the VM; under
        // Robolectric the test prefs flow never emits, so uiState's combine
        // does not fire — assert on the store snapshot the VM writes to.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            vm.guestStore?.state?.value?.subscribers?.any { it.id == sub.id && it.fullName == "Renamed Guest 7D2" } == true
        }
        val saved = vm.guestStore!!.state.value.subscribers.first { it.id == sub.id }
        assertEquals(15_000.0, saved.debtAmount, 0.0)
        assertEquals("comp_7d2_owner", saved.companyId)
        assertTrue(dismissed)
    }

    @Test
    fun editor_pricingChangeRequiresConfirmation() {
        val vm = createGuestViewModel()
        val sub = syntheticSubscriber("comp_7d2_price")
        val prefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = baseState(vm, sub, prefs)
        var dismissed = false

        composeRule.setContent {
            MyServicesProTheme(prefs = prefs) {
                AddEditSubscriberDialog(
                    initial = sub,
                    state = state,
                    viewModel = vm,
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeRule.onNodeWithTag("subscriber_editor_fixed_price_field").performTextInput("30000")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitForIdle()

        // Confirmation gate: nothing saved yet.
        composeRule.onNodeWithTag("subscriber_editor_pricing_confirm_btn").assertExists()
        assertFalse(vm.guestStore?.state?.value?.subscribers?.any { it.id == sub.id && it.fixedPrice == 30_000.0 } == true)

        composeRule.onNodeWithTag("subscriber_editor_pricing_confirm_btn").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            vm.guestStore?.state?.value?.subscribers?.any { it.id == sub.id && it.fixedPrice == 30_000.0 } == true
        }
        assertTrue(dismissed)
    }

    @Test
    fun editor_withoutPricingPermission_rendersPricingReadOnly() {
        val vm = createGuestViewModel()
        val sub = syntheticSubscriber("comp_7d2_noperm")
        val prefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = baseState(vm, sub, prefs).copy(
            rolePermissions = vm.uiState.value.rolePermissions.copy(
                canAddSubscribers = false,
                canRenewSubscribers = false
            )
        )

        composeRule.setContent {
            MyServicesProTheme(prefs = prefs) {
                AddEditSubscriberDialog(
                    initial = sub,
                    state = state,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("subscriber_editor_fixed_price_field").assertDoesNotExist()
        composeRule.onNodeWithText("Fixed Price").assertExists()
        composeRule.onNodeWithText(
            "Pricing changes require the add/renew permission."
        ).assertExists()
    }

    @Test
    fun editor_cancelLeavesRecordUntouched() {
        val vm = createGuestViewModel()
        val sub = syntheticSubscriber("comp_7d2_cancel")
        val prefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = baseState(vm, sub, prefs)
        var dismissed = false

        composeRule.setContent {
            MyServicesProTheme(prefs = prefs) {
                AddEditSubscriberDialog(
                    initial = sub,
                    state = state,
                    viewModel = vm,
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeRule.onNodeWithText("Synthetic Guest Subscriber").performTextReplacement("Should Not Persist")
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertFalse(vm.guestStore?.state?.value?.subscribers?.any { it.fullName == "Should Not Persist" } == true)
    }

    @Test
    fun workspaceRenew_executesOnlyAfterConfirmation() {
        val vm = createGuestViewModel()
        val sub = syntheticSubscriber("comp_7d2_renew", online = false)
        val prefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = baseState(vm, sub, prefs)

        composeRule.setContent {
            MyServicesProTheme(prefs = prefs) {
                SubscriberWorkspaceScreen(
                    subscriberId = sub.id,
                    state = state,
                    viewModel = vm,
                    onNavigate = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("subscriber_workspace_screen")
            .performScrollToNode(hasTestTag("workspace_quick_renew_btn"))
        composeRule.waitForIdle()
        assertFalse(vm.guestStore?.state?.value?.transactions?.any { it.subscriberId == sub.id } == true)

        composeRule.onNodeWithTag("workspace_quick_renew_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("workspace_renew_confirm_btn").assertExists()
        // Still nothing executed before confirmation.
        assertFalse(vm.guestStore?.state?.value?.transactions?.any { it.subscriberId == sub.id } == true)

        composeRule.onNodeWithTag("workspace_renew_confirm_btn").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            vm.guestStore?.state?.value?.transactions?.any { it.subscriberId == sub.id } == true
        }
    }

}
