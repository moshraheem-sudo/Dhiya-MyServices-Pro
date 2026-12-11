package com.example.noc.contracts

import com.example.data.model.DeviceVendor
import com.example.noc.model.NocNode
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.PppoeSession
import com.example.noc.model.TelemetryPoint

// --- 4. MikroTik & SNMP Channel Contracts (routeros_channel / mikrotik_api / mikrotik_binary_api / snmp_client / mikrotik_snmp) ---

enum class MikroTikProtocolKind {
    REST_V7_HTTPS,
    BINARY_API_8728,
    BINARY_API_TLS_8729,
    SNMP
}

data class RouterOsCredentialHandle(
    val host: String,
    val port: Int,
    val protocolKind: MikroTikProtocolKind,
    val username: String,
    val useReadOnlyEnforced: Boolean = true
)

data class RouterOsSystemIdentity(
    val identityName: String,
    val routerOsVersion: String,
    val boardName: String,
    val cpuLoadPct: Int,
    val freeMemoryBytes: Long,
    val uptimeText: String
)

interface MikroTikTransportChannel {
    val protocolKind: MikroTikProtocolKind
    val provenance: SpecProvenance
    suspend fun readSystemIdentity(handle: RouterOsCredentialHandle, secret: String): CompanyApiOutcome<RouterOsSystemIdentity>
    suspend fun fetchActivePppoeSessions(handle: RouterOsCredentialHandle, secret: String): CompanyApiOutcome<List<PppoeSession>>
    suspend fun disconnectPppoeSession(handle: RouterOsCredentialHandle, secret: String, sessionId: String): CompanyApiOutcome<Unit>
}

enum class SnmpVersion { V1, V2C, V3_AUTH_PRIV }

data class SnmpTargetSpec(
    val host: String,
    val port: Int = 161,
    val version: SnmpVersion = SnmpVersion.V3_AUTH_PRIV,
    val securityProfileRef: String = ""
)

data class SnmpVarBind(
    val oid: String,
    val rawValue: String
)

interface SnmpClientContract {
    val provenance: SpecProvenance
    suspend fun getOids(target: SnmpTargetSpec, oids: List<String>): CompanyApiOutcome<List<SnmpVarBind>>
    suspend fun walkSubtree(target: SnmpTargetSpec, rootOid: String): CompanyApiOutcome<List<SnmpVarBind>>
}

// --- 5. Fiber OLT / ONT Service Contracts (services/fiber/* & screens/network_devices/fiber/*) ---

data class PonPortSnapshot(
    val oltNodeId: String,
    val slotPortLabel: String, // e.g. "0/1/3"
    val totalOnus: Int,
    val onlineOnus: Int,
    val txOpticalPowerDbm: Double?,
    val temperatureC: Double?
)

data class OntDiagnosticSnapshot(
    val ontSerial: String,
    val ponPortLabel: String,
    val onuIndex: Int,
    val status: String,
    val opticalRxDbm: Double?,
    val opticalTxDbm: Double?,
    val oltRxDbm: Double?,
    val distanceMeters: Int?,
    val lastDownReason: String? = null
)

interface FiberOltServiceContract {
    val supportedVendor: DeviceVendor
    val provenance: SpecProvenance
    suspend fun listPonPorts(oltHost: String): CompanyApiOutcome<List<PonPortSnapshot>>
    suspend fun listOnusForPort(oltHost: String, ponPortLabel: String): CompanyApiOutcome<List<OntDiagnosticSnapshot>>
    suspend fun listUnconfiguredOnus(oltHost: String): CompanyApiOutcome<List<OntDiagnosticSnapshot>>
}

// --- 6. Tower Layout & Sector Flow Contracts (tower_api / tower_layout / sector_flow*) ---

data class TowerDirectionalLink(
    val linkId: String,
    val fromNodeId: String,
    val toNodeId: String,
    val fromSiteId: String,
    val toSiteId: String,
    val azimuthDeg: Int?,
    val distanceMeters: Int?,
    val isBackhaul: Boolean
)

data class TowerLayoutSnapshot(
    val companyId: String,
    val sites: List<NocSite>,
    val sectors: List<NocSector>,
    val nodes: List<NocNode>,
    val directionalLinks: List<TowerDirectionalLink>,
    val provenance: SpecProvenance = SpecProvenance.AWAITING_RE_SPEC
)

enum class SectorFlowStep {
    IDLE,
    SELECT_TOWER,
    INSPECT_SECTOR_UPLINK,
    BIND_SUBSCRIBERS,
    VERIFY_SIGNAL_THRESHOLDS,
    COMPLETED
}

data class SectorFlowSessionState(
    val sessionId: String,
    val companyId: String,
    val sectorId: String?,
    val currentStep: SectorFlowStep = SectorFlowStep.IDLE,
    val selectedSubscriberIds: List<String> = emptyList(),
    val provenance: SpecProvenance = SpecProvenance.AWAITING_RE_SPEC
)

interface TowerTopologyServiceContract {
    val provenance: SpecProvenance
    suspend fun loadTowerLayout(companyId: String): CompanyApiOutcome<TowerLayoutSnapshot>
    suspend fun advanceSectorFlow(session: SectorFlowSessionState): SectorFlowSessionState
}

// --- 7. Subscriber Uplink & Traffic Telemetry Contracts (subscriber_uplink / subscriber_usage_store / traffic_api) ---

data class SubscriberUplinkMapping(
    val subscriberId: String,
    val nasNodeId: String?,
    val siteId: String?,
    val sectorId: String?,
    val ontSerialOrMac: String?,
    val uplinkSource: SpecProvenance = SpecProvenance.AWAITING_RE_SPEC
)

data class LiveRateSample(
    val subscriberId: String,
    val rxBps: Long,
    val txBps: Long,
    val sampledAtMillis: Long,
    val isLiveRealTime: Boolean = false
)

interface SubscriberTelemetryContract {
    val provenance: SpecProvenance
    suspend fun resolveUplink(subscriberId: String): CompanyApiOutcome<SubscriberUplinkMapping>
    suspend fun readCurrentSession(subscriberId: String): CompanyApiOutcome<PppoeSession?>
    suspend fun readUsageSeries(subscriberId: String, windowDays: Int): CompanyApiOutcome<List<TelemetryPoint>>
    suspend fun pollLiveRate(subscriberId: String): CompanyApiOutcome<LiveRateSample>
}
