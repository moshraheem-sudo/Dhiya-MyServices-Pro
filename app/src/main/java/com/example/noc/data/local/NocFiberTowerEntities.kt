package com.example.noc.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.model.DeviceVendor
import com.example.noc.model.BoxPortStatus
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxPort
import com.example.noc.model.DistributionBoxStatus
import com.example.noc.model.FiberSplitter
import com.example.noc.model.IncidentLinkRecord
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocDeviceRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.OltCapabilityMatrix
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.PonPort
import com.example.noc.model.PonTechnology
import com.example.noc.model.TelemetrySource
import com.example.noc.model.TowerDevicePlacement
import com.example.noc.model.TowerLevel
import com.example.noc.model.TowerLinkMedium
import com.example.noc.model.WirelessLinkRole

@Entity(tableName = "noc_olts", indices = [Index("companyId"), Index("siteId"), Index("nodeId")])
data class OltDeviceEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String?,
    val nodeId: String?,
    val networkDeviceId: String?,
    val name: String,
    val vendor: String,
    val model: String,
    val firmwareVersion: String,
    val host: String,
    val port: Int,
    val protocol: String,
    val credentialProfileId: String?,
    val ponSlotCount: Int,
    val portsPerSlot: Int,
    val temperatureC: Double,
    val uptimeSeconds: Long,
    val isOltSupported: Boolean,
    val isPartialSupport: Boolean,
    val supportsSnmpV2c: Boolean,
    val supportsSnmpV3: Boolean,
    val supportsPonMatrix: Boolean,
    val supportsOpticalDom: Boolean,
    val supportsOltRx: Boolean,
    val supportsUnconfiguredOntDiscovery: Boolean,
    val supportsOntDistance: Boolean,
    val supportsLastDownCause: Boolean,
    val driverSummary: String,
    val unsupportedReasonsJoined: String,
    val status: String,
    val freshness: String,
    val lastPollMillis: Long,
    val notes: String?
)

@Entity(tableName = "noc_pon_ports", indices = [Index("companyId"), Index("oltId")])
data class PonPortEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val oltId: String,
    val slotPortLabel: String,
    val frame: Int,
    val slot: Int,
    val port: Int,
    val technology: String,
    val adminUp: Boolean,
    val operUp: Boolean,
    val txPowerDbm: Double,
    val temperatureC: Double,
    val voltageV: Double,
    val biasMa: Double,
    val maxOnus: Int,
    val onlineOnus: Int,
    val totalOnus: Int,
    val freshness: String,
    val lastPollMillis: Long,
    val notes: String?
)

@Entity(tableName = "noc_fiber_splitters", indices = [Index("companyId"), Index("oltId"), Index("ponPortId")])
data class FiberSplitterEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String?,
    val oltId: String,
    val ponPortId: String,
    val parentSplitterId: String?,
    val name: String,
    val splitRatio: String,
    val level: Int,
    val insertionLossDb: Double,
    val area: String?,
    val freshness: String,
    val notes: String?
)

@Entity(tableName = "noc_distribution_boxes", indices = [Index("companyId"), Index("ponPortId"), Index("splitterId")])
data class DistributionBoxEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String?,
    val ponPortId: String,
    val splitterId: String?,
    val name: String,
    val code: String,
    val area: String,
    val latitude: Double?,
    val longitude: Double?,
    val capacityPorts: Int,
    val operStatus: String,
    val freshness: String,
    val notes: String?
)

@Entity(tableName = "noc_box_ports", indices = [Index("companyId"), Index("boxId"), Index("onuId"), Index("subscriberId")])
data class DistributionBoxPortEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val boxId: String,
    val portNumber: Int,
    val status: String,
    val onuId: String?,
    val subscriberId: String?,
    val attenuationDb: Double,
    val notes: String?
)

@Entity(tableName = "noc_onus", indices = [Index("companyId"), Index("oltId"), Index("ponPortId"), Index("boxId"), Index("subscriberId")])
data class OnuDeviceEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val oltId: String,
    val ponPortId: String,
    val splitterId: String?,
    val boxId: String?,
    val boxPortNumber: Int?,
    val subscriberId: String?,
    val onuIndex: Int,
    val serialNumber: String,
    val macAddress: String?,
    val vendor: String,
    val model: String,
    val name: String,
    val status: String,
    val rxPowerDbm: Double,
    val txPowerDbm: Double,
    val oltRxDbm: Double?,
    val temperatureC: Double,
    val voltageV: Double,
    val distanceMeters: Int,
    val lastDownReason: String?,
    val freshness: String,
    val lastPollMillis: Long
)

@Entity(tableName = "noc_optical_readings", indices = [Index("companyId"), Index("onuId"), Index("timestampMillis")])
data class OpticalReadingEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val oltId: String,
    val ponPortId: String,
    val onuId: String,
    val timestampMillis: Long,
    val rxPowerDbm: Double,
    val txPowerDbm: Double,
    val oltRxDbm: Double?,
    val temperatureC: Double,
    val voltageV: Double,
    val source: String,
    val freshness: String
)

@Entity(tableName = "noc_tower_levels", indices = [Index("companyId"), Index("siteId")])
data class TowerLevelEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String,
    val levelNumber: Int,
    val label: String,
    val heightMeters: Double,
    val notes: String?
)

@Entity(tableName = "noc_tower_placements", indices = [Index("companyId"), Index("siteId"), Index("levelId")])
data class TowerDevicePlacementEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val siteId: String,
    val levelId: String,
    val nodeId: String?,
    val sectorId: String?,
    val oltId: String?,
    val deviceName: String,
    val role: String,
    val azimuthDeg: Int,
    val elevationDeg: Int,
    val wirelessRole: String,
    val peerNodeId: String?,
    val peerPlacementId: String?,
    val linkMedium: String,
    val frequencyMhz: Int,
    val channelWidthMhz: Int,
    val heightMeters: Double,
    val notes: String?
)

@Entity(tableName = "noc_incident_links", indices = [Index("companyId"), Index("outageId"), Index("taskId")])
data class IncidentLinkEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val outageId: String,
    val taskId: String,
    val assigneeId: String?,
    val assigneeName: String?,
    val notificationId: String?,
    val createdAtMillis: Long,
    val status: String
)

// --- Mappers ---

fun OltDevice.toEntity() = OltDeviceEntity(
    id = id, companyId = companyId, siteId = siteId, nodeId = nodeId, networkDeviceId = networkDeviceId,
    name = name, vendor = vendor.name, model = model, firmwareVersion = firmwareVersion,
    host = host, port = port, protocol = protocol.name, credentialProfileId = credentialProfileId,
    ponSlotCount = ponSlotCount, portsPerSlot = portsPerSlot, temperatureC = temperatureC,
    uptimeSeconds = uptimeSeconds, isOltSupported = capabilities.isOltSupported,
    isPartialSupport = capabilities.isPartialSupport, supportsSnmpV2c = capabilities.supportsSnmpV2c,
    supportsSnmpV3 = capabilities.supportsSnmpV3, supportsPonMatrix = capabilities.supportsPonMatrix,
    supportsOpticalDom = capabilities.supportsOpticalDom, supportsOltRx = capabilities.supportsOltRx,
    supportsUnconfiguredOntDiscovery = capabilities.supportsUnconfiguredOntDiscovery,
    supportsOntDistance = capabilities.supportsOntDistance,
    supportsLastDownCause = capabilities.supportsLastDownCause,
    driverSummary = capabilities.driverSummary,
    unsupportedReasonsJoined = capabilities.unsupportedReasons.joinToString("|"),
    status = status.name, freshness = freshness.name, lastPollMillis = lastPollMillis, notes = notes
)

fun OltDeviceEntity.toDomain(): OltDevice {
    val dv = enumValues<DeviceVendor>().firstOrNull { it.name == vendor } ?: DeviceVendor.OTHER
    return OltDevice(
        id = id, companyId = companyId, siteId = siteId, nodeId = nodeId, networkDeviceId = networkDeviceId,
        name = name, vendor = dv, model = model, firmwareVersion = firmwareVersion,
        host = host, port = port,
        protocol = enumValues<ManagementProtocol>().firstOrNull { it.name == protocol } ?: ManagementProtocol.SNMPV2C,
        credentialProfileId = credentialProfileId,
        ponSlotCount = ponSlotCount, portsPerSlot = portsPerSlot, temperatureC = temperatureC,
        uptimeSeconds = uptimeSeconds,
        capabilities = OltCapabilityMatrix(
            vendor = dv, isOltSupported = isOltSupported, isPartialSupport = isPartialSupport,
            supportsSnmpV2c = supportsSnmpV2c, supportsSnmpV3 = supportsSnmpV3,
            supportsPonMatrix = supportsPonMatrix, supportsOpticalDom = supportsOpticalDom,
            supportsOltRx = supportsOltRx,
            supportsUnconfiguredOntDiscovery = supportsUnconfiguredOntDiscovery,
            supportsOntDistance = supportsOntDistance, supportsLastDownCause = supportsLastDownCause,
            driverSummary = driverSummary,
            unsupportedReasons = if (unsupportedReasonsJoined.isBlank()) emptyList() else unsupportedReasonsJoined.split("|")
        ),
        status = enumValues<NocNodeState>().firstOrNull { it.name == status } ?: NocNodeState.UNKNOWN,
        freshness = enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED,
        lastPollMillis = lastPollMillis,
        notes = notes
    )
}

fun PonPort.toEntity() = PonPortEntity(
    id, companyId, oltId, slotPortLabel, frame, slot, port, technology.name,
    adminUp, operUp, txPowerDbm, temperatureC, voltageV, biasMa, maxOnus,
    onlineOnus, totalOnus, freshness.name, lastPollMillis, notes
)

fun PonPortEntity.toDomain() = PonPort(
    id, companyId, oltId, slotPortLabel, frame, slot, port,
    enumValues<PonTechnology>().firstOrNull { it.name == technology } ?: PonTechnology.GPON,
    adminUp, operUp, txPowerDbm, temperatureC, voltageV, biasMa, maxOnus,
    onlineOnus, totalOnus,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED,
    lastPollMillis, notes
)

fun FiberSplitter.toEntity() = FiberSplitterEntity(
    id, companyId, siteId, oltId, ponPortId, parentSplitterId, name, splitRatio, level,
    insertionLossDb, area, freshness.name, notes
)

fun FiberSplitterEntity.toDomain() = FiberSplitter(
    id, companyId, siteId, oltId, ponPortId, parentSplitterId, name, splitRatio, level,
    insertionLossDb, area,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED,
    notes
)

fun DistributionBox.toEntity() = DistributionBoxEntity(
    id, companyId, siteId, ponPortId, splitterId, name, code, area, latitude, longitude,
    capacityPorts, operStatus.name, freshness.name, notes
)

fun DistributionBoxEntity.toDomain() = DistributionBox(
    id, companyId, siteId, ponPortId, splitterId, name, code, area, latitude, longitude,
    capacityPorts,
    enumValues<DistributionBoxStatus>().firstOrNull { it.name == operStatus } ?: DistributionBoxStatus.OK,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED,
    notes
)

fun DistributionBoxPort.toEntity() = DistributionBoxPortEntity(
    id, companyId, boxId, portNumber, status.name, onuId, subscriberId, attenuationDb, notes
)

fun DistributionBoxPortEntity.toDomain() = DistributionBoxPort(
    id, companyId, boxId, portNumber,
    enumValues<BoxPortStatus>().firstOrNull { it.name == status } ?: BoxPortStatus.FREE,
    onuId, subscriberId, attenuationDb, notes
)

fun OnuDevice.toEntity() = OnuDeviceEntity(
    id, companyId, oltId, ponPortId, splitterId, boxId, boxPortNumber, subscriberId,
    onuIndex, serialNumber, macAddress, vendor.name, model, name, status.name,
    rxPowerDbm, txPowerDbm, oltRxDbm, temperatureC, voltageV, distanceMeters,
    lastDownReason, freshness.name, lastPollMillis
)

fun OnuDeviceEntity.toDomain() = OnuDevice(
    id, companyId, oltId, ponPortId, splitterId, boxId, boxPortNumber, subscriberId,
    onuIndex, serialNumber, macAddress,
    enumValues<DeviceVendor>().firstOrNull { it.name == vendor } ?: DeviceVendor.HUAWEI,
    model, name,
    enumValues<OnuOperStatus>().firstOrNull { it.name == status } ?: OnuOperStatus.UNKNOWN,
    rxPowerDbm, txPowerDbm, oltRxDbm, temperatureC, voltageV, distanceMeters,
    lastDownReason,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED,
    lastPollMillis
)

fun OpticalReadingSample.toEntity() = OpticalReadingEntity(
    id, companyId, oltId, ponPortId, onuId, timestampMillis, rxPowerDbm, txPowerDbm,
    oltRxDbm, temperatureC, voltageV, source.name, freshness.name
)

fun OpticalReadingEntity.toDomain() = OpticalReadingSample(
    id, companyId, oltId, ponPortId, onuId, timestampMillis, rxPowerDbm, txPowerDbm,
    oltRxDbm, temperatureC, voltageV,
    enumValues<TelemetrySource>().firstOrNull { it.name == source } ?: TelemetrySource.SNMPV2C_POLL,
    enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.CACHED
)

fun TowerLevel.toEntity() = TowerLevelEntity(id, companyId, siteId, levelNumber, label, heightMeters, notes)
fun TowerLevelEntity.toDomain() = TowerLevel(id, companyId, siteId, levelNumber, label, heightMeters, notes)

fun TowerDevicePlacement.toEntity() = TowerDevicePlacementEntity(
    id, companyId, siteId, levelId, nodeId, sectorId, oltId, deviceName,
    role.name, azimuthDeg, elevationDeg, wirelessRole.name, peerNodeId, peerPlacementId,
    linkMedium.name, frequencyMhz, channelWidthMhz, heightMeters, notes
)

fun TowerDevicePlacementEntity.toDomain() = TowerDevicePlacement(
    id, companyId, siteId, levelId, nodeId, sectorId, oltId, deviceName,
    enumValues<NocDeviceRole>().firstOrNull { it.name == role } ?: NocDeviceRole.SECTOR_AP,
    azimuthDeg, elevationDeg,
    enumValues<WirelessLinkRole>().firstOrNull { it.name == wirelessRole } ?: WirelessLinkRole.NONE,
    peerNodeId, peerPlacementId,
    enumValues<TowerLinkMedium>().firstOrNull { it.name == linkMedium } ?: TowerLinkMedium.ETHERNET,
    frequencyMhz, channelWidthMhz, heightMeters, notes
)

fun IncidentLinkRecord.toEntity() = IncidentLinkEntity(
    id, companyId, outageId, taskId, assigneeId, assigneeName, notificationId, createdAtMillis, status
)

fun IncidentLinkEntity.toDomain() = IncidentLinkRecord(
    id, companyId, outageId, taskId, assigneeId, assigneeName, notificationId, createdAtMillis, status
)
