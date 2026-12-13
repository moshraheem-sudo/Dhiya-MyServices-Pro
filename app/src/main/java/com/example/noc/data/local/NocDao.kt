package com.example.noc.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NocDao {

    // --- Regions & POPs ---
    @Query("SELECT * FROM noc_regions ORDER BY name ASC")
    fun observeAllRegions(): Flow<List<NocRegionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRegion(entity: NocRegionEntity)

    @Query("DELETE FROM noc_regions WHERE id = :id AND companyId = :companyId")
    suspend fun deleteRegion(id: String, companyId: String)

    @Query("SELECT * FROM noc_pops ORDER BY name ASC")
    fun observeAllPops(): Flow<List<NocPopEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPop(entity: NocPopEntity)

    @Query("DELETE FROM noc_pops WHERE id = :id AND companyId = :companyId")
    suspend fun deletePop(id: String, companyId: String)

    // --- Sites & Directional Links ---
    @Query("SELECT * FROM noc_sites ORDER BY name ASC")
    fun observeAllSites(): Flow<List<NocSiteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSite(entity: NocSiteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSites(entities: List<NocSiteEntity>)

    @Query("DELETE FROM noc_sites WHERE id = :id AND companyId = :companyId")
    suspend fun deleteSite(id: String, companyId: String)

    @Query("SELECT * FROM noc_directional_links ORDER BY label ASC")
    fun observeAllLinks(): Flow<List<NocDirectionalLinkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLink(entity: NocDirectionalLinkEntity)

    @Query("DELETE FROM noc_directional_links WHERE id = :id AND companyId = :companyId")
    suspend fun deleteLink(id: String, companyId: String)

    // --- Sectors ---
    @Query("SELECT * FROM noc_sectors ORDER BY name ASC")
    fun observeAllSectors(): Flow<List<NocSectorEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSector(entity: NocSectorEntity)

    @Query("DELETE FROM noc_sectors WHERE id = :id AND companyId = :companyId")
    suspend fun deleteSector(id: String, companyId: String)

    // --- Nodes ---
    @Query("SELECT * FROM noc_nodes ORDER BY name ASC")
    fun observeAllNodes(): Flow<List<NocNodeEntity>>

    @Query("SELECT * FROM noc_nodes WHERE companyId = :companyId ORDER BY name ASC")
    suspend fun getNodesByCompany(companyId: String): List<NocNodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNode(entity: NocNodeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNodes(entities: List<NocNodeEntity>)

    @Query("DELETE FROM noc_nodes WHERE id = :id AND companyId = :companyId")
    suspend fun deleteNode(id: String, companyId: String)

    // --- Subscriber Bindings ---
    @Query("SELECT * FROM noc_subscriber_bindings")
    fun observeAllSubscriberBindings(): Flow<List<NocSubscriberBindingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscriberBinding(entity: NocSubscriberBindingEntity)

    @Query("DELETE FROM noc_subscriber_bindings WHERE subscriberId = :subscriberId AND companyId = :companyId")
    suspend fun deleteSubscriberBinding(subscriberId: String, companyId: String)

    // --- PPPoE Sessions ---
    @Query("SELECT * FROM noc_pppoe_sessions ORDER BY lastInterimMillis DESC")
    fun observeAllSessions(): Flow<List<PppoeSessionEntity>>

    @Query("SELECT * FROM noc_pppoe_sessions WHERE companyId = :company AND nasNodeId = :nas AND telemetrySource = 'ROUTEROS_API_RO'")
    suspend fun routerSessions(company: String, nas: String): List<PppoeSessionEntity>

    @Query("DELETE FROM noc_pppoe_sessions WHERE companyId = :company AND nasNodeId = :nas AND telemetrySource = 'ROUTEROS_API_RO'")
    suspend fun clearRouterSnapshot(company: String, nas: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSessions(entities: List<PppoeSessionEntity>)

    @Query("DELETE FROM noc_pppoe_sessions WHERE companyId = :companyId AND nasNodeId = :nasNodeId")
    suspend fun deleteSessionsForNas(companyId: String, nasNodeId: String)

    // --- Historical Telemetry ---
    @Query("SELECT * FROM (SELECT * FROM noc_telemetry_history WHERE nodeId NOT LIKE 'ppp:%' ORDER BY timestampMillis DESC LIMIT 600) UNION ALL SELECT * FROM (SELECT * FROM noc_telemetry_history WHERE nodeId LIKE 'ppp:%' ORDER BY timestampMillis DESC LIMIT 12000)")
    fun observeRecentTelemetry(): Flow<List<TelemetryPointEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTelemetryPoints(points: List<TelemetryPointEntity>)

    @Query("DELETE FROM noc_telemetry_history WHERE timestampMillis < :cutoffMillis")
    suspend fun pruneTelemetryOlderThan(cutoffMillis: Long)

    // --- Outages & Tunnels ---
    @Query("SELECT * FROM noc_outages ORDER BY startedAtMillis DESC")
    fun observeAllOutages(): Flow<List<NocOutageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOutages(entities: List<NocOutageEntity>)

    @Query("DELETE FROM noc_outages WHERE companyId = :companyId AND id NOT IN (:keepIds)")
    suspend fun deleteOutagesNotIn(companyId: String, keepIds: List<String>)

    @Query("DELETE FROM noc_outages WHERE companyId = :companyId")
    suspend fun deleteOutagesByCompany(companyId: String)

    @Query("SELECT * FROM noc_tunnels ORDER BY siteName ASC")
    fun observeAllTunnels(): Flow<List<SiteAgentTunnelEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTunnel(entity: SiteAgentTunnelEntity)

    @Query("DELETE FROM noc_tunnels WHERE id = :id AND companyId = :companyId")
    suspend fun deleteTunnel(id: String, companyId: String)

    // --- Encrypted Device Credentials ---
    @Query("SELECT * FROM noc_device_credentials ORDER BY lastUsedMillis DESC")
    fun observeAllCredentials(): Flow<List<DeviceCredentialEntity>>

    @Query("SELECT * FROM noc_device_credentials WHERE id = :id LIMIT 1")
    suspend fun getCredentialById(id: String): DeviceCredentialEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCredential(entity: DeviceCredentialEntity)

    @Query("DELETE FROM noc_device_credentials WHERE id = :id AND companyId = :companyId")
    suspend fun deleteCredential(id: String, companyId: String)

    // --- Phase 7B.4: Subscriber-device (CPE/ONT) credential profiles ---
    @Query("SELECT * FROM noc_cpe_credentials ORDER BY companyId ASC, family ASC, sortOrder ASC")
    fun observeAllCpeCredentials(): Flow<List<CpeCredentialEntity>>

    @Query("SELECT * FROM noc_cpe_credentials WHERE id = :id LIMIT 1")
    suspend fun getCpeCredentialById(id: String): CpeCredentialEntity?

    @Query("SELECT * FROM noc_cpe_credentials WHERE companyId = :companyId ORDER BY family ASC, sortOrder ASC")
    suspend fun getCpeCredentialsByCompany(companyId: String): List<CpeCredentialEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCpeCredential(entity: CpeCredentialEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCpeCredentials(entities: List<CpeCredentialEntity>)

    @Query("DELETE FROM noc_cpe_credentials WHERE id = :id AND companyId = :companyId")
    suspend fun deleteCpeCredential(id: String, companyId: String)

    // --- FTTH / ODN: OLTs, PON Ports, Splitters, Boxes, Box Ports, ONUs, Optical Readings ---
    @Query("SELECT * FROM noc_olts ORDER BY name ASC")
    fun observeAllOlts(): Flow<List<OltDeviceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOlt(entity: OltDeviceEntity)

    @Query("DELETE FROM noc_olts WHERE id = :id AND companyId = :companyId")
    suspend fun deleteOlt(id: String, companyId: String)

    @Query("SELECT * FROM noc_pon_ports ORDER BY slot ASC, port ASC")
    fun observeAllPonPorts(): Flow<List<PonPortEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPonPort(entity: PonPortEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPonPorts(entities: List<PonPortEntity>)

    @Query("DELETE FROM noc_pon_ports WHERE id = :id AND companyId = :companyId")
    suspend fun deletePonPort(id: String, companyId: String)

    @Query("SELECT * FROM noc_fiber_splitters ORDER BY level ASC, name ASC")
    fun observeAllSplitters(): Flow<List<FiberSplitterEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSplitter(entity: FiberSplitterEntity)

    @Query("DELETE FROM noc_fiber_splitters WHERE id = :id AND companyId = :companyId")
    suspend fun deleteSplitter(id: String, companyId: String)

    @Query("SELECT * FROM noc_distribution_boxes ORDER BY name ASC")
    fun observeAllDistributionBoxes(): Flow<List<DistributionBoxEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDistributionBox(entity: DistributionBoxEntity)

    @Query("DELETE FROM noc_distribution_boxes WHERE id = :id AND companyId = :companyId")
    suspend fun deleteDistributionBox(id: String, companyId: String)

    @Query("SELECT * FROM noc_box_ports ORDER BY portNumber ASC")
    fun observeAllBoxPorts(): Flow<List<DistributionBoxPortEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBoxPort(entity: DistributionBoxPortEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBoxPorts(entities: List<DistributionBoxPortEntity>)

    @Query("SELECT * FROM noc_onus ORDER BY onuIndex ASC, serialNumber ASC")
    fun observeAllOnus(): Flow<List<OnuDeviceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOnu(entity: OnuDeviceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOnus(entities: List<OnuDeviceEntity>)

    @Query("DELETE FROM noc_onus WHERE id = :id AND companyId = :companyId")
    suspend fun deleteOnu(id: String, companyId: String)

    @Query("SELECT * FROM noc_optical_readings ORDER BY timestampMillis DESC LIMIT 800")
    fun observeRecentOpticalReadings(): Flow<List<OpticalReadingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOpticalReadings(entities: List<OpticalReadingEntity>)

    // --- Tower Builder Levels & Device Placements ---
    @Query("SELECT * FROM noc_tower_levels ORDER BY levelNumber ASC")
    fun observeAllTowerLevels(): Flow<List<TowerLevelEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTowerLevel(entity: TowerLevelEntity)

    @Query("DELETE FROM noc_tower_levels WHERE id = :id AND companyId = :companyId")
    suspend fun deleteTowerLevel(id: String, companyId: String)

    @Query("SELECT * FROM noc_tower_placements ORDER BY heightMeters DESC, deviceName ASC")
    fun observeAllTowerPlacements(): Flow<List<TowerDevicePlacementEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTowerPlacement(entity: TowerDevicePlacementEntity)

    @Query("DELETE FROM noc_tower_placements WHERE id = :id AND companyId = :companyId")
    suspend fun deleteTowerPlacement(id: String, companyId: String)

    // --- Incident Links ---
    @Query("SELECT * FROM noc_incident_links ORDER BY createdAtMillis DESC")
    fun observeAllIncidentLinks(): Flow<List<IncidentLinkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIncidentLink(entity: IncidentLinkEntity)

    // --- Phase 5: Monitoring Profiles & Runs ---
    @Query("SELECT * FROM noc_monitoring_profiles ORDER BY updatedAtMillis DESC")
    fun observeAllMonitoringProfiles(): Flow<List<MonitoringProfileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMonitoringProfile(entity: MonitoringProfileEntity)

    @Query("DELETE FROM noc_monitoring_profiles WHERE id = :id AND companyId = :companyId")
    suspend fun deleteMonitoringProfile(id: String, companyId: String)

    @Query("SELECT * FROM noc_monitoring_runs ORDER BY startedAtMillis DESC LIMIT 200")
    fun observeRecentMonitoringRuns(): Flow<List<MonitoringRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMonitoringRun(entity: MonitoringRunEntity)

    @Query(
        "UPDATE noc_monitoring_runs SET state = 'FAILED', finishedAtMillis = :nowMillis, " +
            "summaryLog = summaryLog || ' [Interrupted on restart]' " +
            "WHERE (:companyId IS NULL OR companyId = :companyId) AND state = 'RUNNING'"
    )
    suspend fun markInterruptedRunsFailed(nowMillis: Long, companyId: String? = null): Int

    // --- Phase 5: Persistent Alerts, Timeline & Maintenance Windows ---
    @Query("SELECT * FROM noc_alert_records ORDER BY lastTriggeredMillis DESC")
    fun observeAllAlertRecords(): Flow<List<AlertRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlertRecord(entity: AlertRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlertRecords(entities: List<AlertRecordEntity>)

    @Query("SELECT * FROM noc_alert_timeline ORDER BY timestampMillis DESC LIMIT 400")
    fun observeRecentAlertTimeline(): Flow<List<AlertTimelineEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlertTimelineEvent(entity: AlertTimelineEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlertTimelineEvents(entities: List<AlertTimelineEntity>)

    @Query("SELECT * FROM noc_maintenance_windows ORDER BY startsAtMillis DESC")
    fun observeAllMaintenanceWindows(): Flow<List<MaintenanceWindowEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMaintenanceWindow(entity: MaintenanceWindowEntity)

    @Query("DELETE FROM noc_maintenance_windows WHERE id = :id AND companyId = :companyId")
    suspend fun deleteMaintenanceWindow(id: String, companyId: String)

    // --- Phase 5: Preventive Maintenance & Device Inspections ---
    @Query("SELECT * FROM noc_preventive_schedules ORDER BY nextDueMillis ASC")
    fun observeAllPreventiveSchedules(): Flow<List<PreventiveMaintenanceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPreventiveSchedule(entity: PreventiveMaintenanceEntity)

    @Query("DELETE FROM noc_preventive_schedules WHERE id = :id AND companyId = :companyId")
    suspend fun deletePreventiveSchedule(id: String, companyId: String)

    @Query("SELECT * FROM noc_device_inspections ORDER BY inspectedAtMillis DESC LIMIT 300")
    fun observeRecentDeviceInspections(): Flow<List<DeviceInspectionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeviceInspection(entity: DeviceInspectionEntity)
}
