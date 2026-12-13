package com.example.viewmodel

import com.example.core.security.ProductionReadOnlyGuard
import com.example.core.preferences.UserUiPreferences
import com.example.data.model.Company
import com.example.data.model.NetworkDevice
import com.example.data.model.Subscriber
import com.example.noc.adapters.BaseSnmpOltDriver
import com.example.noc.adapters.FiberOltDriverRegistry
import com.example.noc.adapters.OltProbeReport
import com.example.noc.adapters.RealSnmpClient
import com.example.noc.adapters.SnmpV3AuthConfig
import com.example.noc.contracts.SnmpTargetSpec
import com.example.noc.contracts.SnmpVersion
import com.example.noc.engine.SubscriberAssociationEngine
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.DistributionBox
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.PonPort
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.TransportSockets
import java.util.UUID

/**
 * Modular Phase 4 helper for MainErpViewModel:
 * - Scopes all FTTH/ODN/Tower Builder/Incident Link collections per company
 * - Reconciles real Subscriber <-> Tower / Sector / CPE / PPPoE / PON / Box / ONT associations
 * - Executes Read-Only multi-vendor OLT SNMP probes & records historical optical samples
 */
object NocPhase4Delegate {

    fun scopePhase4Snapshot(
        raw: NocSnapshot,
        prefs: UserUiPreferences,
        activeComp: Company?,
        subscribers: List<Subscriber>,
        networkDevices: List<NetworkDevice>
    ): NocSnapshot {
        val isDemo = raw.workspaceMode == NocWorkspaceMode.SYNTHETIC_DEMO
        fun matchCompany(cid: String): Boolean =
            prefs.allCompaniesCombined || activeComp == null || cid == activeComp.id ||
                (isDemo && raw.sites.none { it.companyId == activeComp.id } && cid == "comp_noor")

        val scopedNodes = raw.nodes.filter { matchCompany(it.companyId) }
        val nodeIds = scopedNodes.map { it.id }.toSet()
        val scopedSites = raw.sites.filter { matchCompany(it.companyId) }
        val scopedSectors = raw.sectors.filter { matchCompany(it.companyId) }
        val scopedSessions = raw.sessions.filter { matchCompany(it.companyId) }
        val sessionKeys = scopedSessions.filter { it.sessionId.startsWith("ros:") && it.subscriberId.isNotBlank() }
            .mapTo(hashSetOf()) { com.example.noc.engine.RouterSubscriberTraffic.historyKey(it) }
        val scopedBindings = raw.subscriberBindings.filter { matchCompany(it.companyId) }
        val scopedOlts = raw.olts.filter { matchCompany(it.companyId) }
        val oltIds = scopedOlts.map { it.id }.toSet()
        val scopedPonPorts = raw.ponPorts.filter { matchCompany(it.companyId) }
        val scopedSplitters = raw.splitters.filter { matchCompany(it.companyId) }
        val scopedBoxes = raw.distributionBoxes.filter { matchCompany(it.companyId) }
        val scopedBoxPorts = raw.boxPorts.filter { matchCompany(it.companyId) }
        val scopedOnus = raw.onus.filter { matchCompany(it.companyId) }
        val scopedOptical = raw.opticalReadings.filter { matchCompany(it.companyId) || it.oltId in oltIds }
        val scopedLevels = raw.towerLevels.filter { matchCompany(it.companyId) }
        val scopedPlacements = raw.towerPlacements.filter { matchCompany(it.companyId) }
        val scopedIncidentLinks = raw.incidentLinks.filter { matchCompany(it.companyId) }

        val scopedSubs = subscribers.filter { matchCompany(it.companyId) }
        val scopedDevs = networkDevices.filter { matchCompany(it.companyId) }
        val associations = SubscriberAssociationEngine.reconcile(
            companyId = "", // already company-scoped above (supports allCompaniesCombined seamlessly)
            subscribers = scopedSubs,
            bindings = scopedBindings,
            sites = scopedSites,
            sectors = scopedSectors,
            nodes = scopedNodes,
            networkDevices = scopedDevs,
            sessions = scopedSessions,
            olts = scopedOlts,
            ponPorts = scopedPonPorts,
            boxes = scopedBoxes,
            boxPorts = scopedBoxPorts,
            onus = scopedOnus,
            opticalReadings = scopedOptical
        )

        return raw.copy(
            regions = raw.regions.filter { matchCompany(it.companyId) },
            pops = raw.pops.filter { matchCompany(it.companyId) },
            sites = scopedSites,
            directionalLinks = raw.directionalLinks.filter { matchCompany(it.companyId) },
            sectors = scopedSectors,
            nodes = scopedNodes,
            subscriberBindings = scopedBindings,
            sessions = scopedSessions,
            telemetryHistory = raw.telemetryHistory.filter { it.nodeId in nodeIds || it.nodeId in sessionKeys },
            outages = raw.outages.filter { matchCompany(it.companyId) },
            tunnels = raw.tunnels.filter { matchCompany(it.companyId) },
            credentialProfiles = raw.credentialProfiles.filter { matchCompany(it.companyId) },
            olts = scopedOlts,
            ponPorts = scopedPonPorts,
            splitters = scopedSplitters,
            distributionBoxes = scopedBoxes,
            boxPorts = scopedBoxPorts,
            onus = scopedOnus,
            opticalReadings = scopedOptical,
            towerLevels = scopedLevels,
            towerPlacements = scopedPlacements,
            subscriberAssociations = associations,
            incidentLinks = scopedIncidentLinks
        )
    }

    data class OltProbeExecutionResult(
        val report: OltProbeReport,
        val updatedOlt: OltDevice,
        val mergedPonPorts: List<PonPort>,
        val mergedOnus: List<OnuDevice>,
        val newOpticalSamples: List<OpticalReadingSample>,
        val formattedLog: String
    )

    suspend fun executeReadOnlyOltProbe(
        olt: OltDevice,
        credProfile: DeviceCredentialProfile?,
        persistentRepo: PersistentNocRepository?,
        existingPorts: List<PonPort>,
        existingOnus: List<OnuDevice>,
        overrideCommunityOrUser: String? = null,
        overrideSecret: String? = null,
        snmpVersionOverride: SnmpVersion? = null,
        /** Phase 7B.2: selected transport — SNMP traffic flows through it when set. */
        transport: DeviceTransport? = null
    ): OltProbeExecutionResult {
        val snmpClient = transport?.let { RealSnmpClient(udpExchange = TransportSockets.udpExchange(it)) } ?: RealSnmpClient()
        val scoped = credProfile?.takeIf {
            ProductionReadOnlyGuard.matchesProfile(it, olt.companyId, olt.host, olt.protocol, olt.port) &&
                (olt.credentialProfileId.isNullOrBlank() || olt.credentialProfileId == it.id) &&
                (overrideCommunityOrUser.isNullOrBlank() || overrideCommunityOrUser == it.username) &&
                (snmpVersionOverride == null || snmpVersionOverride ==
                    (if (it.protocol == ManagementProtocol.SNMPV3) SnmpVersion.V3_AUTH_PRIV else SnmpVersion.V2C))
        }
        val effectiveSecret = overrideSecret?.takeIf { it.isNotBlank() }
            ?: if (scoped != null && persistentRepo != null) {
                persistentRepo.resolveDecryptedSecret(scoped)
            } else {
                ""
            }
        val effectiveVersion = snmpVersionOverride ?: when (olt.protocol) {
            ManagementProtocol.SNMPV3 -> SnmpVersion.V3_AUTH_PRIV
            else -> SnmpVersion.V2C
        }
        val secRef = overrideCommunityOrUser?.takeIf { it.isNotBlank() }
            ?: effectiveSecret.takeIf { effectiveVersion == SnmpVersion.V2C && it.isNotBlank() }
            ?: scoped?.username?.takeUnless { it == "SNMPv2c" }.orEmpty()

        if (effectiveVersion == SnmpVersion.V3_AUTH_PRIV && effectiveSecret.isNotBlank()) {
            val useAes = scoped?.snmpPrivProtocol == "AES" || effectiveSecret.isNotBlank()
            snmpClient.registerV3Config(
                secRef,
                SnmpV3AuthConfig(
                    username = secRef,
                    authPassword = effectiveSecret,
                    privPassword = if (useAes) effectiveSecret else "",
                    useSha256 = useAes,
                    useAesPriv = useAes
                )
            )
        }
        val target = SnmpTargetSpec(
            host = olt.host.trim(),
            port = olt.port,
            version = effectiveVersion,
            securityProfileRef = secRef
        )

        val driver: BaseSnmpOltDriver = FiberOltDriverRegistry.createDriver(olt.vendor, snmpClient)
        val report = driver.probeFullSnapshot(olt, targetOverride = target)
        val now = System.currentTimeMillis()
        val (mergedOlt, mergedPorts, mergedOnus) = FiberOltDriverRegistry.mergeProbeIntoOltState(
            olt = olt,
            report = report,
            existingPorts = existingPorts.filter { it.oltId == olt.id },
            existingOnus = existingOnus.filter { it.oltId == olt.id },
            nowMillis = now
        )
        val samples = mergedOnus.mapNotNull { onu ->
            if (onu.freshness != DataFreshness.MEASURED) null
            else OpticalReadingSample(
                id = "opt_${onu.id}_${now}_${UUID.randomUUID().toString().take(4)}",
                companyId = olt.companyId,
                oltId = olt.id,
                ponPortId = onu.ponPortId,
                onuId = onu.id,
                timestampMillis = now,
                rxPowerDbm = onu.rxPowerDbm,
                txPowerDbm = onu.txPowerDbm,
                oltRxDbm = onu.oltRxDbm,
                temperatureC = onu.temperatureC,
                voltageV = onu.voltageV,
                source = if (effectiveVersion == SnmpVersion.V3_AUTH_PRIV) TelemetrySource.SNMPV3_POLL else TelemetrySource.SNMPV2C_POLL,
                freshness = DataFreshness.MEASURED
            )
        }
        val logText = buildString {
            appendLine("[${olt.vendor.labelAr}] ${olt.name} (${olt.host}:${olt.port}) -> ${report.freshness.name}")
            appendLine(report.diagnosticSummary)
            if (report.unsupportedWarnings.isNotEmpty()) {
                appendLine("UNSUPPORTED: ${report.unsupportedWarnings.joinToString(" | ")}")
            }
            if (report.unconfiguredOnus.isNotEmpty()) {
                appendLine("Autofind Unconfigured ONTs: ${report.unconfiguredOnus.joinToString { it.ontSerial }}")
            }
        }.trim()

        return OltProbeExecutionResult(
            report = report,
            updatedOlt = mergedOlt,
            mergedPonPorts = mergedPorts,
            mergedOnus = mergedOnus,
            newOpticalSamples = samples,
            formattedLog = logText
        )
    }

    fun buildDefaultBoxPorts(box: DistributionBox): List<com.example.noc.model.DistributionBoxPort> =
        (1..box.capacityPorts.coerceIn(2, 32)).map { num ->
            com.example.noc.model.DistributionBoxPort(
                id = "bp_${box.id}_$num",
                companyId = box.companyId,
                boxId = box.id,
                portNumber = num
            )
        }
}
