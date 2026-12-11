package com.example.noc.contracts

import com.example.data.model.ProviderType
import kotlinx.coroutines.flow.StateFlow

/**
 * Tracks the exact evidentiary status of every subsystem in the Kotlin project
 * so simulated or unconfirmed mechanisms are never misrepresented as operational.
 */
enum class SpecProvenance(val labelAr: String, val labelEn: String) {
    CONFIRMED_LOCAL_RUNTIME("تشغيل محلي مؤكد", "Confirmed Local Runtime"),
    FIRESTORE_USER_SCOPED("مزامنة Firestore السحابية", "Firestore Cloud Sync"),
    OBSERVED_IN_SCREENSHOTS("مرصود في لقطات التطبيق الأصلي", "Observed in Original Screenshots"),
    CONFIRMED_IN_SUMMARY("موثق في ملخص المرجع", "Confirmed in Reference Summary"),
    SANDBOX_SIMULATION("محاكاة تجريبية فقط", "Sandbox Simulation Only"),
    AWAITING_RE_SPEC("بانتظار أدلة الهندسة العكسية", "Awaiting Reverse-Engineering Spec"),
    CONFIRMED_IN_ORIGINAL_CLIENT("مؤكد في تطبيق الأصلي", "Confirmed in Original Client"),
    SERVER_SIDE_UNKNOWN("غير معروف جانب الخادم", "Server-Side Unknown"),
    INDEPENDENT_DESIGN("قرار تصميم مستقل", "Independent Design Decision")
}

data class SubsystemReadiness(
    val subsystemId: String,
    val titleEn: String,
    val titleAr: String,
    val referenceModules: List<String>,
    val kotlinAnchors: List<String>,
    val provenance: SpecProvenance,
    val isLiveOperational: Boolean,
    val gapSummary: String,
    val awaitingReEvidence: String
)

// --- 1. Multi-Company Private API Routing (api_client / company_route / active_company) ---

data class CompanyRouteTarget(
    val companyId: String,
    val providerType: ProviderType,
    val baseEndpoint: String?,
    val tenantHeaderKey: String? = null,
    val provenance: SpecProvenance = SpecProvenance.AWAITING_RE_SPEC
)

sealed interface CompanyApiOutcome<out T> {
    data class Success<T>(val data: T, val latencyMs: Long) : CompanyApiOutcome<T>
    data class Unconfigured(val reason: String) : CompanyApiOutcome<Nothing>
    data class Unauthorized(val code: Int, val message: String) : CompanyApiOutcome<Nothing>
    data class TransportFailure(val cause: String) : CompanyApiOutcome<Nothing>
}

interface CompanyApiRouteContract {
    val activeRoute: StateFlow<CompanyRouteTarget?>
    suspend fun switchActiveCompany(companyId: String): CompanyApiOutcome<CompanyRouteTarget>
    suspend fun refreshAuthToken(companyId: String): CompanyApiOutcome<Unit>
}

// --- 2. VPN Transport, LAN Reachability & Web Relay (device_net / vpn_pipe / conn_vpn_api / vpn_now / device_web_relay) ---

enum class TransportMode {
    DIRECT_LAN,
    VPN_TUNNEL,
    WEB_RELAY,
    OUTSIDE_NETWORK_UNROUTED,
    UNKNOWN
}

data class NetworkReachabilitySnapshot(
    val mode: TransportMode = TransportMode.UNKNOWN,
    val isInsideTargetSubnet: Boolean = false,
    val activeVpnInterfaceDetected: Boolean = false,
    val activeProbeDeviceCount: Int = 0,
    val autoReturnToLanSupported: Boolean = false,
    val vpnFallbackWindowMinutes: Int? = null, // Parameterized slot; 20-min rule awaits RE verification
    val provenance: SpecProvenance = SpecProvenance.AWAITING_RE_SPEC,
    val detectedAtMillis: Long = System.currentTimeMillis()
)

interface VpnTransportController {
    val reachability: StateFlow<NetworkReachabilitySnapshot>
    suspend fun evaluateNetworkPath(targetSubnets: List<String>): NetworkReachabilitySnapshot
    suspend fun requestVpnPipeStart(siteId: String): Result<Unit>
    suspend fun requestVpnPipeStop(): Result<Unit>
}

interface DeviceWebRelayContract {
    val isRelayConfigured: Boolean
    val provenance: SpecProvenance
    suspend fun relayHttpGet(deviceHost: String, port: Int, path: String): CompanyApiOutcome<String>
}

// --- 3. Probe Scheduler & Alert Suppression (deep_probe_scheduler / device_sweep_coordinator / devices_check_runner / connection_readings_uploader) ---

data class SweepScheduleConfig(
    val daytimeIntervalMinutes: Int? = null,   // e.g. candidate 30m — awaits Blutter confirmation
    val nighttimeIntervalMinutes: Int? = null, // e.g. candidate 60m — awaits Blutter confirmation
    val liveDetailRefreshSeconds: Int? = null, // e.g. candidate 2s — awaits Blutter confirmation
    val maxConcurrentProbes: Int = 4,
    val provenance: SpecProvenance = SpecProvenance.AWAITING_RE_SPEC
)

data class AlertSuppressionPolicy(
    val cooldownWindowMinutes: Int? = null,    // e.g. candidate 60m — awaits Blutter confirmation
    val enforceSingleOpenMaintenanceTicketPerNode: Boolean = false, // awaits Blutter confirmation
    val provenance: SpecProvenance = SpecProvenance.AWAITING_RE_SPEC
)

data class DeviceReadingUploadPayload(
    val deviceId: String,
    val reachable: Boolean,
    val latencyMs: Long,
    val rxMbps: Double?,
    val txMbps: Double?,
    val signalDbm: Int?,
    val opticalRxDbm: Double?,
    val capturedAtMillis: Long,
    val transportMode: TransportMode
)

interface ProbeSchedulerContract {
    val scheduleConfig: SweepScheduleConfig
    val suppressionPolicy: AlertSuppressionPolicy
    val isSweepRunning: StateFlow<Boolean>
    suspend fun triggerCoordinatorSweep(companyId: String): Result<Int>
    fun startLiveDeviceObserver(deviceId: String)
    fun stopLiveDeviceObserver(deviceId: String)
    suspend fun uploadReadingsBatch(readings: List<DeviceReadingUploadPayload>): CompanyApiOutcome<Int>
}

/**
 * Central inventory of implemented vs. unconfirmed architecture status so UI/diagnostics/audits
 * share a single source of truth.
 */
object ArchitectureReadinessRegistry {

    fun snapshot(): List<SubsystemReadiness> = listOf(
        SubsystemReadiness(
            subsystemId = "erp_billing_core",
            titleEn = "ERP Billing, Subscribers, Finance & POS",
            titleAr = "الفوترة والمشتركين والمالية والمخزون",
            referenceModules = listOf("ar.json (47 namespaces)", "companies/subscribers/finance/pos"),
            kotlinAnchors = listOf("ErpRepository.kt", "FinanceAndInventoryRepository.kt", "GuestLocalStore.kt", "MainErpViewModel.kt"),
            provenance = SpecProvenance.FIRESTORE_USER_SCOPED,
            isLiveOperational = true,
            gapSummary = "Core ERP CRUD, multi-company, PDF/CSV export, AI assistant, and Guest Mode work locally/Firestore; lacks live Google Drive upload & 2FA.",
            awaitingReEvidence = "Original 2FA/email verification & Google Drive spreadsheet sync payload."
        ),
        SubsystemReadiness(
            subsystemId = "private_company_api",
            titleEn = "Private Company API & ISP Providers",
            titleAr = "موجه API للشركات ومزودي الخدمة",
            referenceModules = listOf("api_client.dart", "company_route.dart", "active_company.dart", "SAS4/Earthlink/FTTH/FiberX"),
            kotlinAnchors = listOf("ProviderAdapters.kt", "CompanyApiRouteContract"),
            provenance = SpecProvenance.SANDBOX_SIMULATION,
            isLiveOperational = false,
            gapSummary = "ProviderAdapters only validates local non-empty strings and stores settings; zero outbound ISP HTTP/API calls.",
            awaitingReEvidence = "Recovered endpoint paths, headers, token refresh, and payload schemas for SAS4, Earthlink, National FTTH, FiberX."
        ),
        SubsystemReadiness(
            subsystemId = "vpn_and_relay_transport",
            titleEn = "VPN Pipe, Auto-Detection Banner & Web Relay",
            titleAr = "نفق VPN والكشف التلقائي عن الشبكة",
            referenceModules = listOf("device_net.dart", "vpn_pipe.dart", "device_web_relay.dart", "conn_vpn_api.dart", "vpn_now.dart"),
            kotlinAnchors = listOf("LanReachabilityMonitor.kt", "DevicesScreen.kt (VpnOutOfNetworkBanner)", "VpnTransportController"),
            provenance = SpecProvenance.AWAITING_RE_SPEC,
            isLiveOperational = false,
            gapSummary = "Phase7A corrected: original is app-level relay (WSS mux + HTTP fallback, .ovpn profile server-side), NOT Android VpnService/WireGuard. Kotlin: LanReachabilityMonitor classifies DIRECT_LAN/VPN_TUNNEL/OUTSIDE via ConnectivityManager; noc.transport adds Direct + fail-closed Http/Ws relay posture (own broker only). No phone 20-min fallback exists (server reverse cadence only).",
            awaitingReEvidence = "Server-side: active WS-vs-HTTP choice + .ovpn gateway owner (operator docs). Ours: authorized own broker + gateway (S0 gate)."
        ),
        SubsystemReadiness(
            subsystemId = "mikrotik_channels",
            titleEn = "MikroTik RouterOS REST, Binary API & SNMP",
            titleAr = "تكامل MikroTik API المباشر و SNMP",
            referenceModules = listOf("routeros_channel.dart", "mikrotik_api.dart", "mikrotik_binary_api.dart", "mikrotik_snmp.dart"),
            kotlinAnchors = listOf("MikroTikChannels.kt (REST + Binary 8728/8729)", "SnmpClientEngine.kt (BER v2c/v3)", "KeystoreCredentialVault.kt"),
            provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME,
            isLiveOperational = true,
            gapSummary = "Authorized read-only RouterOS REST v7, Binary API (8728/8729 pre/post-6.43), and BER SNMPv2c/v3 USM clients with AndroidKeyStore secret vault are implemented and fixture-tested; real hardware router verification pending lab connectivity.",
            awaitingReEvidence = "Vendor-specific exact OID tables and proprietary MyServices router relay flags from Blutter."
        ),
        SubsystemReadiness(
            subsystemId = "tower_and_sector_flow",
            titleEn = "Tower Layout, Topology & Sector Flow",
            titleAr = "إدارة الأبراج والطوبولوجيا وتدفق السكتر",
            referenceModules = listOf("tower_api.dart", "tower_layout.dart", "screens/network_devices/tower/*", "sector_flow*.dart"),
            kotlinAnchors = listOf("NocDatabase.kt", "PersistentNocRepository.kt", "NocTopologyGraph.kt", "TowerBuilderScreen.kt", "NocManagementDialogs.kt"),
            provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME,
            isLiveOperational = true,
            gapSummary = "Company-scoped Room persistent hierarchy (Regions, POPs, Towers, TowerLevels, TowerDevicePlacements, Directional Links, Sectors, Nodes, Bindings), azimuth radar & interactive pan/zoom topology graph are live alongside separate Synthetic Demo mode; RE-05/RE-06 original sector_flow wizard details await Blutter.",
            awaitingReEvidence = "Original tower_layout JSON tree and multi-step sector_flow state machine."
        ),
        SubsystemReadiness(
            subsystemId = "fiber_olt_ont",
            titleEn = "Fiber OLT / PON Matrix, ODN Topology & ONT DOM",
            titleAr = "إدارة الفايبر OLT/ONT ومصفوفة PON و ODN",
            referenceModules = listOf("services/fiber/*", "screens/network_devices/fiber/*"),
            kotlinAnchors = listOf("FiberOltDrivers.kt", "FiberAndTowerModels.kt", "PersistentNocRepository.kt", "FiberManagementScreen.kt", "FiberOltServiceContract"),
            provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME,
            isLiveOperational = true,
            gapSummary = "Persistent FTTH/ODN hierarchy (OLT/PON/Splitter/DistributionBox/BoxPort/ONT/OpticalHistory), read-only SNMPv2c/v3 drivers for Huawei/ZTE/BDCOM/C-Data/HSGQ/V-SOL (with NSC RTV marked UNSUPPORTED), optical trend chart, and ODN outage RCA are implemented and fixture-tested; real OLT hardware verification awaits lab chassis connectivity.",
            awaitingReEvidence = "Original proprietary CLI/HTTP parsers under services/fiber/ and exact MyServices fiber backend endpoints from Blutter RE."
        ),
        SubsystemReadiness(
            subsystemId = "subscriber_sessions_usage",
            titleEn = "Subscriber Uplink, Sessions & Traffic History",
            titleAr = "جلسات المشتركين واستهلاك البيانات",
            referenceModules = listOf("subscriber_uplink.dart", "subscriber_usage_store.dart", "traffic_api.dart"),
            kotlinAnchors = listOf("AccountingAndCounterEngine.kt", "PersistentNocRepository.kt", "SubscriberDetailSheet.kt", "ReportsAndPrintScreen.kt"),
            provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME,
            isLiveOperational = true,
            gapSummary = "Measured RouterOS PPPoE sessions, persistent Room subscriber bindings, DataFreshness aging (MEASURED/CACHED/STALE/SIMULATED/UNKNOWN), and historical node sparklines are connected across NOC, SubscriberDetailSheet, and Reports.",
            awaitingReEvidence = "Original traffic_api polling schedule and external RADIUS interim stream source (RE-07/RE-08)."
        ),
        SubsystemReadiness(
            subsystemId = "probe_scheduler_outages",
            titleEn = "Background Probe Scheduler & Outage Alerts",
            titleAr = "جدولة الفحص التلقائي وتنبيهات الأعطال",
            referenceModules = listOf("deep_probe_scheduler.dart", "device_sweep_coordinator.dart", "devices_check_runner.dart", "connection_readings_uploader.dart"),
            kotlinAnchors = listOf("LiveNetworkProbeCoordinator.kt", "RootCauseAnalyzer.kt", "ProbeSchedulerContract"),
            provenance = SpecProvenance.AWAITING_RE_SPEC,
            isLiveOperational = false,
            gapSummary = "Bounded Semaphore(4) sweep with transient DEGRADED grace threshold and grouped RootCauseAnalyzer outage creation is active on demand; unconfirmed RE-04 background day/night cadence, 2s live detail timer, and RE-09 alert cooldown remain null.",
            awaitingReEvidence = "Corrected: phone has no 30/60 scheduler, no 20-min fallback, no 1h suppression (transition-only alerts; sweep120s/deep25s/reuse300s). Server reverse cadence remains SERVER_SIDE_UNKNOWN."
        ),
        SubsystemReadiness(
            subsystemId = "ops_intelligence_monitoring",
            titleEn = "Phase 5 Operations Intelligence, Alerts, Analytics & Backups",
            titleAr = "ذكاء العمليات، دورة حياة التنبيهات، التحليلات والنسخ الاحتياطي",
            referenceModules = listOf("monitoring_profiles", "alert_lifecycle", "preventive_maintenance", "company_noc_backup"),
            kotlinAnchors = listOf("NetworkIntelligenceEngine.kt", "AlertAndMaintenanceEngine.kt", "NocBackupRestoreEngine.kt", "NocIntelligenceScreen.kt"),
            provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME,
            isLiveOperational = true,
            gapSummary = "Persistent Room v3 monitoring profiles/runs, alert dedup & maintenance-window suppression, evidence-based health/capacity & historical analytics, preventive maintenance, and secret-free SHA-256 backups are live locally; remote MyServices upload & RE-09 cadence remain unactivated awaiting Blutter.",
            awaitingReEvidence = "Remote connection_readings_uploader payload, SAS4/Earthlink/FTTH/FiberX HTTP routes, and verified RE-09 background cadence."
        )
    )
}

// --- 4. Modular Phase 5 Integration Seams for Future Verified Blutter RE Findings ---

interface ProviderExternalSyncContract {
    val providerType: ProviderType
    val provenance: SpecProvenance // Must remain AWAITING_RE_SPEC until Blutter endpoints are verified
    suspend fun fetchSubscriberDirectory(companyId: String): CompanyApiOutcome<Int>
    suspend fun fetchLiveSessions(companyId: String): CompanyApiOutcome<Int>
}

interface SectorFlowSyncContract {
    val provenance: SpecProvenance // RE-05 / RE-06: sector_flow_controller schema awaits Blutter
    suspend fun pullTowerSectorFlowTree(companyId: String): CompanyApiOutcome<String>
    suspend fun pushVerifiedSectorDraft(companyId: String, payloadJson: String): CompanyApiOutcome<Unit>
}

interface MonitoringTelemetrySyncContract {
    val provenance: SpecProvenance // RE-09 / RE-10: original remote upload & cadence await Blutter
    suspend fun syncMonitoringProfileToRemote(companyId: String, profileId: String): CompanyApiOutcome<Unit>
}
