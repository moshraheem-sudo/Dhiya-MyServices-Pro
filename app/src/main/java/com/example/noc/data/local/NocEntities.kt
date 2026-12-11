package com.example.noc.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.DirectionalLinkType
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocDirectionalLink
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocOutage
import com.example.noc.model.NocPop
import com.example.noc.model.NocRegion
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OutageConfidenceLevel
import com.example.noc.model.OutageSeverity
import com.example.noc.model.OutageStatus
import com.example.noc.model.OutageTargetType
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.SectorTechnology
import com.example.noc.model.SiteAgentTunnel
import com.example.noc.model.SubscriberAssociationStatus
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TelemetrySource
import com.example.noc.model.TunnelStatus
import com.example.noc.model.TunnelType

@Entity(tableName = "noc_regions", indices = [Index("companyId")])
data class NocRegionEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val code: String,
    val notes: String
)

@Entity(tableName = "noc_pops", indices = [Index("companyId"), Index("regionId")])
data class NocPopEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val regionId: String?,
    val name: String,
    val code: String,
    val address: String,
    val latitude: Double,
    val longitude: Double
)

@Entity(tableName = "noc_sites", indices = [Index("companyId"), Index("regionId"), Index("popId")])
data class NocSiteEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val regionId: String?,
    val popId: String?,
    val name: String,
    val code: String,
    val area: String,
    val latitude: Double,
    val longitude: Double,
    val gridPowerOn: Boolean,
    val upsSupported: Boolean,
    val upsBatteryPct: Int,
    val upsVoltageV: Double,
    val upsLoadWatts: Int,
    val upsRuntimeMin: Int,
    val tunnelId: String?,
    val agentStatus: String,
    val lastHeartbeatMillis: Long,
    val telemetrySource: String,
    val freshness: String
)

@Entity(tableName = "noc_directional_links", indices = [Index("companyId"), Index("fromSiteId"), Index("toSiteId")])
data class NocDirectionalLinkEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val fromSiteId: String,
    val toSiteId: String,
    val fromNodeId: String?,
    val toNodeId: String?,
    val label: String,
    val linkType: String,
    val azimuthDeg: Int,
    val distanceMeters: Int,
    val capacityMbps: Int,
    val measuredRxMbps: Double,
    val measuredTxMbps: Double,
    val latencyMs: Long,
    val freshness: String
)

@Entity(tableName = "noc_sectors", indices = [Index("companyId"), Index("siteId")])
data class NocSectorEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String,
    val name: String,
    val technology: String,
    val azimuthDeg: Int,
    val frequencyMhz: Int,
    val channelWidthMhz: Int,
    val uplinkNodeId: String?,
    val capacitySubscribers: Int,
    val telemetrySource: String,
    val freshness: String
)

@Entity(tableName = "noc_nodes", indices = [Index("companyId"), Index("siteId"), Index("parentNodeId")])
data class NocNodeEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String,
    val sectorId: String?,
    val parentNodeId: String?,
    val linkedNetworkDeviceId: String?,
    val name: String,
    val role: String,
    val vendor: String,
    val firmwareVersion: String,
    val ipAddress: String,
    val macAddress: String,
    val managementProtocol: String,
    val readOnlyEnforced: Boolean,
    val reachableViaTunnelOnly: Boolean,
    val rawReachable: Boolean,
    val state: String,
    val telemetrySource: String,
    val telemetryQuality: String,
    val freshness: String,
    val cpuPct: Int,
    val memoryPct: Int,
    val temperatureC: Double,
    val uptimeSeconds: Long,
    val latencyMs: Long,
    val packetLossPct: Double,
    val rxMbps: Double,
    val txMbps: Double,
    val signalDbm: Int,
    val ccqPercent: Int,
    val opticalRxDbm: Double,
    val snmpProfileSummary: String,
    val lastPollMillis: Long,
    val staleAfterMillis: Long,
    val consecutiveFailures: Int
)

@Entity(tableName = "noc_subscriber_bindings", indices = [Index("companyId"), Index("subscriberId"), Index("sectorId"), Index("nodeId")])
data class NocSubscriberBindingEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val subscriberId: String,
    val siteId: String?,
    val sectorId: String?,
    val nodeId: String?,
    val networkDeviceId: String?,
    val ontSerialOrMac: String,
    val lastMeasuredRxMbps: Double,
    val lastMeasuredTxMbps: Double,
    val lastMeasuredAtMillis: Long,
    val freshness: String,
    val ponPortId: String? = null,
    val distributionBoxId: String? = null,
    val boxPortNumber: Int? = null,
    val onuId: String? = null,
    val pppoeSessionId: String? = null,
    val pppoeUsername: String? = null,
    val associationStatus: String? = null,
    val ambiguityReasonsJoined: String? = null
)

@Entity(tableName = "noc_pppoe_sessions", indices = [Index("companyId"), Index("subscriberId"), Index("nasNodeId")])
data class PppoeSessionEntity(
    @PrimaryKey val sessionId: String,
    val acctUniqueId: String,
    val companyId: String,
    val subscriberId: String,
    val subscriberName: String,
    val username: String,
    val nasNodeId: String,
    val nasIpAddress: String,
    val siteId: String,
    val sectorId: String?,
    val framedIpAddress: String,
    val callingStationMac: String,
    val status: String,
    val startedAtMillis: Long,
    val lastInterimMillis: Long,
    val lastInterimSeq: Long,
    val uptimeSeconds: Long,
    val rawInOctets: Long,
    val rawOutOctets: Long,
    val totalDownloadBytes: Long,
    val totalUploadBytes: Long,
    val dailyDownloadBytes: Long,
    val dailyUploadBytes: Long,
    val monthlyDownloadBytes: Long,
    val monthlyUploadBytes: Long,
    val counterResetCount: Int,
    val duplicatePacketsIgnored: Int,
    val lastQuality: String,
    val subscriptionExpired: Boolean,
    val telemetrySource: String,
    val freshness: String
)

@Entity(tableName = "noc_telemetry_history", indices = [Index("companyId"), Index("nodeId"), Index("timestampMillis")])
data class TelemetryPointEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val nodeId: String,
    val timestampMillis: Long,
    val rxMbps: Double,
    val txMbps: Double,
    val latencyMs: Long,
    val packetLossPct: Double,
    val signalDbm: Int,
    val temperatureC: Double,
    val quality: String,
    val source: String,
    val freshness: String
)

@Entity(tableName = "noc_outages", indices = [Index("companyId"), Index("rootNodeId")])
data class NocOutageEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String,
    val siteName: String,
    val sectorId: String?,
    val rootNodeId: String,
    val rootNodeName: String,
    val title: String,
    val severity: String,
    val status: String,
    val probableCause: String,
    val confidencePct: Int,
    val affectedNodeIdsJoined: String,
    val affectedSectorIdsJoined: String,
    val affectedSubscribersCount: Int,
    val startedAtMillis: Long,
    val resolvedAtMillis: Long?,
    val acknowledgedBy: String?,
    val linkedTaskId: String?,
    val isSynthetic: Boolean,
    val targetType: String? = null,
    val targetId: String? = null,
    val confidenceLevel: String? = null,
    val measurementSufficiencyNote: String? = null,
    val notificationIdsJoined: String? = null
)

@Entity(tableName = "noc_tunnels", indices = [Index("companyId"), Index("siteId")])
data class SiteAgentTunnelEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String,
    val siteName: String,
    val tunnelType: String,
    val endpointLabel: String,
    val wgPeerPublicKeyShort: String,
    val tunnelCidr: String,
    val allowedSubnetsJoined: String,
    val status: String,
    val agentVersion: String,
    val pollIntervalSec: Int,
    val lastHeartbeatMillis: Long,
    val readOnlyEnforced: Boolean,
    val publicExposureBlocked: Boolean,
    val notes: String
)

@Entity(tableName = "noc_device_credentials", indices = [Index("companyId"), Index("host")])
data class DeviceCredentialEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val label: String,
    val host: String,
    val port: Int,
    val protocol: String,
    val username: String,
    val encryptedSecret: String,
    val snmpPrivProtocol: String,
    @androidx.room.ColumnInfo(defaultValue = "") val sshHostKeyPin: String = "",
    val readOnlyEnforced: Boolean,
    val lastUsedMillis: Long
)

@Entity(tableName = "noc_cpe_credentials", indices = [Index("companyId"), Index(value = ["companyId", "family", "sortOrder"])])
data class CpeCredentialEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val family: String,
    val username: String,
    val encryptedSecret: String,
    val sortOrder: Int,
    val label: String,
    val apiEnabled: Boolean,
    val apiPort: Int,
    val apiUseTls: Boolean,
    val lastUsedMillis: Long
)

// --- Entity <-> Domain Mappers ---

fun CpeCredentialEntity.toDomain() = com.example.noc.model.CpeCredentialProfile(
    id = id, companyId = companyId,
    family = enumValues<com.example.noc.model.CpeCredentialFamily>().firstOrNull { it.name == family } ?: com.example.noc.model.CpeCredentialFamily.ONT_HUAWEI_ZTE,
    username = username, hasStoredSecret = encryptedSecret.isNotBlank(),
    sortOrder = sortOrder, label = label, apiEnabled = apiEnabled, apiPort = apiPort,
    apiUseTls = apiUseTls, lastUsedMillis = lastUsedMillis
)
fun com.example.noc.model.CpeCredentialProfile.toEntity(encryptedSecret: String) = CpeCredentialEntity(
    id, companyId, family.name, username, encryptedSecret, sortOrder, label, apiEnabled, apiPort, apiUseTls, lastUsedMillis
)

fun NocRegion.toEntity() = NocRegionEntity(id, companyId, name, code, notes)
fun NocRegionEntity.toDomain() = NocRegion(id, companyId, name, code, notes)

fun NocPop.toEntity() = NocPopEntity(id, companyId, regionId, name, code, address, latitude, longitude)
fun NocPopEntity.toDomain() = NocPop(id, companyId, regionId, name, code, address, latitude, longitude)

fun NocSite.toEntity() = NocSiteEntity(
    id, companyId, regionId, popId, name, code, area, latitude, longitude,
    gridPowerOn, upsSupported, upsBatteryPct, upsVoltageV, upsLoadWatts, upsRuntimeMin,
    tunnelId, agentStatus.name, lastHeartbeatMillis, telemetrySource.name, freshness.name
)
fun NocSiteEntity.toDomain() = NocSite(
    id = id, companyId = companyId, name = name, code = code, area = area,
    latitude = latitude, longitude = longitude, gridPowerOn = gridPowerOn, upsSupported = upsSupported,
    upsBatteryPct = upsBatteryPct, upsVoltageV = upsVoltageV, upsLoadWatts = upsLoadWatts, upsRuntimeMin = upsRuntimeMin,
    tunnelId = tunnelId,
    agentStatus = enumValues<TunnelStatus>().firstOrNull { it.name == agentStatus } ?: TunnelStatus.UNCONFIGURED,
    lastHeartbeatMillis = lastHeartbeatMillis,
    telemetrySource = enumValues<TelemetrySource>().firstOrNull { it.name == telemetrySource } ?: TelemetrySource.LAN_ICMP_TCP,
    regionId = regionId,
    popId = popId,
    freshness = enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED
)

fun NocDirectionalLink.toEntity() = NocDirectionalLinkEntity(
    id, companyId, fromSiteId, toSiteId, fromNodeId, toNodeId, label, linkType.name,
    azimuthDeg, distanceMeters, capacityMbps, measuredRxMbps, measuredTxMbps, latencyMs, freshness.name
)
fun NocDirectionalLinkEntity.toDomain() = NocDirectionalLink(
    id, companyId, fromSiteId, toSiteId, fromNodeId, toNodeId, label,
    enumValues<DirectionalLinkType>().firstOrNull { it.name == linkType } ?: DirectionalLinkType.WIRELESS_BACKHAUL,
    azimuthDeg, distanceMeters, capacityMbps, measuredRxMbps, measuredTxMbps, latencyMs,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED
)

fun NocSector.toEntity() = NocSectorEntity(
    id, companyId, siteId, name, technology.name, azimuthDeg, frequencyMhz,
    channelWidthMhz, uplinkNodeId, capacitySubscribers, telemetrySource.name, freshness.name
)
fun NocSectorEntity.toDomain() = NocSector(
    id, companyId, siteId, name,
    enumValues<SectorTechnology>().firstOrNull { it.name == technology } ?: SectorTechnology.WIRELESS_SECTOR,
    azimuthDeg, frequencyMhz, channelWidthMhz, uplinkNodeId, capacitySubscribers,
    enumValues<TelemetrySource>().firstOrNull { it.name == telemetrySource } ?: TelemetrySource.LAN_ICMP_TCP,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED
)

fun NocNode.toEntity() = NocNodeEntity(
    id, companyId, siteId, sectorId, parentNodeId, linkedNetworkDeviceId, name,
    role.name, vendor, firmwareVersion, ipAddress, macAddress, managementProtocol.name,
    readOnlyEnforced, reachableViaTunnelOnly, rawReachable, state.name,
    telemetrySource.name, telemetryQuality.name, freshness.name,
    cpuPct, memoryPct, temperatureC, uptimeSeconds, latencyMs, packetLossPct, rxMbps, txMbps,
    signalDbm, ccqPercent, opticalRxDbm, snmpProfileSummary, lastPollMillis, staleAfterMillis, consecutiveFailures
)
fun NocNodeEntity.toDomain() = NocNode(
    id = id, companyId = companyId, siteId = siteId, sectorId = sectorId, parentNodeId = parentNodeId,
    linkedNetworkDeviceId = linkedNetworkDeviceId, name = name,
    role = enumValues<NocNodeRole>().firstOrNull { it.name == role } ?: NocNodeRole.TOWER_ROUTER,
    vendor = vendor, firmwareVersion = firmwareVersion, ipAddress = ipAddress, macAddress = macAddress,
    managementProtocol = enumValues<ManagementProtocol>().firstOrNull { it.name == managementProtocol } ?: ManagementProtocol.ICMP_TCP,
    readOnlyEnforced = readOnlyEnforced, reachableViaTunnelOnly = reachableViaTunnelOnly, rawReachable = rawReachable,
    state = enumValues<NocNodeState>().firstOrNull { it.name == state } ?: NocNodeState.UNKNOWN,
    telemetrySource = enumValues<TelemetrySource>().firstOrNull { it.name == telemetrySource } ?: TelemetrySource.LAN_ICMP_TCP,
    telemetryQuality = enumValues<TelemetryQuality>().firstOrNull { it.name == telemetryQuality } ?: TelemetryQuality.VALID,
    cpuPct = cpuPct, memoryPct = memoryPct, temperatureC = temperatureC, uptimeSeconds = uptimeSeconds,
    latencyMs = latencyMs, packetLossPct = packetLossPct, rxMbps = rxMbps, txMbps = txMbps,
    signalDbm = signalDbm, ccqPercent = ccqPercent, opticalRxDbm = opticalRxDbm, snmpProfileSummary = snmpProfileSummary,
    lastPollMillis = lastPollMillis,
    freshness = enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED,
    staleAfterMillis = staleAfterMillis, consecutiveFailures = consecutiveFailures
)

fun NocSubscriberBinding.toEntity() = NocSubscriberBindingEntity(
    id = id, companyId = companyId, subscriberId = subscriberId, siteId = siteId, sectorId = sectorId,
    nodeId = nodeId, networkDeviceId = networkDeviceId, ontSerialOrMac = ontSerialOrMac,
    lastMeasuredRxMbps = lastMeasuredRxMbps, lastMeasuredTxMbps = lastMeasuredTxMbps,
    lastMeasuredAtMillis = lastMeasuredAtMillis, freshness = freshness.name,
    ponPortId = ponPortId, distributionBoxId = distributionBoxId, boxPortNumber = boxPortNumber,
    onuId = onuId, pppoeSessionId = pppoeSessionId, pppoeUsername = pppoeUsername,
    associationStatus = associationStatus.name,
    ambiguityReasonsJoined = ambiguityReasons.joinToString("|").ifBlank { null }
)
fun NocSubscriberBindingEntity.toDomain() = NocSubscriberBinding(
    id = id, companyId = companyId, subscriberId = subscriberId, siteId = siteId, sectorId = sectorId,
    nodeId = nodeId, networkDeviceId = networkDeviceId, ontSerialOrMac = ontSerialOrMac,
    lastMeasuredRxMbps = lastMeasuredRxMbps, lastMeasuredTxMbps = lastMeasuredTxMbps,
    lastMeasuredAtMillis = lastMeasuredAtMillis,
    freshness = enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED,
    ponPortId = ponPortId, distributionBoxId = distributionBoxId, boxPortNumber = boxPortNumber,
    onuId = onuId, pppoeSessionId = pppoeSessionId, pppoeUsername = pppoeUsername,
    associationStatus = enumValues<SubscriberAssociationStatus>().firstOrNull { it.name == associationStatus } ?: SubscriberAssociationStatus.MISSING,
    ambiguityReasons = if (ambiguityReasonsJoined.isNullOrBlank()) emptyList() else ambiguityReasonsJoined.split("|")
)

fun PppoeSession.toEntity() = PppoeSessionEntity(
    sessionId, acctUniqueId, companyId, subscriberId, subscriberName, username,
    nasNodeId, nasIpAddress, siteId, sectorId, framedIpAddress, callingStationMac,
    status.name, startedAtMillis, lastInterimMillis, lastInterimSeq, uptimeSeconds,
    rawInOctets, rawOutOctets, totalDownloadBytes, totalUploadBytes,
    dailyDownloadBytes, dailyUploadBytes, monthlyDownloadBytes, monthlyUploadBytes,
    counterResetCount, duplicatePacketsIgnored, lastQuality.name, subscriptionExpired,
    telemetrySource.name, freshness.name
)
fun PppoeSessionEntity.toDomain() = PppoeSession(
    sessionId, acctUniqueId, companyId, subscriberId, subscriberName, username,
    nasNodeId, nasIpAddress, siteId, sectorId, framedIpAddress, callingStationMac,
    enumValues<PppoeSessionStatus>().firstOrNull { it.name == status } ?: PppoeSessionStatus.UNKNOWN,
    startedAtMillis, lastInterimMillis, lastInterimSeq, uptimeSeconds,
    rawInOctets, rawOutOctets, totalDownloadBytes, totalUploadBytes,
    dailyDownloadBytes, dailyUploadBytes, monthlyDownloadBytes, monthlyUploadBytes,
    counterResetCount, duplicatePacketsIgnored,
    enumValues<TelemetryQuality>().firstOrNull { it.name == lastQuality } ?: TelemetryQuality.VALID,
    subscriptionExpired,
    enumValues<TelemetrySource>().firstOrNull { it.name == telemetrySource } ?: TelemetrySource.ROUTEROS_API_RO,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED
)

fun TelemetryPoint.toEntity(id: String, companyId: String) = TelemetryPointEntity(
    id, companyId, nodeId, timestampMillis, rxMbps, txMbps, latencyMs, packetLossPct,
    signalDbm, temperatureC, quality.name, source.name, freshness.name
)
fun TelemetryPointEntity.toDomain() = TelemetryPoint(
    timestampMillis, nodeId, rxMbps, txMbps, latencyMs, packetLossPct, signalDbm, temperatureC,
    enumValues<TelemetryQuality>().firstOrNull { it.name == quality } ?: TelemetryQuality.VALID,
    enumValues<TelemetrySource>().firstOrNull { it.name == source } ?: TelemetrySource.LAN_ICMP_TCP,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED
)

fun NocOutage.toEntity() = NocOutageEntity(
    id = id, companyId = companyId, siteId = siteId, siteName = siteName, sectorId = sectorId,
    rootNodeId = rootNodeId, rootNodeName = rootNodeName, title = title,
    severity = severity.name, status = status.name, probableCause = probableCause,
    confidencePct = confidencePct,
    affectedNodeIdsJoined = affectedNodeIds.joinToString("|"),
    affectedSectorIdsJoined = affectedSectorIds.joinToString("|"),
    affectedSubscribersCount = affectedSubscribersCount, startedAtMillis = startedAtMillis,
    resolvedAtMillis = resolvedAtMillis, acknowledgedBy = acknowledgedBy,
    linkedTaskId = linkedTaskId, isSynthetic = isSynthetic,
    targetType = targetType.name, targetId = targetId, confidenceLevel = confidenceLevel.name,
    measurementSufficiencyNote = measurementSufficiencyNote.ifBlank { null },
    notificationIdsJoined = notificationIds.joinToString("|").ifBlank { null }
)
fun NocOutageEntity.toDomain() = NocOutage(
    id = id, companyId = companyId, siteId = siteId, siteName = siteName, sectorId = sectorId,
    rootNodeId = rootNodeId, rootNodeName = rootNodeName, title = title,
    severity = enumValues<OutageSeverity>().firstOrNull { it.name == severity } ?: OutageSeverity.WARNING,
    status = enumValues<OutageStatus>().firstOrNull { it.name == status } ?: OutageStatus.OPEN,
    probableCause = probableCause, confidencePct = confidencePct,
    affectedNodeIds = if (affectedNodeIdsJoined.isBlank()) emptyList() else affectedNodeIdsJoined.split("|"),
    affectedSectorIds = if (affectedSectorIdsJoined.isBlank()) emptyList() else affectedSectorIdsJoined.split("|"),
    affectedSubscribersCount = affectedSubscribersCount, startedAtMillis = startedAtMillis,
    resolvedAtMillis = resolvedAtMillis, acknowledgedBy = acknowledgedBy,
    linkedTaskId = linkedTaskId, isSynthetic = isSynthetic,
    targetType = enumValues<OutageTargetType>().firstOrNull { it.name == targetType } ?: OutageTargetType.NODE,
    targetId = targetId ?: rootNodeId,
    confidenceLevel = enumValues<OutageConfidenceLevel>().firstOrNull { it.name == confidenceLevel } ?: OutageConfidenceLevel.HIGH,
    measurementSufficiencyNote = measurementSufficiencyNote.orEmpty(),
    notificationIds = if (notificationIdsJoined.isNullOrBlank()) emptyList() else notificationIdsJoined.split("|")
)

fun SiteAgentTunnel.toEntity() = SiteAgentTunnelEntity(
    id, companyId, siteId, siteName, tunnelType.name, endpointLabel, wgPeerPublicKeyShort,
    tunnelCidr, allowedPrivateSubnets.joinToString("|"), status.name, agentVersion,
    pollIntervalSec, lastHeartbeatMillis, readOnlyEnforced, publicExposureBlocked, notes
)
fun SiteAgentTunnelEntity.toDomain() = SiteAgentTunnel(
    id, companyId, siteId, siteName,
    enumValues<TunnelType>().firstOrNull { it.name == tunnelType } ?: TunnelType.WIREGUARD,
    endpointLabel, wgPeerPublicKeyShort, tunnelCidr,
    if (allowedSubnetsJoined.isBlank()) emptyList() else allowedSubnetsJoined.split("|"),
    enumValues<TunnelStatus>().firstOrNull { it.name == status } ?: TunnelStatus.UNCONFIGURED,
    agentVersion, pollIntervalSec, lastHeartbeatMillis, readOnlyEnforced, publicExposureBlocked, notes
)

fun DeviceCredentialEntity.toDomain() = DeviceCredentialProfile(
    id = id,
    companyId = companyId,
    label = label,
    host = host,
    port = port,
    protocol = enumValues<ManagementProtocol>().firstOrNull { it.name == protocol } ?: ManagementProtocol.ROUTEROS_REST,
    username = username,
    hasStoredSecret = encryptedSecret.isNotBlank(),
    snmpPrivProtocol = snmpPrivProtocol,
    sshHostKeyPin = sshHostKeyPin,
    readOnlyEnforced = readOnlyEnforced,
    lastUsedMillis = lastUsedMillis
)
