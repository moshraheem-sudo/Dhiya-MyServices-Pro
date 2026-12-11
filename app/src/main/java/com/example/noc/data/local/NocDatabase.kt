package com.example.noc.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        NocRegionEntity::class,
        NocPopEntity::class,
        NocSiteEntity::class,
        NocDirectionalLinkEntity::class,
        NocSectorEntity::class,
        NocNodeEntity::class,
        NocSubscriberBindingEntity::class,
        PppoeSessionEntity::class,
        TelemetryPointEntity::class,
        NocOutageEntity::class,
        SiteAgentTunnelEntity::class,
        DeviceCredentialEntity::class,
        CpeCredentialEntity::class,
        OltDeviceEntity::class,
        PonPortEntity::class,
        FiberSplitterEntity::class,
        DistributionBoxEntity::class,
        DistributionBoxPortEntity::class,
        OnuDeviceEntity::class,
        OpticalReadingEntity::class,
        TowerLevelEntity::class,
        TowerDevicePlacementEntity::class,
        IncidentLinkEntity::class,
        MonitoringProfileEntity::class,
        MonitoringRunEntity::class,
        AlertRecordEntity::class,
        AlertTimelineEntity::class,
        MaintenanceWindowEntity::class,
        PreventiveMaintenanceEntity::class,
        DeviceInspectionEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class NocDatabase : RoomDatabase() {
    abstract fun nocDao(): NocDao

    companion object {
        @Volatile
        private var INSTANCE: NocDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Extend Phase 3 tables non-destructively with nullable Phase 4 columns
                db.execSQL("ALTER TABLE `noc_subscriber_bindings` ADD COLUMN `ponPortId` TEXT")
                db.execSQL("ALTER TABLE `noc_subscriber_bindings` ADD COLUMN `distributionBoxId` TEXT")
                db.execSQL("ALTER TABLE `noc_subscriber_bindings` ADD COLUMN `boxPortNumber` INTEGER")
                db.execSQL("ALTER TABLE `noc_subscriber_bindings` ADD COLUMN `onuId` TEXT")
                db.execSQL("ALTER TABLE `noc_subscriber_bindings` ADD COLUMN `pppoeSessionId` TEXT")
                db.execSQL("ALTER TABLE `noc_subscriber_bindings` ADD COLUMN `pppoeUsername` TEXT")
                db.execSQL("ALTER TABLE `noc_subscriber_bindings` ADD COLUMN `associationStatus` TEXT")
                db.execSQL("ALTER TABLE `noc_subscriber_bindings` ADD COLUMN `ambiguityReasonsJoined` TEXT")

                db.execSQL("ALTER TABLE `noc_outages` ADD COLUMN `targetType` TEXT")
                db.execSQL("ALTER TABLE `noc_outages` ADD COLUMN `targetId` TEXT")
                db.execSQL("ALTER TABLE `noc_outages` ADD COLUMN `confidenceLevel` TEXT")
                db.execSQL("ALTER TABLE `noc_outages` ADD COLUMN `measurementSufficiencyNote` TEXT")
                db.execSQL("ALTER TABLE `noc_outages` ADD COLUMN `notificationIdsJoined` TEXT")

                // Create Phase 4 FTTH / ODN tables
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_olts` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT, `nodeId` TEXT,
                        `networkDeviceId` TEXT, `name` TEXT NOT NULL, `vendor` TEXT NOT NULL, `model` TEXT NOT NULL,
                        `firmwareVersion` TEXT NOT NULL, `host` TEXT NOT NULL, `port` INTEGER NOT NULL,
                        `protocol` TEXT NOT NULL, `credentialProfileId` TEXT, `ponSlotCount` INTEGER NOT NULL,
                        `portsPerSlot` INTEGER NOT NULL, `temperatureC` REAL NOT NULL, `uptimeSeconds` INTEGER NOT NULL,
                        `isOltSupported` INTEGER NOT NULL, `isPartialSupport` INTEGER NOT NULL,
                        `supportsSnmpV2c` INTEGER NOT NULL, `supportsSnmpV3` INTEGER NOT NULL,
                        `supportsPonMatrix` INTEGER NOT NULL, `supportsOpticalDom` INTEGER NOT NULL,
                        `supportsOltRx` INTEGER NOT NULL, `supportsUnconfiguredOntDiscovery` INTEGER NOT NULL,
                        `supportsOntDistance` INTEGER NOT NULL, `supportsLastDownCause` INTEGER NOT NULL,
                        `driverSummary` TEXT NOT NULL, `unsupportedReasonsJoined` TEXT NOT NULL,
                        `status` TEXT NOT NULL, `freshness` TEXT NOT NULL, `lastPollMillis` INTEGER NOT NULL, `notes` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_olts_companyId` ON `noc_olts` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_olts_siteId` ON `noc_olts` (`siteId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_olts_nodeId` ON `noc_olts` (`nodeId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_pon_ports` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `oltId` TEXT NOT NULL,
                        `slotPortLabel` TEXT NOT NULL, `frame` INTEGER NOT NULL, `slot` INTEGER NOT NULL,
                        `port` INTEGER NOT NULL, `technology` TEXT NOT NULL, `adminUp` INTEGER NOT NULL,
                        `operUp` INTEGER NOT NULL, `txPowerDbm` REAL NOT NULL, `temperatureC` REAL NOT NULL,
                        `voltageV` REAL NOT NULL, `biasMa` REAL NOT NULL, `maxOnus` INTEGER NOT NULL,
                        `onlineOnus` INTEGER NOT NULL, `totalOnus` INTEGER NOT NULL,
                        `freshness` TEXT NOT NULL, `lastPollMillis` INTEGER NOT NULL, `notes` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pon_ports_companyId` ON `noc_pon_ports` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_pon_ports_oltId` ON `noc_pon_ports` (`oltId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_fiber_splitters` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT, `oltId` TEXT NOT NULL,
                        `ponPortId` TEXT NOT NULL, `parentSplitterId` TEXT, `name` TEXT NOT NULL,
                        `splitRatio` TEXT NOT NULL, `level` INTEGER NOT NULL, `insertionLossDb` REAL NOT NULL,
                        `area` TEXT, `freshness` TEXT NOT NULL, `notes` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_fiber_splitters_companyId` ON `noc_fiber_splitters` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_fiber_splitters_oltId` ON `noc_fiber_splitters` (`oltId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_fiber_splitters_ponPortId` ON `noc_fiber_splitters` (`ponPortId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_distribution_boxes` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT, `ponPortId` TEXT NOT NULL,
                        `splitterId` TEXT, `name` TEXT NOT NULL, `code` TEXT NOT NULL, `area` TEXT NOT NULL,
                        `latitude` REAL, `longitude` REAL, `capacityPorts` INTEGER NOT NULL,
                        `operStatus` TEXT NOT NULL, `freshness` TEXT NOT NULL, `notes` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_distribution_boxes_companyId` ON `noc_distribution_boxes` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_distribution_boxes_ponPortId` ON `noc_distribution_boxes` (`ponPortId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_distribution_boxes_splitterId` ON `noc_distribution_boxes` (`splitterId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_box_ports` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `boxId` TEXT NOT NULL,
                        `portNumber` INTEGER NOT NULL, `status` TEXT NOT NULL, `onuId` TEXT,
                        `subscriberId` TEXT, `attenuationDb` REAL NOT NULL, `notes` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_box_ports_companyId` ON `noc_box_ports` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_box_ports_boxId` ON `noc_box_ports` (`boxId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_box_ports_onuId` ON `noc_box_ports` (`onuId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_box_ports_subscriberId` ON `noc_box_ports` (`subscriberId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_onus` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `oltId` TEXT NOT NULL,
                        `ponPortId` TEXT NOT NULL, `splitterId` TEXT, `boxId` TEXT, `boxPortNumber` INTEGER,
                        `subscriberId` TEXT, `onuIndex` INTEGER NOT NULL, `serialNumber` TEXT NOT NULL,
                        `macAddress` TEXT, `vendor` TEXT NOT NULL, `model` TEXT NOT NULL, `name` TEXT NOT NULL,
                        `status` TEXT NOT NULL, `rxPowerDbm` REAL NOT NULL, `txPowerDbm` REAL NOT NULL,
                        `oltRxDbm` REAL, `temperatureC` REAL NOT NULL, `voltageV` REAL NOT NULL,
                        `distanceMeters` INTEGER NOT NULL, `lastDownReason` TEXT, `freshness` TEXT NOT NULL,
                        `lastPollMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_companyId` ON `noc_onus` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_oltId` ON `noc_onus` (`oltId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_ponPortId` ON `noc_onus` (`ponPortId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_boxId` ON `noc_onus` (`boxId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_onus_subscriberId` ON `noc_onus` (`subscriberId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_optical_readings` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `oltId` TEXT NOT NULL,
                        `ponPortId` TEXT NOT NULL, `onuId` TEXT NOT NULL, `timestampMillis` INTEGER NOT NULL,
                        `rxPowerDbm` REAL NOT NULL, `txPowerDbm` REAL NOT NULL, `oltRxDbm` REAL,
                        `temperatureC` REAL NOT NULL, `voltageV` REAL NOT NULL, `source` TEXT NOT NULL,
                        `freshness` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_optical_readings_companyId` ON `noc_optical_readings` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_optical_readings_onuId` ON `noc_optical_readings` (`onuId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_optical_readings_timestampMillis` ON `noc_optical_readings` (`timestampMillis`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_tower_levels` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL,
                        `levelNumber` INTEGER NOT NULL, `label` TEXT NOT NULL,
                        `heightMeters` REAL NOT NULL, `notes` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_levels_companyId` ON `noc_tower_levels` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_levels_siteId` ON `noc_tower_levels` (`siteId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_tower_placements` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `siteId` TEXT NOT NULL,
                        `levelId` TEXT NOT NULL, `nodeId` TEXT, `sectorId` TEXT, `oltId` TEXT,
                        `deviceName` TEXT NOT NULL, `role` TEXT NOT NULL, `azimuthDeg` INTEGER NOT NULL,
                        `elevationDeg` INTEGER NOT NULL, `wirelessRole` TEXT NOT NULL, `peerNodeId` TEXT,
                        `peerPlacementId` TEXT, `linkMedium` TEXT NOT NULL, `frequencyMhz` INTEGER NOT NULL,
                        `channelWidthMhz` INTEGER NOT NULL, `heightMeters` REAL NOT NULL, `notes` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_placements_companyId` ON `noc_tower_placements` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_placements_siteId` ON `noc_tower_placements` (`siteId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_tower_placements_levelId` ON `noc_tower_placements` (`levelId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_incident_links` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `outageId` TEXT NOT NULL,
                        `taskId` TEXT NOT NULL, `assigneeId` TEXT, `assigneeName` TEXT,
                        `notificationId` TEXT, `createdAtMillis` INTEGER NOT NULL, `status` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_incident_links_companyId` ON `noc_incident_links` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_incident_links_outageId` ON `noc_incident_links` (`outageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_incident_links_taskId` ON `noc_incident_links` (`taskId`)")
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_monitoring_profiles` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `name` TEXT NOT NULL,
                        `timeoutMs` INTEGER NOT NULL, `retryAttempts` INTEGER NOT NULL, `retryBackoffMs` INTEGER NOT NULL,
                        `maxConcurrency` INTEGER NOT NULL, `includeMikrotik` INTEGER NOT NULL, `includeOlts` INTEGER NOT NULL,
                        `cadenceSource` TEXT NOT NULL, `userConfiguredIntervalMinutes` INTEGER,
                        `latencyWarnMs` INTEGER NOT NULL, `lossWarnPct` REAL NOT NULL, `opticalWarnDbm` REAL NOT NULL,
                        `ponUtilWarnPct` INTEGER NOT NULL, `sectorUtilWarnPct` INTEGER NOT NULL,
                        `active` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_monitoring_profiles_companyId` ON `noc_monitoring_profiles` (`companyId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_monitoring_runs` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `profileId` TEXT NOT NULL, `profileName` TEXT NOT NULL,
                        `state` TEXT NOT NULL, `targetsProbed` INTEGER NOT NULL, `reachableCount` INTEGER NOT NULL,
                        `failedCount` INTEGER NOT NULL, `unsupportedCount` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL,
                        `summaryLog` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `finishedAtMillis` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_monitoring_runs_companyId` ON `noc_monitoring_runs` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_monitoring_runs_startedAtMillis` ON `noc_monitoring_runs` (`startedAtMillis`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_alert_records` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `dedupKey` TEXT NOT NULL,
                        `targetType` TEXT NOT NULL, `targetId` TEXT NOT NULL, `targetName` TEXT NOT NULL,
                        `severity` TEXT NOT NULL, `state` TEXT NOT NULL,
                        `occurrenceCount` INTEGER NOT NULL, `suppressedCount` INTEGER NOT NULL,
                        `firstTriggeredMillis` INTEGER NOT NULL, `lastTriggeredMillis` INTEGER NOT NULL,
                        `acknowledgedAtMillis` INTEGER, `acknowledgedBy` TEXT,
                        `escalatedAtMillis` INTEGER, `resolvedAtMillis` INTEGER,
                        `linkedOutageId` TEXT, `linkedTaskId` TEXT, `assigneeId` TEXT, `assigneeName` TEXT,
                        `summary` TEXT NOT NULL, `measurementCoverageNote` TEXT NOT NULL, `freshness` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_alert_records_companyId` ON `noc_alert_records` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_alert_records_dedupKey` ON `noc_alert_records` (`dedupKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_alert_records_state` ON `noc_alert_records` (`state`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_alert_timeline` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `alertId` TEXT NOT NULL,
                        `eventType` TEXT NOT NULL, `actor` TEXT NOT NULL, `message` TEXT NOT NULL,
                        `timestampMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_alert_timeline_companyId` ON `noc_alert_timeline` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_alert_timeline_alertId` ON `noc_alert_timeline` (`alertId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_alert_timeline_timestampMillis` ON `noc_alert_timeline` (`timestampMillis`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_maintenance_windows` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `title` TEXT NOT NULL,
                        `targetType` TEXT, `targetId` TEXT, `startsAtMillis` INTEGER NOT NULL,
                        `endsAtMillis` INTEGER NOT NULL, `suppressAlerts` INTEGER NOT NULL,
                        `reason` TEXT NOT NULL, `createdBy` TEXT NOT NULL, `active` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_maintenance_windows_companyId` ON `noc_maintenance_windows` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_maintenance_windows_startsAtMillis` ON `noc_maintenance_windows` (`startsAtMillis`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_maintenance_windows_endsAtMillis` ON `noc_maintenance_windows` (`endsAtMillis`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_preventive_schedules` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `targetType` TEXT NOT NULL,
                        `targetId` TEXT NOT NULL, `targetName` TEXT NOT NULL, `title` TEXT NOT NULL,
                        `cadenceDays` INTEGER NOT NULL, `lastExecutedMillis` INTEGER, `nextDueMillis` INTEGER NOT NULL,
                        `assignedMemberId` TEXT, `assignedMemberName` TEXT, `healthTriggerNote` TEXT NOT NULL,
                        `active` INTEGER NOT NULL, `lastGeneratedTaskId` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_preventive_schedules_companyId` ON `noc_preventive_schedules` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_preventive_schedules_nextDueMillis` ON `noc_preventive_schedules` (`nextDueMillis`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `noc_device_inspections` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `targetType` TEXT NOT NULL,
                        `targetId` TEXT NOT NULL, `targetName` TEXT NOT NULL, `inspectorName` TEXT NOT NULL,
                        `inspectedAtMillis` INTEGER NOT NULL, `overallResult` TEXT NOT NULL,
                        `checklistSummary` TEXT NOT NULL, `measuredLatencyMs` INTEGER,
                        `measuredOpticalRxDbm` REAL, `notes` TEXT NOT NULL, `freshness` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_device_inspections_companyId` ON `noc_device_inspections` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_device_inspections_targetId` ON `noc_device_inspections` (`targetId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_device_inspections_inspectedAtMillis` ON `noc_device_inspections` (`inspectedAtMillis`)")
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Phase 7B.3: SSH host-key pin on credential profiles (fail-closed when empty)
                db.execSQL("ALTER TABLE `noc_device_credentials` ADD COLUMN `sshHostKeyPin` TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Phase 7B.4: ordered subscriber-device (CPE/ONT) credential profiles (Keystore-encrypted secrets)
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `noc_cpe_credentials` (
                        `id` TEXT NOT NULL, `companyId` TEXT NOT NULL, `family` TEXT NOT NULL,
                        `username` TEXT NOT NULL, `encryptedSecret` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL,
                        `label` TEXT NOT NULL, `apiEnabled` INTEGER NOT NULL, `apiPort` INTEGER NOT NULL,
                        `apiUseTls` INTEGER NOT NULL, `lastUsedMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )""".trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_cpe_credentials_companyId` ON `noc_cpe_credentials` (`companyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_noc_cpe_credentials_companyId_family_sortOrder` ON `noc_cpe_credentials` (`companyId`, `family`, `sortOrder`)")
            }
        }

        fun getInstance(context: Context): NocDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NocDatabase::class.java,
                    "myservices_noc_persistent.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
