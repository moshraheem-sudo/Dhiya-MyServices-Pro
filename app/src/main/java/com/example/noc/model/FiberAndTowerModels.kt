package com.example.noc.model

import com.example.data.model.DeviceVendor

enum class PonTechnology(val labelAr: String, val labelEn: String) {
    GPON("GPON", "GPON"),
    EPON("EPON", "EPON"),
    XGS_PON("XGS-PON", "XGS-PON")
}

enum class DistributionBoxStatus(val labelAr: String, val labelEn: String) {
    OK("يعمل", "OK"),
    DEGRADED("إشارة منخفضة", "Degraded"),
    FAULT("عطل", "Fault"),
    OFFLINE("منقطع", "Offline")
}

enum class BoxPortStatus(val labelAr: String, val labelEn: String) {
    FREE("حر", "Free"),
    ASSIGNED("مخصص", "Assigned"),
    FAULTY("تالف", "Faulty"),
    RESERVED("محجوز", "Reserved")
}

enum class OnuOperStatus(val labelAr: String, val labelEn: String) {
    ONLINE("متصل", "Online"),
    LOS("فقدان إشارة LOS", "LOS"),
    DYING_GASP("انقطاع كهرباء", "Dying Gasp"),
    OFFLINE("غير متصل", "Offline"),
    UNCONFIGURED("غير مهيأ", "Unconfigured"),
    UNKNOWN("غير معروف", "Unknown")
}

enum class WirelessLinkRole(val labelAr: String, val labelEn: String) {
    NONE("بدون", "None"),
    MASTER("رئيسي Master", "Master"),
    SLAVE("تابع Slave", "Slave"),
    AP("بث AP", "AP"),
    STA("مستقبل Station", "Station")
}

enum class TowerLinkMedium(val labelAr: String, val labelEn: String) {
    WIRELESS_PTP("لاسلكي PtP", "Wireless PtP"),
    WIRELESS_PTMP("لاسلكي PtMP", "Wireless PtMP"),
    FIBER_TRUNK("ألياف Trunk", "Fiber Trunk"),
    ETHERNET("كيبل Ethernet", "Ethernet")
}

enum class SubscriberAssociationStatus(val labelAr: String, val labelEn: String) {
    VERIFIED("موثّق", "Verified"),
    PARTIAL("جزئي", "Partial"),
    AMBIGUOUS("تضارب / غير مؤكد", "Ambiguous"),
    STALE("بيانات قديمة", "Stale"),
    MISSING("غير مربوط", "Missing")
}

enum class OutageTargetType(val labelAr: String, val labelEn: String) {
    NODE("جهاز", "Device"),
    TOWER("برج", "Tower"),
    SECTOR("سكتور", "Sector"),
    OLT("OLT", "OLT"),
    PON_PORT("منفذ PON", "PON Port"),
    DISTRIBUTION_BOX("صندوق توزيع", "Distribution Box"),
    TUNNEL("نفق اتصال", "Tunnel")
}

enum class OutageConfidenceLevel(val labelAr: String, val labelEn: String) {
    HIGH("ثقة عالية", "High"),
    MODERATE("متوسطة", "Moderate"),
    INSUFFICIENT_EVIDENCE("قياسات غير كافية", "Insufficient Measurements")
}

enum class NocDeviceRole(val labelAr: String, val labelEn: String) {
    SECTOR_AP("سكتور AP", "Sector AP"),
    BACKHAUL_LINK("وصلة خلفية PtP", "Backhaul Link"),
    ROUTER("راوتر", "Router"),
    SWITCH("سويتش", "Switch"),
    OLT("OLT ألياف", "OLT"),
    UPS("طاقة UPS", "UPS")
}

data class OltCapabilityMatrix(
    val vendor: DeviceVendor = DeviceVendor.OTHER,
    val isOltSupported: Boolean = true,
    val isPartialSupport: Boolean = false,
    val supportsSnmpV2c: Boolean = true,
    val supportsSnmpV3: Boolean = false,
    val supportsPonMatrix: Boolean = true,
    val supportsOpticalDom: Boolean = true,
    val supportsOltRx: Boolean = false,
    val supportsUnconfiguredOntDiscovery: Boolean = false,
    val supportsOntDistance: Boolean = false,
    val supportsLastDownCause: Boolean = false,
    val driverSummary: String = "",
    val unsupportedReasons: List<String> = emptyList()
)

data class OltDevice(
    val id: String,
    val companyId: String,
    val siteId: String? = null,
    val nodeId: String? = null,
    val networkDeviceId: String? = null,
    val name: String,
    val vendor: DeviceVendor,
    val model: String = "",
    val firmwareVersion: String = "",
    val host: String,
    val port: Int = 161,
    val protocol: ManagementProtocol = ManagementProtocol.SNMPV2C,
    val credentialProfileId: String? = null,
    val ponSlotCount: Int = 1,
    val portsPerSlot: Int = 8,
    val temperatureC: Double = 0.0,
    val uptimeSeconds: Long = 0L,
    val capabilities: OltCapabilityMatrix = OltCapabilityMatrix(vendor = vendor),
    val status: NocNodeState = NocNodeState.ONLINE,
    val freshness: DataFreshness = DataFreshness.UNKNOWN,
    val lastPollMillis: Long = System.currentTimeMillis(),
    val notes: String? = null
)

data class PonPort(
    val id: String,
    val companyId: String,
    val oltId: String,
    val slotPortLabel: String,
    val frame: Int = 0,
    val slot: Int = 1,
    val port: Int = 1,
    val technology: PonTechnology = PonTechnology.GPON,
    val adminUp: Boolean = true,
    val operUp: Boolean = true,
    val txPowerDbm: Double = 3.2,
    val temperatureC: Double = 42.0,
    val voltageV: Double = 3.3,
    val biasMa: Double = 18.0,
    val maxOnus: Int = 128,
    val onlineOnus: Int = 0,
    val totalOnus: Int = 0,
    val freshness: DataFreshness = DataFreshness.UNKNOWN,
    val lastPollMillis: Long = System.currentTimeMillis(),
    val notes: String? = null
)

data class FiberSplitter(
    val id: String,
    val companyId: String,
    val siteId: String? = null,
    val oltId: String,
    val ponPortId: String,
    val parentSplitterId: String? = null,
    val name: String,
    val splitRatio: String = "1:8",
    val level: Int = 1,
    val insertionLossDb: Double = 10.5,
    val area: String? = null,
    val freshness: DataFreshness = DataFreshness.UNKNOWN,
    val notes: String? = null
)

data class DistributionBox(
    val id: String,
    val companyId: String,
    val siteId: String? = null,
    val ponPortId: String,
    val splitterId: String? = null,
    val name: String,
    val code: String = "",
    val area: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val capacityPorts: Int = 8,
    val operStatus: DistributionBoxStatus = DistributionBoxStatus.OK,
    val freshness: DataFreshness = DataFreshness.UNKNOWN,
    val notes: String? = null
)

data class DistributionBoxPort(
    val id: String,
    val companyId: String,
    val boxId: String,
    val portNumber: Int,
    val status: BoxPortStatus = BoxPortStatus.FREE,
    val onuId: String? = null,
    val subscriberId: String? = null,
    val attenuationDb: Double = 0.0,
    val notes: String? = null
)

data class OnuDevice(
    val id: String,
    val companyId: String,
    val oltId: String,
    val ponPortId: String,
    val splitterId: String? = null,
    val boxId: String? = null,
    val boxPortNumber: Int? = null,
    val subscriberId: String? = null,
    val onuIndex: Int = 1,
    val serialNumber: String,
    val macAddress: String? = null,
    val vendor: DeviceVendor = DeviceVendor.HUAWEI,
    val model: String = "",
    val name: String = "",
    val status: OnuOperStatus = OnuOperStatus.ONLINE,
    val rxPowerDbm: Double = -19.5,
    val txPowerDbm: Double = 2.1,
    val oltRxDbm: Double? = null,
    val temperatureC: Double = 40.0,
    val voltageV: Double = 3.28,
    val distanceMeters: Int = 0,
    val lastDownReason: String? = null,
    val freshness: DataFreshness = DataFreshness.UNKNOWN,
    val lastPollMillis: Long = System.currentTimeMillis()
)

data class OpticalReadingSample(
    val id: String,
    val companyId: String,
    val oltId: String,
    val ponPortId: String,
    val onuId: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val rxPowerDbm: Double,
    val txPowerDbm: Double = 0.0,
    val oltRxDbm: Double? = null,
    val temperatureC: Double = 0.0,
    val voltageV: Double = 0.0,
    val source: TelemetrySource = TelemetrySource.SNMPV2C_POLL,
    val freshness: DataFreshness = DataFreshness.MEASURED
)

data class TowerLevel(
    val id: String,
    val companyId: String,
    val siteId: String,
    val levelNumber: Int,
    val label: String,
    val heightMeters: Double,
    val notes: String? = null
)

data class TowerDevicePlacement(
    val id: String,
    val companyId: String,
    val siteId: String,
    val levelId: String,
    val nodeId: String? = null,
    val sectorId: String? = null,
    val oltId: String? = null,
    val deviceName: String,
    val role: NocDeviceRole = NocDeviceRole.SECTOR_AP,
    val azimuthDeg: Int = 0,
    val elevationDeg: Int = 0,
    val wirelessRole: WirelessLinkRole = WirelessLinkRole.NONE,
    val peerNodeId: String? = null,
    val peerPlacementId: String? = null,
    val linkMedium: TowerLinkMedium = TowerLinkMedium.ETHERNET,
    val frequencyMhz: Int = 5800,
    val channelWidthMhz: Int = 40,
    val heightMeters: Double = 15.0,
    val notes: String? = null
)

data class SubscriberNetworkAssociation(
    val subscriberId: String,
    val companyId: String,
    val subscriberName: String,
    val username: String,
    val status: SubscriberAssociationStatus,
    val siteId: String? = null,
    val siteName: String? = null,
    val sectorId: String? = null,
    val sectorName: String? = null,
    val cpeNodeId: String? = null,
    val cpeDeviceName: String? = null,
    val pppoeSessionId: String? = null,
    val pppoeUsername: String? = null,
    val oltId: String? = null,
    val oltName: String? = null,
    val ponPortId: String? = null,
    val ponPortLabel: String? = null,
    val splitterId: String? = null,
    val distributionBoxId: String? = null,
    val distributionBoxName: String? = null,
    val boxPortNumber: Int? = null,
    val onuId: String? = null,
    val onuSerial: String? = null,
    val opticalRxDbm: Double? = null,
    val reasonsAr: List<String> = emptyList(),
    val reasonsEn: List<String> = emptyList()
)

data class IncidentLinkRecord(
    val id: String,
    val companyId: String,
    val outageId: String,
    val taskId: String,
    val assigneeId: String? = null,
    val assigneeName: String? = null,
    val notificationId: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val status: String = "OPEN"
)
