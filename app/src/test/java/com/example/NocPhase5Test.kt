package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.preferences.AppPreferencesRepository
import com.example.core.utils.ProbeResult
import com.example.data.model.Company
import com.example.data.model.DeviceVendor
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.noc.contracts.SpecProvenance
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.AlertAndMaintenanceEngine
import com.example.noc.engine.LanReachabilityMonitor
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.engine.NetworkIntelligenceEngine
import com.example.noc.engine.NocBackupRestoreEngine
import com.example.noc.model.AlertLifecycleState
import com.example.noc.model.AlertSeverity
import com.example.noc.model.AlertTargetType
import com.example.noc.model.BoxPortStatus
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceInspectionRecord
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxPort
import com.example.noc.model.FiberSplitter
import com.example.noc.model.HealthGrade
import com.example.noc.model.InspectionResult
import com.example.noc.model.MaintenanceWindow
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.MonitoringCadenceSource
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.MonitoringRunState
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocPop
import com.example.noc.model.NocRegion
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.PonPort
import com.example.noc.model.PonTechnology
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.PreventiveMaintenanceSchedule
import com.example.noc.model.SectorTechnology
import com.example.noc.model.SubscriberAssociationStatus
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
import com.example.ui.screens.NocIntelligenceScreen
import com.example.ui.screens.NocInteractiveTopologyGraph
import com.example.ui.screens.TeamAndFieldScreen
import com.example.ui.theme.MyServicesProTheme
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cloud Phase 5 Verification Suite:
 * 1. Room v2 -> v3 MIGRATION_2_3 preserving Phase 1-4 data + company isolation across 7 Phase 5 tables.
 * 2. Profiled monitoring coordinator (timeout, retry backoff, bounded concurrency, protocol toggles, RE-09 null cadence).
 * 3. Evidence-based NetworkIntelligenceEngine health/capacity scoring & 8-dimension analytics without signal fabrication.
 * 4. Alert lifecycle: duplicate suppression, maintenance-window suppression, ack, escalate, recovery & timeline.
 * 5. Company-scoped JSON backup & safe restore: secret/Keystore exclusion + SHA-256 tamper & injection rejection.
 * 6. Compose UI coverage for NocIntelligenceScreen, interactive NocInteractiveTopologyGraph & TeamAndFieldScreen Preventive tab.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase5Test {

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
                    .setApplicationId("1:123456789:android:test5")
                    .setApiKey("AIzaSyTestKeyForRobolectricPhase5")
                    .setProjectId("test-proj-p5")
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
    fun migration2To3_preservesPhase1To4Data_createsPhase5Tables_andIsolatesByCompany() = runBlocking {
        val dbName = "migration_v2_v3_test.db"
        context.deleteDatabase(dbName)

        // Create authentic Room v2 SQLite database via SupportSQLiteOpenHelper
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(v2Db: SupportSQLiteDatabase) {
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_regions` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `notes` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_regions_companyId` ON `noc_regions` (`companyId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_pops` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `regionId` TEXT, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `address` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pops_companyId` ON `noc_pops` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pops_regionId` ON `noc_pops` (`regionId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_sites` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `regionId` TEXT, `popId` TEXT, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `area` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `gridPowerOn` INTEGER NOT NULL, `upsSupported` INTEGER NOT NULL, `upsBatteryPct` INTEGER NOT NULL, `upsVoltageV` REAL NOT NULL, `upsLoadWatts` INTEGER NOT NULL, `upsRuntimeMin` INTEGER NOT NULL, `tunnelId` TEXT, `agentStatus` TEXT NOT NULL, `lastHeartbeatMillis` INTEGER NOT NULL, `telemetrySource` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sites_companyId` ON `noc_sites` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sites_regionId` ON `noc_sites` (`regionId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sites_popId` ON `noc_sites` (`popId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_directional_links` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `fromSiteId` TEXT NOT NULL, `toSiteId` TEXT NOT NULL, `fromNodeId` TEXT, `toNodeId` TEXT, `label` TEXT NOT NULL, `linkType` TEXT NOT NULL, `azimuthDeg` INTEGER NOT NULL, `distanceMeters` INTEGER NOT NULL, `capacityMbps` INTEGER NOT NULL, `measuredRxMbps` REAL NOT NULL, `measuredTxMbps` REAL NOT NULL, `latencyMs` INTEGER NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_directional_links_companyId` ON `noc_directional_links` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_directional_links_fromSiteId` ON `noc_directional_links` (`fromSiteId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_directional_links_toSiteId` ON `noc_directional_links` (`toSiteId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_sectors` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `name` TEXT NOT NULL, `technology` TEXT NOT NULL, `azimuthDeg` INTEGER NOT NULL, `frequencyMhz` INTEGER NOT NULL, `channelWidthMhz` INTEGER NOT NULL, `uplinkNodeId` TEXT, `capacitySubscribers` INTEGER NOT NULL, `telemetrySource` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sectors_companyId` ON `noc_sectors` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sectors_siteId` ON `noc_sectors` (`siteId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_nodes` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `sectorId` TEXT, `parentNodeId` TEXT, `linkedNetworkDeviceId` TEXT, `name` TEXT NOT NULL, `role` TEXT NOT NULL, `vendor` TEXT NOT NULL, `firmwareVersion` TEXT NOT NULL, `ipAddress` TEXT NOT NULL, `macAddress` TEXT NOT NULL, `managementProtocol` TEXT NOT NULL, `readOnlyEnforced` INTEGER NOT NULL, `reachableViaTunnelOnly` INTEGER NOT NULL, `rawReachable` INTEGER NOT NULL, `state` TEXT NOT NULL, `telemetrySource` TEXT NOT NULL, `telemetryQuality` TEXT NOT NULL, `freshness` TEXT NOT NULL, `cpuPct` INTEGER NOT NULL, `memoryPct` INTEGER NOT NULL, `temperatureC` REAL NOT NULL, `uptimeSeconds` INTEGER NOT NULL, `latencyMs` INTEGER NOT NULL, `packetLossPct` REAL NOT NULL, `rxMbps` REAL NOT NULL, `txMbps` REAL NOT NULL, `signalDbm` INTEGER NOT NULL, `ccqPercent` INTEGER NOT NULL, `opticalRxDbm` REAL NOT NULL, `snmpProfileSummary` TEXT NOT NULL, `lastPollMillis` INTEGER NOT NULL, `staleAfterMillis` INTEGER NOT NULL, `consecutiveFailures` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_nodes_companyId` ON `noc_nodes` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_nodes_siteId` ON `noc_nodes` (`siteId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_nodes_parentNodeId` ON `noc_nodes` (`parentNodeId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_subscriber_bindings` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `subscriberId` TEXT NOT NULL, `siteId` TEXT, `sectorId` TEXT, `nodeId` TEXT, `networkDeviceId` TEXT, `ontSerialOrMac` TEXT NOT NULL, `lastMeasuredRxMbps` REAL NOT NULL, `lastMeasuredTxMbps` REAL NOT NULL, `lastMeasuredAtMillis` INTEGER NOT NULL, `freshness` TEXT NOT NULL, `ponPortId` TEXT, `distributionBoxId` TEXT, `boxPortNumber` INTEGER, `onuId` TEXT, `pppoeSessionId` TEXT, `pppoeUsername` TEXT, `associationStatus` TEXT, `ambiguityReasonsJoined` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_subscriber_bindings_companyId` ON `noc_subscriber_bindings` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_subscriber_bindings_subscriberId` ON `noc_subscriber_bindings` (`subscriberId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_subscriber_bindings_sectorId` ON `noc_subscriber_bindings` (`sectorId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_subscriber_bindings_nodeId` ON `noc_subscriber_bindings` (`nodeId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_pppoe_sessions` (`sessionId` TEXT NOT NULL, `acctUniqueId` TEXT NOT NULL, `companyId` TEXT NOT NULL, `subscriberId` TEXT NOT NULL, `subscriberName` TEXT NOT NULL, `username` TEXT NOT NULL, `nasNodeId` TEXT NOT NULL, `nasIpAddress` TEXT NOT NULL, `siteId` TEXT NOT NULL, `sectorId` TEXT, `framedIpAddress` TEXT NOT NULL, `callingStationMac` TEXT NOT NULL, `status` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `lastInterimMillis` INTEGER NOT NULL, `lastInterimSeq` INTEGER NOT NULL, `uptimeSeconds` INTEGER NOT NULL, `rawInOctets` INTEGER NOT NULL, `rawOutOctets` INTEGER NOT NULL, `totalDownloadBytes` INTEGER NOT NULL, `totalUploadBytes` INTEGER NOT NULL, `dailyDownloadBytes` INTEGER NOT NULL, `dailyUploadBytes` INTEGER NOT NULL, `monthlyDownloadBytes` INTEGER NOT NULL, `monthlyUploadBytes` INTEGER NOT NULL, `counterResetCount` INTEGER NOT NULL, `duplicatePacketsIgnored` INTEGER NOT NULL, `lastQuality` TEXT NOT NULL, `subscriptionExpired` INTEGER NOT NULL, `telemetrySource` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`sessionId`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pppoe_sessions_companyId` ON `noc_pppoe_sessions` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pppoe_sessions_subscriberId` ON `noc_pppoe_sessions` (`subscriberId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pppoe_sessions_nasNodeId` ON `noc_pppoe_sessions` (`nasNodeId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_telemetry_history` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `nodeId` TEXT NOT NULL, `timestampMillis` INTEGER NOT NULL, `rxMbps` REAL NOT NULL, `txMbps` REAL NOT NULL, `latencyMs` INTEGER NOT NULL, `packetLossPct` REAL NOT NULL, `signalDbm` INTEGER NOT NULL, `temperatureC` REAL NOT NULL, `quality` TEXT NOT NULL, `source` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_telemetry_history_companyId` ON `noc_telemetry_history` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_telemetry_history_nodeId` ON `noc_telemetry_history` (`nodeId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_telemetry_history_timestampMillis` ON `noc_telemetry_history` (`timestampMillis`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_outages` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `siteName` TEXT NOT NULL, `sectorId` TEXT, `rootNodeId` TEXT NOT NULL, `rootNodeName` TEXT NOT NULL, `title` TEXT NOT NULL, `severity` TEXT NOT NULL, `status` TEXT NOT NULL, `probableCause` TEXT NOT NULL, `confidencePct` INTEGER NOT NULL, `affectedNodeIdsJoined` TEXT NOT NULL, `affectedSectorIdsJoined` TEXT NOT NULL, `affectedSubscribersCount` INTEGER NOT NULL, `startedAtMillis` INTEGER NOT NULL, `resolvedAtMillis` INTEGER, `acknowledgedBy` TEXT, `linkedTaskId` TEXT, `isSynthetic` INTEGER NOT NULL, `targetType` TEXT, `targetId` TEXT, `confidenceLevel` TEXT, `measurementSufficiencyNote` TEXT, `notificationIdsJoined` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_outages_companyId` ON `noc_outages` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_outages_rootNodeId` ON `noc_outages` (`rootNodeId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_tunnels` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `siteName` TEXT NOT NULL, `tunnelType` TEXT NOT NULL, `endpointLabel` TEXT NOT NULL, `wgPeerPublicKeyShort` TEXT NOT NULL, `tunnelCidr` TEXT NOT NULL, `allowedSubnetsJoined` TEXT NOT NULL, `status` TEXT NOT NULL, `agentVersion` TEXT NOT NULL, `pollIntervalSec` INTEGER NOT NULL, `lastHeartbeatMillis` INTEGER NOT NULL, `readOnlyEnforced` INTEGER NOT NULL, `publicExposureBlocked` INTEGER NOT NULL, `notes` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tunnels_companyId` ON `noc_tunnels` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tunnels_siteId` ON `noc_tunnels` (`siteId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_device_credentials` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `label` TEXT NOT NULL, `host` TEXT NOT NULL, `port` INTEGER NOT NULL, `protocol` TEXT NOT NULL, `username` TEXT NOT NULL, `encryptedSecret` TEXT NOT NULL, `snmpPrivProtocol` TEXT NOT NULL, `readOnlyEnforced` INTEGER NOT NULL, `lastUsedMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_device_credentials_companyId` ON `noc_device_credentials` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_device_credentials_host` ON `noc_device_credentials` (`host`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_olts` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT, `nodeId` TEXT, `networkDeviceId` TEXT, `name` TEXT NOT NULL, `vendor` TEXT NOT NULL, `model` TEXT NOT NULL, `firmwareVersion` TEXT NOT NULL, `host` TEXT NOT NULL, `port` INTEGER NOT NULL, `protocol` TEXT NOT NULL, `credentialProfileId` TEXT, `ponSlotCount` INTEGER NOT NULL, `portsPerSlot` INTEGER NOT NULL, `temperatureC` REAL NOT NULL, `uptimeSeconds` INTEGER NOT NULL, `isOltSupported` INTEGER NOT NULL, `isPartialSupport` INTEGER NOT NULL, `supportsSnmpV2c` INTEGER NOT NULL, `supportsSnmpV3` INTEGER NOT NULL, `supportsPonMatrix` INTEGER NOT NULL, `supportsOpticalDom` INTEGER NOT NULL, `supportsOltRx` INTEGER NOT NULL, `supportsUnconfiguredOntDiscovery` INTEGER NOT NULL, `supportsOntDistance` INTEGER NOT NULL, `supportsLastDownCause` INTEGER NOT NULL, `driverSummary` TEXT NOT NULL, `unsupportedReasonsJoined` TEXT NOT NULL, `status` TEXT NOT NULL, `freshness` TEXT NOT NULL, `lastPollMillis` INTEGER NOT NULL, `notes` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_olts_companyId` ON `noc_olts` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_olts_siteId` ON `noc_olts` (`siteId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_olts_nodeId` ON `noc_olts` (`nodeId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_pon_ports` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `oltId` TEXT NOT NULL, `slotPortLabel` TEXT NOT NULL, `frame` INTEGER NOT NULL, `slot` INTEGER NOT NULL, `port` INTEGER NOT NULL, `technology` TEXT NOT NULL, `adminUp` INTEGER NOT NULL, `operUp` INTEGER NOT NULL, `txPowerDbm` REAL NOT NULL, `temperatureC` REAL NOT NULL, `voltageV` REAL NOT NULL, `biasMa` REAL NOT NULL, `maxOnus` INTEGER NOT NULL, `onlineOnus` INTEGER NOT NULL, `totalOnus` INTEGER NOT NULL, `freshness` TEXT NOT NULL, `lastPollMillis` INTEGER NOT NULL, `notes` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pon_ports_companyId` ON `noc_pon_ports` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pon_ports_oltId` ON `noc_pon_ports` (`oltId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_fiber_splitters` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT, `oltId` TEXT NOT NULL, `ponPortId` TEXT NOT NULL, `parentSplitterId` TEXT, `name` TEXT NOT NULL, `splitRatio` TEXT NOT NULL, `level` INTEGER NOT NULL, `insertionLossDb` REAL NOT NULL, `area` TEXT, `freshness` TEXT NOT NULL, `notes` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_fiber_splitters_companyId` ON `noc_fiber_splitters` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_fiber_splitters_oltId` ON `noc_fiber_splitters` (`oltId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_fiber_splitters_ponPortId` ON `noc_fiber_splitters` (`ponPortId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_distribution_boxes` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT, `ponPortId` TEXT NOT NULL, `splitterId` TEXT, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `area` TEXT NOT NULL, `latitude` REAL, `longitude` REAL, `capacityPorts` INTEGER NOT NULL, `operStatus` TEXT NOT NULL, `freshness` TEXT NOT NULL, `notes` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_distribution_boxes_companyId` ON `noc_distribution_boxes` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_distribution_boxes_ponPortId` ON `noc_distribution_boxes` (`ponPortId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_distribution_boxes_splitterId` ON `noc_distribution_boxes` (`splitterId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_box_ports` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `boxId` TEXT NOT NULL, `portNumber` INTEGER NOT NULL, `status` TEXT NOT NULL, `onuId` TEXT, `subscriberId` TEXT, `attenuationDb` REAL NOT NULL, `notes` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_box_ports_companyId` ON `noc_box_ports` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_box_ports_boxId` ON `noc_box_ports` (`boxId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_box_ports_onuId` ON `noc_box_ports` (`onuId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_box_ports_subscriberId` ON `noc_box_ports` (`subscriberId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_onus` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `oltId` TEXT NOT NULL, `ponPortId` TEXT NOT NULL, `splitterId` TEXT, `boxId` TEXT, `boxPortNumber` INTEGER, `subscriberId` TEXT, `onuIndex` INTEGER NOT NULL, `serialNumber` TEXT NOT NULL, `macAddress` TEXT, `vendor` TEXT NOT NULL, `model` TEXT NOT NULL, `name` TEXT NOT NULL, `status` TEXT NOT NULL, `rxPowerDbm` REAL NOT NULL, `txPowerDbm` REAL NOT NULL, `oltRxDbm` REAL, `temperatureC` REAL NOT NULL, `voltageV` REAL NOT NULL, `distanceMeters` INTEGER NOT NULL, `lastDownReason` TEXT, `freshness` TEXT NOT NULL, `lastPollMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_companyId` ON `noc_onus` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_oltId` ON `noc_onus` (`oltId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_ponPortId` ON `noc_onus` (`ponPortId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_boxId` ON `noc_onus` (`boxId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_subscriberId` ON `noc_onus` (`subscriberId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_optical_readings` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `oltId` TEXT NOT NULL, `ponPortId` TEXT NOT NULL, `onuId` TEXT NOT NULL, `timestampMillis` INTEGER NOT NULL, `rxPowerDbm` REAL NOT NULL, `txPowerDbm` REAL NOT NULL, `oltRxDbm` REAL, `temperatureC` REAL NOT NULL, `voltageV` REAL NOT NULL, `source` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_optical_readings_companyId` ON `noc_optical_readings` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_optical_readings_onuId` ON `noc_optical_readings` (`onuId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_optical_readings_timestampMillis` ON `noc_optical_readings` (`timestampMillis`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_tower_levels` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `levelNumber` INTEGER NOT NULL, `label` TEXT NOT NULL, `heightMeters` REAL NOT NULL, `notes` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_levels_companyId` ON `noc_tower_levels` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_levels_siteId` ON `noc_tower_levels` (`siteId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_tower_placements` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `levelId` TEXT NOT NULL, `nodeId` TEXT, `sectorId` TEXT, `oltId` TEXT, `deviceName` TEXT NOT NULL, `role` TEXT NOT NULL, `azimuthDeg` INTEGER NOT NULL, `elevationDeg` INTEGER NOT NULL, `wirelessRole` TEXT NOT NULL, `peerNodeId` TEXT, `peerPlacementId` TEXT, `linkMedium` TEXT NOT NULL, `frequencyMhz` INTEGER NOT NULL, `channelWidthMhz` INTEGER NOT NULL, `heightMeters` REAL NOT NULL, `notes` TEXT, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_placements_companyId` ON `noc_tower_placements` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_placements_siteId` ON `noc_tower_placements` (`siteId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_placements_levelId` ON `noc_tower_placements` (`levelId`)")
                    v2Db.execSQL("CREATE TABLE IF NOT EXISTS `noc_incident_links` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `outageId` TEXT NOT NULL, `taskId` TEXT NOT NULL, `assigneeId` TEXT, `assigneeName` TEXT, `notificationId` TEXT, `createdAtMillis` INTEGER NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_incident_links_companyId` ON `noc_incident_links` (`companyId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_incident_links_outageId` ON `noc_incident_links` (`outageId`)")
                    v2Db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_incident_links_taskId` ON `noc_incident_links` (`taskId`)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val v2Helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        v2Helper.writableDatabase.use { v2Db ->
            v2Db.execSQL("INSERT INTO `noc_regions` VALUES ('reg_v2', 'comp_alpha', 'Baghdad Central', 'BGW', 'Pre-Phase 5 region')")
            v2Db.execSQL("INSERT INTO `noc_sites` VALUES ('site_v2', 'comp_alpha', 'reg_v2', NULL, 'Karrada Tower', 'KT-2', 'Karrada', 33.3, 44.4, 1, 1, 90, 220.0, 180, 90, NULL, 'CONNECTED', 1700000000000, 'LAN_ICMP_TCP', 'MEASURED')")
            v2Db.execSQL("INSERT INTO `noc_olts` VALUES ('olt_v2', 'comp_alpha', 'site_v2', NULL, NULL, 'OLT-Karrada', 'HUAWEI', 'MA5608T', 'V800', '10.10.1.2', 161, 'SNMPV2C', NULL, 2, 8, 41.0, 9000, 1, 0, 1, 1, 1, 1, 1, 1, 1, 1, 'Huawei SNMP', '', 'ONLINE', 'MEASURED', 1700000000000, NULL)")
        }
        v2Helper.close()

        val migratedDb = Room.databaseBuilder(context, NocDatabase::class.java, dbName)
            .addMigrations(NocDatabase.MIGRATION_1_2, NocDatabase.MIGRATION_2_3, NocDatabase.MIGRATION_3_4, NocDatabase.MIGRATION_4_5)
            .allowMainThreadQueries()
            .build()

        try {
            val migratedRepo = PersistentNocRepository(migratedDb.nocDao())
            val snapBefore = migratedRepo.observeLiveSnapshot().first()
            assertEquals(1, snapBefore.regions.size)
            assertEquals("Baghdad Central", snapBefore.regions.first().name)
            assertEquals(1, snapBefore.sites.size)
            assertEquals(1, snapBefore.olts.size)

            // Write Phase 5 rows across comp_alpha and comp_beta to verify tenant isolation
            migratedRepo.saveMonitoringProfile(MonitoringProfile("mp_a", "comp_alpha", "Alpha Fast", timeoutMs = 1500))
            migratedRepo.saveMonitoringProfile(MonitoringProfile("mp_b", "comp_beta", "Beta Slow", timeoutMs = 4000))
            migratedRepo.saveMaintenanceWindow(MaintenanceWindow("mw_a", "comp_alpha", "Alpha Splice", startsAtMillis = 100L, endsAtMillis = 999L))
            migratedRepo.savePreventiveSchedule(PreventiveMaintenanceSchedule("pm_a", "comp_alpha", AlertTargetType.SITE, "site_v2", "Karrada Tower", "Check UPS", cadenceDays = 14, nextDueMillis = 2000L))
            migratedRepo.recordDeviceInspection(DeviceInspectionRecord("ins_b", "comp_beta", AlertTargetType.OLT, "olt_b", "OLT-Beta", "Ali", 3000L, InspectionResult.PASS, "Clean connectors", freshness = DataFreshness.MEASURED))

            val snapAfter = migratedRepo.observeLiveSnapshot().first()
            assertEquals(1, snapAfter.monitoringProfiles.count { it.companyId == "comp_alpha" })
            assertEquals(1, snapAfter.monitoringProfiles.count { it.companyId == "comp_beta" })
            assertEquals(1, snapAfter.maintenanceWindows.count { it.companyId == "comp_alpha" })
            assertEquals(0, snapAfter.maintenanceWindows.count { it.companyId == "comp_beta" })
            assertEquals(1, snapAfter.preventiveSchedules.count { it.companyId == "comp_alpha" })
            assertEquals(1, snapAfter.deviceInspections.count { it.companyId == "comp_beta" })
            assertEquals(0, snapAfter.deviceInspections.count { it.companyId == "comp_alpha" })
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun monitoringProfileSweep_respectsRetriesConcurrencyToggles_andPreservesRe09NullCadence() = runBlocking {
        val attemptsByHost = mutableMapOf<String, AtomicInteger>()
        val coordinator = LiveNetworkProbeCoordinator(
            persistentRepo = repo,
            lanProber = { host ->
                val attempt = attemptsByHost.getOrPut(host) { AtomicInteger(0) }.incrementAndGet()
                // Simulate transient timeout on attempt 1, real reachability on attempt 2
                if (attempt == 1 && host == "10.0.0.10") {
                    ProbeResult(reachable = false, latencyMs = 0L, detail = "Simulated Attempt-1 Timeout")
                } else {
                    ProbeResult(reachable = true, latencyMs = 18L, detail = "ICMP OK")
                }
            }
        )

        // Verify RE-09 unconfirmed cadence remains strictly null
        assertNull(coordinator.scheduleConfig.daytimeIntervalMinutes)
        assertNull(coordinator.scheduleConfig.nighttimeIntervalMinutes)
        assertNull(coordinator.scheduleConfig.liveDetailRefreshSeconds)
        assertEquals(SpecProvenance.AWAITING_RE_SPEC, coordinator.scheduleConfig.provenance)

        val site = NocSite("s1", "comp_a", name = "Main Tower", code = "MT", area = "Center")
        val coreNode = NocNode(
            id = "n_core", companyId = "comp_a", siteId = "s1", name = "Core CCR",
            role = NocNodeRole.CORE_ROUTER, vendor = "MikroTik", firmwareVersion = "7.14", ipAddress = "10.0.0.10",
            managementProtocol = ManagementProtocol.ICMP_TCP,
            telemetrySource = TelemetrySource.LAN_ICMP_TCP, freshness = DataFreshness.UNKNOWN
        )
        val apNode = NocNode(
            id = "n_ap", companyId = "comp_a", siteId = "s1", parentNodeId = "n_core", name = "Ubiquiti AP",
            role = NocNodeRole.ACCESS_POINT, vendor = "Ubiquiti", firmwareVersion = "8.7", ipAddress = "10.0.0.20",
            managementProtocol = ManagementProtocol.ICMP_TCP,
            telemetrySource = TelemetrySource.LAN_ICMP_TCP, freshness = DataFreshness.UNKNOWN
        )
        val olt = OltDevice(
            id = "olt_1", companyId = "comp_a", siteId = "s1", name = "Huawei OLT",
            vendor = DeviceVendor.HUAWEI, host = "10.0.0.50"
        )
        repo.saveSite(site)
        repo.saveNode(coreNode)
        repo.saveNode(apNode)
        repo.saveOlt(olt)

        // Run profile disabling OLT polling and allowing 3 retries + concurrency=2
        val profile = MonitoringProfile(
            id = "mp_test",
            companyId = "comp_a",
            name = "MikroTik + LAN Retry Profile",
            timeoutMs = 1500,
            retryAttempts = 3,
            retryBackoffMs = 20L,
            maxConcurrency = 2,
            includeMikrotik = true,
            includeOlts = false,
            cadenceSource = MonitoringCadenceSource.MANUAL_ON_DEMAND,
            userConfiguredIntervalMinutes = null
        )
        repo.saveMonitoringProfile(profile)

        val result = coordinator.runProfiledSweep(
            companyId = "comp_a",
            profile = profile,
            nodes = listOf(coreNode, apNode),
            olts = listOf(olt),
            existingPorts = emptyList(),
            existingOnus = emptyList(),
            credentials = emptyList(),
            subscribers = emptyList()
        )

        assertTrue(result.isSuccess)
        val run = result.getOrThrow()
        assertEquals(MonitoringRunState.COMPLETED, run.state)
        assertEquals(2, run.targetsProbed) // OLT excluded by includeOlts = false
        assertEquals(2, run.reachableCount)
        assertEquals(2, attemptsByHost["10.0.0.10"]?.get()) // Recovered on 2nd attempt!

        val snap = repo.observeLiveSnapshot().first()
        assertEquals(1, snap.monitoringRuns.size)
        assertEquals("mp_test", snap.monitoringRuns.first().profileId)
        val updatedCore = snap.nodes.first { it.id == "n_core" }
        assertEquals(DataFreshness.MEASURED, updatedCore.freshness)
        assertTrue(updatedCore.rawReachable)
    }

    @Test
    fun intelligenceEngine_computesEvidenceBasedHealthCapacity_andNeverFabricatesMissingSignals() {
        val now = 1_750_000_000_000L

        // A. Unmeasured/Unsupported snapshot -> must report INSUFFICIENT_DATA & null scores without fabrication
        val unknownSnapshot = NocSnapshot(
            nodes = listOf(
                NocNode("n_unk", "c1", "s1", name = "Unknown Node", role = NocNodeRole.TOWER_ROUTER, vendor = "MikroTik", firmwareVersion = "7.14", ipAddress = "10.1.1.2", freshness = DataFreshness.UNKNOWN)
            ),
            olts = listOf(
                OltDevice(
                    id = "olt_nsc", companyId = "c1", name = "NSC Chassis", vendor = DeviceVendor.NSC_RTV,
                    host = "10.1.1.99",
                    capabilities = com.example.noc.adapters.FiberOltDriverRegistry.capabilityMatrixFor(DeviceVendor.NSC_RTV),
                    freshness = DataFreshness.UNSUPPORTED
                )
            ),
            sites = listOf(
                NocSite("s1", "c1", "Site Unmeasured", "SU1", "Area", freshness = DataFreshness.UNKNOWN)
            )
        )
        val unmeasuredHealth = NetworkIntelligenceEngine.assessNetworkHealth(unknownSnapshot, null)
        assertNull(unmeasuredHealth.overallScorePct)
        assertEquals(HealthGrade.INSUFFICIENT_DATA, unmeasuredHealth.overallGrade)
        assertEquals(0, unmeasuredHealth.measuredCoveragePct)
        assertTrue(unmeasuredHealth.incompleteCoverageNotes.any { it.contains("غير مدعوم") || it.contains("NSC") })

        val unmeasuredAnalytics = NetworkIntelligenceEngine.computeHistoricalAnalytics(unknownSnapshot, now)
        assertNull(unmeasuredAnalytics.availabilityPct)
        assertNull(unmeasuredAnalytics.trafficAvgRxMbps)
        assertNull(unmeasuredAnalytics.opticalAvgRxDbm)
        assertNull(unmeasuredAnalytics.avgRecoveryDurationMinutes)
        assertTrue(unmeasuredAnalytics.incompleteReasons.size >= 4)

        // B. Full measured snapshot -> evidence-based health scores, optical/PON/sector capacity & 8 analytics dimensions
        val healthySnapshot = NocSnapshot(
            sites = listOf(
                NocSite("s_ok", "c1", "North POP", "NP1", "North", gridPowerOn = true, upsSupported = true, upsBatteryPct = 98, freshness = DataFreshness.MEASURED)
            ),
            sectors = listOf(
                NocSector("sec_1", "c1", "s_ok", "North-Sec-1", SectorTechnology.WIRELESS_SECTOR, capacitySubscribers = 10)
            ),
            nodes = listOf(
                NocNode("n_ok", "c1", "s_ok", name = "Core", role = NocNodeRole.CORE_ROUTER, vendor = "MikroTik", firmwareVersion = "7.14", ipAddress = "10.1.2.1", rawReachable = true, state = NocNodeState.ONLINE, latencyMs = 15, packetLossPct = 0.0, rxMbps = 180.0, txMbps = 45.0, freshness = DataFreshness.MEASURED),
                NocNode("n_deg", "c1", "s_ok", name = "Backhaul", role = NocNodeRole.TOWER_ROUTER, vendor = "Ubiquiti", firmwareVersion = "8.7", ipAddress = "10.1.2.2", rawReachable = true, state = NocNodeState.ONLINE, latencyMs = 120, packetLossPct = 8.5, freshness = DataFreshness.MEASURED)
            ),
            olts = listOf(
                OltDevice("olt_hw", "c1", "s_ok", name = "Huawei MA5800", vendor = DeviceVendor.HUAWEI, host = "10.1.2.10", status = NocNodeState.ONLINE, freshness = DataFreshness.MEASURED, lastPollMillis = now)
            ),
            ponPorts = listOf(
                PonPort("pon_1", "c1", "olt_hw", "0/1/1", maxOnus = 10, onlineOnus = 9, totalOnus = 9, operUp = true, freshness = DataFreshness.MEASURED)
            ),
            onus = listOf(
                OnuDevice("onu_low", "c1", "olt_hw", "pon_1", subscriberId = "sub_1", onuIndex = 1, serialNumber = "HWTC111", status = OnuOperStatus.ONLINE, rxPowerDbm = -27.5, freshness = DataFreshness.MEASURED)
            ),
            opticalReadings = listOf(
                OpticalReadingSample("opt_1", "c1", "olt_hw", "pon_1", "onu_low", now - 60_000L, rxPowerDbm = -27.5)
            ),
            subscriberBindings = (1..9).map { i ->
                NocSubscriberBinding("b_$i", "c1", "sub_$i", siteId = "s_ok", sectorId = "sec_1", nodeId = "n_ok", ontSerialOrMac = "HWTC0$i", freshness = DataFreshness.MEASURED)
            },
            telemetryHistory = listOf(
                TelemetryPoint(now - 120_000L, "n_ok", 180.0, 45.0, 15, 0.0, -55, 42.0, TelemetryQuality.VALID, TelemetrySource.ROUTEROS_API_RO, DataFreshness.MEASURED),
                TelemetryPoint(now - 60_000L, "n_deg", 40.0, 12.0, 120, 8.5, -62, 48.0, TelemetryQuality.VALID, TelemetrySource.SNMPV2C_POLL, DataFreshness.MEASURED)
            ),
            sessions = listOf(
                PppoeSession(
                    sessionId = "sess_1", acctUniqueId = "acct_1", companyId = "c1", subscriberId = "sub_1",
                    subscriberName = "Zaid", username = "zaid", nasNodeId = "n_ok", nasIpAddress = "10.1.2.1",
                    siteId = "s_ok", sectorId = "sec_1", framedIpAddress = "10.10.10.2",
                    callingStationMac = "AA:BB:CC:11:22:33", status = PppoeSessionStatus.ACTIVE,
                    startedAtMillis = now - 3600_000L, lastInterimMillis = now - 60_000L,
                    totalDownloadBytes = 5_000_000_000L, totalUploadBytes = 1_000_000_000L
                )
            )
        )

        val assessed = NetworkIntelligenceEngine.assessNetworkHealth(healthySnapshot, MonitoringProfile("mp", "c1", "P"))
        assertNotNull(assessed.overallScorePct)
        assertTrue(assessed.capacityReports.any { it.targetType == AlertTargetType.PON_PORT && it.utilizationPct == 90 })
        assertTrue(assessed.capacityReports.any { it.targetType == AlertTargetType.SECTOR && it.utilizationPct == 90 })
        assertTrue(assessed.assessments.any { it.targetId == "olt_hw" && it.grade == HealthGrade.DEGRADED })
        assertTrue(assessed.assessments.any { it.targetId == "n_deg" && it.grade == HealthGrade.DEGRADED })

        val analytics = NetworkIntelligenceEngine.computeHistoricalAnalytics(healthySnapshot, now)
        assertEquals(100.0, analytics.availabilityPct!!, 0.1)
        assertEquals(110.0, analytics.trafficAvgRxMbps!!, 0.1)
        assertEquals(-27.5, analytics.opticalAvgRxDbm!!, 0.01)
        assertEquals(90, analytics.capacityPeakPct)
        assertTrue(analytics.measurementCoveragePct > 50)
    }

    @Test
    fun alertLifecycle_deduplication_maintenanceSuppression_ackEscalate_andAutoRecovery() = runBlocking {
        val now = 1_750_000_000_000L
        val node = NocNode(
            id = "n_alert", companyId = "comp_a", siteId = "s1", name = "Tower Backhaul",
            role = NocNodeRole.TOWER_ROUTER, vendor = "MikroTik", firmwareVersion = "7.14", ipAddress = "10.0.1.5",
            rawReachable = true, state = NocNodeState.ONLINE,
            latencyMs = 95L, packetLossPct = 0.0, freshness = DataFreshness.MEASURED
        )
        repo.saveSite(NocSite("s1", "comp_a", "Site 1", "S1", "Karrada", freshness = DataFreshness.MEASURED))
        repo.saveNode(node)
        val profile = MonitoringProfile("mp1", "comp_a", "Strict Profile", latencyWarnMs = 80L)
        repo.saveMonitoringProfile(profile)

        // 1. Trigger initial alert
        repo.syncCompanyAlerts("comp_a", profileOverride = profile)
        var snap = repo.observeLiveSnapshot().first()
        assertEquals(1, snap.alertRecords.size)
        val alert1 = snap.alertRecords.first()
        assertEquals(AlertLifecycleState.ACTIVE, alert1.state)
        assertEquals(1, alert1.occurrenceCount)

        // 2 & 3. Repeated condition deduplicates (still 1 alert record, hits++, suppressed++)
        repo.syncCompanyAlerts("comp_a", profileOverride = profile)
        repo.syncCompanyAlerts("comp_a", profileOverride = profile)
        snap = repo.observeLiveSnapshot().first()
        assertEquals(1, snap.alertRecords.size)
        val deduped = snap.alertRecords.first()
        assertEquals(AlertLifecycleState.SUPPRESSED_DUPLICATE, deduped.state)
        assertEquals(3, deduped.occurrenceCount)
        assertTrue(deduped.suppressedCount >= 1)

        // 4. Maintenance window suppresses alert
        repo.saveMaintenanceWindow(
            MaintenanceWindow(
                id = "mw_active", companyId = "comp_a", title = "Night Splice",
                targetId = "*", startsAtMillis = System.currentTimeMillis() - 60_000L,
                endsAtMillis = System.currentTimeMillis() + 3_600_000L, suppressAlerts = true
            )
        )
        repo.syncCompanyAlerts("comp_a", profileOverride = profile)
        snap = repo.observeLiveSnapshot().first()
        assertEquals(AlertLifecycleState.SUPPRESSED_MAINTENANCE, snap.alertRecords.first().state)

        // Remove window, acknowledge & escalate to technician
        repo.deleteMaintenanceWindow("mw_active", "comp_a")
        repo.acknowledgeAlert("comp_a", alert1.id, "Admin")
        snap = repo.observeLiveSnapshot().first()
        assertEquals(AlertLifecycleState.ACKNOWLEDGED, snap.alertRecords.first().state)
        assertEquals("Admin", snap.alertRecords.first().acknowledgedBy)

        repo.escalateAlert("comp_a", alert1.id, "Admin", linkedTaskId = "task_99", assigneeId = "tech_1", assigneeName = "Hassan")
        snap = repo.observeLiveSnapshot().first()
        val escalated = snap.alertRecords.first()
        assertEquals(AlertLifecycleState.ESCALATED, escalated.state)
        assertEquals(AlertSeverity.CRITICAL, escalated.severity)
        assertEquals("Hassan", escalated.assigneeName)
        assertEquals("task_99", escalated.linkedTaskId)

        // 5. Recovery: node latency drops below threshold -> alert auto-resolves & timeline records events
        repo.saveNode(node.copy(latencyMs = 22L))
        repo.syncCompanyAlerts("comp_a", profileOverride = profile)
        snap = repo.observeLiveSnapshot().first()
        assertEquals(AlertLifecycleState.RESOLVED, snap.alertRecords.first().state)
        assertNotNull(snap.alertRecords.first().resolvedAtMillis)
        assertTrue(snap.alertTimeline.any { it.eventType == "RECOVERED" })
        assertTrue(snap.alertTimeline.any { it.eventType == "ESCALATED" })
        assertTrue(snap.alertTimeline.any { it.eventType == "ACKNOWLEDGED" })
    }

    @Test
    fun backupAndRestore_excludesCredentials_enforcesSha256_andRestoresSafely() = runBlocking {
        // Seed Alpha company + Beta company + sensitive credentials
        repo.saveRegion(NocRegion("reg_a", "comp_a", "North Region", "NR"))
        repo.savePop(NocPop("pop_a", "comp_a", "reg_a", "POP-1", "P1"))
        repo.saveSite(NocSite(id = "site_a", companyId = "comp_a", name = "Tower Alpha", code = "TA", area = "Adhamiya", regionId = "reg_a", popId = "pop_a"))
        repo.saveOlt(OltDevice("olt_a", "comp_a", "site_a", name = "Huawei-01", vendor = DeviceVendor.HUAWEI, host = "10.50.0.10", credentialProfileId = "cred_a"))
        repo.saveMonitoringProfile(MonitoringProfile("mp_a", "comp_a", "Alpha Profile", timeoutMs = 2200))
        repo.savePreventiveSchedule(PreventiveMaintenanceSchedule("pm_a", "comp_a", AlertTargetType.SITE, "site_a", "Tower Alpha", "Inspect UPS", cadenceDays = 30, nextDueMillis = 5000L))
        repo.saveCredentialProfile("cred_a", "comp_a", "Core Secret", "10.50.0.10", 161, ManagementProtocol.SNMPV2C, "noc_user", "SUPER_SECRET_PASSWORD_999")

        // Second tenant that must remain untouched
        repo.saveSite(NocSite("site_b", "comp_b", name = "Beta Tower", code = "TB", area = "Basra"))

        val snap = repo.observeLiveSnapshot().first()
        val backupJson = NocBackupRestoreEngine.exportCompanyBackupJson("comp_a", snap)

        // Verify no secrets leaked in JSON
        assertFalse(backupJson.contains("SUPER_SECRET_PASSWORD_999"))
        assertFalse(backupJson.contains("encryptedSecret", ignoreCase = true))
        assertFalse(backupJson.contains("credentialProfiles", ignoreCase = true))
        assertFalse(backupJson.contains("Beta Tower"))

        // Validate clean JSON
        val (validReport, parsed) = NocBackupRestoreEngine.validateBackupJson(backupJson, expectedCompanyId = "comp_a")
        assertTrue(validReport.isValid)
        assertTrue(validReport.credentialsExcludedVerified)
        assertNotNull(parsed)

        // Tamper checksum check
        val tamperedJson = backupJson.replace("Tower Alpha", "Tower Tampered")
        val (tamperReport, _) = NocBackupRestoreEngine.validateBackupJson(tamperedJson, expectedCompanyId = "comp_a")
        assertFalse(tamperReport.isValid)
        assertTrue(tamperReport.errors.any { it.contains("SHA-256") })

        // Reject forbidden secret keys
        val injectedJson = backupJson.replace("\"regions\":", "\"password\":\"leak\",\"regions\":")
        val (secretReport, _) = NocBackupRestoreEngine.validateBackupJson(injectedJson, expectedCompanyId = "comp_a")
        assertFalse(secretReport.isValid)

        // Wrong company isolation rejection
        val (tenantReport, _) = NocBackupRestoreEngine.validateBackupJson(backupJson, expectedCompanyId = "comp_b")
        assertFalse(tenantReport.isValid)

        // Delete alpha topology records & test safe restore (credentials must remain intact!)
        repo.deleteOlt("olt_a", "comp_a")
        repo.deleteMonitoringProfile("mp_a", "comp_a")
        val count = repo.restoreCompanyBackupPayload(parsed!!)
        assertTrue(count >= 6)

        val restoredSnap = repo.observeLiveSnapshot().first()
        assertTrue(restoredSnap.olts.any { it.id == "olt_a" && it.companyId == "comp_a" })
        assertTrue(restoredSnap.monitoringProfiles.any { it.id == "mp_a" && it.companyId == "comp_a" })
        assertEquals(
            "SUPER_SECRET_PASSWORD_999",
            repo.resolveDecryptedSecret(restoredSnap.credentialProfiles.single { it.id == "cred_a" })
        )
        assertTrue(restoredSnap.sites.any { it.id == "site_b" && it.companyId == "comp_b" })
    }

    @Test
    fun composeNocIntelligenceScreen_rendersAllFiveTabsAndActions() {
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
        runBlocking {
            repo.saveSite(NocSite("s1", "comp_noor", "Tower 1", "T1", "Karrada", freshness = DataFreshness.MEASURED))
            repo.saveNode(NocNode("n1", "comp_noor", "s1", name = "Core-1", role = NocNodeRole.CORE_ROUTER, vendor = "MikroTik", firmwareVersion = "7.14", ipAddress = "10.2.0.1", rawReachable = true, latencyMs = 18L, freshness = DataFreshness.MEASURED))
        }
        val liveSnap = runBlocking { repo.observeLiveSnapshot().first() }
        val health = NetworkIntelligenceEngine.assessNetworkHealth(liveSnap, null)
        val analytics = NetworkIntelligenceEngine.computeHistoricalAnalytics(liveSnap)
        val testState = vm.uiState.value.copy(
            activeCompany = Company("comp_noor", "test_guest", "Noor ISP"),
            noc = liveSnap.copy(healthSummary = health, historicalAnalytics = analytics)
        )

        composeRule.setContent {
            MyServicesProTheme {
                NocIntelligenceScreen(state = testState, viewModel = vm, onBack = {})
            }
        }

        // Tab 0: Health & Capacity
        composeRule.onNodeWithTag("noc_intelligence_screen").assertExists()
        composeRule.onNodeWithTag("intel_kpi_health").assertExists()
        composeRule.onNodeWithTag("intel_kpi_coverage").assertExists()

        // Tab 1: Alerts
        composeRule.onNodeWithTag("intel_tab_1").performClick()
        composeRule.onNodeWithTag("add_maint_window_btn").assertExists()

        // Tab 2: Monitoring Profiles (RE-09 notice + profile editor)
        composeRule.onNodeWithTag("intel_tab_2").performClick()
        composeRule.onNodeWithTag("re09_scheduler_notice").assertExists()
        composeRule.onNodeWithTag("save_monitoring_profile_btn").assertExists()

        // Tab 3: Historical Analytics (all 8 dimensions)
        composeRule.onNodeWithTag("intel_tab_3").performClick()
        composeRule.onNodeWithTag("analytics_coverage_card").assertExists()
        composeRule.onNodeWithTag("noc_intelligence_list").performScrollToNode(hasTestTag("analytics_dim_8"))
        composeRule.onNodeWithTag("analytics_dim_8").assertExists()

        // Tab 4: Backup & Restore
        composeRule.onNodeWithTag("intel_tab_4").performClick()
        composeRule.onNodeWithTag("export_noc_backup_btn").assertExists()
        composeRule.onNodeWithTag("restore_noc_backup_btn").assertExists()
    }

    @Test
    fun composeTopologyGraph_switchesHierarchyModes_andInspectsOutageImpact() {
        val region = NocRegion("reg1", "comp_noor", "Baghdad", "BGW")
        val pop = NocPop("pop1", "comp_noor", "reg1", "Main POP", "P1")
        val site = NocSite(id = "s1", companyId = "comp_noor", name = "Tower Alpha", code = "TA", area = "Center", regionId = "reg1", popId = "pop1")
        val sector = NocSector("sec1", "comp_noor", "s1", "Alpha-Sec-1", SectorTechnology.WIRELESS_SECTOR, azimuthDeg = 90)
        val core = NocNode("n_core", "comp_noor", "s1", name = "Core", role = NocNodeRole.CORE_ROUTER, vendor = "MikroTik", firmwareVersion = "7.14", ipAddress = "10.3.0.1", rawReachable = false, state = NocNodeState.OFFLINE)
        val cpe = NocNode("n_cpe", "comp_noor", "s1", "sec1", "n_core", name = "CPE-Zaid", role = NocNodeRole.CPE_ONT, vendor = "Huawei", firmwareVersion = "V5", ipAddress = "10.3.0.50", rawReachable = false, state = NocNodeState.UNREACHABLE_PARENT)
        val olt = OltDevice("olt1", "comp_noor", "s1", name = "Huawei-OLT", vendor = DeviceVendor.HUAWEI, host = "10.0.0.5")
        val pon = PonPort("pon1", "comp_noor", "olt1", "0/1/1", onlineOnus = 1, totalOnus = 1)
        val splitter = FiberSplitter("spl1", "comp_noor", "s1", "olt1", "pon1", name = "SPL-1")
        val box = DistributionBox("box1", "comp_noor", "s1", "pon1", "spl1", "FAT-01", "F1")
        val onu = OnuDevice("onu1", "comp_noor", "olt1", "pon1", "spl1", "box1", 1, "sub1", 1, "HWTC1234", rxPowerDbm = -19.2)

        val snap = NocSnapshot(
            regions = listOf(region),
            pops = listOf(pop),
            sites = listOf(site),
            sectors = listOf(sector),
            nodes = listOf(core, cpe),
            olts = listOf(olt),
            ponPorts = listOf(pon),
            splitters = listOf(splitter),
            distributionBoxes = listOf(box),
            onus = listOf(onu),
            subscriberAssociations = listOf(
                com.example.noc.model.SubscriberNetworkAssociation(
                    subscriberId = "sub1", companyId = "comp_noor", subscriberName = "Zaid",
                    username = "zaid", status = SubscriberAssociationStatus.VERIFIED,
                    siteId = "s1", sectorId = "sec1", cpeNodeId = "n_cpe", oltId = "olt1",
                    ponPortId = "pon1", distributionBoxId = "box1", onuId = "onu1"
                )
            )
        )

        composeRule.setContent {
            MyServicesProTheme {
                NocInteractiveTopologyGraph(
                    nodes = snap.nodes,
                    directionalLinks = emptyList(),
                    onProbeNode = {},
                    onEditNode = {},
                    onToggleOutage = {},
                    snapshot = snap,
                    companyName = "Noor ISP"
                )
            }
        }

        // Click Core node to inspect affected downstream subscribers
        composeRule.onNodeWithTag("graph_node_n_core").performClick()
        composeRule.onNodeWithTag("topology_impact_inspector").assertExists()

        // Switch to Tower Hierarchy
        composeRule.onNodeWithTag("topo_mode_tower").performClick()
        composeRule.onNodeWithTag("tower_hierarchy_explorer").assertExists()

        // Switch to Fiber ODN Tree
        composeRule.onNodeWithTag("topo_mode_fiber").performClick()
        composeRule.onNodeWithTag("fiber_hierarchy_explorer").assertExists()
    }

    @Test
    fun composeTeamPreventiveTab_rendersSchedulesAndInspections() {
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
        runBlocking {
            repo.savePreventiveSchedule(
                PreventiveMaintenanceSchedule("pm_ui_1", "comp_noor", AlertTargetType.SITE, "s1", "Tower Alpha", "Clean Fiber & Battery", cadenceDays = 30, nextDueMillis = System.currentTimeMillis() - 1000L)
            )
            repo.recordDeviceInspection(
                DeviceInspectionRecord("ins_ui_1", "comp_noor", AlertTargetType.OLT, "olt1", "OLT-1", "Admin", System.currentTimeMillis(), InspectionResult.PASS, "Optical fan & PSU ok", freshness = DataFreshness.MEASURED)
            )
        }
        val liveSnap = runBlocking { repo.observeLiveSnapshot().first() }
        val testState = vm.uiState.value.copy(noc = liveSnap)

        composeRule.setContent {
            MyServicesProTheme {
                TeamAndFieldScreen(state = testState, viewModel = vm, onBack = {})
            }
        }

        composeRule.onNodeWithTag("team_tab_preventive").performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.onNodeWithTag("preventive_maint_header").assertExists()
        composeRule.onNodeWithTag("pm_schedule_pm_ui_1").assertExists()
        composeRule.onNodeWithTag("team_lazy_list").performScrollToNode(hasTestTag("inspection_card_ins_ui_1"))
        composeRule.onNodeWithTag("inspection_card_ins_ui_1").assertExists()
    }
}
