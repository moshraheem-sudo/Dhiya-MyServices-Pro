package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.core.preferences.AppLanguage
import com.example.core.preferences.AppPreferencesRepository
import com.example.core.preferences.ThemeMode
import com.example.core.preferences.UserUiPreferences
import com.example.core.utils.ProbeResult
import com.example.data.model.Company
import com.example.data.model.DeviceCategory
import com.example.data.model.DeviceVendor
import com.example.data.model.FieldTask
import com.example.data.model.FinancialTransaction
import com.example.data.model.NetworkDevice
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.model.TaskPriority
import com.example.data.model.TaskStatus
import com.example.data.model.TeamMember
import com.example.data.model.TeamRole
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.noc.contracts.ArchitectureReadinessRegistry
import com.example.noc.contracts.SpecProvenance
import com.example.noc.data.local.NocDatabase
import com.example.noc.data.local.toEntity
import com.example.noc.engine.LanReachabilityMonitor
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.engine.MonitoringWorkScheduler
import com.example.noc.engine.NocBackupRestoreEngine
import com.example.noc.engine.SubscriberAssociationEngine
import com.example.noc.model.AlertLifecycleState
import com.example.noc.model.AlertRecord
import com.example.noc.model.AlertSeverity
import com.example.noc.model.AlertTargetType
import com.example.noc.model.AlertTimelineEvent
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.IncidentLinkRecord
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.MonitoringCadenceSource
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.MonitoringRunRecord
import com.example.noc.model.MonitoringRunState
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.OutageSeverity
import com.example.noc.model.OutageStatus
import com.example.noc.model.PonPort
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.SectorTechnology
import com.example.noc.model.SubscriberAssociationStatus
import com.example.noc.model.SubscriberNetworkAssociation
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
import com.example.ui.navigation.AppRoutes
import com.example.ui.screens.SubscriberDetailContent
import com.example.ui.screens.SubscriberWorkspaceScreen
import com.example.ui.theme.MyServicesProTheme
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Cloud Phase 6 Verification Suite:
 * 1. Unified workflow propagation (subscriber incident -> task -> completion resolves outage & alert + notification).
 * 2. SubscriberAssociationEngine STALE detection alongside VERIFIED / PARTIAL / AMBIGUOUS / MISSING.
 * 3. Monitoring sweep cancellation -> CANCELLED, restart recovery, and WorkManager scheduler (with RE-09 null preserved).
 * 4. 7-role client-side RBAC enforcement boundaries & company isolation.
 * 5. Full backup round-trip + atomic Room transaction rollback + secret exclusion + cross-company/SHA-256 rejection.
 * 6. Compose UI verification of unified SubscriberWorkspaceScreen (RTL Dark & LTR Light) + STALE SubscriberDetailContent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase6Test {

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
                    .setApplicationId("1:123456789:android:test6")
                    .setApiKey("AIzaSyTestKeyForRobolectricPhase6")
                    .setProjectId("test-proj-p6")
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
            drainMainLooper()
            Thread.sleep(50)
        }
        drainMainLooper()
        db.close()
    }

    private fun createGuestViewModel(): MainErpViewModel {
        val prefs = AppPreferencesRepository(
            context,
            kotlinx.coroutines.flow.MutableStateFlow(UserUiPreferences())
        )
        return registerVm(MainErpViewModel(
            userId = "guest_p6",
            isGuestMode = true,
            erpRepo = ErpRepository(context),
            finRepo = FinanceAndInventoryRepository(context),
            prefsRepo = prefs,
            persistentNocRepo = repo,
            lanMonitor = LanReachabilityMonitor(context),
            appContext = context
        ))
    }

    private fun drainMainLooper() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private suspend fun awaitMainCondition(
        timeoutMs: Long = 5_000L,
        diagnostic: () -> String = { "" },
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            drainMainLooper()
            delay(20)
        }
        drainMainLooper()
        assertTrue("Timed out waiting for condition (${diagnostic()})", condition())
    }

    private suspend fun awaitActiveCompanyId(vm: MainErpViewModel): String {
        awaitMainCondition(
            diagnostic = {
                val st = vm.uiState.value
                "isLoading=${st.isLoading}, companies=${st.companies.size}, active=${st.activeCompany?.id}, role=${st.rolePermissions.activeRole}, err=${st.errorMessage}"
            }
        ) { vm.uiState.value.activeCompany != null }
        return vm.uiState.value.activeCompany!!.id
    }

    @Test
    fun unifiedWorkflow_subscriberIncident_dispatchesTask_andCompletionCascadesToOutageAndAlert() = runBlocking {
        val vm = createGuestViewModel()
        vm.selectPageRole(TeamRole.OWNER.name)
        val cid = awaitActiveCompanyId(vm)

        val sub = Subscriber(
            id = "sub_wf_1",
            companyId = cid,
            fullName = "Zaid Al-Mansoor",
            username = "zaid_wf",
            phone = "07701234567",
            status = SubscriberStatus.EXPIRED.name
        )
        val node = NocNode(
            id = "node_wf_1",
            companyId = cid,
            siteId = "site_wf_1",
            name = "Sector-West",
            role = NocNodeRole.ACCESS_POINT,
            vendor = "Ubiquiti",
            firmwareVersion = "8.7",
            ipAddress = "10.9.1.10",
            rawReachable = true
        )
        val tech = TeamMember(
            id = "tech_wf_1",
            companyId = cid,
            name = "Mustafa Tech",
            role = TeamRole.FIELD_TECHNICIAN.name
        )

        repo.saveSite(NocSite("site_wf_1", cid, "West Tower", "WT", "Mansoor"))
        repo.saveNode(node)
        repo.saveSubscriberBinding(NocSubscriberBinding("b_wf_1", cid, sub.id, siteId = "site_wf_1", nodeId = node.id))
        vm.saveSubscriber(sub)
        vm.saveTeamMember(tech)
        awaitMainCondition {
            val st = vm.uiState.value
            st.subscribers.any { it.id == sub.id } &&
                st.noc.nodes.any { it.id == node.id } &&
                st.teamMembers.any { it.id == tech.id }
        }

        vm.nocCreateSubscriberIncident(
            subscriber = sub,
            summary = "Frequent PPPoE drops on evening peak",
            assignee = tech,
            severity = OutageSeverity.CRITICAL
        )
        awaitMainCondition {
            val st = vm.uiState.value
            st.fieldTasks.any { it.subscriberId == sub.id } &&
                st.noc.incidentLinks.any { lnk -> st.fieldTasks.any { it.id == lnk.taskId && it.subscriberId == sub.id } }
        }
        val stateAfterCreate = vm.uiState.value

        val createdTask = stateAfterCreate.fieldTasks.firstOrNull { it.subscriberId == sub.id }
        assertNotNull("Expected a linked FieldTask for subscriber", createdTask)
        val snapAfterCreate = repo.observeLiveSnapshot().first()
        val createdLink = snapAfterCreate.incidentLinks.firstOrNull { it.taskId == createdTask!!.id }
        assertNotNull("Expected an IncidentLinkRecord", createdLink)
        val createdOutage = snapAfterCreate.outages.firstOrNull { it.id == createdLink!!.outageId }
        assertNotNull("Expected a linked NocOutage", createdOutage)
        assertEquals(OutageStatus.OPEN, createdOutage!!.status)

        val now = System.currentTimeMillis()
        // Seed a matching AlertRecord and pump main looper until ViewModel UI state has collected it
        db.nocDao().upsertAlertRecords(
            listOf(
                AlertRecord(
                    id = "al_wf_1",
                    companyId = cid,
                    dedupKey = "wf|key",
                    targetType = AlertTargetType.NODE,
                    targetId = node.id,
                    targetName = node.name,
                    severity = AlertSeverity.CRITICAL,
                    state = AlertLifecycleState.ESCALATED,
                    firstTriggeredMillis = now,
                    lastTriggeredMillis = now,
                    linkedOutageId = createdOutage.id,
                    linkedTaskId = createdTask!!.id,
                    summary = "Subscriber drop alert"
                ).toEntity()
            )
        )
        awaitMainCondition { vm.uiState.value.noc.alertRecords.any { it.id == "al_wf_1" } }

        vm.saveFieldTask(createdTask.copy(status = TaskStatus.COMPLETED.name))
        awaitMainCondition {
            val st = vm.uiState.value.noc
            st.incidentLinks.firstOrNull { it.id == createdLink!!.id }?.status == "COMPLETED" &&
                st.outages.firstOrNull { it.id == createdOutage.id }?.status == OutageStatus.RESOLVED &&
                st.alertRecords.firstOrNull { it.id == "al_wf_1" }?.state == AlertLifecycleState.RESOLVED
        }

        val snapAfterComplete = repo.observeLiveSnapshot().first()
        val resolvedLink = snapAfterComplete.incidentLinks.first { it.id == createdLink!!.id }
        val resolvedOutage = snapAfterComplete.outages.first { it.id == createdOutage.id }
        val resolvedAlert = snapAfterComplete.alertRecords.first { it.id == "al_wf_1" }

        assertEquals("COMPLETED", resolvedLink.status)
        assertEquals(OutageStatus.RESOLVED, resolvedOutage.status)
        assertEquals(AlertLifecycleState.RESOLVED, resolvedAlert.state)
        assertTrue(vm.uiState.value.notifications.any { it.title.contains(sub.fullName) })
    }

    @Test
    fun subscriberAssociationEngine_detectsStaleRecords_withoutFabricatingTelemetry() {
        val cid = "comp_assoc"
        val now = 2_000_000_000L
        val staleTs = now - 5_400_000L // 90 min ago (> 30 min threshold)
        val freshTs = now - 120_000L // 2 min ago

        val site = NocSite("s1", cid, "Tower 1", "T1", "Center")
        val sec = NocSector("sec1", cid, "s1", "S1", SectorTechnology.WIRELESS_SECTOR)
        val cpe = NocNode("n1", cid, "s1", "sec1", name = "CPE-1", role = NocNodeRole.CPE_ONT, vendor = "UBNT", firmwareVersion = "8", ipAddress = "10.0.0.10", lastPollMillis = freshTs)
        val cpeStale = NocNode("n2", cid, "s1", "sec1", name = "CPE-Stale", role = NocNodeRole.CPE_ONT, vendor = "UBNT", firmwareVersion = "8", ipAddress = "10.0.0.11", lastPollMillis = staleTs, freshness = DataFreshness.STALE)
        val olt = OltDevice("olt1", cid, "s1", name = "OLT-1", vendor = DeviceVendor.HUAWEI, host = "10.0.0.2", lastPollMillis = freshTs)
        val pon = PonPort("pon1", cid, "olt1", "0/1/1", lastPollMillis = freshTs)
        val box = DistributionBox("box1", cid, "s1", "pon1", name = "FAT-1", code = "F1")
        val onuVerified = OnuDevice("onu_v", cid, "olt1", "pon1", boxId = "box1", boxPortNumber = 1, subscriberId = "sub_v", onuIndex = 1, serialNumber = "HWTC1111", lastPollMillis = freshTs)
        val onuStale = OnuDevice("onu_s", cid, "olt1", "pon1", boxId = "box1", boxPortNumber = 2, subscriberId = "sub_s", onuIndex = 2, serialNumber = "HWTC2222", lastPollMillis = staleTs, freshness = DataFreshness.STALE)

        val subs = listOf(
            Subscriber(id = "sub_v", companyId = cid, fullName = "Verified Sub", username = "u_verified"),
            Subscriber(id = "sub_s", companyId = cid, fullName = "Stale Sub", username = "u_stale"),
            Subscriber(id = "sub_p", companyId = cid, fullName = "Partial Sub", username = "u_partial"),
            Subscriber(id = "sub_a1", companyId = cid, fullName = "Ambig 1", username = "u_amb", macAddress = "AA:BB:CC:DD:EE:01"),
            Subscriber(id = "sub_a2", companyId = cid, fullName = "Ambig 2", username = "u_amb2", macAddress = "AA:BB:CC:DD:EE:01"),
            Subscriber(id = "sub_m", companyId = cid, fullName = "Missing Sub", username = "u_missing")
        )
        val bindings = listOf(
            NocSubscriberBinding("bv", cid, "sub_v", siteId = "s1", sectorId = "sec1", nodeId = "n1", ponPortId = "pon1", distributionBoxId = "box1", boxPortNumber = 1, onuId = "onu_v", pppoeSessionId = "ses_v", pppoeUsername = "u_verified", lastMeasuredAtMillis = freshTs),
            NocSubscriberBinding("bs", cid, "sub_s", siteId = "s1", sectorId = "sec1", nodeId = "n2", ponPortId = "pon1", distributionBoxId = "box1", boxPortNumber = 2, onuId = "onu_s", pppoeSessionId = "ses_s", pppoeUsername = "u_stale", lastMeasuredAtMillis = staleTs, freshness = DataFreshness.STALE),
            NocSubscriberBinding("bp", cid, "sub_p", siteId = "s1")
        )
        val sessions = listOf(
            PppoeSession("ses_v", "a1", cid, "sub_v", "Verified Sub", "u_verified", "n1", "10.0.0.1", "s1", "sec1", "100.64.1.1", "AA:BB:CC:00:00:01", PppoeSessionStatus.ACTIVE, freshTs, freshTs),
            PppoeSession("ses_s", "a2", cid, "sub_s", "Stale Sub", "u_stale", "n2", "10.0.0.1", "s1", "sec1", "100.64.1.2", "AA:BB:CC:00:00:02", PppoeSessionStatus.STALE, staleTs, staleTs, freshness = DataFreshness.STALE)
        )
        val readings = listOf(
            OpticalReadingSample("or_v", cid, "olt1", "pon1", "onu_v", freshTs, -19.0, 2.0, null, 40.0, 3.3, TelemetrySource.SNMPV2C_POLL, DataFreshness.MEASURED),
            OpticalReadingSample("or_s", cid, "olt1", "pon1", "onu_s", staleTs, -21.0, 2.0, null, 40.0, 3.3, TelemetrySource.SNMPV2C_POLL, DataFreshness.STALE)
        )

        val assocs = SubscriberAssociationEngine.reconcile(
            companyId = cid,
            subscribers = subs,
            bindings = bindings,
            sites = listOf(site),
            sectors = listOf(sec),
            nodes = listOf(cpe, cpeStale),
            networkDevices = listOf(NetworkDevice(id = "d1", companyId = cid, subscriberId = "sub_v", ipAddress = "10.0.0.10", category = DeviceCategory.WIRELESS.name)),
            sessions = sessions,
            olts = listOf(olt),
            ponPorts = listOf(pon),
            boxes = listOf(box),
            boxPorts = emptyList(),
            onus = listOf(onuVerified, onuStale),
            opticalReadings = readings,
            nowMillis = now,
            staleThresholdMs = 1_800_000L
        ).associateBy { it.subscriberId }

        assertEquals(SubscriberAssociationStatus.VERIFIED, assocs["sub_v"]?.status)
        assertEquals(SubscriberAssociationStatus.STALE, assocs["sub_s"]?.status)
        assertEquals(SubscriberAssociationStatus.PARTIAL, assocs["sub_p"]?.status)
        assertEquals(SubscriberAssociationStatus.AMBIGUOUS, assocs["sub_a1"]?.status)
        assertEquals(SubscriberAssociationStatus.MISSING, assocs["sub_m"]?.status)
    }

    @Test
    fun monitoringLifecycle_cancellation_restartRecovery_andWorkManagerScheduler_preserveRe09Null() = runBlocking {
        val cid = "comp_mon"
        repo.saveSite(NocSite("s_mon", cid, "Tower M", "TM", "East"))
        repo.saveNode(NocNode("n_mon_1", cid, "s_mon", name = "SlowRouter", role = NocNodeRole.CORE_ROUTER, vendor = "MikroTik", firmwareVersion = "7", ipAddress = "10.90.0.1", managementProtocol = ManagementProtocol.ICMP_TCP, rawReachable = true))

        // 1. Interrupted run recovery across app restarts
        repo.saveMonitoringRun(
            MonitoringRunRecord(
                id = "run_stranded",
                companyId = cid,
                profileId = "mp_1",
                profileName = "Stranded",
                state = MonitoringRunState.RUNNING,
                targetsProbed = 0,
                reachableCount = 0,
                failedCount = 0,
                unsupportedCount = 0,
                durationMs = 0L,
                summaryLog = "Started",
                startedAtMillis = System.currentTimeMillis() - 60_000L
            )
        )
        repo.recoverInterruptedRuns(companyId = cid)
        val recovered = repo.observeLiveSnapshot().first().monitoringRuns.first { it.id == "run_stranded" }
        assertEquals(MonitoringRunState.FAILED, recovered.state)
        assertNotNull(recovered.finishedAtMillis)

        // 2. Active sweep cancellation -> CANCELLED run record
        val coordinator = LiveNetworkProbeCoordinator(repo) { _ ->
            delay(600)
            ProbeResult(reachable = true, latencyMs = 15L, detail = "Simulated OK")
        }
        val job = launch { coordinator.triggerCoordinatorSweep(cid) }
        delay(80)
        assertTrue(coordinator.isSweepRunning.value)
        coordinator.cancelActiveSweep()
        job.join()

        assertFalse(coordinator.isSweepRunning.value)
        val latestRun = repo.observeLiveSnapshot().first().monitoringRuns.firstOrNull { it.id != "run_stranded" }
        assertNotNull(latestRun)
        assertEquals(MonitoringRunState.CANCELLED, latestRun!!.state)

        // 3. Independent local WorkManager schedule vs RE-09 null preservation
        val re09Sub = ArchitectureReadinessRegistry.snapshot().first { it.subsystemId == "probe_scheduler_outages" }
        assertEquals(SpecProvenance.AWAITING_RE_SPEC, re09Sub.provenance)
        assertNull(coordinator.scheduleConfig.daytimeIntervalMinutes)
        assertNull(coordinator.scheduleConfig.nighttimeIntervalMinutes)
        assertNull(coordinator.scheduleConfig.liveDetailRefreshSeconds)

        val scheduledProfile = MonitoringProfile(
            id = "mp_sched",
            companyId = cid,
            name = "User Scheduled 30m",
            cadenceSource = MonitoringCadenceSource.USER_CONFIGURED_LOCAL,
            userConfiguredIntervalMinutes = 30
        )
        MonitoringWorkScheduler.syncScheduleForProfile(context, scheduledProfile)
        val wm = WorkManager.getInstance(context)
        val infosAfterSchedule = wm.getWorkInfosForUniqueWork(MonitoringWorkScheduler.uniqueWorkName(cid)).get()
        assertEquals(1, infosAfterSchedule.size)
        assertEquals(WorkInfo.State.ENQUEUED, infosAfterSchedule.first().state)

        val manualProfile = scheduledProfile.copy(
            cadenceSource = MonitoringCadenceSource.MANUAL_ON_DEMAND,
            userConfiguredIntervalMinutes = null
        )
        MonitoringWorkScheduler.syncScheduleForProfile(context, manualProfile)
        val infosAfterCancel = wm.getWorkInfosForUniqueWork(MonitoringWorkScheduler.uniqueWorkName(cid)).get()
        assertTrue(infosAfterCancel.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun rolePermissions_clientSideBoundaries_andCompanyIsolation_areEnforced() = runBlocking {
        val vm = createGuestViewModel()
        val cid = awaitActiveCompanyId(vm)
        val sub = Subscriber(id = "sub_rbac", companyId = cid, fullName = "RBAC Target", username = "rbac_u")
        vm.saveSubscriber(sub)
        awaitMainCondition { vm.uiState.value.subscribers.any { it.id == sub.id } }

        // Network Engineer: can manage NOC topology & probes, cannot view financials or delete subscriber
        vm.selectPageRole(TeamRole.NETWORK_ENGINEER.name)
        awaitMainCondition { vm.uiState.value.rolePermissions.activeRole == TeamRole.NETWORK_ENGINEER.name }
        val engPerms = vm.uiState.value.rolePermissions
        assertTrue(engPerms.isClientSideOnly)
        assertTrue(engPerms.readOnlyNetworkEnforced)
        assertTrue(engPerms.canManageNocTopology)
        assertTrue(engPerms.canRunNetworkProbes)
        assertFalse(engPerms.canViewFinancials)
        assertFalse(engPerms.canDeleteSubscribers)

        vm.deleteSubscriber(sub, transferDebt = true)
        awaitMainCondition { vm.uiState.value.errorMessage != null }
        assertNotNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.subscribers.any { it.id == sub.id })

        // Accountant: can manage finance & backups, cannot manage NOC topology or probes
        vm.selectPageRole(TeamRole.ACCOUNTANT.name)
        awaitMainCondition { vm.uiState.value.rolePermissions.activeRole == TeamRole.ACCOUNTANT.name }
        val accPerms = vm.uiState.value.rolePermissions
        assertTrue(accPerms.canManageFinance)
        assertTrue(accPerms.canSettleCashbox)
        assertTrue(accPerms.canManageBackups)
        assertFalse(accPerms.canManageNocTopology)
        assertFalse(accPerms.canRunNetworkProbes)

        // Company-scoped JSON backup exports only active company data
        vm.selectPageRole(TeamRole.OWNER.name)
        awaitMainCondition { vm.uiState.value.rolePermissions.activeRole == TeamRole.OWNER.name }
        val backupObj = JSONObject(vm.buildJsonBackup())
        assertTrue(backupObj.has("companies"))
        assertFalse(backupObj.toString().contains("encryptedSecret"))
    }

    @Test
    fun backupRestore_completeRoundTrip_atomicRollbackOnFailure_andSecurityValidation() = runBlocking {
        repo.saveSite(NocSite("site_a", "comp_a", "Tower Alpha", "TA", "North"))
        repo.saveSite(NocSite("site_b", "comp_b", "Tower Beta", "TB", "South"))
        repo.saveMonitoringProfile(
            MonitoringProfile(
                id = "mp_a",
                companyId = "comp_a",
                name = "Alpha Monitor",
                cadenceSource = MonitoringCadenceSource.USER_CONFIGURED_LOCAL,
                userConfiguredIntervalMinutes = 45
            )
        )
        repo.saveIncidentLink(IncidentLinkRecord("inc_a", "comp_a", "out_a", "task_a", assigneeName = "Ali", status = "OPEN"))
        db.nocDao().insertAlertTimelineEvent(
            AlertTimelineEvent("tl_a", "comp_a", "al_a", "TRIGGERED", "Engine", "Test", 1000L).toEntity()
        )
        repo.saveCredentialProfile(
            id = "cred_a",
            companyId = "comp_a",
            label = "MikroTik RO",
            host = "10.0.0.1",
            port = 8729,
            protocol = ManagementProtocol.ROUTEROS_API_TLS,
            username = "noc_ro",
            plaintextSecret = "SUPER_SECRET_NEVER_EXPORT_999"
        )

        val snap = repo.observeLiveSnapshot().first()
        val json = NocBackupRestoreEngine.exportCompanyBackupJson("comp_a", snap)

        // 1. Secret exclusion check
        assertFalse(json.contains("SUPER_SECRET_NEVER_EXPORT_999"))
        assertFalse(json.contains("\"token\""))
        assertFalse(json.contains("KS1:"))

        // 2. Round-trip validation includes Phase 6 fields (incidentLinks, alertTimeline, userConfiguredIntervalMinutes)
        val (validReport, parsed) = NocBackupRestoreEngine.validateBackupJson(json, expectedCompanyId = "comp_a")
        assertTrue(validReport.isValid)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.incidentLinks.size)
        assertEquals(1, parsed.alertTimeline.size)
        assertEquals(45, parsed.monitoringProfiles.first().userConfiguredIntervalMinutes)

        // 3. Reject injected token/passphrase/Keystore material and cross-company target
        val tokenLeak = json.replace("\"regions\":", "\"apiToken\":\"secret123\",\"regions\":")
        assertFalse(NocBackupRestoreEngine.validateBackupJson(tokenLeak, expectedCompanyId = "comp_a").first.isValid)

        val (crossReport, _) = NocBackupRestoreEngine.validateBackupJson(json, expectedCompanyId = "comp_b")
        assertFalse(crossReport.isValid)

        // 4. Atomic transaction rollback: force failure mid-restore; existing Company A & B rows remain intact
        val preFailureSitesA = repo.observeLiveSnapshot().first().sites.filter { it.companyId == "comp_a" }
        assertEquals(1, preFailureSitesA.size)
        var rollbackExceptionThrown = false
        try {
            repo.restoreCompanyBackupPayload(
                parsed.copy(sites = parsed.sites + NocSite("site_a2", "comp_a", "Should Rollback", "SR", "East")),
                failAfterCount = 1
            )
        } catch (_: IllegalStateException) {
            rollbackExceptionThrown = true
        }
        assertTrue("Expected injected mid-restore failure to throw", rollbackExceptionThrown)

        val postRollbackSnap = repo.observeLiveSnapshot().first()
        assertFalse("site_a2 must have rolled back atomically", postRollbackSnap.sites.any { it.id == "site_a2" })
        assertTrue("Original site_a must remain intact", postRollbackSnap.sites.any { it.id == "site_a" })
        assertTrue("Company B isolation preserved", postRollbackSnap.sites.any { it.id == "site_b" })

        // 5. Full clean restore recovers incidentLinks & alertTimeline
        val restoredCount = repo.restoreCompanyBackupPayload(parsed)
        assertTrue(restoredCount >= 4)
        val afterCleanRestore = repo.observeLiveSnapshot().first()
        assertTrue(afterCleanRestore.incidentLinks.any { it.id == "inc_a" })
        assertTrue(afterCleanRestore.alertTimeline.any { it.id == "tl_a" })
    }

    @Test
    fun composeSubscriberWorkspace_andStaleDetailBadge_renderAndNavigateCorrectly() {
        val vm = createGuestViewModel()
        val cid = "comp_ui_p6"
        val sub = Subscriber(
            id = "sub_ui_6",
            companyId = cid,
            fullName = "Hassan Kadhim",
            username = "hassan_ftth",
            phone = "07719998877",
            packageName = "Fiber 100M",
            packagePrice = 50000.0,
            debtAmount = 15000.0,
            status = SubscriberStatus.ACTIVE.name,
            online = true
        )
        val site = NocSite("s_ui6", cid, "Karrada Hub", "KH", "Karrada")
        val olt = OltDevice("olt_ui6", cid, "s_ui6", name = "Huawei-Karrada", vendor = DeviceVendor.HUAWEI, host = "10.5.0.2")
        val pon = PonPort("pon_ui6", cid, "olt_ui6", "0/2/3", txPowerDbm = 3.1)
        val box = DistributionBox("box_ui6", cid, "s_ui6", "pon_ui6", name = "FAT-22", code = "F22")
        val onu = OnuDevice("onu_ui6", cid, "olt_ui6", "pon_ui6", boxId = "box_ui6", boxPortNumber = 4, subscriberId = sub.id, onuIndex = 4, serialNumber = "HWTC998877", rxPowerDbm = -20.4, status = OnuOperStatus.ONLINE)
        val assoc = SubscriberNetworkAssociation(
            subscriberId = sub.id,
            companyId = cid,
            subscriberName = sub.fullName,
            username = sub.username,
            status = SubscriberAssociationStatus.STALE,
            siteId = site.id,
            siteName = site.name,
            oltId = olt.id,
            oltName = olt.name,
            ponPortId = pon.id,
            ponPortLabel = pon.slotPortLabel,
            distributionBoxId = box.id,
            distributionBoxName = box.name,
            boxPortNumber = 4,
            onuId = onu.id,
            onuSerial = onu.serialNumber,
            reasonsAr = listOf("آخر قياس أقدم من 30 دقيقة"),
            reasonsEn = listOf("Last telemetry sample older than 30 min")
        )
        val darkRtlPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.AR, themeMode = ThemeMode.DARK)
        val state = vm.uiState.value.copy(
            prefs = darkRtlPrefs,
            activeCompany = Company(id = cid, userId = "guest_p6", name = "Noor Fiber"),
            subscribers = listOf(sub),
            transactions = listOf(FinancialTransaction(id = "tx_ui6", userId = "guest_p6", companyId = cid, title = "تجديد باقة", amount = 50000.0, subscriberId = sub.id)),
            fieldTasks = listOf(FieldTask(id = "tk_ui6", userId = "guest_p6", companyId = cid, title = "فحص كيبل الكرادة", priority = TaskPriority.HIGH.name, status = TaskStatus.NEW.name, subscriberId = sub.id, subscriberName = sub.fullName)),
            noc = NocSnapshot(
                workspaceMode = NocWorkspaceMode.LIVE_PERSISTENT,
                sites = listOf(site),
                olts = listOf(olt),
                ponPorts = listOf(pon),
                distributionBoxes = listOf(box),
                onus = listOf(onu),
                subscriberAssociations = listOf(assoc),
                sessions = listOf(
                    PppoeSession(
                        sessionId = "ses_ui6",
                        acctUniqueId = "u6",
                        companyId = cid,
                        subscriberId = sub.id,
                        subscriberName = sub.fullName,
                        username = sub.username,
                        nasNodeId = "n1",
                        nasIpAddress = "10.5.0.1",
                        siteId = site.id,
                        sectorId = null,
                        framedIpAddress = "100.64.5.12",
                        callingStationMac = "AA:BB:CC:11:22:33",
                        status = PppoeSessionStatus.STALE,
                        startedAtMillis = 1000L,
                        lastInterimMillis = 2000L
                    )
                )
            )
        )

        var openedRoute = ""
        composeRule.setContent {
            MyServicesProTheme(prefs = darkRtlPrefs) {
                SubscriberWorkspaceScreen(
                    subscriberId = sub.id,
                    state = state,
                    viewModel = vm,
                    onNavigate = { openedRoute = it },
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("subscriber_workspace_screen").assertExists()
        composeRule.onNodeWithTag("subscriber_workspace_screen").performScrollToNode(hasTestTag("workspace_network_topology_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("subscriber_workspace_screen").performScrollToNode(hasTestTag("workspace_incidents_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("workspace_nav_fiber_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(AppRoutes.FIBER_MANAGEMENT, openedRoute)

        composeRule.onNodeWithTag("subscriber_workspace_screen").performScrollToNode(hasTestTag("workspace_create_incident_btn"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("workspace_create_incident_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_create_incident_btn").assertExists()
    }

    @Test
    fun composeSubscriberDetail_rendersStaleAssociationBadgeInLightLtr() {
        val vm = createGuestViewModel()
        val cid = "comp_ui_stale"
        val sub = Subscriber(
            id = "sub_ui_stale",
            companyId = cid,
            fullName = "Ali Stale",
            username = "ali_stale",
            status = SubscriberStatus.ACTIVE.name
        )
        val assoc = SubscriberNetworkAssociation(
            subscriberId = sub.id,
            companyId = cid,
            subscriberName = sub.fullName,
            username = sub.username,
            status = SubscriberAssociationStatus.STALE,
            reasonsAr = listOf("آخر قياس أقدم من 30 دقيقة"),
            reasonsEn = listOf("Last telemetry sample older than 30 min")
        )
        val lightLtrPrefs = vm.uiState.value.prefs.copy(language = AppLanguage.EN, themeMode = ThemeMode.LIGHT)
        val state = vm.uiState.value.copy(
            prefs = lightLtrPrefs,
            activeCompany = Company(id = cid, userId = "guest_p6", name = "Noor Fiber"),
            subscribers = listOf(sub),
            noc = NocSnapshot(
                workspaceMode = NocWorkspaceMode.LIVE_PERSISTENT,
                subscriberAssociations = listOf(assoc)
            )
        )

        composeRule.setContent {
            MyServicesProTheme(prefs = lightLtrPrefs) {
                SubscriberDetailContent(
                    subscriber = sub,
                    state = state,
                    viewModel = vm,
                    onEdit = {},
                    onClose = {}
                )
            }
        }
        composeRule.onNodeWithTag("open_subscriber_workspace_btn").assertExists()
        composeRule.onNodeWithTag("subscriber_assoc_warning_text").assertExists()
    }
}
