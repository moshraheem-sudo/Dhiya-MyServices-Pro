package com.example.noc.model

import com.example.noc.contracts.NetworkReachabilitySnapshot

enum class TelemetrySource(val labelAr: String, val labelEn: String) {
    SYNTHETIC_DEMO("محاكاة تجريبية", "Synthetic Demo"),
    LAN_ICMP_TCP("فحص محلي LAN/TCP", "LAN ICMP/TCP"),
    ROUTEROS_API_RO("MikroTik API (قراءة فقط)", "RouterOS API (RO)"),
    SNMPV3_POLL("SNMPv3", "SNMPv3"),
    SNMPV2C_POLL("SNMPv2c", "SNMPv2c"),
    RADIUS_ACCT("محاسبة RADIUS", "RADIUS Accounting"),
    SITE_AGENT_PUSH("وكيل الموقع", "Site Agent"),
    SSH_RO("SSH (قراءة فقط)", "SSH (RO)"),
    // Phase 7C.2-E.3-A: telemetry returned by an authorized typed operation
    // through the site gateway (broker-mediated; never a raw relay channel).
    REMOTE_GATEWAY_RO("بوابة عن بُعد (قراءة فقط)", "Remote Gateway (RO)"),
    MANUAL_ENTRY("إدخال يدوي", "Manual Entry")
}

/**
 * Explicit evidentiary freshness state enforced across data layer and UI:
 * Measured vs Cached vs Stale vs Simulated vs Unsupported vs Unknown.
 */
enum class DataFreshness(val labelAr: String, val labelEn: String) {
    MEASURED("مقاس مباشرة", "Measured"),
    CACHED("مخزّن مؤقتاً", "Cached"),
    STALE("بيانات قديمة", "Stale"),
    SIMULATED("محاكاة تجريبية", "Simulated"),
    UNSUPPORTED("غير مدعوم", "Unsupported"),
    UNKNOWN("غير معروف", "Unknown")
}

enum class NocWorkspaceMode(val labelAr: String, val labelEn: String) {
    LIVE_PERSISTENT("الشبكة الفعلية المحفوظة (Room)", "Live Persistent NOC"),
    SYNTHETIC_DEMO("وضع المحاكاة التجريبية (معزول)", "Isolated Synthetic Demo")
}

enum class TelemetryQuality(val labelAr: String, val labelEn: String) {
    VALID("صالح", "Valid"),
    COUNTER_RESET("إعادة تصفير عداد", "Counter Reset"),
    WRAP_CORRECTED("تصحيح التفاف العداد", "Wrap Corrected"),
    DUPLICATE_IGNORED("تجاهل سجل مكرر", "Duplicate Ignored"),
    MISSING_INTERIM("تحديث مفقود", "Missing Interim"),
    STALE("جلسة معلقة/قديمة", "Stale"),
    UNKNOWN("غير معروف", "Unknown")
}

enum class NocNodeRole(val labelAr: String, val labelEn: String) {
    CORE_ROUTER("راوتر رئيسي Core", "Core Router"),
    TOWER_ROUTER("راوتر برج", "Tower Router"),
    SWITCH("سويتش توزيع", "Switch"),
    OLT("جهاز OLT مركزي", "OLT"),
    ACCESS_POINT("أكسس بوينت / سكتور AP", "Access Point"),
    CPE_ONT("جهاز مشترك CPE/ONT", "CPE / ONT"),
    UPS_POWER("طاقة / UPS", "UPS / Power"),
    SITE_AGENT("وكيل موقع / WireGuard", "Site Agent")
}

enum class NocNodeState(val labelAr: String, val labelEn: String) {
    ONLINE("متصل", "Online"),
    DEGRADED("أداء متراجع", "Degraded"),
    OFFLINE("منقطع (جذر عطل)", "Offline (Root)"),
    UNREACHABLE_PARENT("متأثر بعطل الأب", "Unreachable Parent"),
    AGENT_DISCONNECTED("انقطاع وكيل الموقع", "Agent Disconnected"),
    UNKNOWN("حالة غير معروفة", "Unknown")
}

enum class SectorTechnology(val labelAr: String, val labelEn: String) {
    WIRELESS_SECTOR("سكتور لاسلكي", "Wireless Sector"),
    GPON_PORT("منفذ GPON", "GPON Port"),
    EPON_PORT("منفذ EPON", "EPON Port"),
    CORE_TRUNK("ربط رئيسي Trunk", "Core Trunk")
}

enum class DirectionalLinkType(val labelAr: String, val labelEn: String) {
    WIRELESS_BACKHAUL("ربط لاسلكي PtP", "Wireless PtP Backhaul"),
    FIBER_TRUNK("وصلة ألياف Fiber", "Fiber Trunk"),
    ETHERNET_UPLINK("ربط سلكي Uplink", "Ethernet Uplink")
}

enum class TunnelType(val labelAr: String, val labelEn: String) {
    WIREGUARD("WireGuard VPN", "WireGuard VPN"),
    SITE_AGENT("وكيل موقع خفيف", "Lightweight Site Agent")
}

enum class TunnelStatus(val labelAr: String, val labelEn: String) {
    CONNECTED("متصل وآمن", "Connected"),
    DEGRADED("تذبذب اتصال", "Degraded"),
    DISCONNECTED("منقطع", "Disconnected"),
    UNCONFIGURED("غير مهيأ", "Unconfigured")
}

enum class ManagementProtocol(val labelAr: String, val labelEn: String) {
    ROUTEROS_REST("RouterOS v7 REST (HTTPS)", "RouterOS v7 REST"),
    ROUTEROS_API_TLS("RouterOS API-SSL (8729)", "RouterOS API-SSL"),
    ROUTEROS_API_PLAIN("RouterOS Binary API (8728)", "RouterOS API 8728"),
    SNMPV3("SNMPv3 (USM)", "SNMPv3"),
    SNMPV2C("SNMPv2c (RO)", "SNMPv2c"),
    ICMP_TCP("ICMP / TCP Probe", "ICMP / TCP Probe"),
    SSH("SSH (RO)", "SSH (RO)"),
    AGENT_RELAY("Site Agent Push", "Site Agent Push")
}

enum class PppoeSessionStatus(val labelAr: String, val labelEn: String) {
    ACTIVE("نشط", "Active"),
    STALE("تحديث متأخر", "Stale"),
    EXPIRED_BLOCKED("منتهي الاشتراك", "Expired"),
    CLOSED("مغلق", "Closed"),
    UNKNOWN("غير معروف", "Unknown")
}

enum class OutageSeverity(val labelAr: String, val labelEn: String) {
    INFO("معلومة", "Info"),
    WARNING("تحذير", "Warning"),
    CRITICAL("حرج", "Critical")
}

enum class OutageStatus(val labelAr: String, val labelEn: String) {
    OPEN("مفتوح", "Open"),
    ACKNOWLEDGED("تم الاستلام", "Acknowledged"),
    INVESTIGATING("قيد الفحص", "Investigating"),
    RESOLVED("تم الحل", "Resolved")
}

data class NocRegion(
    val id: String,
    val companyId: String,
    val name: String,
    val code: String,
    val notes: String = ""
)

data class NocPop(
    val id: String,
    val companyId: String,
    val regionId: String? = null,
    val name: String,
    val code: String,
    val address: String = "",
    val latitude: Double = 33.3152,
    val longitude: Double = 44.3661
)

data class NocSite(
    val id: String,
    val companyId: String,
    val name: String,
    val code: String,
    val area: String,
    val latitude: Double = 33.3152,
    val longitude: Double = 44.3661,
    val gridPowerOn: Boolean = true,
    val upsSupported: Boolean = true,
    val upsBatteryPct: Int = 96,
    val upsVoltageV: Double = 224.0,
    val upsLoadWatts: Int = 340,
    val upsRuntimeMin: Int = 140,
    val tunnelId: String? = null,
    val agentStatus: TunnelStatus = TunnelStatus.CONNECTED,
    val lastHeartbeatMillis: Long = System.currentTimeMillis(),
    val telemetrySource: TelemetrySource = TelemetrySource.SYNTHETIC_DEMO,
    val regionId: String? = null,
    val popId: String? = null,
    val freshness: DataFreshness = DataFreshness.SIMULATED
)

data class NocDirectionalLink(
    val id: String,
    val companyId: String,
    val fromSiteId: String,
    val toSiteId: String,
    val fromNodeId: String? = null,
    val toNodeId: String? = null,
    val label: String,
    val linkType: DirectionalLinkType = DirectionalLinkType.WIRELESS_BACKHAUL,
    val azimuthDeg: Int = 0,
    val distanceMeters: Int = 0,
    val capacityMbps: Int = 1000,
    val measuredRxMbps: Double = 0.0,
    val measuredTxMbps: Double = 0.0,
    val latencyMs: Long = 0L,
    val freshness: DataFreshness = DataFreshness.UNKNOWN
)

data class NocSector(
    val id: String,
    val companyId: String,
    val siteId: String,
    val name: String,
    val technology: SectorTechnology,
    val azimuthDeg: Int = 0,
    val frequencyMhz: Int = 5500,
    val channelWidthMhz: Int = 40,
    val uplinkNodeId: String? = null,
    val capacitySubscribers: Int = 60,
    val telemetrySource: TelemetrySource = TelemetrySource.SYNTHETIC_DEMO,
    val freshness: DataFreshness = DataFreshness.SIMULATED
)

data class NocNode(
    val id: String,
    val companyId: String,
    val siteId: String,
    val sectorId: String? = null,
    val parentNodeId: String? = null,
    val linkedNetworkDeviceId: String? = null,
    val name: String,
    val role: NocNodeRole,
    val vendor: String,
    val firmwareVersion: String,
    val ipAddress: String,
    val macAddress: String = "",
    val managementProtocol: ManagementProtocol = ManagementProtocol.SNMPV3,
    val readOnlyEnforced: Boolean = true,
    val reachableViaTunnelOnly: Boolean = true,
    val rawReachable: Boolean = true,
    val state: NocNodeState = NocNodeState.ONLINE,
    val telemetrySource: TelemetrySource = TelemetrySource.SYNTHETIC_DEMO,
    val telemetryQuality: TelemetryQuality = TelemetryQuality.VALID,
    val cpuPct: Int = 18,
    val memoryPct: Int = 34,
    val temperatureC: Double = 44.0,
    val uptimeSeconds: Long = 86400L * 14,
    val latencyMs: Long = 6L,
    val packetLossPct: Double = 0.0,
    val rxMbps: Double = 145.0,
    val txMbps: Double = 38.0,
    val signalDbm: Int = -56,
    val ccqPercent: Int = 97,
    val opticalRxDbm: Double = -17.8,
    val snmpProfileSummary: String = "SNMPv3 SHA-256 / AES-128 (RO)",
    val lastPollMillis: Long = System.currentTimeMillis(),
    val freshness: DataFreshness = DataFreshness.SIMULATED,
    val staleAfterMillis: Long = 5 * 60_000L,
    val consecutiveFailures: Int = 0
)

data class NocSubscriberBinding(
    val id: String,
    val companyId: String,
    val subscriberId: String,
    val siteId: String? = null,
    val sectorId: String? = null,
    val nodeId: String? = null,
    val networkDeviceId: String? = null,
    val ontSerialOrMac: String = "",
    val lastMeasuredRxMbps: Double = 0.0,
    val lastMeasuredTxMbps: Double = 0.0,
    val lastMeasuredAtMillis: Long = 0L,
    val freshness: DataFreshness = DataFreshness.UNKNOWN,
    val ponPortId: String? = null,
    val distributionBoxId: String? = null,
    val boxPortNumber: Int? = null,
    val onuId: String? = null,
    val pppoeSessionId: String? = null,
    val pppoeUsername: String? = null,
    val associationStatus: SubscriberAssociationStatus = SubscriberAssociationStatus.MISSING,
    val ambiguityReasons: List<String> = emptyList()
)

data class DeviceCredentialProfile(
    val id: String,
    val companyId: String,
    val label: String,
    val host: String,
    val port: Int,
    val protocol: ManagementProtocol,
    val username: String,
    val hasStoredSecret: Boolean,
    val snmpPrivProtocol: String = "NONE",
    /** Phase 7B.3: pinned SSH host-key fingerprint (SHA256 base64, ssh-keygen format).
     *  Empty => SSH fails closed (AUTH_FAILED) until a pin is recorded out-of-band. */
    val sshHostKeyPin: String = "",
    val readOnlyEnforced: Boolean = true,
    val lastUsedMillis: Long = 0L
)

/**
 * Phase 7B.4: subscriber-device (CPE/ONT) credential families — recovered original
 * Settings -> Data & Devices -> Device Login Credentials structure.
 * No default/hardcoded passwords anywhere: empty means "not configured".
 */
enum class CpeCredentialFamily(
    val labelAr: String,
    val labelEn: String,
    val needsUsername: Boolean,
    val isPasswordOnly: Boolean = false,
    val supportsApiConnection: Boolean = false
) {
    ONT_HUAWEI_ZTE("ONT — Huawei / ZTE", "ONT — Huawei / ZTE", needsUsername = true),
    UBIQUITI("Ubiquiti (UBNT)", "Ubiquiti (UBNT)", needsUsername = true),
    TPLINK_LEGACY("TP-Link (قديم) — CPE / راوتر", "TP-Link (Legacy) — CPE / Router", needsUsername = true),
    TPLINK_ARCHER_TENDA("TP-Link Archer / Tenda — كلمة مرور فقط", "TP-Link Archer / Tenda — Password Only", needsUsername = false, isPasswordOnly = true),
    MIKROTIK_CPE("MikroTik — نانو وراوتر", "MikroTik — Nano & Router", needsUsername = true, supportsApiConnection = true)
}

/** One ordered, company-scoped subscriber-device login profile. Secret lives only in Keystore. */
data class CpeCredentialProfile(
    val id: String,
    val companyId: String,
    val family: CpeCredentialFamily,
    val username: String = "",
    val hasStoredSecret: Boolean,
    val sortOrder: Int = 0,
    val label: String = "",
    val apiEnabled: Boolean = true,
    val apiPort: Int = 8728,
    val apiUseTls: Boolean = false,
    val lastUsedMillis: Long = 0L
)

data class PppoeSession(
    val sessionId: String,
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
    val status: PppoeSessionStatus = PppoeSessionStatus.ACTIVE,
    val startedAtMillis: Long,
    val lastInterimMillis: Long,
    val lastInterimSeq: Long = 1L,
    val uptimeSeconds: Long = 3600L,
    val rawInOctets: Long = 0L,
    val rawOutOctets: Long = 0L,
    val totalDownloadBytes: Long = 0L,
    val totalUploadBytes: Long = 0L,
    val dailyDownloadBytes: Long = 0L,
    val dailyUploadBytes: Long = 0L,
    val monthlyDownloadBytes: Long = 0L,
    val monthlyUploadBytes: Long = 0L,
    val counterResetCount: Int = 0,
    val duplicatePacketsIgnored: Int = 0,
    val lastQuality: TelemetryQuality = TelemetryQuality.VALID,
    val subscriptionExpired: Boolean = false,
    val telemetrySource: TelemetrySource = TelemetrySource.SYNTHETIC_DEMO,
    val freshness: DataFreshness = DataFreshness.SIMULATED
)

data class RadiusInterimUpdate(
    val acctSessionId: String,
    val acctUniqueId: String,
    val interimSeq: Long,
    val rawInOctets: Long,
    val rawOutOctets: Long,
    val uptimeSeconds: Long,
    val timestampMillis: Long = System.currentTimeMillis(),
    val is32BitCounter: Boolean = false
)

data class TelemetryPoint(
    val timestampMillis: Long,
    val nodeId: String,
    val rxMbps: Double,
    val txMbps: Double,
    val latencyMs: Long,
    val packetLossPct: Double,
    val signalDbm: Int,
    val temperatureC: Double,
    val quality: TelemetryQuality = TelemetryQuality.VALID,
    val source: TelemetrySource = TelemetrySource.SYNTHETIC_DEMO,
    val freshness: DataFreshness = DataFreshness.SIMULATED
)

data class NocOutage(
    val id: String,
    val companyId: String,
    val siteId: String,
    val siteName: String,
    val sectorId: String? = null,
    val rootNodeId: String,
    val rootNodeName: String,
    val title: String,
    val severity: OutageSeverity,
    val status: OutageStatus = OutageStatus.OPEN,
    val probableCause: String,
    val confidencePct: Int = 92,
    val affectedNodeIds: List<String> = emptyList(),
    val affectedSectorIds: List<String> = emptyList(),
    val affectedSubscribersCount: Int = 0,
    val startedAtMillis: Long = System.currentTimeMillis(),
    val resolvedAtMillis: Long? = null,
    val acknowledgedBy: String? = null,
    val linkedTaskId: String? = null,
    val isSynthetic: Boolean = true,
    val targetType: OutageTargetType = OutageTargetType.NODE,
    val targetId: String = rootNodeId,
    val confidenceLevel: OutageConfidenceLevel = OutageConfidenceLevel.HIGH,
    val measurementSufficiencyNote: String = "",
    val notificationIds: List<String> = emptyList()
)

data class SiteAgentTunnel(
    val id: String,
    val companyId: String,
    val siteId: String,
    val siteName: String,
    val tunnelType: TunnelType,
    val endpointLabel: String,
    val wgPeerPublicKeyShort: String,
    val tunnelCidr: String,
    val allowedPrivateSubnets: List<String>,
    val status: TunnelStatus,
    val agentVersion: String,
    val pollIntervalSec: Int = 30,
    val lastHeartbeatMillis: Long = System.currentTimeMillis(),
    val readOnlyEnforced: Boolean = true,
    val publicExposureBlocked: Boolean = true,
    val notes: String = ""
)

data class NocSnapshot(
    val workspaceMode: NocWorkspaceMode = NocWorkspaceMode.LIVE_PERSISTENT,
    val regions: List<NocRegion> = emptyList(),
    val pops: List<NocPop> = emptyList(),
    val sites: List<NocSite> = emptyList(),
    val directionalLinks: List<NocDirectionalLink> = emptyList(),
    val sectors: List<NocSector> = emptyList(),
    val nodes: List<NocNode> = emptyList(),
    val subscriberBindings: List<NocSubscriberBinding> = emptyList(),
    val sessions: List<PppoeSession> = emptyList(),
    val telemetryHistory: List<TelemetryPoint> = emptyList(),
    val outages: List<NocOutage> = emptyList(),
    val tunnels: List<SiteAgentTunnel> = emptyList(),
    val credentialProfiles: List<DeviceCredentialProfile> = emptyList(),
    val cpeCredentialProfiles: List<CpeCredentialProfile> = emptyList(),
    val reachability: NetworkReachabilitySnapshot = NetworkReachabilitySnapshot(),
    val syntheticBannerEnabled: Boolean = false,
    val lastEngineSweepMillis: Long = System.currentTimeMillis(),
    val routerOsProbeLog: String? = null,
    val olts: List<OltDevice> = emptyList(),
    val ponPorts: List<PonPort> = emptyList(),
    val splitters: List<FiberSplitter> = emptyList(),
    val distributionBoxes: List<DistributionBox> = emptyList(),
    val boxPorts: List<DistributionBoxPort> = emptyList(),
    val onus: List<OnuDevice> = emptyList(),
    val opticalReadings: List<OpticalReadingSample> = emptyList(),
    val towerLevels: List<TowerLevel> = emptyList(),
    val towerPlacements: List<TowerDevicePlacement> = emptyList(),
    val subscriberAssociations: List<SubscriberNetworkAssociation> = emptyList(),
    val incidentLinks: List<IncidentLinkRecord> = emptyList(),
    // Phase 5 — Persistent Monitoring, Intelligence, Alert Lifecycle, Preventive Maintenance & Data Protection
    val monitoringProfiles: List<MonitoringProfile> = emptyList(),
    val monitoringRuns: List<MonitoringRunRecord> = emptyList(),
    val alertRecords: List<AlertRecord> = emptyList(),
    val alertTimeline: List<AlertTimelineEvent> = emptyList(),
    val maintenanceWindows: List<MaintenanceWindow> = emptyList(),
    val preventiveSchedules: List<PreventiveMaintenanceSchedule> = emptyList(),
    val deviceInspections: List<DeviceInspectionRecord> = emptyList(),
    val healthSummary: NetworkHealthSummary = NetworkHealthSummary(),
    val historicalAnalytics: HistoricalAnalyticsDashboard = HistoricalAnalyticsDashboard(),
    val lastBackupValidation: NocBackupValidationReport? = null,
    val isProbeSweepRunning: Boolean = false
)
