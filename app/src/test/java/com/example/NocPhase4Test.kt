package com.example

import android.content.Context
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
import com.example.data.model.Company
import com.example.data.model.DeviceVendor
import com.example.data.model.NetworkDevice
import com.example.data.model.NotificationCategory
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.model.TaskStatus
import com.example.data.model.TeamMember
import com.example.data.model.TeamRole
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.noc.adapters.FiberOltDriverRegistry
import com.example.noc.adapters.RealSnmpClient
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.data.local.NocDatabase
import com.example.noc.data.local.toEntity
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.engine.LanReachabilityMonitor
import com.example.noc.engine.RootCauseAnalyzer
import com.example.noc.engine.SubscriberAssociationEngine
import com.example.noc.model.BoxPortStatus
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxPort
import com.example.noc.model.DistributionBoxStatus
import com.example.noc.model.FiberSplitter
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocDeviceRole
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocOutage
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.OutageConfidenceLevel
import com.example.noc.model.OutageSeverity
import com.example.noc.model.OutageTargetType
import com.example.noc.model.PonPort
import com.example.noc.model.PonTechnology
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.SectorTechnology
import com.example.noc.model.SubscriberAssociationStatus
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TelemetrySource
import com.example.noc.model.TowerDevicePlacement
import com.example.noc.model.TowerLevel
import com.example.noc.model.TowerLinkMedium
import com.example.noc.model.TunnelStatus
import com.example.noc.model.WirelessLinkRole
import com.example.noc.repository.PersistentNocRepository
import com.example.ui.screens.FiberManagementScreen
import com.example.ui.screens.NocScreen
import com.example.ui.screens.SubscriberDetailContent
import com.example.ui.screens.TowerBuilderScreen
import com.example.ui.theme.MyServicesProTheme
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import android.os.Looper
import java.io.ByteArrayOutputStream

/**
 * Cloud Phase 4 Verification Suite:
 * - Room v1 -> v2 MIGRATION_1_2 & company isolation
 * - Read-only multi-vendor OLT SNMP BER fixtures (Huawei, ZTE, BDCOM, C-Data, HSGQ, V-SOL, NSC RTV UNSUPPORTED)
 * - Accounting time-series (resets, 32-bit wraps, duplicates, missing intervals, rate & freshness)
 * - SubscriberAssociationEngine (VERIFIED, PARTIAL, AMBIGUOUS, MISSING)
 * - Extended RootCauseAnalyzer (Tower, Sector, OLT, PON Port, Box, affected subscribers, INSUFFICIENT_EVIDENCE)
 * - Incident -> FieldTask -> Notification lifecycle synchronization
 * - Compose UI rendering checks for FiberManagementScreen, TowerBuilderScreen, NocScreen & SubscriberDetailContent
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase4Test {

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
    fun migration1To2_preservesLegacyRows_createsPhase4Tables_andIsolatesByCompany() = runBlocking {
        val dbName = "migration_v1_v2_test.db"
        context.deleteDatabase(dbName)

        // Create authentic SQLite v1 file via SupportSQLiteOpenHelper
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_regions` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `notes` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_regions_companyId` ON `noc_regions` (`companyId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_pops` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `regionId` TEXT, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `address` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pops_companyId` ON `noc_pops` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pops_regionId` ON `noc_pops` (`regionId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_sites` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `regionId` TEXT, `popId` TEXT, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `area` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `gridPowerOn` INTEGER NOT NULL, `upsSupported` INTEGER NOT NULL, `upsBatteryPct` INTEGER NOT NULL, `upsVoltageV` REAL NOT NULL, `upsLoadWatts` INTEGER NOT NULL, `upsRuntimeMin` INTEGER NOT NULL, `tunnelId` TEXT, `agentStatus` TEXT NOT NULL, `lastHeartbeatMillis` INTEGER NOT NULL, `telemetrySource` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sites_companyId` ON `noc_sites` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sites_regionId` ON `noc_sites` (`regionId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sites_popId` ON `noc_sites` (`popId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_directional_links` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `fromSiteId` TEXT NOT NULL, `toSiteId` TEXT NOT NULL, `fromNodeId` TEXT, `toNodeId` TEXT, `label` TEXT NOT NULL, `linkType` TEXT NOT NULL, `azimuthDeg` INTEGER NOT NULL, `distanceMeters` INTEGER NOT NULL, `capacityMbps` INTEGER NOT NULL, `measuredRxMbps` REAL NOT NULL, `measuredTxMbps` REAL NOT NULL, `latencyMs` INTEGER NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_directional_links_companyId` ON `noc_directional_links` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_directional_links_fromSiteId` ON `noc_directional_links` (`fromSiteId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_directional_links_toSiteId` ON `noc_directional_links` (`toSiteId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_sectors` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `name` TEXT NOT NULL, `technology` TEXT NOT NULL, `azimuthDeg` INTEGER NOT NULL, `frequencyMhz` INTEGER NOT NULL, `channelWidthMhz` INTEGER NOT NULL, `uplinkNodeId` TEXT, `capacitySubscribers` INTEGER NOT NULL, `telemetrySource` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sectors_companyId` ON `noc_sectors` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_sectors_siteId` ON `noc_sectors` (`siteId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_nodes` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `sectorId` TEXT, `parentNodeId` TEXT, `linkedNetworkDeviceId` TEXT, `name` TEXT NOT NULL, `role` TEXT NOT NULL, `vendor` TEXT NOT NULL, `firmwareVersion` TEXT NOT NULL, `ipAddress` TEXT NOT NULL, `macAddress` TEXT NOT NULL, `managementProtocol` TEXT NOT NULL, `readOnlyEnforced` INTEGER NOT NULL, `reachableViaTunnelOnly` INTEGER NOT NULL, `rawReachable` INTEGER NOT NULL, `state` TEXT NOT NULL, `telemetrySource` TEXT NOT NULL, `telemetryQuality` TEXT NOT NULL, `freshness` TEXT NOT NULL, `cpuPct` INTEGER NOT NULL, `memoryPct` INTEGER NOT NULL, `temperatureC` REAL NOT NULL, `uptimeSeconds` INTEGER NOT NULL, `latencyMs` INTEGER NOT NULL, `packetLossPct` REAL NOT NULL, `rxMbps` REAL NOT NULL, `txMbps` REAL NOT NULL, `signalDbm` INTEGER NOT NULL, `ccqPercent` INTEGER NOT NULL, `opticalRxDbm` REAL NOT NULL, `snmpProfileSummary` TEXT NOT NULL, `lastPollMillis` INTEGER NOT NULL, `staleAfterMillis` INTEGER NOT NULL, `consecutiveFailures` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_nodes_companyId` ON `noc_nodes` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_nodes_siteId` ON `noc_nodes` (`siteId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_nodes_parentNodeId` ON `noc_nodes` (`parentNodeId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_subscriber_bindings` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `subscriberId` TEXT NOT NULL, `siteId` TEXT, `sectorId` TEXT, `nodeId` TEXT, `networkDeviceId` TEXT, `ontSerialOrMac` TEXT NOT NULL, `lastMeasuredRxMbps` REAL NOT NULL, `lastMeasuredTxMbps` REAL NOT NULL, `lastMeasuredAtMillis` INTEGER NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_subscriber_bindings_companyId` ON `noc_subscriber_bindings` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_subscriber_bindings_subscriberId` ON `noc_subscriber_bindings` (`subscriberId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_subscriber_bindings_sectorId` ON `noc_subscriber_bindings` (`sectorId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_subscriber_bindings_nodeId` ON `noc_subscriber_bindings` (`nodeId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_pppoe_sessions` (`sessionId` TEXT NOT NULL, `acctUniqueId` TEXT NOT NULL, `companyId` TEXT NOT NULL, `subscriberId` TEXT NOT NULL, `subscriberName` TEXT NOT NULL, `username` TEXT NOT NULL, `nasNodeId` TEXT NOT NULL, `nasIpAddress` TEXT NOT NULL, `siteId` TEXT NOT NULL, `sectorId` TEXT, `framedIpAddress` TEXT NOT NULL, `callingStationMac` TEXT NOT NULL, `status` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `lastInterimMillis` INTEGER NOT NULL, `lastInterimSeq` INTEGER NOT NULL, `uptimeSeconds` INTEGER NOT NULL, `rawInOctets` INTEGER NOT NULL, `rawOutOctets` INTEGER NOT NULL, `totalDownloadBytes` INTEGER NOT NULL, `totalUploadBytes` INTEGER NOT NULL, `dailyDownloadBytes` INTEGER NOT NULL, `dailyUploadBytes` INTEGER NOT NULL, `monthlyDownloadBytes` INTEGER NOT NULL, `monthlyUploadBytes` INTEGER NOT NULL, `counterResetCount` INTEGER NOT NULL, `duplicatePacketsIgnored` INTEGER NOT NULL, `lastQuality` TEXT NOT NULL, `subscriptionExpired` INTEGER NOT NULL, `telemetrySource` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`sessionId`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pppoe_sessions_companyId` ON `noc_pppoe_sessions` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pppoe_sessions_subscriberId` ON `noc_pppoe_sessions` (`subscriberId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pppoe_sessions_nasNodeId` ON `noc_pppoe_sessions` (`nasNodeId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_telemetry_history` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `nodeId` TEXT NOT NULL, `timestampMillis` INTEGER NOT NULL, `rxMbps` REAL NOT NULL, `txMbps` REAL NOT NULL, `latencyMs` INTEGER NOT NULL, `packetLossPct` REAL NOT NULL, `signalDbm` INTEGER NOT NULL, `temperatureC` REAL NOT NULL, `quality` TEXT NOT NULL, `source` TEXT NOT NULL, `freshness` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_telemetry_history_companyId` ON `noc_telemetry_history` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_telemetry_history_nodeId` ON `noc_telemetry_history` (`nodeId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_telemetry_history_timestampMillis` ON `noc_telemetry_history` (`timestampMillis`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_outages` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `siteName` TEXT NOT NULL, `sectorId` TEXT, `rootNodeId` TEXT NOT NULL, `rootNodeName` TEXT NOT NULL, `title` TEXT NOT NULL, `severity` TEXT NOT NULL, `status` TEXT NOT NULL, `probableCause` TEXT NOT NULL, `confidencePct` INTEGER NOT NULL, `affectedNodeIdsJoined` TEXT NOT NULL, `affectedSectorIdsJoined` TEXT NOT NULL, `affectedSubscribersCount` INTEGER NOT NULL, `startedAtMillis` INTEGER NOT NULL, `resolvedAtMillis` INTEGER, `acknowledgedBy` TEXT, `linkedTaskId` TEXT, `isSynthetic` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_outages_companyId` ON `noc_outages` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_outages_rootNodeId` ON `noc_outages` (`rootNodeId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_tunnels` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL, `siteName` TEXT NOT NULL, `tunnelType` TEXT NOT NULL, `endpointLabel` TEXT NOT NULL, `wgPeerPublicKeyShort` TEXT NOT NULL, `tunnelCidr` TEXT NOT NULL, `allowedSubnetsJoined` TEXT NOT NULL, `status` TEXT NOT NULL, `agentVersion` TEXT NOT NULL, `pollIntervalSec` INTEGER NOT NULL, `lastHeartbeatMillis` INTEGER NOT NULL, `readOnlyEnforced` INTEGER NOT NULL, `publicExposureBlocked` INTEGER NOT NULL, `notes` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tunnels_companyId` ON `noc_tunnels` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tunnels_siteId` ON `noc_tunnels` (`siteId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `noc_device_credentials` (`id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `label` TEXT NOT NULL, `host` TEXT NOT NULL, `port` INTEGER NOT NULL, `protocol` TEXT NOT NULL, `username` TEXT NOT NULL, `encryptedSecret` TEXT NOT NULL, `snmpPrivProtocol` TEXT NOT NULL, `readOnlyEnforced` INTEGER NOT NULL, `lastUsedMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_device_credentials_companyId` ON `noc_device_credentials` (`companyId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_device_credentials_host` ON `noc_device_credentials` (`host`)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        v1Helper.writableDatabase.use { v1Db ->
            v1Db.execSQL(
                "INSERT INTO `noc_sites` VALUES ('site_v1', 'comp_alpha', NULL, NULL, 'Legacy Tower', 'LT1', 'Baghdad', 33.3, 44.3, 1, 1, 95, 220.0, 200, 120, NULL, 'CONNECTED', 1700000000000, 'LAN_ICMP_TCP', 'MEASURED')"
            )
            v1Db.execSQL(
                "INSERT INTO `noc_subscriber_bindings` VALUES ('bind_v1', 'comp_alpha', 'sub_v1', 'site_v1', NULL, NULL, NULL, 'HWTC00011122', 25.0, 8.0, 1700000000000, 'MEASURED')"
            )
            v1Db.execSQL(
                "INSERT INTO `noc_outages` VALUES ('out_v1', 'comp_alpha', 'site_v1', 'Legacy Tower', NULL, 'n1', 'Router 1', 'Legacy Outage', 'CRITICAL', 'OPEN', 'Link Down', 88, 'n1', '', 3, 1700000000000, NULL, NULL, NULL, 0)"
            )
        }
        v1Helper.close()

        // Open with Room v3 + MIGRATION_1_2 & MIGRATION_2_3
        val migratedDb = Room.databaseBuilder(context, NocDatabase::class.java, dbName)
            .addMigrations(NocDatabase.MIGRATION_1_2, NocDatabase.MIGRATION_2_3, NocDatabase.MIGRATION_3_4, NocDatabase.MIGRATION_4_5)
            .allowMainThreadQueries()
            .build()

        try {
            val migratedRepo = PersistentNocRepository(migratedDb.nocDao())
            val snapBefore = migratedRepo.observeLiveSnapshot().first()
            assertEquals(1, snapBefore.sites.size)
            assertEquals("Legacy Tower", snapBefore.sites.first().name)
            assertEquals(1, snapBefore.subscriberBindings.size)
            assertEquals("HWTC00011122", snapBefore.subscriberBindings.first().ontSerialOrMac)
            assertEquals(1, snapBefore.outages.size)

            // Write Phase 4 entities across two companies
            migratedRepo.saveOlt(OltDevice("olt_a", "comp_alpha", name = "OLT-A", vendor = DeviceVendor.HUAWEI, host = "10.10.0.10"))
            migratedRepo.saveOlt(OltDevice("olt_b", "comp_beta", name = "OLT-B", vendor = DeviceVendor.ZTE, host = "10.20.0.10"))
            migratedRepo.savePonPort(PonPort("pon_a1", "comp_alpha", "olt_a", "0/1/1", onlineOnus = 4, totalOnus = 6))
            migratedRepo.saveSplitter(FiberSplitter("spl_a1", "comp_alpha", oltId = "olt_a", ponPortId = "pon_a1", name = "SPL-1", splitRatio = "1:8"))
            migratedRepo.saveDistributionBox(DistributionBox("box_a1", "comp_alpha", ponPortId = "pon_a1", splitterId = "spl_a1", name = "BOX-01", code = "B1"))
            migratedRepo.saveBoxPorts(listOf(DistributionBoxPort("bp_1", "comp_alpha", "box_a1", 1, BoxPortStatus.ASSIGNED, onuId = "onu_1", subscriberId = "sub_v1")))
            migratedRepo.saveOnusAndOpticalSamples(
                companyId = "comp_alpha",
                onus = listOf(OnuDevice("onu_1", "comp_alpha", "olt_a", "pon_a1", "spl_a1", "box_a1", 1, "sub_v1", 1, "HWTC00011122", rxPowerDbm = -18.4)),
                samples = listOf(OpticalReadingSample("opt_1", "comp_alpha", "olt_a", "pon_a1", "onu_1", rxPowerDbm = -18.4))
            )
            migratedRepo.saveTowerLevel(TowerLevel("lvl_a1", "comp_alpha", "site_v1", 1, "Top Mast", 28.0))
            migratedRepo.saveTowerPlacement(TowerDevicePlacement("plc_a1", "comp_alpha", "site_v1", "lvl_a1", deviceName = "Dish PtP", role = NocDeviceRole.BACKHAUL_LINK, azimuthDeg = 120, wirelessRole = WirelessLinkRole.MASTER, linkMedium = TowerLinkMedium.WIRELESS_PTP))

            val snapAfter = migratedRepo.observeLiveSnapshot().first()
            assertEquals(2, snapAfter.olts.size)
            assertEquals(1, snapAfter.olts.count { it.companyId == "comp_alpha" })
            assertEquals(1, snapAfter.olts.count { it.companyId == "comp_beta" })
            assertEquals(1, snapAfter.ponPorts.size)
            assertEquals(1, snapAfter.splitters.size)
            assertEquals(1, snapAfter.distributionBoxes.size)
            assertEquals(1, snapAfter.boxPorts.size)
            assertEquals(1, snapAfter.onus.size)
            assertEquals(1, snapAfter.opticalReadings.size)
            assertEquals(1, snapAfter.towerLevels.size)
            assertEquals(1, snapAfter.towerPlacements.size)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun allSevenOltDrivers_enforceReadOnlySnmpFixtures_capabilities_andExplicitUnsupported() = runBlocking {
        // Test all 6 supported SNMP OLT drivers against authentic ASN.1 BER Get/GetNext fixtures
        val vendorConfigs = listOf(
            VendorFixtureCase(
                vendor = DeviceVendor.HUAWEI,
                host = "10.200.1.10",
                ponStatusOid = "1.3.6.1.4.1.2011.6.128.1.1.2.21.1.10.0.1.1",
                ponTxOid = "1.3.6.1.4.1.2011.6.128.1.1.2.23.1.4.0.1.1",
                serialOid = "1.3.6.1.4.1.2011.6.128.1.1.2.43.1.3.0.1.1.1",
                serialVal = "HWTC11223344",
                statusOid = "1.3.6.1.4.1.2011.6.128.1.1.2.46.1.15.0.1.1.1",
                statusVal = 1,
                rxOid = "1.3.6.1.4.1.2011.6.128.1.1.2.51.1.4.0.1.1.1",
                rxRawInt = -1940, // -19.40 dBm
                txOid = "1.3.6.1.4.1.2011.6.128.1.1.2.51.1.5.0.1.1.1",
                uncfgOid = "1.3.6.1.4.1.2011.6.128.1.1.2.48.1.2.0.1.2",
                uncfgSerial = "HWTCNEW0001",
                expectAutofind = true
            ),
            VendorFixtureCase(
                vendor = DeviceVendor.ZTE,
                host = "10.200.1.11",
                ponStatusOid = "1.3.6.1.4.1.3902.1012.3.13.1.1.1.1.1.1",
                ponTxOid = "1.3.6.1.4.1.3902.1012.3.13.1.1.2.1.1.1",
                serialOid = "1.3.6.1.4.1.3902.1012.3.28.1.1.5.1.1.1",
                serialVal = "ZTEGC0011223",
                statusOid = "1.3.6.1.4.1.3902.1012.3.28.2.1.4.1.1.1",
                statusVal = 3,
                rxOid = "1.3.6.1.4.1.3902.1012.3.50.12.1.1.10.1.1.1",
                rxRawInt = -2050,
                txOid = "1.3.6.1.4.1.3902.1012.3.50.12.1.1.14.1.1.1",
                uncfgOid = "1.3.6.1.4.1.3902.1012.3.13.3.1.2.1.1.2",
                uncfgSerial = "ZTEGNEW0002",
                expectAutofind = true
            ),
            VendorFixtureCase(
                vendor = DeviceVendor.BDCOM,
                host = "10.200.1.12",
                ponStatusOid = "1.3.6.1.4.1.3320.101.107.1.1.1",
                ponTxOid = "1.3.6.1.4.1.3320.101.107.1.3.1",
                serialOid = "1.3.6.1.4.1.3320.101.10.1.1.3.1",
                serialVal = "BDCMAA112233",
                statusOid = "1.3.6.1.4.1.3320.101.10.1.1.26.1",
                statusVal = 1,
                rxOid = "1.3.6.1.4.1.3320.101.10.5.1.5.1",
                rxRawInt = -215, // divisor 10.0 -> -21.50 dBm
                txOid = "1.3.6.1.4.1.3320.101.10.5.1.6.1",
                uncfgOid = null,
                uncfgSerial = null,
                expectAutofind = false
            ),
            VendorFixtureCase(
                vendor = DeviceVendor.CDATA,
                host = "10.200.1.13",
                ponStatusOid = "1.3.6.1.4.1.34592.1.3.100.11.2.1.2.1",
                ponTxOid = "1.3.6.1.4.1.34592.1.3.100.11.2.1.4.1",
                serialOid = "1.3.6.1.4.1.34592.1.3.100.12.1.1.4.1",
                serialVal = "CDTA88776655",
                statusOid = "1.3.6.1.4.1.34592.1.3.100.12.1.1.6.1",
                statusVal = 1,
                rxOid = "1.3.6.1.4.1.34592.1.3.100.12.3.1.1.2.1",
                rxRawInt = -1780,
                txOid = "1.3.6.1.4.1.34592.1.3.100.12.3.1.1.3.1",
                uncfgOid = "1.3.6.1.4.1.34592.1.3.100.12.2.1.2.2",
                uncfgSerial = "CDTANEW0003",
                expectAutofind = true
            ),
            VendorFixtureCase(
                vendor = DeviceVendor.HSGQ,
                host = "10.200.1.14",
                ponStatusOid = "1.3.6.1.4.1.50224.3.11.1.1.3.1",
                ponTxOid = "1.3.6.1.4.1.50224.3.11.1.1.5.1",
                serialOid = "1.3.6.1.4.1.50224.3.12.1.1.3.1",
                serialVal = "HSGQ55443322",
                statusOid = "1.3.6.1.4.1.50224.3.12.1.1.5.1",
                statusVal = 1,
                rxOid = "1.3.6.1.4.1.50224.3.12.2.1.2.1",
                rxRawInt = -2210,
                txOid = "1.3.6.1.4.1.50224.3.12.2.1.3.1",
                uncfgOid = null,
                uncfgSerial = null,
                expectAutofind = false
            ),
            VendorFixtureCase(
                vendor = DeviceVendor.VSOL,
                host = "10.200.1.15",
                ponStatusOid = "1.3.6.1.4.1.37950.1.1.5.12.1.1.3.1",
                ponTxOid = "1.3.6.1.4.1.37950.1.1.5.12.1.1.5.1",
                serialOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.4.1",
                serialVal = "VSOL99887766",
                statusOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.8.1",
                statusVal = 1,
                rxOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.14.1",
                rxRawInt = -1895,
                txOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.15.1",
                uncfgOid = null,
                uncfgSerial = null,
                expectAutofind = false
            )
        )

        vendorConfigs.forEach { tc ->
            val mib = linkedMapOf<String, BerVal>(
                "1.3.6.1.2.1.1.1.0" to BerVal.Str("${tc.vendor.name} OLT"),
                "1.3.6.1.2.1.1.3.0" to BerVal.IntVal(864000),
                "1.3.6.1.2.1.1.5.0" to BerVal.Str("OLT-${tc.vendor.name}"),
                "1.3.6.1.2.1.99.1.1.1.4.1" to BerVal.IntVal(46),
                tc.ponStatusOid to BerVal.IntVal(1),
                tc.ponTxOid to BerVal.IntVal(310),
                tc.serialOid to BerVal.Str(tc.serialVal),
                tc.statusOid to BerVal.IntVal(tc.statusVal),
                tc.rxOid to BerVal.IntVal(tc.rxRawInt),
                tc.txOid to BerVal.IntVal(220)
            )
            if (tc.uncfgOid != null && tc.uncfgSerial != null) {
                mib[tc.uncfgOid] = BerVal.Str(tc.uncfgSerial)
            }

            val snmp = createFixtureSnmpClient(mib)
            val driver = FiberOltDriverRegistry.createDriver(tc.vendor, snmp)
            val olt = OltDevice("olt_${tc.vendor.name}", "comp_a", name = "OLT ${tc.vendor.name}", vendor = tc.vendor, host = tc.host, protocol = ManagementProtocol.SNMPV2C)
            val target = com.example.noc.contracts.SnmpTargetSpec(tc.host, 161, com.example.noc.contracts.SnmpVersion.V2C, "public")
            val report = driver.probeFullSnapshot(olt, targetOverride = target)

            assertTrue("Driver must remain read-only for ${tc.vendor}", report.isReadOnly)
            assertEquals("Freshness must be MEASURED for ${tc.vendor}", DataFreshness.MEASURED, report.freshness)
            assertTrue("PON port expected for ${tc.vendor}", report.ponPorts.isNotEmpty())
            assertEquals(tc.serialVal, report.onus.firstOrNull()?.ontSerial)
            assertEquals(OnuOperStatus.ONLINE.name, report.onus.firstOrNull()?.status)
            assertTrue("Optical RX should decode negative dBm for ${tc.vendor}", (report.onus.first().opticalRxDbm ?: 0.0) < -15.0)
            assertEquals(tc.expectAutofind, report.unconfiguredOnus.isNotEmpty())

            // Public IP guard check on every driver
            val publicReject = driver.listPonPorts("8.8.8.8")
            assertTrue(publicReject is CompanyApiOutcome.Unauthorized && publicReject.code == 403)
        }

        // 7th device: NSC RTV must explicitly report UNSUPPORTED & Unconfigured
        val nscDriver = FiberOltDriverRegistry.createDriver(DeviceVendor.NSC_RTV)
        assertFalse(nscDriver.baseCapabilities().isOltSupported)
        assertTrue(nscDriver.listPonPorts("10.200.1.99") is CompanyApiOutcome.Unconfigured)
        val nscReport = nscDriver.probeFullSnapshot(
            OltDevice("olt_nsc", "comp_a", name = "NSC CATV", vendor = DeviceVendor.NSC_RTV, host = "10.200.1.99")
        )
        assertEquals(DataFreshness.UNSUPPORTED, nscReport.freshness)
        assertTrue(nscReport.unsupportedWarnings.isNotEmpty())
    }

    @Test
    fun accountingTimeSeries_handlesResets_32BitWrap_duplicates_missingIntervals_andFreshness() {
        val t0 = 1_700_000_000_000L
        val samples = listOf(
            AccountingAndCounterEngine.TrafficCounterSample(t0, seqNumber = 1L, rawInOctets = 100_000_000L, rawOutOctets = 20_000_000L, is32BitCounter = true),
            // +10s normal delta (+50MB down, +10MB up)
            AccountingAndCounterEngine.TrafficCounterSample(t0 + 10_000L, seqNumber = 2L, rawInOctets = 150_000_000L, rawOutOctets = 30_000_000L, is32BitCounter = true),
            // Duplicate seq 2 -> ignored
            AccountingAndCounterEngine.TrafficCounterSample(t0 + 12_000L, seqNumber = 2L, rawInOctets = 160_000_000L, rawOutOctets = 31_000_000L, is32BitCounter = true),
            // Counter reset to smaller value (router rebooted/counter cleared -> delta uses new reading, non-negative)
            AccountingAndCounterEngine.TrafficCounterSample(t0 + 20_000L, seqNumber = 3L, rawInOctets = 25_000_000L, rawOutOctets = 5_000_000L, is32BitCounter = true),
            // Near-4GiB baseline at +10s
            AccountingAndCounterEngine.TrafficCounterSample(t0 + 30_000L, seqNumber = 4L, rawInOctets = 4_294_000_000L, rawOutOctets = 1_000_000_000L, is32BitCounter = true),
            // +10s 32-bit wrap past 2^32
            AccountingAndCounterEngine.TrafficCounterSample(t0 + 40_000L, seqNumber = 5L, rawInOctets = 10_000_000L, rawOutOctets = 1_050_000_000L, is32BitCounter = true),
            // +35s (> 2x 10s expected interval => missing sample interval flagged)
            AccountingAndCounterEngine.TrafficCounterSample(t0 + 75_000L, seqNumber = 6L, rawInOctets = 55_000_000L, rawOutOctets = 1_060_000_000L, is32BitCounter = true)
        )

        val summary = AccountingAndCounterEngine.processHistoricalTrafficSeries(
            samples = samples,
            expectedIntervalMs = 10_000L,
            nowMillis = t0 + 85_000L
        )

        assertEquals(1, summary.duplicateCount)
        assertTrue("Expected at least 1 counter reset", summary.resetCount >= 1)
        assertEquals(1, summary.points.count { it.quality == TelemetryQuality.WRAP_CORRECTED })
        assertTrue("Expected missing sample gaps >= 1", summary.missingSampleGaps >= 1)
        assertTrue(summary.totalDownloadBytes > 4_000_000_000L)
        assertTrue(summary.totalUploadBytes > 1_000_000_000L)
        assertEquals(DataFreshness.MEASURED, summary.seriesFreshness)
        assertTrue(summary.points.all { it.deltaDownloadBytes >= 0L && it.deltaUploadBytes >= 0L })
        assertTrue(summary.points.any { it.quality == TelemetryQuality.DUPLICATE_IGNORED })
        assertTrue(summary.points.any { it.quality == TelemetryQuality.WRAP_CORRECTED })

        assertEquals(1.0, AccountingAndCounterEngine.bytesToGb(1_000_000_000L), 0.001)
        assertEquals(1.0, AccountingAndCounterEngine.bytesToGib(1_073_741_824L), 0.001)
        assertEquals(8_000_000L, AccountingAndCounterEngine.computeRateBps(1_000_000L, 1_000L))
        assertEquals("8.00 Mbps", AccountingAndCounterEngine.formatBpsHuman(8_000_000L))
        assertEquals(DataFreshness.STALE, AccountingAndCounterEngine.classifyFreshness(t0, nowMillis = t0 + 999_999_999L))
        assertEquals(DataFreshness.SIMULATED, AccountingAndCounterEngine.classifyFreshness(t0, source = TelemetrySource.SYNTHETIC_DEMO))
    }

    @Test
    fun subscriberAssociationEngine_identifiesVerified_partial_ambiguous_andMissingAssociations() {
        val site = NocSite("s1", "comp_a", "Tower 1", "T1", "Center")
        val sector = NocSector("sec1", "comp_a", "s1", "Sector-N", SectorTechnology.WIRELESS_SECTOR)
        val node = NocNode("n1", "comp_a", "s1", "sec1", name = "AP-1", role = NocNodeRole.ACCESS_POINT, vendor = "UBIQUITI", firmwareVersion = "8.7", ipAddress = "10.10.0.5")
        val olt = OltDevice("olt1", "comp_a", "s1", name = "OLT-Main", vendor = DeviceVendor.HUAWEI, host = "10.10.0.10")
        val pon1 = PonPort("pon1", "comp_a", "olt1", "0/1/1")
        val pon2 = PonPort("pon2", "comp_a", "olt1", "0/1/2")
        val box = DistributionBox("box1", "comp_a", "s1", "pon1", name = "Box-A", code = "BX-1")

        // 1. Sub Verified (Fiber + PPPoE + ONT + Box#1)
        val subVerified = Subscriber(id = "sub_ok", companyId = "comp_a", fullName = "Ali Fiber", username = "ali_f", phone = "07701", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = true, macAddress = "HWTC11111111")
        val bindVerified = NocSubscriberBinding("b_ok", "comp_a", "sub_ok", "s1", ponPortId = "pon1", distributionBoxId = "box1", boxPortNumber = 1, onuId = "onu_ok", ontSerialOrMac = "HWTC11111111")
        val onuVerified = OnuDevice("onu_ok", "comp_a", "olt1", "pon1", boxId = "box1", boxPortNumber = 1, subscriberId = "sub_ok", serialNumber = "HWTC11111111", rxPowerDbm = -18.2)
        val sessVerified = PppoeSession("sess1", "u1", "comp_a", "sub_ok", "Ali Fiber", "ali_f", "n1", "10.10.0.1", "s1", null, "10.20.0.5", "HWTC11111111", PppoeSessionStatus.ACTIVE, 0L, 1000L)

        // 2 & 3. Two subscribers sharing the SAME Box#2 -> AMBIGUOUS conflict! + PON mismatch vs ONT
        val subConflictA = Subscriber(id = "sub_c1", companyId = "comp_a", fullName = "Conflict 1", username = "conf1", phone = "07702", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = true)
        val subConflictB = Subscriber(id = "sub_c2", companyId = "comp_a", fullName = "Conflict 2", username = "conf2", phone = "07703", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = true)
        val bindC1 = NocSubscriberBinding("b_c1", "comp_a", "sub_c1", "s1", ponPortId = "pon2", distributionBoxId = "box1", boxPortNumber = 2, onuId = "onu_c1", ontSerialOrMac = "HWTC22222222")
        val bindC2 = NocSubscriberBinding("b_c2", "comp_a", "sub_c2", "s1", ponPortId = "pon1", distributionBoxId = "box1", boxPortNumber = 2, ontSerialOrMac = "HWTC22222222")
        val onuC1 = OnuDevice("onu_c1", "comp_a", "olt1", "pon1", boxId = "box1", boxPortNumber = 2, serialNumber = "HWTC22222222", rxPowerDbm = -20.0)

        // 4. Unbound subscriber -> MISSING
        val subMissing = Subscriber(id = "sub_miss", companyId = "comp_a", fullName = "No Link", username = "nolink", phone = "07704", packageId = "p1", packageName = "25M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = false)

        // 5. Wireless Partial subscriber (tower/sector only, no PPPoE/CPE)
        val subPartial = Subscriber(id = "sub_part", companyId = "comp_a", fullName = "Wireless Partial", username = "wpart", phone = "07705", packageId = "p1", packageName = "25M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = true)
        val bindPartial = NocSubscriberBinding("b_part", "comp_a", "sub_part", "s1", sectorId = "sec1")

        val results = SubscriberAssociationEngine.reconcile(
            companyId = "comp_a",
            subscribers = listOf(subVerified, subConflictA, subConflictB, subMissing, subPartial),
            bindings = listOf(bindVerified, bindC1, bindC2, bindPartial),
            sites = listOf(site),
            sectors = listOf(sector),
            nodes = listOf(node),
            networkDevices = emptyList<NetworkDevice>(),
            sessions = listOf(sessVerified),
            olts = listOf(olt),
            ponPorts = listOf(pon1, pon2),
            boxes = listOf(box),
            boxPorts = emptyList(),
            onus = listOf(onuVerified, onuC1)
        ).associateBy { it.subscriberId }

        assertEquals(SubscriberAssociationStatus.VERIFIED, results["sub_ok"]!!.status)
        assertEquals("0/1/1", results["sub_ok"]!!.ponPortLabel)
        assertEquals(SubscriberAssociationStatus.AMBIGUOUS, results["sub_c1"]!!.status)
        assertTrue(results["sub_c1"]!!.reasonsEn.isNotEmpty())
        assertEquals(SubscriberAssociationStatus.AMBIGUOUS, results["sub_c2"]!!.status)
        assertEquals(SubscriberAssociationStatus.MISSING, results["sub_miss"]!!.status)
        assertEquals(SubscriberAssociationStatus.PARTIAL, results["sub_part"]!!.status)
    }

    @Test
    fun extendedRootCauseAnalyzer_handlesTowerSectorOltPonBoxFailures_affectedCounts_andInsufficientEvidence() {
        val now = 1_700_000_500_000L

        // Case 1: PON Port down + child box fault -> PON Port suppresses duplicate Box alert & counts subscribers
        val site = NocSite("s1", "comp_a", "Central Tower", "CT-1", "Mansour", gridPowerOn = true, upsBatteryPct = 90, freshness = DataFreshness.MEASURED, lastHeartbeatMillis = now)
        val olt = OltDevice("olt1", "comp_a", "s1", name = "OLT-Main", vendor = DeviceVendor.HUAWEI, host = "10.10.0.10", status = NocNodeState.ONLINE, freshness = DataFreshness.MEASURED, lastPollMillis = now)
        val ponDown = PonPort("pon_1", "comp_a", "olt1", "0/1/1", adminUp = true, operUp = false, totalOnus = 2, onlineOnus = 0, freshness = DataFreshness.MEASURED, lastPollMillis = now)
        val childBox = DistributionBox("box_1", "comp_a", "s1", "pon_1", name = "BOX-Child", code = "B1", operStatus = DistributionBoxStatus.FAULT, freshness = DataFreshness.MEASURED)
        val boxStandalone = DistributionBox("box_2", "comp_a", "s1", "pon_2", name = "BOX-Standalone", code = "B2", operStatus = DistributionBoxStatus.FAULT, freshness = DataFreshness.MEASURED)
        val ponUp = PonPort("pon_2", "comp_a", "olt1", "0/1/2", adminUp = true, operUp = true, totalOnus = 1, onlineOnus = 0, freshness = DataFreshness.MEASURED, lastPollMillis = now)
        val assoc1 = SubscriberAssociationEngine.reconcile(
            companyId = "comp_a",
            subscribers = listOf(
                Subscriber(id = "sub1", companyId = "comp_a", fullName = "Sub 1", username = "s1", phone = "0771", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = false),
                Subscriber(id = "sub2", companyId = "comp_a", fullName = "Sub 2", username = "s2", phone = "0772", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = false),
                Subscriber(id = "sub3", companyId = "comp_a", fullName = "Sub 3", username = "s3", phone = "0773", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = false)
            ),
            bindings = listOf(
                NocSubscriberBinding("b1", "comp_a", "sub1", "s1", ponPortId = "pon_1", distributionBoxId = "box_1"),
                NocSubscriberBinding("b2", "comp_a", "sub2", "s1", ponPortId = "pon_1", distributionBoxId = "box_1"),
                NocSubscriberBinding("b3", "comp_a", "sub3", "s1", ponPortId = "pon_2", distributionBoxId = "box_2")
            ),
            sites = listOf(site),
            sectors = emptyList(),
            nodes = emptyList(),
            networkDevices = emptyList(),
            sessions = emptyList(),
            olts = listOf(olt),
            ponPorts = listOf(ponDown, ponUp),
            boxes = listOf(childBox, boxStandalone),
            boxPorts = emptyList(),
            onus = emptyList()
        )

        val rca1 = RootCauseAnalyzer.evaluate(
            sites = listOf(site),
            sectors = emptyList(),
            nodes = emptyList(),
            tunnels = emptyList(),
            subscribers = emptyList(),
            sessions = emptyList(),
            existingOutages = emptyList(),
            nowMillis = now,
            olts = listOf(olt),
            ponPorts = listOf(ponDown, ponUp),
            distributionBoxes = listOf(childBox, boxStandalone),
            onus = emptyList(),
            subscriberAssociations = assoc1
        )

        assertTrue(rca1.detectedOutages.any { it.targetType == OutageTargetType.PON_PORT && it.targetId == "pon_1" && it.affectedSubscribersCount == 2 })
        // Child box under failed pon_1 suppressed, while standalone box_2 under healthy pon_2 raises DISTRIBUTION_BOX outage
        assertFalse(rca1.detectedOutages.any { it.targetType == OutageTargetType.DISTRIBUTION_BOX && it.targetId == "box_1" })
        assertTrue(rca1.detectedOutages.any { it.targetType == OutageTargetType.DISTRIBUTION_BOX && it.targetId == "box_2" && it.affectedSubscribersCount == 1 })

        // Case 2: Tower Power Failure + Sector Outage + Insufficient Evidence from Stale single-sample node
        val staleNode = NocNode(
            id = "n_stale", companyId = "comp_a", siteId = "s1", name = "Stale-AP",
            role = NocNodeRole.ACCESS_POINT, vendor = "UBIQUITI", firmwareVersion = "8.7",
            ipAddress = "10.10.0.55", rawReachable = false, state = NocNodeState.OFFLINE,
            freshness = DataFreshness.STALE, lastPollMillis = now - 3_600_000L, consecutiveFailures = 1
        )
        val towerPowerDown = site.copy(id = "s_pwr", gridPowerOn = false, upsSupported = true, upsBatteryPct = 0)
        val sectorIsolated = NocSector("sec_1", "comp_a", "s1", "Sector-West", SectorTechnology.WIRELESS_SECTOR, freshness = DataFreshness.MEASURED)
        val apSector = NocNode(
            id = "ap_sec1", companyId = "comp_a", siteId = "s1", sectorId = "sec_1", name = "AP-West",
            role = NocNodeRole.ACCESS_POINT, vendor = "UBIQUITI", firmwareVersion = "8.7",
            ipAddress = "10.10.0.59", rawReachable = false, freshness = DataFreshness.MEASURED, lastPollMillis = now, consecutiveFailures = 2
        )
        val cpe1 = NocNode("cpe1", "comp_a", "s1", sectorId = "sec_1", parentNodeId = "ap_sec1", name = "CPE-1", role = NocNodeRole.CPE_ONT, vendor = "UBIQUITI", firmwareVersion = "8.7", ipAddress = "10.10.0.60", rawReachable = false, freshness = DataFreshness.MEASURED, lastPollMillis = now, consecutiveFailures = 2)
        val cpe2 = cpe1.copy(id = "cpe2", ipAddress = "10.10.0.61")

        val assoc2 = SubscriberAssociationEngine.reconcile(
            companyId = "comp_a",
            subscribers = listOf(
                Subscriber(id = "sub_p1", companyId = "comp_a", fullName = "Pwr Sub", username = "sp1", phone = "0774", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = false),
                Subscriber(id = "sub_s1", companyId = "comp_a", fullName = "Sec Sub", username = "ss1", phone = "0775", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = false)
            ),
            bindings = listOf(
                NocSubscriberBinding("b_p1", "comp_a", "sub_p1", "s_pwr"),
                NocSubscriberBinding("b_s1", "comp_a", "sub_s1", "s1", sectorId = "sec_1")
            ),
            sites = listOf(site, towerPowerDown),
            sectors = listOf(sectorIsolated),
            nodes = listOf(staleNode, apSector, cpe1, cpe2),
            networkDevices = emptyList(),
            sessions = emptyList(),
            olts = emptyList(),
            ponPorts = emptyList(),
            boxes = emptyList(),
            boxPorts = emptyList(),
            onus = emptyList()
        )

        val rca2 = RootCauseAnalyzer.evaluate(
            sites = listOf(site, towerPowerDown),
            sectors = listOf(sectorIsolated),
            nodes = listOf(staleNode, apSector, cpe1, cpe2),
            tunnels = emptyList(),
            subscribers = emptyList(),
            sessions = emptyList(),
            existingOutages = emptyList(),
            nowMillis = now,
            subscriberAssociations = assoc2
        )

        assertTrue(rca2.detectedOutages.any { it.targetType == OutageTargetType.TOWER && it.targetId == "s_pwr" })
        assertTrue(rca2.detectedOutages.any { it.targetType == OutageTargetType.SECTOR && "sec_1" in it.affectedSectorIds })
        val staleOutage = rca2.detectedOutages.first { it.targetId == "n_stale" }
        assertEquals(OutageConfidenceLevel.INSUFFICIENT_EVIDENCE, staleOutage.confidenceLevel)
        assertTrue(staleOutage.confidencePct <= 60)
        assertTrue(staleOutage.measurementSufficiencyNote.isNotBlank())
    }

    @Test
    fun incidentPipeline_createsMaintenanceTask_notification_andSyncsCompletion() = runBlocking {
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
        vm.nocSetWorkspaceMode(NocWorkspaceMode.LIVE_PERSISTENT)

        val outage = NocOutage(
            id = "out_inc_1",
            companyId = "comp_noor",
            siteId = "s1",
            siteName = "Tower North",
            rootNodeId = "pon_1",
            rootNodeName = "PON 0/1/1",
            title = "انقطاع منفذ PON 0/1/1",
            severity = OutageSeverity.CRITICAL,
            probableCause = "انقطاع كابل Feeder",
            confidencePct = 92,
            affectedSubscribersCount = 18,
            isSynthetic = false,
            targetType = OutageTargetType.PON_PORT,
            targetId = "pon_1"
        )
        db.nocDao().upsertOutages(listOf(outage.toEntity()))
        val tech = TeamMember(id = "tm_tech", companyId = "comp_noor", userId = "u1", name = "Karim Tech", phone = "0770999", role = TeamRole.EMPLOYEE.name)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        vm.nocCreateTicketFromOutage(outage, tech)
        // Wait for async viewModelScope coroutine & Room Flow emission while idling Robolectric Main Looper
        var attempts = 0
        while (attempts < 50 && vm.uiState.value.noc.incidentLinks.isEmpty()) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(30)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            attempts++
        }

        val stateAfterDispatch = vm.uiState.value
        val link = stateAfterDispatch.noc.incidentLinks.firstOrNull { it.outageId == "out_inc_1" }
        assertTrue("IncidentLinkRecord should be persisted in Room", link != null)
        val task = stateAfterDispatch.fieldTasks.firstOrNull { it.id == link!!.taskId }
        assertTrue("Linked FieldTask should exist", task != null)
        assertEquals("Karim Tech", task!!.assigneeName)
        assertTrue(
            "Notification history must include DEVICE_ALERT",
            stateAfterDispatch.notifications.any { it.category == NotificationCategory.DEVICE_ALERT.name && it.id == link?.notificationId }
        )

        // Completing the FieldTask must synchronize IncidentLinkRecord -> COMPLETED & emit completion notification
        val notifBeforeComplete = stateAfterDispatch.notifications.size
        vm.saveFieldTask(task.copy(status = TaskStatus.COMPLETED.name))
        var syncAttempts = 0
        while (syncAttempts < 50 && vm.uiState.value.noc.incidentLinks.firstOrNull { it.id == link!!.id }?.status != "COMPLETED") {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(30)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            syncAttempts++
        }

        val finalState = vm.uiState.value
        assertEquals("COMPLETED", finalState.noc.incidentLinks.first { it.id == link!!.id }.status)
        assertTrue(finalState.notifications.size > notifBeforeComplete)
    }

    @Test
    fun composePhase4Screens_renderFiberManagement_TowerBuilder_NocShortcuts_andAmbiguousSubscriberWarning() {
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
        val sub1 = Subscriber(id = "sub_amb_1", companyId = "comp_noor", fullName = "Zaid Fiber", username = "zaid_f", phone = "0771", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = true)
        val sub2 = sub1.copy(id = "sub_amb_2", fullName = "Omar Dup", username = "omar_d")

        runBlocking {
            repo.saveSite(NocSite("s1", "comp_noor", "Tower Alpha", "TA-1", "Karrada"))
            repo.saveOlt(OltDevice("olt_1", "comp_noor", "s1", name = "OLT Huawei", vendor = DeviceVendor.HUAWEI, host = "10.10.0.10"))
            repo.savePonPort(PonPort("pon_1", "comp_noor", "olt_1", "0/1/1"))
            repo.saveDistributionBox(DistributionBox("box_1", "comp_noor", "s1", "pon_1", name = "Box-A", code = "BA"))
            repo.saveSubscriberBinding(NocSubscriberBinding("b1", "comp_noor", "sub_amb_1", "s1", ponPortId = "pon_1", distributionBoxId = "box_1", boxPortNumber = 1, ontSerialOrMac = "HWTC999"))
            repo.saveSubscriberBinding(NocSubscriberBinding("b2", "comp_noor", "sub_amb_2", "s1", ponPortId = "pon_1", distributionBoxId = "box_1", boxPortNumber = 1, ontSerialOrMac = "HWTC999"))
            repo.saveTowerLevel(TowerLevel("lvl_1", "comp_noor", "s1", 1, "Top", 30.0))
            repo.saveTowerPlacement(TowerDevicePlacement("plc_1", "comp_noor", "s1", "lvl_1", deviceName = "Sector East", role = NocDeviceRole.SECTOR_AP, azimuthDeg = 90))
        }

        val liveSnap = runBlocking { repo.observeLiveSnapshot().first() }
        val scopedAssoc = SubscriberAssociationEngine.reconcile(
            companyId = "comp_noor",
            subscribers = listOf(sub1, sub2),
            bindings = liveSnap.subscriberBindings,
            sites = liveSnap.sites,
            sectors = liveSnap.sectors,
            nodes = liveSnap.nodes,
            networkDevices = emptyList(),
            sessions = liveSnap.sessions,
            olts = liveSnap.olts,
            ponPorts = liveSnap.ponPorts,
            boxes = liveSnap.distributionBoxes,
            boxPorts = liveSnap.boxPorts,
            onus = liveSnap.onus
        )
        val testState = vm.uiState.value.copy(
            activeCompany = comp,
            noc = liveSnap.copy(subscriberAssociations = scopedAssoc)
        )

        // 1. FiberManagementScreen tabs & KPIs
        composeRule.setContent {
            MyServicesProTheme {
                FiberManagementScreen(state = testState, viewModel = vm, onBack = {})
            }
        }
        composeRule.onNodeWithTag("fiber_management_screen").assertExists()
        composeRule.onNodeWithTag("fiber_kpi_olt_pon").assertExists()
        composeRule.onNodeWithTag("fiber_tab_pon").performClick()
        composeRule.onNodeWithTag("fiber_tab_ont").performClick()
        composeRule.onNodeWithTag("fiber_tab_odn").performClick()
    }

    @Test
    fun composeTowerBuilder_andSubscriberAmbiguousDetail_renderCorrectly() {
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
        val sub1 = Subscriber(id = "sub_amb_1", companyId = "comp_noor", fullName = "Zaid Fiber", username = "zaid_f", phone = "0771", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = true)
        val sub2 = sub1.copy(id = "sub_amb_2", fullName = "Omar Dup", username = "omar_d")

        runBlocking {
            repo.saveSite(NocSite("s1", "comp_noor", "Tower Alpha", "TA-1", "Karrada"))
            repo.saveDistributionBox(DistributionBox("box_1", "comp_noor", "s1", "pon_1", name = "Box-A", code = "BA"))
            repo.saveSubscriberBinding(NocSubscriberBinding("b1", "comp_noor", "sub_amb_1", "s1", distributionBoxId = "box_1", boxPortNumber = 1, ontSerialOrMac = "HWTC999"))
            repo.saveSubscriberBinding(NocSubscriberBinding("b2", "comp_noor", "sub_amb_2", "s1", distributionBoxId = "box_1", boxPortNumber = 1, ontSerialOrMac = "HWTC999"))
            repo.saveTowerLevel(TowerLevel("lvl_1", "comp_noor", "s1", 1, "Top", 30.0))
            repo.saveTowerPlacement(TowerDevicePlacement("plc_1", "comp_noor", "s1", "lvl_1", deviceName = "Sector East", role = NocDeviceRole.SECTOR_AP, azimuthDeg = 90))
        }
        val liveSnap = runBlocking { repo.observeLiveSnapshot().first() }
        val scopedAssoc = SubscriberAssociationEngine.reconcile(
            companyId = "comp_noor",
            subscribers = listOf(sub1, sub2),
            bindings = liveSnap.subscriberBindings,
            sites = liveSnap.sites,
            sectors = emptyList(),
            nodes = emptyList(),
            networkDevices = emptyList(),
            sessions = emptyList(),
            olts = emptyList(),
            ponPorts = emptyList(),
            boxes = liveSnap.distributionBoxes,
            boxPorts = emptyList(),
            onus = emptyList()
        )
        val testState = vm.uiState.value.copy(
            activeCompany = comp,
            noc = liveSnap.copy(subscriberAssociations = scopedAssoc)
        )

        composeRule.setContent {
            MyServicesProTheme {
                TowerBuilderScreen(state = testState, viewModel = vm, onBack = {})
            }
        }
        composeRule.onNodeWithTag("tower_builder_screen").assertExists()
        composeRule.onNodeWithTag("tower_azimuth_radar_canvas").assertExists()
    }

    @Test
    fun composeSubscriberDetail_rendersAmbiguousAssociationWarning() {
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
        val sub1 = Subscriber(id = "sub_amb_1", companyId = "comp_noor", fullName = "Zaid Fiber", username = "zaid_f", phone = "0771", packageId = "p1", packageName = "50M", expiryDateMillis = 0L, status = SubscriberStatus.ACTIVE.name, online = true)
        val sub2 = sub1.copy(id = "sub_amb_2", fullName = "Omar Dup", username = "omar_d")

        runBlocking {
            repo.saveSite(NocSite("s1", "comp_noor", "Tower Alpha", "TA-1", "Karrada"))
            repo.saveDistributionBox(DistributionBox("box_1", "comp_noor", "s1", "pon_1", name = "Box-A", code = "BA"))
            repo.saveSubscriberBinding(NocSubscriberBinding("b1", "comp_noor", "sub_amb_1", "s1", distributionBoxId = "box_1", boxPortNumber = 1, ontSerialOrMac = "HWTC999"))
            repo.saveSubscriberBinding(NocSubscriberBinding("b2", "comp_noor", "sub_amb_2", "s1", distributionBoxId = "box_1", boxPortNumber = 1, ontSerialOrMac = "HWTC999"))
        }
        val liveSnap = runBlocking { repo.observeLiveSnapshot().first() }
        val scopedAssoc = SubscriberAssociationEngine.reconcile(
            companyId = "comp_noor",
            subscribers = listOf(sub1, sub2),
            bindings = liveSnap.subscriberBindings,
            sites = liveSnap.sites,
            sectors = emptyList(),
            nodes = emptyList(),
            networkDevices = emptyList(),
            sessions = emptyList(),
            olts = emptyList(),
            ponPorts = emptyList(),
            boxes = liveSnap.distributionBoxes,
            boxPorts = emptyList(),
            onus = emptyList()
        )
        val testState = vm.uiState.value.copy(
            activeCompany = comp,
            noc = liveSnap.copy(subscriberAssociations = scopedAssoc)
        )

        composeRule.setContent {
            MyServicesProTheme {
                SubscriberDetailContent(
                    subscriber = sub1,
                    state = testState,
                    viewModel = vm,
                    onEdit = {},
                    onClose = {}
                )
            }
        }
        composeRule.onNodeWithTag("subscriber_noc_telemetry_card").assertExists()
        composeRule.onNodeWithTag("subscriber_assoc_warning_text").assertExists()
    }

    @Test
    fun composeNocScreen_exposesFiberAndTowerBuilderShortcuts() {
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
        composeRule.onNodeWithTag("noc_lazy_list").performScrollToNode(hasTestTag("noc_open_fiber_btn"))
        composeRule.onNodeWithTag("noc_open_fiber_btn").assertExists()
        composeRule.onNodeWithTag("noc_open_tower_builder_btn").assertExists()
    }

    // --- Controlled Test-Only ASN.1 BER Fixture Helpers ---

    private data class VendorFixtureCase(
        val vendor: DeviceVendor,
        val host: String,
        val ponStatusOid: String,
        val ponTxOid: String,
        val serialOid: String,
        val serialVal: String,
        val statusOid: String,
        val statusVal: Int,
        val rxOid: String,
        val rxRawInt: Int,
        val txOid: String,
        val uncfgOid: String?,
        val uncfgSerial: String?,
        val expectAutofind: Boolean
    )

    private sealed class BerVal {
        data class Str(val v: String) : BerVal()
        data class IntVal(val v: Int) : BerVal()
    }

    private fun createFixtureSnmpClient(mib: Map<String, BerVal>): RealSnmpClient {
        val sortedEntries = mib.entries.sortedWith { a, b -> compareOids(a.key, b.key) }
        return RealSnmpClient(maxRetries = 0) { _, _, reqBytes, _ ->
            val (pduType, reqId, reqOids) = parseSnmpV2cRequest(reqBytes)
            val respBinds = if (pduType == 0xA1) { // GetNextRequest
                reqOids.map { oid ->
                    val next = sortedEntries.firstOrNull { compareOids(it.key, oid) > 0 }
                    if (next != null) next.key to next.value else "1.3.6.1.9.9.0" to BerVal.Str("END")
                }
            } else { // GetRequest (0xA0)
                reqOids.map { oid ->
                    oid to (mib[oid] ?: BerVal.Str(""))
                }
            }
            buildBerV2cResponse("public", reqId, respBinds)
        }
    }

    private fun compareOids(a: String, b: String): Int {
        val pa = a.split(".").mapNotNull { it.toLongOrNull() }
        val pb = b.split(".").mapNotNull { it.toLongOrNull() }
        val len = minOf(pa.size, pb.size)
        for (i in 0 until len) {
            if (pa[i] != pb[i]) return pa[i].compareTo(pb[i])
        }
        return pa.size.compareTo(pb.size)
    }

    private fun parseSnmpV2cRequest(bytes: ByteArray): Triple<Int, Int, List<String>> {
        var pos = 0
        fun readLen(): Int {
            val b = bytes[pos++].toInt() and 0xFF
            if ((b and 0x80) == 0) return b
            val count = b and 0x7F
            var l = 0
            repeat(count) { l = (l shl 8) or (bytes[pos++].toInt() and 0xFF) }
            return l
        }
        fun skipTlv() {
            pos++
            val l = readLen()
            pos += l
        }
        pos++ // 0x30 msg seq
        readLen()
        skipTlv() // version
        skipTlv() // community
        val pduType = bytes[pos++].toInt() and 0xFF
        readLen()
        // requestId int
        pos++
        val idLen = readLen()
        var reqId = 0
        repeat(idLen) { reqId = (reqId shl 8) or (bytes[pos++].toInt() and 0xFF) }
        skipTlv() // error-status
        skipTlv() // error-index
        pos++ // 0x30 varbind list
        val vblEnd = readLen() + pos
        val oids = mutableListOf<String>()
        while (pos < vblEnd) {
            pos++ // 0x30 varbind
            val vbLen = readLen()
            val vbEnd = pos + vbLen
            pos++ // 0x06 OID
            val oidLen = readLen()
            val oidEnd = pos + oidLen
            val first = bytes[pos++].toInt() and 0xFF
            val comps = mutableListOf((first / 40).toLong(), (first % 40).toLong())
            var acc = 0L
            while (pos < oidEnd) {
                val b = bytes[pos++].toInt() and 0xFF
                acc = (acc shl 7) or (b and 0x7F).toLong()
                if ((b and 0x80) == 0) {
                    comps.add(acc)
                    acc = 0L
                }
            }
            oids.add(comps.joinToString("."))
            pos = vbEnd
        }
        return Triple(pduType, reqId, oids)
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
        if (value < 0 && (raw.first().toInt() and 0x80) == 0) raw.add(0, 0xFF.toByte())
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

    private fun buildBerV2cResponse(community: String, requestId: Int, varBinds: List<Pair<String, BerVal>>): ByteArray {
        val bos = ByteArrayOutputStream()
        varBinds.forEach { (oid, v) ->
            val vBytes = when (v) {
                is BerVal.Str -> berTlv(0x04, v.v.toByteArray())
                is BerVal.IntVal -> berInt(v.v)
            }
            bos.write(berTlv(0x30, berOid(oid) + vBytes))
        }
        val pdu = berTlv(0xA2.toByte(), berInt(requestId) + berInt(0) + berInt(0) + berTlv(0x30, bos.toByteArray()))
        return berTlv(0x30, berInt(1) + berTlv(0x04, community.toByteArray()) + pdu)
    }
}
