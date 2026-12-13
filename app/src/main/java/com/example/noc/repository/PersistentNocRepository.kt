package com.example.noc.repository

import com.example.core.security.ProductionReadOnlyGuard
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.example.data.model.NetworkDevice
import com.example.data.model.Subscriber
import com.example.noc.data.local.DeviceCredentialEntity
import com.example.noc.data.local.NocDao
import com.example.noc.data.local.toDomain
import com.example.noc.data.local.toEntity
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.engine.AlertAndMaintenanceEngine
import com.example.noc.engine.ParsedNocBackupPayload
import com.example.noc.engine.RootCauseAnalyzer
import com.example.noc.engine.SubscriberAssociationEngine
import com.example.noc.model.AlertRecord
import com.example.noc.model.AlertTimelineEvent
import com.example.noc.model.DataFreshness
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.DeviceInspectionRecord
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxPort
import com.example.noc.model.FiberSplitter
import com.example.noc.model.IncidentLinkRecord
import com.example.noc.model.MaintenanceWindow
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.MonitoringRunRecord
import com.example.noc.model.NocDirectionalLink
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocOutage
import com.example.noc.model.NocPop
import com.example.noc.model.NocRegion
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.OutageStatus
import com.example.noc.model.PonPort
import com.example.noc.model.PppoeSession
import com.example.noc.model.PreventiveMaintenanceSchedule
import com.example.noc.model.SiteAgentTunnel
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetrySource
import com.example.noc.model.TowerDevicePlacement
import com.example.noc.model.TowerLevel
import com.example.noc.security.KeystoreCredentialVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * Persistent Room-backed NOC repository strictly isolated per companyId.
 * Keeps real measured/cached data separate from NocLocalEngine's Synthetic Demo Mode.
 */
class PersistentNocRepository(
    private val dao: NocDao,
    private val database: RoomDatabase? = null
) {

    suspend fun recoverInterruptedRuns(
        nowMillis: Long = System.currentTimeMillis(),
        companyId: String? = null
    ): Int = dao.markInterruptedRunsFailed(nowMillis = nowMillis, companyId = companyId)

    @Suppress("UNCHECKED_CAST")
    fun observeLiveSnapshot(): Flow<NocSnapshot> {
        val partA = combine(
            dao.observeAllRegions(),
            dao.observeAllPops(),
            dao.observeAllSites(),
            dao.observeAllLinks(),
            dao.observeAllSectors()
        ) { r, p, s, l, sec -> listOf(r, p, s, l, sec) }

        val partB = combine(
            dao.observeAllNodes(),
            dao.observeAllSubscriberBindings(),
            dao.observeAllSessions(),
            dao.observeRecentTelemetry(),
            dao.observeAllOutages()
        ) { n, b, sess, tel, out -> listOf(n, b, sess, tel, out) }

        val partC = combine(
            dao.observeAllOlts(),
            dao.observeAllPonPorts(),
            dao.observeAllSplitters(),
            dao.observeAllDistributionBoxes(),
            dao.observeAllBoxPorts()
        ) { olts, pons, spl, boxes, ports -> listOf(olts, pons, spl, boxes, ports) }

        val partD = combine(
            dao.observeAllOnus(),
            dao.observeRecentOpticalReadings(),
            dao.observeAllTowerLevels(),
            dao.observeAllTowerPlacements(),
            dao.observeAllIncidentLinks()
        ) { onus, readings, levels, placements, incidents -> listOf(onus, readings, levels, placements, incidents) }

        val partE = combine(
            dao.observeAllMonitoringProfiles(),
            dao.observeRecentMonitoringRuns(),
            dao.observeAllAlertRecords(),
            dao.observeRecentAlertTimeline(),
            dao.observeAllMaintenanceWindows()
        ) { profs, runs, alerts, timeline, windows -> listOf(profs, runs, alerts, timeline, windows) }

        val partF = combine(
            dao.observeAllPreventiveSchedules(),
            dao.observeRecentDeviceInspections()
        ) { prev, insp -> listOf(prev, insp) }

        val infraFlow = combine(partA, partB, dao.observeAllTunnels(), dao.observeAllCredentials(), dao.observeAllCpeCredentials()) { a, b, tunnels, creds, cpeCreds ->
            listOf(a, b, tunnels, creds, cpeCreds)
        }
        val phase5Flow = combine(partE, partF) { e, f -> e + f }

        return combine(infraFlow, partC, partD, phase5Flow) { infra, c, d, p5 ->
            val a = infra[0] as List<Any?>
            val b = infra[1] as List<Any?>
            val tunnels = infra[2] as List<com.example.noc.data.local.SiteAgentTunnelEntity>
            val creds = infra[3] as List<DeviceCredentialEntity>
            val cpeCreds = infra[4] as List<com.example.noc.data.local.CpeCredentialEntity>
            val now = System.currentTimeMillis()
            val sites = (a[2] as List<com.example.noc.data.local.NocSiteEntity>).map { it.toDomain() }
            val nodes = (b[0] as List<com.example.noc.data.local.NocNodeEntity>).map { entity ->
                refreshNodeFreshness(entity.toDomain(), now)
            }
            val sessions = (b[2] as List<com.example.noc.data.local.PppoeSessionEntity>).map { entity ->
                refreshSessionFreshness(entity.toDomain(), now)
            }
            val olts = (c[0] as List<com.example.noc.data.local.OltDeviceEntity>).map { it.toDomain() }
            val pons = (c[1] as List<com.example.noc.data.local.PonPortEntity>).map { it.toDomain() }
            val splitters = (c[2] as List<com.example.noc.data.local.FiberSplitterEntity>).map { it.toDomain() }
            val boxes = (c[3] as List<com.example.noc.data.local.DistributionBoxEntity>).map { it.toDomain() }
            val boxPorts = (c[4] as List<com.example.noc.data.local.DistributionBoxPortEntity>).map { it.toDomain() }
            val onus = (d[0] as List<com.example.noc.data.local.OnuDeviceEntity>).map { it.toDomain() }
            val opticalReadings = (d[1] as List<com.example.noc.data.local.OpticalReadingEntity>).map { it.toDomain() }
                .sortedBy { it.timestampMillis }
            val towerLevels = (d[2] as List<com.example.noc.data.local.TowerLevelEntity>).map { it.toDomain() }
            val towerPlacements = (d[3] as List<com.example.noc.data.local.TowerDevicePlacementEntity>).map { it.toDomain() }
            val incidentLinks = (d[4] as List<com.example.noc.data.local.IncidentLinkEntity>).map { it.toDomain() }

            val monitoringProfiles = (p5[0] as List<com.example.noc.data.local.MonitoringProfileEntity>).map { it.toDomain() }
            val monitoringRuns = (p5[1] as List<com.example.noc.data.local.MonitoringRunEntity>).map { it.toDomain() }
            val alertRecords = (p5[2] as List<com.example.noc.data.local.AlertRecordEntity>).map { it.toDomain() }
            val alertTimeline = (p5[3] as List<com.example.noc.data.local.AlertTimelineEntity>).map { it.toDomain() }
            val maintenanceWindows = (p5[4] as List<com.example.noc.data.local.MaintenanceWindowEntity>).map { it.toDomain() }
            val preventiveSchedules = (p5[5] as List<com.example.noc.data.local.PreventiveMaintenanceEntity>).map { it.toDomain() }
            val deviceInspections = (p5[6] as List<com.example.noc.data.local.DeviceInspectionEntity>).map { it.toDomain() }

            NocSnapshot(
                workspaceMode = NocWorkspaceMode.LIVE_PERSISTENT,
                regions = (a[0] as List<com.example.noc.data.local.NocRegionEntity>).map { it.toDomain() },
                pops = (a[1] as List<com.example.noc.data.local.NocPopEntity>).map { it.toDomain() },
                sites = sites,
                directionalLinks = (a[3] as List<com.example.noc.data.local.NocDirectionalLinkEntity>).map { it.toDomain() },
                sectors = (a[4] as List<com.example.noc.data.local.NocSectorEntity>).map { it.toDomain() },
                nodes = nodes,
                subscriberBindings = (b[1] as List<com.example.noc.data.local.NocSubscriberBindingEntity>).map { it.toDomain() },
                sessions = sessions,
                telemetryHistory = (b[3] as List<com.example.noc.data.local.TelemetryPointEntity>).map { it.toDomain() }.sortedBy { it.timestampMillis },
                outages = (b[4] as List<com.example.noc.data.local.NocOutageEntity>).map { it.toDomain() },
                tunnels = tunnels.map { it.toDomain() },
                credentialProfiles = creds.map { it.toDomain() },
                cpeCredentialProfiles = cpeCreds.map { it.toDomain() },
                syntheticBannerEnabled = false,
                lastEngineSweepMillis = now,
                olts = olts,
                ponPorts = pons,
                splitters = splitters,
                distributionBoxes = boxes,
                boxPorts = boxPorts,
                onus = onus,
                opticalReadings = opticalReadings,
                towerLevels = towerLevels,
                towerPlacements = towerPlacements,
                incidentLinks = incidentLinks,
                monitoringProfiles = monitoringProfiles,
                monitoringRuns = monitoringRuns,
                alertRecords = alertRecords,
                alertTimeline = alertTimeline,
                maintenanceWindows = maintenanceWindows,
                preventiveSchedules = preventiveSchedules,
                deviceInspections = deviceInspections
            )
        }
    }

    suspend fun saveRegion(region: NocRegion) = dao.upsertRegion(region.toEntity())
    suspend fun deleteRegion(id: String, companyId: String) = dao.deleteRegion(id, companyId)

    suspend fun savePop(pop: NocPop) = dao.upsertPop(pop.toEntity())
    suspend fun deletePop(id: String, companyId: String) = dao.deletePop(id, companyId)

    suspend fun saveSite(site: NocSite) = dao.upsertSite(site.toEntity())
    suspend fun deleteSite(id: String, companyId: String) = dao.deleteSite(id, companyId)

    suspend fun saveLink(link: NocDirectionalLink) = dao.upsertLink(link.toEntity())
    suspend fun deleteLink(id: String, companyId: String) = dao.deleteLink(id, companyId)

    suspend fun saveSector(sector: NocSector) = dao.upsertSector(sector.toEntity())
    suspend fun deleteSector(id: String, companyId: String) = dao.deleteSector(id, companyId)

    suspend fun saveNode(node: NocNode, companySubscribers: List<Subscriber> = emptyList()) {
        val liveNode = if (node.telemetrySource == TelemetrySource.SYNTHETIC_DEMO) {
            node.copy(telemetrySource = TelemetrySource.LAN_ICMP_TCP)
        } else {
            node
        }
        dao.upsertNode(liveNode.toEntity())
        recomputeCompanyRca(liveNode.companyId, companySubscribers)
    }

    suspend fun deleteNode(id: String, companyId: String, companySubscribers: List<Subscriber> = emptyList()) {
        dao.deleteNode(id, companyId)
        recomputeCompanyRca(companyId, companySubscribers)
    }

    suspend fun saveSubscriberBinding(binding: NocSubscriberBinding) {
        dao.upsertSubscriberBinding(binding.toEntity())
    }

    suspend fun deleteSubscriberBinding(subscriberId: String, companyId: String) {
        dao.deleteSubscriberBinding(subscriberId, companyId)
    }

    suspend fun saveTunnel(tunnel: SiteAgentTunnel, companySubscribers: List<Subscriber> = emptyList()) {
        dao.upsertTunnel(tunnel.toEntity())
        recomputeCompanyRca(tunnel.companyId, companySubscribers)
    }

    // --- Phase 4 FTTH / ODN CRUD ---
    suspend fun saveOlt(olt: OltDevice, companySubscribers: List<Subscriber> = emptyList()) {
        dao.upsertOlt(olt.toEntity())
        recomputeCompanyRca(olt.companyId, companySubscribers)
    }

    suspend fun deleteOlt(id: String, companyId: String, companySubscribers: List<Subscriber> = emptyList()) {
        dao.deleteOlt(id, companyId)
        recomputeCompanyRca(companyId, companySubscribers)
    }

    suspend fun savePonPort(port: PonPort, companySubscribers: List<Subscriber> = emptyList()) {
        dao.upsertPonPort(port.toEntity())
        recomputeCompanyRca(port.companyId, companySubscribers)
    }

    suspend fun savePonPorts(ports: List<PonPort>, companySubscribers: List<Subscriber> = emptyList()) {
        if (ports.isEmpty()) return
        dao.upsertPonPorts(ports.map { it.toEntity() })
        recomputeCompanyRca(ports.first().companyId, companySubscribers)
    }

    suspend fun saveSplitter(splitter: FiberSplitter) {
        dao.upsertSplitter(splitter.toEntity())
    }

    suspend fun deleteSplitter(id: String, companyId: String) = dao.deleteSplitter(id, companyId)

    suspend fun saveDistributionBox(box: DistributionBox, companySubscribers: List<Subscriber> = emptyList()) {
        dao.upsertDistributionBox(box.toEntity())
        recomputeCompanyRca(box.companyId, companySubscribers)
    }

    suspend fun deleteDistributionBox(id: String, companyId: String, companySubscribers: List<Subscriber> = emptyList()) {
        dao.deleteDistributionBox(id, companyId)
        recomputeCompanyRca(companyId, companySubscribers)
    }

    suspend fun saveBoxPort(port: DistributionBoxPort) {
        dao.upsertBoxPort(port.toEntity())
    }

    suspend fun saveBoxPorts(ports: List<DistributionBoxPort>) {
        if (ports.isNotEmpty()) dao.upsertBoxPorts(ports.map { it.toEntity() })
    }

    suspend fun saveOnu(onu: OnuDevice, companySubscribers: List<Subscriber> = emptyList()) {
        dao.upsertOnu(onu.toEntity())
        recomputeCompanyRca(onu.companyId, companySubscribers)
    }

    suspend fun saveOnusAndOpticalSamples(
        companyId: String,
        onus: List<OnuDevice>,
        samples: List<OpticalReadingSample>,
        companySubscribers: List<Subscriber> = emptyList()
    ) {
        if (onus.isNotEmpty()) dao.upsertOnus(onus.map { it.toEntity() })
        if (samples.isNotEmpty()) dao.insertOpticalReadings(samples.map { it.toEntity() })
        recomputeCompanyRca(companyId, companySubscribers)
    }

    suspend fun deleteOnu(id: String, companyId: String, companySubscribers: List<Subscriber> = emptyList()) {
        dao.deleteOnu(id, companyId)
        recomputeCompanyRca(companyId, companySubscribers)
    }

    // --- Phase 4 Tower Builder CRUD ---
    suspend fun saveTowerLevel(level: TowerLevel) {
        dao.upsertTowerLevel(level.toEntity())
    }

    suspend fun deleteTowerLevel(id: String, companyId: String) = dao.deleteTowerLevel(id, companyId)

    suspend fun saveTowerPlacement(placement: TowerDevicePlacement) {
        dao.upsertTowerPlacement(placement.toEntity())
    }

    suspend fun deleteTowerPlacement(id: String, companyId: String) = dao.deleteTowerPlacement(id, companyId)

    // --- Phase 4 Incident Link persistence ---
    suspend fun saveIncidentLink(link: IncidentLinkRecord) {
        dao.upsertIncidentLink(link.toEntity())
    }

    // --- Phase 5 Monitoring Profiles, Runs, Alerts, Maintenance Windows, Preventive & Inspections ---
    suspend fun saveMonitoringProfile(profile: MonitoringProfile) {
        dao.upsertMonitoringProfile(profile.toEntity())
    }

    suspend fun deleteMonitoringProfile(id: String, companyId: String) =
        dao.deleteMonitoringProfile(id, companyId)

    suspend fun saveMonitoringRun(run: MonitoringRunRecord) {
        dao.upsertMonitoringRun(run.toEntity())
    }

    suspend fun saveMaintenanceWindow(window: MaintenanceWindow) {
        dao.upsertMaintenanceWindow(window.toEntity())
    }

    suspend fun deleteMaintenanceWindow(id: String, companyId: String) =
        dao.deleteMaintenanceWindow(id, companyId)

    suspend fun savePreventiveSchedule(schedule: PreventiveMaintenanceSchedule) {
        dao.upsertPreventiveSchedule(schedule.toEntity())
    }

    suspend fun deletePreventiveSchedule(id: String, companyId: String) =
        dao.deletePreventiveSchedule(id, companyId)

    suspend fun recordDeviceInspection(record: DeviceInspectionRecord) {
        dao.insertDeviceInspection(record.toEntity())
    }

    suspend fun syncCompanyAlerts(
        companyId: String,
        subscribers: List<Subscriber> = emptyList(),
        profileOverride: MonitoringProfile? = null
    ) {
        val snap = observeLiveSnapshot().first()
        val scoped = snap.copy(
            nodes = snap.nodes.filter { it.companyId == companyId },
            outages = snap.outages.filter { it.companyId == companyId },
            onus = snap.onus.filter { it.companyId == companyId },
            ponPorts = snap.ponPorts.filter { it.companyId == companyId },
            sectors = snap.sectors.filter { it.companyId == companyId },
            olts = snap.olts.filter { it.companyId == companyId },
            sites = snap.sites.filter { it.companyId == companyId }
        )
        val activeProfile = profileOverride
            ?: snap.monitoringProfiles.firstOrNull { it.companyId == companyId && it.active }
        val result = AlertAndMaintenanceEngine.evaluateAndSyncAlerts(
            companyId = companyId,
            snapshot = scoped,
            existingAlerts = snap.alertRecords.filter { it.companyId == companyId },
            windows = snap.maintenanceWindows.filter { it.companyId == companyId },
            profile = activeProfile
        )
        if (result.updatedAlerts.isNotEmpty()) {
            dao.upsertAlertRecords(result.updatedAlerts.map { it.toEntity() })
        }
        if (result.newTimelineEvents.isNotEmpty()) {
            dao.insertAlertTimelineEvents(result.newTimelineEvents.map { it.toEntity() })
        }
    }

    suspend fun acknowledgeAlert(companyId: String, alertId: String, actor: String) {
        val target = dao.observeAllAlertRecords().first().firstOrNull { it.id == alertId && it.companyId == companyId }?.toDomain()
            ?: return
        val (updated, evt) = AlertAndMaintenanceEngine.acknowledgeAlert(target, actor)
        dao.upsertAlertRecord(updated.toEntity())
        dao.insertAlertTimelineEvent(evt.toEntity())
    }

    suspend fun escalateAlert(
        companyId: String,
        alertId: String,
        actor: String,
        linkedTaskId: String? = null,
        assigneeId: String? = null,
        assigneeName: String? = null
    ) {
        val target = dao.observeAllAlertRecords().first().firstOrNull { it.id == alertId && it.companyId == companyId }?.toDomain()
            ?: return
        val (updated, evt) = AlertAndMaintenanceEngine.escalateAlert(
            alert = target,
            actor = actor,
            linkedTaskId = linkedTaskId ?: target.linkedTaskId,
            assigneeId = assigneeId ?: target.assigneeId,
            assigneeName = assigneeName ?: target.assigneeName
        )
        dao.upsertAlertRecord(updated.toEntity())
        dao.insertAlertTimelineEvent(evt.toEntity())
    }

    suspend fun resolveAlert(companyId: String, alertId: String, actor: String) {
        val target = dao.observeAllAlertRecords().first().firstOrNull { it.id == alertId && it.companyId == companyId }?.toDomain()
            ?: return
        val (updated, evt) = AlertAndMaintenanceEngine.resolveAlert(target, actor)
        dao.upsertAlertRecord(updated.toEntity())
        dao.insertAlertTimelineEvent(evt.toEntity())
    }

    /**
     * Atomic company-scoped restore: preserves existing credentials & Keystore material untouched,
     * and upserts only entities scoped to payload.companyId inside a Room transaction so an
     * interrupted restore rolls back cleanly without affecting existing data or other tenants.
     */
    suspend fun restoreCompanyBackupPayload(
        payload: ParsedNocBackupPayload,
        failAfterCount: Int? = null
    ): Int {
        suspend fun performRestore(): Int {
            val cid = payload.companyId
            var count = 0
            fun checkInterrupt() {
                if (failAfterCount != null && count >= failAfterCount) {
                    throw IllegalStateException("Interrupted restore at entity #$count")
                }
            }
            payload.regions.forEach { dao.upsertRegion(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.pops.forEach { dao.upsertPop(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.sites.forEach { dao.upsertSite(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.directionalLinks.forEach { dao.upsertLink(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.sectors.forEach { dao.upsertSector(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.nodes.forEach { dao.upsertNode(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.subscriberBindings.forEach { dao.upsertSubscriberBinding(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.olts.forEach { dao.upsertOlt(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.ponPorts.forEach { dao.upsertPonPort(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.splitters.forEach { dao.upsertSplitter(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.distributionBoxes.forEach { dao.upsertDistributionBox(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.boxPorts.forEach { dao.upsertBoxPort(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.onus.forEach { dao.upsertOnu(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.towerLevels.forEach { dao.upsertTowerLevel(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.towerPlacements.forEach { dao.upsertTowerPlacement(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.incidentLinks.forEach { dao.upsertIncidentLink(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.monitoringProfiles.forEach { dao.upsertMonitoringProfile(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.maintenanceWindows.forEach { dao.upsertMaintenanceWindow(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.preventiveSchedules.forEach { dao.upsertPreventiveSchedule(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.deviceInspections.forEach { dao.insertDeviceInspection(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.alertRecords.forEach { dao.upsertAlertRecord(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            payload.alertTimeline.forEach { dao.insertAlertTimelineEvent(it.copy(companyId = cid).toEntity()); count++; checkInterrupt() }
            return count
        }

        return if (database != null) {
            database.withTransaction { performRestore() }
        } else {
            performRestore()
        }
    }

    suspend fun saveCredentialProfile(
        id: String,
        companyId: String,
        label: String,
        host: String,
        port: Int,
        protocol: ManagementProtocol,
        username: String,
        plaintextSecret: String,
        snmpPrivProtocol: String = "NONE",
        readOnlyEnforced: Boolean = true,
        sshHostKeyPin: String = ""
    ): DeviceCredentialProfile {
        val existing = if (id.isNotBlank()) dao.getCredentialById(id) else null
        require(readOnlyEnforced && companyId.isNotBlank() && port in 1..65535)
        require(existing == null || existing.companyId == companyId)
        val sameBinding = existing != null && existing.readOnlyEnforced &&
            existing.host.equals(host.trim(), true) && existing.port == port &&
            existing.protocol == protocol.name && existing.username == username.trim() &&
            existing.sshHostKeyPin == sshHostKeyPin
        val encrypted = if (plaintextSecret.isNotBlank()) {
            KeystoreCredentialVault.encryptSecret(plaintextSecret)
        } else {
            if (sameBinding) existing.encryptedSecret.orEmpty() else ""
        }
        require(!com.example.noc.config.DeviceConfigValidation.requiresSecret(protocol) || encrypted.isNotEmpty())
        val entity = DeviceCredentialEntity(
            id = id.ifBlank { "cred_${UUID.randomUUID().toString().take(8)}" },
            companyId = companyId,
            label = label.trim().ifBlank { "${protocol.labelEn} @ $host" },
            host = host.trim(),
            port = port,
            protocol = protocol.name,
            username = username.trim(),
            encryptedSecret = encrypted,
            snmpPrivProtocol = snmpPrivProtocol,
            sshHostKeyPin = sshHostKeyPin,
            readOnlyEnforced = readOnlyEnforced,
            lastUsedMillis = System.currentTimeMillis()
        )
        dao.upsertCredential(entity)
        return entity.toDomain()
    }

    suspend fun resolveDecryptedSecret(profile: DeviceCredentialProfile): String {
        val entity = dao.getCredentialById(profile.id) ?: return ""
        val current = entity.toDomain()
        if (!profile.readOnlyEnforced || !ProductionReadOnlyGuard.matchesProfile(
                current, profile.companyId, profile.host, profile.protocol, profile.port
            ) || current.username != profile.username || current.sshHostKeyPin != profile.sshHostKeyPin) return ""
        return KeystoreCredentialVault.decryptSecret(entity.encryptedSecret)
    }

    suspend fun deleteCredential(id: String, companyId: String) = dao.deleteCredential(id, companyId)

    // --- Phase 7B.4: subscriber-device (CPE/ONT) credential profiles ---
    suspend fun saveCpeCredentialProfile(
        id: String,
        companyId: String,
        family: com.example.noc.model.CpeCredentialFamily,
        username: String,
        plaintextSecret: String,
        sortOrder: Int? = null,
        label: String = "",
        apiEnabled: Boolean = true,
        apiPort: Int = 8728,
        apiUseTls: Boolean = false
    ): com.example.noc.model.CpeCredentialProfile {
        val existing = if (id.isNotBlank()) dao.getCpeCredentialById(id) else null
        require(existing == null || existing.companyId == companyId)
        val sameBinding = existing != null && existing.family == family.name &&
            existing.username == (if (family.isPasswordOnly) "" else username.trim())
        val encrypted = if (plaintextSecret.isNotBlank()) {
            KeystoreCredentialVault.encryptSecret(plaintextSecret)
        } else {
            if (sameBinding) existing.encryptedSecret.orEmpty() else ""
        }
        val resolvedOrder = sortOrder ?: existing?.sortOrder
            ?: ((dao.getCpeCredentialsByCompany(companyId).filter { it.family == family.name }.maxOfOrNull { it.sortOrder } ?: -1) + 1)
        val entity = com.example.noc.model.CpeCredentialProfile(
            id = id.ifBlank { "cpe_${java.util.UUID.randomUUID().toString().take(10)}" },
            companyId = companyId, family = family,
            username = if (family.isPasswordOnly) "" else username.trim(),
            hasStoredSecret = encrypted.isNotBlank(),
            sortOrder = resolvedOrder, label = label.trim(),
            apiEnabled = apiEnabled, apiPort = apiPort.coerceIn(1, 65535), apiUseTls = apiUseTls
        ).toEntity(encrypted)
        dao.upsertCpeCredential(entity)
        return entity.toDomain()
    }

    suspend fun deleteCpeCredentialProfile(id: String, companyId: String) =
        dao.deleteCpeCredential(id, companyId)

    /** Persist explicit user order for one family (ids must already belong to company+family). */
    suspend fun reorderCpeCredentialProfiles(companyId: String, family: com.example.noc.model.CpeCredentialFamily, orderedIds: List<String>) {
        val current = dao.getCpeCredentialsByCompany(companyId).filter { it.family == family.name }
        val byId = current.associateBy { it.id }
        val unknowns = orderedIds.filter { it !in byId }
        require(unknowns.isEmpty()) { "CPE reorder contains foreign/unknown profiles: $unknowns" }
        val updated = orderedIds.mapIndexedNotNull { idx, pid -> byId[pid]?.copy(sortOrder = idx) }
        if (updated.isNotEmpty()) dao.upsertCpeCredentials(updated)
    }

    suspend fun resolveCpeSecret(profileId: String): String {
        val entity = dao.getCpeCredentialById(profileId) ?: return ""
        return KeystoreCredentialVault.decryptSecret(entity.encryptedSecret)
    }

    /**
     * Explicitly-authorized selection ONLY: returns the profile when (and only when)
     * the caller names its id and it matches company+family. There is deliberately
     * NO iterate/fallback/cycling API — one named profile, one attempt, no lockout risk.
     */
    suspend fun resolveExplicitCpeProfile(
        companyId: String,
        family: com.example.noc.model.CpeCredentialFamily,
        profileId: String
    ): Pair<com.example.noc.model.CpeCredentialProfile, String>? {
        if (profileId.isBlank()) return null
        val entity = dao.getCpeCredentialById(profileId) ?: return null
        if (entity.companyId != companyId || entity.family != family.name) return null
        return entity.toDomain() to KeystoreCredentialVault.decryptSecret(entity.encryptedSecret)
    }

    /** Only replaces this NAS's measured RouterOS cache. No subscriber or topology writes. */
    suspend fun recordRouterSnapshot(
        company: String, nas: String, sessions: List<PppoeSession>,
        bundle: com.example.noc.adapters.MikroTikTelemetryBundle, subscribers: List<Subscriber>,
        observedAt: Long
    ): Int {
        if ("active sessions unavailable" in bundle.unsupportedFeatures) return 0
        suspend fun store(): Int {
            val old = dao.routerSessions(company, nas).map { it.toDomain() }
            if (old.any { it.lastInterimMillis > observedAt }) return 0
            val rows = com.example.noc.engine.RouterSubscriberTraffic.snapshot(
                company, nas, sessions, bundle.interfaces, subscribers, old
            )
            dao.clearRouterSnapshot(company, nas)
            if (rows.isNotEmpty()) dao.upsertSessions(rows.map { it.session.toEntity() })
            val points = rows.mapNotNull { it.rate }.map {
                it.toEntity(id = "rate_${it.nodeId}_${it.timestampMillis}", companyId = company)
            }
            if (points.isNotEmpty()) {
                dao.insertTelemetryPoints(points)
                dao.pruneTelemetryOlderThan(observedAt - 7L * 86_400_000L)
            }
            return points.size
        }
        return if (database != null) database.withTransaction { store() } else store()
    }

    suspend fun recordMeasuredTelemetry(
        companyId: String,
        updatedNodes: List<NocNode>,
        points: List<TelemetryPoint>,
        measuredSessions: List<PppoeSession> = emptyList(),
        companySubscribers: List<Subscriber> = emptyList(),
        replaceNasSessionsForNodeId: String? = null
    ) {
        val now = System.currentTimeMillis()
        if (updatedNodes.isNotEmpty()) {
            dao.upsertNodes(updatedNodes.map { it.copy(companyId = companyId, lastPollMillis = now).toEntity() })
        }
        if (points.isNotEmpty()) {
            dao.insertTelemetryPoints(
                points.mapIndexed { idx, pt ->
                    pt.toEntity(id = "tp_${pt.nodeId}_${now}_$idx", companyId = companyId)
                }
            )
            dao.pruneTelemetryOlderThan(now - 7L * 86_400_000L)
        }
        if (replaceNasSessionsForNodeId != null) {
            dao.deleteSessionsForNas(companyId, replaceNasSessionsForNodeId)
        }
        if (measuredSessions.isNotEmpty()) {
            val entities = measuredSessions.map { sess ->
                val matchedSub = companySubscribers.firstOrNull {
                    it.username.equals(sess.username, ignoreCase = true) || it.id == sess.subscriberId
                }
                sess.copy(
                    companyId = companyId,
                    subscriberId = matchedSub?.id ?: sess.subscriberId,
                    subscriberName = matchedSub?.fullName ?: sess.subscriberName
                ).toEntity()
            }
            dao.upsertSessions(entities)
            entities.forEach { se ->
                if (se.subscriberId.isNotBlank()) {
                    val currentBindings = dao.observeAllSubscriberBindings().first()
                    val existing = currentBindings.firstOrNull { it.companyId == companyId && it.subscriberId == se.subscriberId }
                    dao.upsertSubscriberBinding(
                        NocSubscriberBinding(
                            id = existing?.id ?: "bind_${se.subscriberId}",
                            companyId = companyId,
                            subscriberId = se.subscriberId,
                            siteId = existing?.siteId ?: se.siteId.ifBlank { null },
                            sectorId = existing?.sectorId ?: se.sectorId,
                            nodeId = existing?.nodeId ?: se.nasNodeId.ifBlank { null },
                            networkDeviceId = existing?.networkDeviceId,
                            ontSerialOrMac = existing?.ontSerialOrMac?.ifBlank { se.callingStationMac } ?: se.callingStationMac,
                            lastMeasuredRxMbps = existing?.lastMeasuredRxMbps ?: 0.0,
                            lastMeasuredTxMbps = existing?.lastMeasuredTxMbps ?: 0.0,
                            lastMeasuredAtMillis = now,
                            freshness = DataFreshness.MEASURED,
                            ponPortId = existing?.ponPortId,
                            distributionBoxId = existing?.distributionBoxId,
                            boxPortNumber = existing?.boxPortNumber,
                            onuId = existing?.onuId,
                            pppoeSessionId = se.sessionId,
                            pppoeUsername = se.username
                        ).toEntity()
                    )
                }
            }
        }
        recomputeCompanyRca(companyId, companySubscribers)
    }

    suspend fun acknowledgeOutage(companyId: String, outageId: String, actorName: String) {
        val current = dao.observeAllOutages().first().filter { it.companyId == companyId }
        val updated = current.map {
            if (it.id == outageId) it.copy(status = OutageStatus.ACKNOWLEDGED.name, acknowledgedBy = actorName) else it
        }
        dao.upsertOutages(updated)
    }

    suspend fun saveOutage(outage: NocOutage) {
        dao.upsertOutages(listOf(outage.toEntity()))
    }

    suspend fun resolveOutage(companyId: String, outageId: String) {
        val current = dao.observeAllOutages().first().filter { it.companyId == companyId }
        val updated = current.map {
            if (it.id == outageId) it.copy(status = OutageStatus.RESOLVED.name, resolvedAtMillis = System.currentTimeMillis()) else it
        }
        dao.upsertOutages(updated)
    }

    suspend fun linkOutageTask(companyId: String, outageId: String, taskId: String, notificationId: String? = null) {
        val current = dao.observeAllOutages().first().filter { it.companyId == companyId }
        val updated = current.map { o ->
            if (o.id == outageId) {
                val joinedNotifs = listOfNotNull(o.notificationIdsJoined?.takeIf { it.isNotBlank() }, notificationId)
                    .flatMap { it.split("|") }
                    .distinct()
                    .joinToString("|")
                    .ifBlank { null }
                o.copy(linkedTaskId = taskId, status = OutageStatus.INVESTIGATING.name, notificationIdsJoined = joinedNotifs)
            } else o
        }
        dao.upsertOutages(updated)
    }

    suspend fun syncLinkedErpDevices(companyId: String, networkDevices: List<NetworkDevice>, subscribers: List<Subscriber>) {
        val nodes = dao.getNodesByCompany(companyId).map { it.toDomain() }
        if (nodes.isEmpty()) return
        val devById = networkDevices.filter { it.companyId == companyId }.associateBy { it.id }
        val changed = nodes.mapNotNull { n ->
            val dev = n.linkedNetworkDeviceId?.let { devById[it] } ?: return@mapNotNull null
            n.copy(
                rawReachable = dev.online,
                signalDbm = dev.signalDbm.toInt(),
                ccqPercent = dev.ccqPercent.toInt(),
                opticalRxDbm = dev.opticalRxDbm,
                temperatureC = dev.temperatureC
            )
        }
        if (changed.isNotEmpty()) {
            dao.upsertNodes(changed.map { it.toEntity() })
            recomputeCompanyRca(companyId, subscribers)
        }
    }

    suspend fun recomputeCompanyRca(companyId: String, subscribers: List<Subscriber>) {
        val sites = dao.observeAllSites().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val sectors = dao.observeAllSectors().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val nodes = dao.getNodesByCompany(companyId).map { it.toDomain() }
        val tunnels = dao.observeAllTunnels().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val sessions = dao.observeAllSessions().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val bindings = dao.observeAllSubscriberBindings().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val existingOutages = dao.observeAllOutages().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val olts = dao.observeAllOlts().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val pons = dao.observeAllPonPorts().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val splitters = dao.observeAllSplitters().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val boxes = dao.observeAllDistributionBoxes().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val boxPorts = dao.observeAllBoxPorts().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val onus = dao.observeAllOnus().first().filter { it.companyId == companyId }.map { it.toDomain() }
        val scopedSubs = subscribers.filter { it.companyId == companyId }

        val associations = SubscriberAssociationEngine.reconcile(
            companyId = companyId,
            subscribers = scopedSubs,
            bindings = bindings,
            sites = sites,
            sectors = sectors,
            nodes = nodes,
            networkDevices = emptyList(),
            sessions = sessions,
            olts = olts,
            ponPorts = pons,
            boxes = boxes,
            boxPorts = boxPorts,
            onus = onus
        )

        val rca = RootCauseAnalyzer.evaluate(
            sites = sites,
            sectors = sectors,
            nodes = nodes,
            tunnels = tunnels,
            subscribers = scopedSubs,
            sessions = sessions,
            existingOutages = existingOutages,
            olts = olts,
            ponPorts = pons,
            splitters = splitters,
            distributionBoxes = boxes,
            onus = onus,
            subscriberAssociations = associations
        )
        val evaluatedLive = rca.evaluatedNodes.map { evalNode ->
            val fresh = refreshNodeFreshness(evalNode, System.currentTimeMillis()).freshness
            evalNode.copy(freshness = fresh)
        }
        dao.upsertNodes(evaluatedLive.map { it.toEntity() })
        val liveOutages = rca.detectedOutages.map { it.copy(isSynthetic = false) }
        if (liveOutages.isEmpty()) {
            dao.deleteOutagesByCompany(companyId)
        } else {
            dao.upsertOutages(liveOutages.map { it.toEntity() })
            dao.deleteOutagesNotIn(companyId, liveOutages.map { it.id })
        }
        val sweptSessions = AccountingAndCounterEngine.sweepSessions(sessions, scopedSubs, evaluatedLive)
        if (sweptSessions.isNotEmpty()) {
            dao.upsertSessions(sweptSessions.map { it.toEntity() })
        }
    }

    companion object {
        fun refreshNodeFreshness(node: NocNode, nowMillis: Long): NocNode {
            if (node.telemetrySource == TelemetrySource.SYNTHETIC_DEMO) {
                return node.copy(freshness = DataFreshness.SIMULATED)
            }
            if (node.state == NocNodeState.UNKNOWN ||
                node.state == NocNodeState.AGENT_DISCONNECTED
            ) {
                return node.copy(freshness = DataFreshness.UNKNOWN)
            }
            // Phase 7C.2-E.3-A: a failed poll (MISSING_INTERIM) produced no
            // measurement, so poll-attempt recency must not claim MEASURED
            // freshness. The last genuine measurement is stale (or unknown
            // when none exists); quality/state carry the error explicitly.
            if (node.telemetryQuality == TelemetryQuality.MISSING_INTERIM) {
                return node.copy(
                    freshness = if (node.lastPollMillis > 0L) DataFreshness.STALE else DataFreshness.UNKNOWN
                )
            }
            val age = (nowMillis - node.lastPollMillis).coerceAtLeast(0L)
            val fresh = when {
                node.lastPollMillis <= 0L -> DataFreshness.UNKNOWN
                age <= 90_000L -> DataFreshness.MEASURED
                age <= node.staleAfterMillis -> DataFreshness.CACHED
                else -> DataFreshness.STALE
            }
            return node.copy(freshness = fresh)
        }

        fun refreshSessionFreshness(session: PppoeSession, nowMillis: Long): PppoeSession {
            if (session.telemetrySource == TelemetrySource.SYNTHETIC_DEMO) {
                return session.copy(freshness = DataFreshness.SIMULATED)
            }
            val age = (nowMillis - session.lastInterimMillis).coerceAtLeast(0L)
            val fresh = when {
                session.lastInterimMillis <= 0L -> DataFreshness.UNKNOWN
                age <= 120_000L -> DataFreshness.MEASURED
                age <= AccountingAndCounterEngine.DEFAULT_STALE_TIMEOUT_MS -> DataFreshness.CACHED
                else -> DataFreshness.STALE
            }
            return session.copy(freshness = fresh)
        }
    }
}
