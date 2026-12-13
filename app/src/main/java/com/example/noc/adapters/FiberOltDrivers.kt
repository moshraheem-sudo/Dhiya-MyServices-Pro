package com.example.noc.adapters

import com.example.core.security.ProductionReadOnlyGuard
import com.example.data.model.DeviceVendor
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.contracts.FiberOltServiceContract
import com.example.noc.contracts.OntDiagnosticSnapshot
import com.example.noc.contracts.PonPortSnapshot
import com.example.noc.contracts.SnmpTargetSpec
import com.example.noc.contracts.SnmpVarBind
import com.example.noc.contracts.SnmpVersion
import com.example.noc.contracts.SpecProvenance
import com.example.noc.model.DataFreshness
import com.example.noc.model.OltCapabilityMatrix
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.PonPort
import com.example.noc.model.PonTechnology
import kotlin.math.roundToInt

/**
 * Verified public vendor MIB OID profile for strictly read-only SNMP GET / GETNEXT queries.
 * Zero SNMP SET or config-mutating commands exist anywhere in this driver stack.
 */
data class OltVendorMibProfile(
    val vendor: DeviceVendor,
    val familyName: String,
    val ponTech: PonTechnology,
    val ponStatusRootOid: String,
    val ponTxPowerRootOid: String,
    val onuSerialRootOid: String,
    val onuStatusRootOid: String,
    val onuRxPowerRootOid: String,
    val onuTxPowerRootOid: String,
    val onuOltRxRootOid: String?,
    val onuDistanceRootOid: String?,
    val onuLastDownCauseRootOid: String?,
    val unconfiguredOntRootOid: String?,
    val opticalScaleDivisor: Double = 100.0, // e.g. 0.01 dBm = raw / 100.0
    val defaultCapabilities: OltCapabilityMatrix
) {
    fun decodeOpticalPower(raw: String?): Double? {
        if (raw.isNullOrBlank() || raw.startsWith("UNSUPPORTED:")) return null
        val parsed = raw.trim().toDoubleOrNull() ?: return null
        // Some firmware builds report dBm directly as string or already scaled < 50 and > -50
        return if (parsed in -55.0..15.0 && raw.contains('.')) {
            (parsed * 100.0).roundToInt() / 100.0
        } else if (parsed > 200 || parsed < -200) {
            val scaled = parsed / opticalScaleDivisor
            if (scaled in -55.0..15.0) (scaled * 100.0).roundToInt() / 100.0 else null
        } else {
            (parsed * 100.0).roundToInt() / 100.0
        }
    }
}

data class OltProbeReport(
    val vendor: DeviceVendor,
    val capabilityMatrix: OltCapabilityMatrix,
    val ponPorts: List<PonPortSnapshot>,
    val onus: List<OntDiagnosticSnapshot>,
    val unconfiguredOnus: List<OntDiagnosticSnapshot>,
    val freshness: DataFreshness,
    val temperatureC: Double? = null,
    val uptimeSeconds: Long? = null,
    val latencyMs: Long = 0L,
    val unsupportedWarnings: List<String> = emptyList(),
    val diagnosticSummary: String = "",
    val isReadOnly: Boolean = true
)

sealed class BaseSnmpOltDriver(
    protected val profile: OltVendorMibProfile,
    protected val snmpClient: RealSnmpClient,
    protected val defaultTargetSpec: (String) -> SnmpTargetSpec = { host ->
        SnmpTargetSpec(
            host = host,
            port = 161,
            version = if (profile.defaultCapabilities.supportsSnmpV3) SnmpVersion.V3_AUTH_PRIV else SnmpVersion.V2C,
            securityProfileRef = ""
        )
    }
) : FiberOltServiceContract {

    override val supportedVendor: DeviceVendor = profile.vendor
    override val provenance: SpecProvenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME

    open fun baseCapabilities(): OltCapabilityMatrix = profile.defaultCapabilities

    override suspend fun listPonPorts(oltHost: String): CompanyApiOutcome<List<PonPortSnapshot>> =
        listPonPortsWithTarget(oltHost, defaultTargetSpec(oltHost))

    suspend fun listPonPortsWithTarget(
        oltHost: String,
        target: SnmpTargetSpec
    ): CompanyApiOutcome<List<PonPortSnapshot>> {
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(oltHost, useHttpsOrTunnel = false)
        if (guard.isFailure) {
            return CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked public host")
        }
        val statusRes = snmpClient.walkSubtree(target, profile.ponStatusRootOid)
        val txRes = snmpClient.walkSubtree(target, profile.ponTxPowerRootOid)
        val tempRes = snmpClient.getOids(target, listOf(VendorSnmpMibCatalog.OID_ENTITY_SENSOR_VALUE))

        val statusBinds = when (statusRes) {
            is CompanyApiOutcome.Success -> statusRes.data
            is CompanyApiOutcome.Unauthorized -> return statusRes
            is CompanyApiOutcome.Unconfigured -> return statusRes
            is CompanyApiOutcome.TransportFailure -> return statusRes
        }
        val txBinds = (txRes as? CompanyApiOutcome.Success)?.data.orEmpty()
        val tempC = (tempRes as? CompanyApiOutcome.Success)?.data?.firstOrNull()
            ?.rawValue?.takeIf { !it.startsWith("UNSUPPORTED:") }?.toDoubleOrNull()

        val txBySuffix = txBinds.associateBy { it.oid.removePrefix(profile.ponTxPowerRootOid).trimStart('.') }
        val onusAll = walkOnuSubtrees(target)
        val ports = statusBinds.mapIndexed { idx, vb ->
            val suffix = vb.oid.removePrefix(profile.ponStatusRootOid).trimStart('.').ifBlank { (idx + 1).toString() }
            val slotPort = formatSlotPort(suffix, idx)
            val txRaw = txBySuffix[suffix]?.rawValue
            val portOnus = onusAll.filter { it.ponPortLabel == slotPort || onusAll.size == statusBinds.size || suffix == (idx + 1).toString() }
            PonPortSnapshot(
                oltNodeId = oltHost,
                slotPortLabel = slotPort,
                totalOnus = portOnus.size,
                onlineOnus = portOnus.count { it.status == "ONLINE" },
                txOpticalPowerDbm = profile.decodeOpticalPower(txRaw),
                temperatureC = tempC
            )
        }
        return CompanyApiOutcome.Success(ports, statusRes.latencyMs)
    }

    override suspend fun listOnusForPort(oltHost: String, ponPortLabel: String): CompanyApiOutcome<List<OntDiagnosticSnapshot>> {
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(oltHost, useHttpsOrTunnel = false)
        if (guard.isFailure) {
            return CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked public host")
        }
        val target = defaultTargetSpec(oltHost)
        val start = System.currentTimeMillis()
        val walked = walkOnuSubtrees(target, forcedPortLabel = ponPortLabel)
        val filtered = walked.filter { it.ponPortLabel == ponPortLabel || ponPortLabel.isBlank() }
        return CompanyApiOutcome.Success(filtered, System.currentTimeMillis() - start)
    }

    override suspend fun listUnconfiguredOnus(oltHost: String): CompanyApiOutcome<List<OntDiagnosticSnapshot>> =
        listUnconfiguredOnusWithTarget(oltHost, defaultTargetSpec(oltHost))

    suspend fun listUnconfiguredOnusWithTarget(
        oltHost: String,
        target: SnmpTargetSpec
    ): CompanyApiOutcome<List<OntDiagnosticSnapshot>> {
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(oltHost, useHttpsOrTunnel = false)
        if (guard.isFailure) {
            return CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked public host")
        }
        val root = profile.unconfiguredOntRootOid
            ?: return CompanyApiOutcome.Unconfigured(
                "${profile.vendor.labelAr}: اكتشاف ONT غير المهيأة غير مدعوم في MIB الموثق (UNSUPPORTED)"
            )
        return when (val walk = snmpClient.walkSubtree(target, root)) {
            is CompanyApiOutcome.Success -> {
                val items = walk.data.mapIndexedNotNull { idx, vb ->
                    if (vb.rawValue.startsWith("UNSUPPORTED:") || vb.rawValue.isBlank()) null
                    else {
                        val suffix = vb.oid.removePrefix(root).trimStart('.')
                        OntDiagnosticSnapshot(
                            ontSerial = vb.rawValue.trim(),
                            ponPortLabel = formatSlotPort(suffix, idx),
                            onuIndex = idx + 1,
                            status = OnuOperStatus.UNCONFIGURED.name,
                            opticalRxDbm = null,
                            opticalTxDbm = null,
                            oltRxDbm = null,
                            distanceMeters = null,
                            lastDownReason = null
                        )
                    }
                }
                CompanyApiOutcome.Success(items, walk.latencyMs)
            }
            is CompanyApiOutcome.Unauthorized -> walk
            is CompanyApiOutcome.Unconfigured -> walk
            is CompanyApiOutcome.TransportFailure -> walk
        }
    }

    suspend fun probeFullSnapshot(olt: OltDevice, targetOverride: SnmpTargetSpec? = null): OltProbeReport {
        val host = olt.host.trim()
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(host, useHttpsOrTunnel = false)
        if (guard.isFailure) {
            return OltProbeReport(
                vendor = profile.vendor,
                capabilityMatrix = baseCapabilities(),
                ponPorts = emptyList(),
                onus = emptyList(),
                unconfiguredOnus = emptyList(),
                freshness = DataFreshness.UNSUPPORTED,
                unsupportedWarnings = listOf(guard.exceptionOrNull()?.message ?: "Blocked host"),
                diagnosticSummary = guard.exceptionOrNull()?.message ?: "Blocked host",
                isReadOnly = true
            )
        }
        val target = targetOverride ?: defaultTargetSpec(host)
        val start = System.currentTimeMillis()
        val sysMetrics = snmpClient.probeVendorMetrics(target, profile.vendor.name)
        val ponRes = if (!baseCapabilities().isOltSupported) {
            listPonPorts(host)
        } else {
            listPonPortsWithTarget(host, target)
        }
        val targetPort = (ponRes as? CompanyApiOutcome.Success)?.data?.firstOrNull()?.slotPortLabel ?: "0/1/1"
        val onuList = if (!baseCapabilities().isOltSupported) emptyList() else walkOnuSubtrees(target, forcedPortLabel = targetPort)
        val uncfgRes = if (!baseCapabilities().isOltSupported) {
            listUnconfiguredOnus(host)
        } else {
            listUnconfiguredOnusWithTarget(host, target)
        }

        val warnings = baseCapabilities().unsupportedReasons.toMutableList()
        if (uncfgRes is CompanyApiOutcome.Unconfigured) {
            warnings += uncfgRes.reason
        }
        val detectedCaps = baseCapabilities().copy(
            supportsUnconfiguredOntDiscovery = uncfgRes is CompanyApiOutcome.Success && baseCapabilities().supportsUnconfiguredOntDiscovery,
            unsupportedReasons = warnings.distinct()
        )
        val elapsed = System.currentTimeMillis() - start
        val tempC = (sysMetrics as? CompanyApiOutcome.Success)?.data?.temperatureC
        val uptimeSec = (sysMetrics as? CompanyApiOutcome.Success)?.data?.uptimeTicks?.div(100L)

        return when (ponRes) {
            is CompanyApiOutcome.Success -> OltProbeReport(
                vendor = profile.vendor,
                capabilityMatrix = detectedCaps,
                ponPorts = ponRes.data,
                onus = onuList,
                unconfiguredOnus = (uncfgRes as? CompanyApiOutcome.Success)?.data.orEmpty(),
                freshness = if (ponRes.data.isEmpty() && onuList.isEmpty()) DataFreshness.CACHED else DataFreshness.MEASURED,
                temperatureC = tempC,
                uptimeSeconds = uptimeSec,
                latencyMs = elapsed,
                unsupportedWarnings = warnings.distinct(),
                diagnosticSummary = "${profile.familyName}: ${ponRes.data.size} PON, ${onuList.size} ONT (RO SNMP ${elapsed}ms)"
            )
            is CompanyApiOutcome.TransportFailure -> OltProbeReport(
                vendor = profile.vendor,
                capabilityMatrix = detectedCaps,
                ponPorts = emptyList(),
                onus = emptyList(),
                unconfiguredOnus = emptyList(),
                freshness = DataFreshness.UNKNOWN,
                latencyMs = elapsed,
                unsupportedWarnings = warnings.distinct(),
                diagnosticSummary = "SNMP غير متاح الآن (${ponRes.cause}) — يتم إبقاء القيم المعروفة مع وسم UNKNOWN/CACHED"
            )
            is CompanyApiOutcome.Unauthorized -> OltProbeReport(
                vendor = profile.vendor,
                capabilityMatrix = detectedCaps,
                ponPorts = emptyList(),
                onus = emptyList(),
                unconfiguredOnus = emptyList(),
                freshness = DataFreshness.UNSUPPORTED,
                unsupportedWarnings = listOf(ponRes.message),
                diagnosticSummary = ponRes.message
            )
            is CompanyApiOutcome.Unconfigured -> OltProbeReport(
                vendor = profile.vendor,
                capabilityMatrix = detectedCaps,
                ponPorts = emptyList(),
                onus = emptyList(),
                unconfiguredOnus = emptyList(),
                freshness = DataFreshness.UNSUPPORTED,
                unsupportedWarnings = listOf(ponRes.reason),
                diagnosticSummary = ponRes.reason
            )
        }
    }

    private suspend fun walkOnuSubtrees(target: SnmpTargetSpec, forcedPortLabel: String? = null): List<OntDiagnosticSnapshot> {
        val serialBinds = (snmpClient.walkSubtree(target, profile.onuSerialRootOid) as? CompanyApiOutcome.Success)?.data.orEmpty()
        val statusBinds = (snmpClient.walkSubtree(target, profile.onuStatusRootOid) as? CompanyApiOutcome.Success)?.data.orEmpty()
        val rxBinds = (snmpClient.walkSubtree(target, profile.onuRxPowerRootOid) as? CompanyApiOutcome.Success)?.data.orEmpty()
        val txBinds = (snmpClient.walkSubtree(target, profile.onuTxPowerRootOid) as? CompanyApiOutcome.Success)?.data.orEmpty()
        val oltRxBinds = profile.onuOltRxRootOid?.let { (snmpClient.walkSubtree(target, it) as? CompanyApiOutcome.Success)?.data }.orEmpty()
        val distBinds = profile.onuDistanceRootOid?.let { (snmpClient.walkSubtree(target, it) as? CompanyApiOutcome.Success)?.data }.orEmpty()
        val downBinds = profile.onuLastDownCauseRootOid?.let { (snmpClient.walkSubtree(target, it) as? CompanyApiOutcome.Success)?.data }.orEmpty()

        fun bySuffix(root: String, list: List<SnmpVarBind>): Map<String, String> =
            list.associate { it.oid.removePrefix(root).trimStart('.') to it.rawValue }

        val statusMap = bySuffix(profile.onuStatusRootOid, statusBinds)
        val rxMap = bySuffix(profile.onuRxPowerRootOid, rxBinds)
        val txMap = bySuffix(profile.onuTxPowerRootOid, txBinds)
        val oltRxMap = profile.onuOltRxRootOid?.let { bySuffix(it, oltRxBinds) }.orEmpty()
        val distMap = profile.onuDistanceRootOid?.let { bySuffix(it, distBinds) }.orEmpty()
        val downMap = profile.onuLastDownCauseRootOid?.let { bySuffix(it, downBinds) }.orEmpty()

        return serialBinds.mapIndexed { idx, vb ->
            val suffix = vb.oid.removePrefix(profile.onuSerialRootOid).trimStart('.')
            val portLabel = forcedPortLabel ?: formatSlotPort(suffix, 0)
            val onuIdx = suffix.split('.').lastOrNull()?.toIntOrNull() ?: (idx + 1)
            val rawStatus = statusMap[suffix]
            OntDiagnosticSnapshot(
                ontSerial = vb.rawValue.trim(),
                ponPortLabel = portLabel,
                onuIndex = onuIdx,
                status = normalizeOnuStatus(rawStatus).name,
                opticalRxDbm = profile.decodeOpticalPower(rxMap[suffix]),
                opticalTxDbm = profile.decodeOpticalPower(txMap[suffix]),
                oltRxDbm = profile.decodeOpticalPower(oltRxMap[suffix]),
                distanceMeters = distMap[suffix]?.toIntOrNull(),
                lastDownReason = downMap[suffix]?.takeIf { !it.startsWith("UNSUPPORTED:") && it.isNotBlank() }
            )
        }
    }

    protected open fun normalizeOnuStatus(raw: String?): OnuOperStatus = when (raw?.trim()?.lowercase()) {
        "1", "3", "online", "up", "working", "active" -> OnuOperStatus.ONLINE
        "4", "los", "losi" -> OnuOperStatus.LOS
        "3_dg", "6", "dyinggasp", "dying-gasp", "poweroff" -> OnuOperStatus.DYING_GASP
        "2", "offline", "down" -> OnuOperStatus.OFFLINE
        else -> OnuOperStatus.UNKNOWN
    }

    protected open fun formatSlotPort(suffix: String, fallbackIdx: Int): String {
        val parts = suffix.split('.').mapNotNull { it.toIntOrNull() }
        return when {
            parts.size >= 3 -> "${parts[0]}/${parts[1]}/${parts[2]}"
            parts.size == 2 -> "0/${parts[0]}/${parts[1]}"
            parts.size == 1 -> "0/1/${parts[0]}"
            else -> "0/1/${fallbackIdx + 1}"
        }
    }
}

class HuaweiOltDriver(snmpClient: RealSnmpClient = RealSnmpClient()) : BaseSnmpOltDriver(
    profile = OltVendorMibProfile(
        vendor = DeviceVendor.HUAWEI,
        familyName = "Huawei MA5600T / MA5608T / MA5800 (HW-XPON-MIB)",
        ponTech = PonTechnology.GPON,
        ponStatusRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.21.1.10",
        ponTxPowerRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.23.1.4",
        onuSerialRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.43.1.3",
        onuStatusRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.46.1.15",
        onuRxPowerRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.51.1.4",
        onuTxPowerRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.51.1.5",
        onuOltRxRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.51.1.6",
        onuDistanceRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.46.1.20",
        onuLastDownCauseRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.46.1.24",
        unconfiguredOntRootOid = "1.3.6.1.4.1.2011.6.128.1.1.2.48.1.2",
        opticalScaleDivisor = 100.0,
        defaultCapabilities = OltCapabilityMatrix(
            vendor = DeviceVendor.HUAWEI,
            isOltSupported = true,
            isPartialSupport = false,
            supportsSnmpV2c = true,
            supportsSnmpV3 = true,
            supportsPonMatrix = true,
            supportsOpticalDom = true,
            supportsOltRx = true,
            supportsUnconfiguredOntDiscovery = true,
            supportsOntDistance = true,
            supportsLastDownCause = true,
            driverSummary = "Huawei HW-XPON-MIB RO Driver (SNMPv2c/v3, Optical DOM, Autofind, Ranging, Down-Cause)"
        )
    ),
    snmpClient = snmpClient
)

class ZteOltDriver(snmpClient: RealSnmpClient = RealSnmpClient()) : BaseSnmpOltDriver(
    profile = OltVendorMibProfile(
        vendor = DeviceVendor.ZTE,
        familyName = "ZTE ZXA10 C300 / C320 / C600 (ZTE-AN-GPON-MIB)",
        ponTech = PonTechnology.GPON,
        ponStatusRootOid = "1.3.6.1.4.1.3902.1012.3.13.1.1.1",
        ponTxPowerRootOid = "1.3.6.1.4.1.3902.1012.3.13.1.1.2",
        onuSerialRootOid = "1.3.6.1.4.1.3902.1012.3.28.1.1.5",
        onuStatusRootOid = "1.3.6.1.4.1.3902.1012.3.28.2.1.4",
        onuRxPowerRootOid = "1.3.6.1.4.1.3902.1012.3.50.12.1.1.10",
        onuTxPowerRootOid = "1.3.6.1.4.1.3902.1012.3.50.12.1.1.14",
        onuOltRxRootOid = "1.3.6.1.4.1.3902.1012.3.50.12.1.1.18",
        onuDistanceRootOid = "1.3.6.1.4.1.3902.1012.3.28.2.1.12",
        onuLastDownCauseRootOid = "1.3.6.1.4.1.3902.1012.3.28.2.1.7",
        unconfiguredOntRootOid = "1.3.6.1.4.1.3902.1012.3.13.3.1.2",
        opticalScaleDivisor = 100.0,
        defaultCapabilities = OltCapabilityMatrix(
            vendor = DeviceVendor.ZTE,
            isOltSupported = true,
            isPartialSupport = false,
            supportsSnmpV2c = true,
            supportsSnmpV3 = true,
            supportsPonMatrix = true,
            supportsOpticalDom = true,
            supportsOltRx = true,
            supportsUnconfiguredOntDiscovery = true,
            supportsOntDistance = true,
            supportsLastDownCause = true,
            driverSummary = "ZTE ZXAN GPON RO Driver (SNMPv2c/v3, PON DOM, Uncfg ONT, Distance, Offline Cause)"
        )
    ),
    snmpClient = snmpClient
) {
    override fun normalizeOnuStatus(raw: String?): OnuOperStatus = when (raw?.trim()?.lowercase()) {
        "3", "1", "working", "online" -> OnuOperStatus.ONLINE
        "4", "los" -> OnuOperStatus.LOS
        "6", "dying-gasp", "dyinggasp" -> OnuOperStatus.DYING_GASP
        "2", "5", "offline", "offLine" -> OnuOperStatus.OFFLINE
        else -> OnuOperStatus.UNKNOWN
    }
}

class BdcomOltDriver(snmpClient: RealSnmpClient = RealSnmpClient()) : BaseSnmpOltDriver(
    profile = OltVendorMibProfile(
        vendor = DeviceVendor.BDCOM,
        familyName = "BDCOM P3310 / P3608 / GP3600 (NMS-EPON-MIB)",
        ponTech = PonTechnology.EPON,
        ponStatusRootOid = "1.3.6.1.4.1.3320.101.107.1.1",
        ponTxPowerRootOid = "1.3.6.1.4.1.3320.101.107.1.3",
        onuSerialRootOid = "1.3.6.1.4.1.3320.101.10.1.1.3",
        onuStatusRootOid = "1.3.6.1.4.1.3320.101.10.1.1.26",
        onuRxPowerRootOid = "1.3.6.1.4.1.3320.101.10.5.1.5",
        onuTxPowerRootOid = "1.3.6.1.4.1.3320.101.10.5.1.6",
        onuOltRxRootOid = null,
        onuDistanceRootOid = "1.3.6.1.4.1.3320.101.10.1.1.27",
        onuLastDownCauseRootOid = null,
        unconfiguredOntRootOid = null,
        opticalScaleDivisor = 10.0,
        defaultCapabilities = OltCapabilityMatrix(
            vendor = DeviceVendor.BDCOM,
            isOltSupported = true,
            isPartialSupport = true,
            supportsSnmpV2c = true,
            supportsSnmpV3 = false,
            supportsPonMatrix = true,
            supportsOpticalDom = true,
            supportsOltRx = false,
            supportsUnconfiguredOntDiscovery = false,
            supportsOntDistance = true,
            supportsLastDownCause = false,
            driverSummary = "BDCOM NMS-EPON RO Driver (SNMPv2c; EPON لا يدعم Autofind أو OLT-Rx عبر هذا MIB)",
            unsupportedReasons = listOf(
                "طرازات BDCOM P3310 EPON لا تدعم جدول Unconfigured ONT Autofind القياسي",
                "قراءة OLT-Rx و SNMPv3 غير متوفرة في EPON MIB الأساسي"
            )
        )
    ),
    snmpClient = snmpClient
)

class CDataOltDriver(snmpClient: RealSnmpClient = RealSnmpClient()) : BaseSnmpOltDriver(
    profile = OltVendorMibProfile(
        vendor = DeviceVendor.CDATA,
        familyName = "C-Data FD11xx / FD16xx (CDATA-FD-MIB)",
        ponTech = PonTechnology.GPON,
        ponStatusRootOid = "1.3.6.1.4.1.34592.1.3.100.11.2.1.2",
        ponTxPowerRootOid = "1.3.6.1.4.1.34592.1.3.100.11.2.1.4",
        onuSerialRootOid = "1.3.6.1.4.1.34592.1.3.100.12.1.1.4",
        onuStatusRootOid = "1.3.6.1.4.1.34592.1.3.100.12.1.1.6",
        onuRxPowerRootOid = "1.3.6.1.4.1.34592.1.3.100.12.3.1.1.2",
        onuTxPowerRootOid = "1.3.6.1.4.1.34592.1.3.100.12.3.1.1.3",
        onuOltRxRootOid = null,
        onuDistanceRootOid = "1.3.6.1.4.1.34592.1.3.100.12.1.1.8",
        onuLastDownCauseRootOid = null,
        unconfiguredOntRootOid = "1.3.6.1.4.1.34592.1.3.100.12.2.1.2",
        opticalScaleDivisor = 100.0,
        defaultCapabilities = OltCapabilityMatrix(
            vendor = DeviceVendor.CDATA,
            isOltSupported = true,
            isPartialSupport = true,
            supportsSnmpV2c = true,
            supportsSnmpV3 = false,
            supportsPonMatrix = true,
            supportsOpticalDom = true,
            supportsOltRx = false,
            supportsUnconfiguredOntDiscovery = true,
            supportsOntDistance = true,
            supportsLastDownCause = false,
            driverSummary = "C-Data FD-MIB RO Driver (SNMPv2c, PON, ONT DOM & Distance; بدون OLT-Rx)",
            unsupportedReasons = listOf("قراءة OLT-Rx و Last-Down Cause غير موحدة في طرازات FD11xx عبر SNMPv2c")
        )
    ),
    snmpClient = snmpClient
)

class HsgqOltDriver(snmpClient: RealSnmpClient = RealSnmpClient()) : BaseSnmpOltDriver(
    profile = OltVendorMibProfile(
        vendor = DeviceVendor.HSGQ,
        familyName = "HSGQ E04 / G08 (Partial Enterprise MIB)",
        ponTech = PonTechnology.GPON,
        ponStatusRootOid = "1.3.6.1.4.1.50224.3.11.1.1.3",
        ponTxPowerRootOid = "1.3.6.1.4.1.50224.3.11.1.1.5",
        onuSerialRootOid = "1.3.6.1.4.1.50224.3.12.1.1.3",
        onuStatusRootOid = "1.3.6.1.4.1.50224.3.12.1.1.5",
        onuRxPowerRootOid = "1.3.6.1.4.1.50224.3.12.2.1.2",
        onuTxPowerRootOid = "1.3.6.1.4.1.50224.3.12.2.1.3",
        onuOltRxRootOid = null,
        onuDistanceRootOid = null,
        onuLastDownCauseRootOid = null,
        unconfiguredOntRootOid = null,
        opticalScaleDivisor = 100.0,
        defaultCapabilities = OltCapabilityMatrix(
            vendor = DeviceVendor.HSGQ,
            isOltSupported = true,
            isPartialSupport = true,
            supportsSnmpV2c = true,
            supportsSnmpV3 = false,
            supportsPonMatrix = true,
            supportsOpticalDom = true,
            supportsOltRx = false,
            supportsUnconfiguredOntDiscovery = false,
            supportsOntDistance = false,
            supportsLastDownCause = false,
            driverSummary = "HSGQ Partial SNMPv2c RO Driver (الحالة و RX/TX؛ Autofind و Distance غير مدعومين)",
            unsupportedReasons = listOf(
                "جداول Unconfigured ONT و Distance و OLT-Rx غير موثقة في HSGQ SNMP العام",
                "SNMPv3 غير مدعوم في برامج التشغيل القياسية لـ HSGQ"
            )
        )
    ),
    snmpClient = snmpClient
)

class VsolOltDriver(snmpClient: RealSnmpClient = RealSnmpClient()) : BaseSnmpOltDriver(
    profile = OltVendorMibProfile(
        vendor = DeviceVendor.VSOL,
        familyName = "V-SOL V1600D / V1600G1 / V1600G2 (VSOL-OLT-MIB)",
        ponTech = PonTechnology.GPON,
        ponStatusRootOid = "1.3.6.1.4.1.37950.1.1.5.12.1.1.3",
        ponTxPowerRootOid = "1.3.6.1.4.1.37950.1.1.5.12.1.1.5",
        onuSerialRootOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.4",
        onuStatusRootOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.8",
        onuRxPowerRootOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.14",
        onuTxPowerRootOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.15",
        onuOltRxRootOid = null,
        onuDistanceRootOid = "1.3.6.1.4.1.37950.1.1.5.12.2.1.12",
        onuLastDownCauseRootOid = null,
        unconfiguredOntRootOid = null,
        opticalScaleDivisor = 100.0,
        defaultCapabilities = OltCapabilityMatrix(
            vendor = DeviceVendor.VSOL,
            isOltSupported = true,
            isPartialSupport = true,
            supportsSnmpV2c = true,
            supportsSnmpV3 = false,
            supportsPonMatrix = true,
            supportsOpticalDom = true,
            supportsOltRx = false,
            supportsUnconfiguredOntDiscovery = false,
            supportsOntDistance = true,
            supportsLastDownCause = false,
            driverSummary = "V-SOL OLT RO Driver (SNMPv2c, PON Matrix, ONT Optical RX/TX & Distance)",
            unsupportedReasons = listOf(
                "طرازات V1600D/G لا توفر جدول OLT-Rx أو Autofind موحد عبر SNMP بدون الويب الخاص"
            )
        )
    ),
    snmpClient = snmpClient
)

/**
 * Explicit UNSUPPORTED driver for NSC RTV hardware:
 * NSC RTV optical receivers/CATV amplifiers do not expose a GPON/EPON OLT PON/ONT MIB,
 * so the app refuses to fabricate PON ports or ONU readings and surfaces UNSUPPORTED clearly.
 */
class NscRtvDriver(snmpClient: RealSnmpClient = RealSnmpClient()) : BaseSnmpOltDriver(
    profile = OltVendorMibProfile(
        vendor = DeviceVendor.NSC_RTV,
        familyName = "NSC RTV (Unsupported Optical CATV Receiver)",
        ponTech = PonTechnology.GPON,
        ponStatusRootOid = "",
        ponTxPowerRootOid = "",
        onuSerialRootOid = "",
        onuStatusRootOid = "",
        onuRxPowerRootOid = "",
        onuTxPowerRootOid = "",
        onuOltRxRootOid = null,
        onuDistanceRootOid = null,
        onuLastDownCauseRootOid = null,
        unconfiguredOntRootOid = null,
        defaultCapabilities = OltCapabilityMatrix(
            vendor = DeviceVendor.NSC_RTV,
            isOltSupported = false,
            isPartialSupport = false,
            supportsSnmpV2c = false,
            supportsSnmpV3 = false,
            supportsPonMatrix = false,
            supportsOpticalDom = false,
            supportsOltRx = false,
            supportsUnconfiguredOntDiscovery = false,
            supportsOntDistance = false,
            supportsLastDownCause = false,
            driverSummary = "NSC RTV: غير مدعوم كـ OLT (UNSUPPORTED) — وحدة بث/استقبال CATV بدون واجهة GPON/EPON قياسية",
            unsupportedReasons = listOf(
                "جهاز NSC RTV غير مدعوم لإدارة OLT أو قراءة مصفوفة PON / ONT",
                "يتوفر فقط فحص الوصول الأساسي ICMP/TCP عند توفر IP إداري خاص"
            )
        )
    ),
    snmpClient = snmpClient
) {
    private val unsupportedReason =
        "UNSUPPORTED: أجهزة NSC RTV غير مدعومة كسائق OLT (وحدة CATV/RTV بدون جدول GPON/EPON MIB قياسي)"

    override suspend fun listPonPorts(oltHost: String): CompanyApiOutcome<List<PonPortSnapshot>> =
        CompanyApiOutcome.Unconfigured(unsupportedReason)

    override suspend fun listOnusForPort(oltHost: String, ponPortLabel: String): CompanyApiOutcome<List<OntDiagnosticSnapshot>> =
        CompanyApiOutcome.Unconfigured(unsupportedReason)

    override suspend fun listUnconfiguredOnus(oltHost: String): CompanyApiOutcome<List<OntDiagnosticSnapshot>> =
        CompanyApiOutcome.Unconfigured(unsupportedReason)
}

object FiberOltDriverRegistry {

    val supportedOltVendors: List<DeviceVendor> = listOf(
        DeviceVendor.HUAWEI,
        DeviceVendor.ZTE,
        DeviceVendor.BDCOM,
        DeviceVendor.CDATA,
        DeviceVendor.HSGQ,
        DeviceVendor.VSOL,
        DeviceVendor.NSC_RTV
    )

    fun createDriver(vendor: DeviceVendor, snmpClient: RealSnmpClient = RealSnmpClient()): BaseSnmpOltDriver = when (vendor) {
        DeviceVendor.HUAWEI -> HuaweiOltDriver(snmpClient)
        DeviceVendor.ZTE -> ZteOltDriver(snmpClient)
        DeviceVendor.BDCOM -> BdcomOltDriver(snmpClient)
        DeviceVendor.CDATA -> CDataOltDriver(snmpClient)
        DeviceVendor.HSGQ -> HsgqOltDriver(snmpClient)
        DeviceVendor.VSOL -> VsolOltDriver(snmpClient)
        DeviceVendor.NSC_RTV -> NscRtvDriver(snmpClient)
        else -> HsgqOltDriver(snmpClient) // fallback generic SNMPv2c RO probe
    }

    fun capabilityMatrixFor(vendor: DeviceVendor): OltCapabilityMatrix =
        createDriver(vendor).baseCapabilities()

    fun mergeProbeIntoOltState(
        olt: OltDevice,
        report: OltProbeReport,
        existingPorts: List<PonPort>,
        existingOnus: List<OnuDevice>,
        nowMillis: Long = System.currentTimeMillis()
    ): Triple<OltDevice, List<PonPort>, List<OnuDevice>> {
        if (!report.capabilityMatrix.isOltSupported) {
            return Triple(
                olt.copy(
                    capabilities = report.capabilityMatrix,
                    freshness = DataFreshness.UNSUPPORTED,
                    lastPollMillis = nowMillis,
                    notes = report.diagnosticSummary
                ),
                existingPorts,
                existingOnus
            )
        }
        val nextOlt = olt.copy(
            capabilities = report.capabilityMatrix,
            temperatureC = report.temperatureC ?: olt.temperatureC,
            uptimeSeconds = report.uptimeSeconds ?: olt.uptimeSeconds,
            freshness = report.freshness,
            lastPollMillis = nowMillis
        )
        val mergedPorts = if (report.ponPorts.isEmpty()) existingPorts else report.ponPorts.mapIndexed { idx, p ->
            val old = existingPorts.firstOrNull { it.oltId == olt.id && it.slotPortLabel == p.slotPortLabel }
            val parts = p.slotPortLabel.split('/').mapNotNull { it.toIntOrNull() }
            PonPort(
                id = old?.id ?: "pon_${olt.id}_${p.slotPortLabel.replace('/', '_')}",
                companyId = olt.companyId,
                oltId = olt.id,
                slotPortLabel = p.slotPortLabel,
                frame = parts.getOrElse(0) { 0 },
                slot = parts.getOrElse(1) { 1 },
                port = parts.getOrElse(2) { idx + 1 },
                technology = old?.technology ?: PonTechnology.GPON,
                adminUp = true,
                operUp = p.onlineOnus > 0 || p.txOpticalPowerDbm != null,
                txPowerDbm = p.txOpticalPowerDbm ?: (old?.txPowerDbm ?: 0.0),
                temperatureC = p.temperatureC ?: (old?.temperatureC ?: 0.0),
                onlineOnus = p.onlineOnus,
                totalOnus = p.totalOnus,
                freshness = report.freshness,
                lastPollMillis = nowMillis
            )
        }
        val portByLabel = mergedPorts.associateBy { it.slotPortLabel }
        val mergedOnus = if (report.onus.isEmpty()) existingOnus else report.onus.map { o ->
            val old = existingOnus.firstOrNull { it.oltId == olt.id && it.serialNumber.equals(o.ontSerial, ignoreCase = true) }
            val portId = portByLabel[o.ponPortLabel]?.id ?: old?.ponPortId ?: ""
            OnuDevice(
                id = old?.id ?: "onu_${olt.id}_${o.ontSerial.lowercase()}",
                companyId = olt.companyId,
                oltId = olt.id,
                ponPortId = portId,
                splitterId = old?.splitterId,
                boxId = old?.boxId,
                boxPortNumber = old?.boxPortNumber,
                subscriberId = old?.subscriberId,
                onuIndex = o.onuIndex,
                serialNumber = o.ontSerial,
                macAddress = old?.macAddress,
                vendor = olt.vendor,
                model = old?.model.orEmpty(),
                name = old?.name?.ifBlank { o.ontSerial } ?: o.ontSerial,
                status = enumValues<OnuOperStatus>().firstOrNull { it.name == o.status } ?: OnuOperStatus.UNKNOWN,
                rxPowerDbm = o.opticalRxDbm ?: (old?.rxPowerDbm ?: 0.0),
                txPowerDbm = o.opticalTxDbm ?: (old?.txPowerDbm ?: 0.0),
                oltRxDbm = o.oltRxDbm ?: old?.oltRxDbm,
                distanceMeters = o.distanceMeters ?: (old?.distanceMeters ?: 0),
                lastDownReason = o.lastDownReason ?: old?.lastDownReason,
                freshness = if (o.opticalRxDbm != null) DataFreshness.MEASURED else report.freshness,
                lastPollMillis = nowMillis
            )
        }
        return Triple(nextOlt, mergedPorts, mergedOnus)
    }
}
