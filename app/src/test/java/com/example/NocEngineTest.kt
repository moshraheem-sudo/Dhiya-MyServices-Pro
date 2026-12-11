package com.example

import com.example.data.model.DeviceVendor
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.model.ProviderType
import com.example.integrations.ProviderAdapterRegistry
import com.example.noc.adapters.FirmwareCapabilityDetector
import com.example.noc.adapters.ManagementAccessGuard
import com.example.noc.contracts.AlertSuppressionPolicy
import com.example.noc.contracts.ArchitectureReadinessRegistry
import com.example.noc.contracts.NetworkReachabilitySnapshot
import com.example.noc.contracts.SpecProvenance
import com.example.noc.contracts.SweepScheduleConfig
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.engine.RootCauseAnalyzer
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.RadiusInterimUpdate
import com.example.noc.model.SectorTechnology
import com.example.noc.model.SiteAgentTunnel
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TunnelStatus
import com.example.noc.model.TunnelType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NocEngineTest {

    @Test
    fun counterDelta_handlesNormalIncrement_Wrap32Bit_andRouterRebootReset() {
        val (normalDelta, q1) = AccountingAndCounterEngine.computeSafeCounterDelta(1_000_000L, 2_500_000L)
        assertEquals(1_500_000L, normalDelta)
        assertEquals(TelemetryQuality.VALID, q1)

        // Router reboot resets cumulative counter from 8 GB down to 120 MB
        val (resetDelta, q2) = AccountingAndCounterEngine.computeSafeCounterDelta(8_000_000_000L, 120_000_000L, is32BitCounter = false)
        assertEquals(120_000_000L, resetDelta)
        assertEquals(TelemetryQuality.COUNTER_RESET, q2)

        // 32-bit wrap from 4,294,000,000 -> 500,000
        val (wrapDelta, q3) = AccountingAndCounterEngine.computeSafeCounterDelta(4_294_000_000L, 500_000L, is32BitCounter = true)
        assertEquals(967_296L + 500_000L, wrapDelta)
        assertEquals(TelemetryQuality.WRAP_CORRECTED, q3)
    }

    @Test
    fun accountingInterim_deduplicatesSameSeqAndUniqueId() {
        val base = PppoeSession(
            sessionId = "s1",
            acctUniqueId = "u1",
            companyId = "c1",
            subscriberId = "sub1",
            subscriberName = "Ali",
            username = "ali",
            nasNodeId = "n1",
            nasIpAddress = "10.0.0.1",
            siteId = "site1",
            sectorId = "sec1",
            framedIpAddress = "10.20.0.2",
            callingStationMac = "AA:BB:CC:DD:EE:FF",
            startedAtMillis = 1_000L,
            lastInterimMillis = 2_000L,
            lastInterimSeq = 5L,
            rawInOctets = 1_000L,
            rawOutOctets = 200L,
            totalDownloadBytes = 1_000L,
            totalUploadBytes = 200L
        )
        val duplicate = RadiusInterimUpdate("s1", "u1", 5L, 9_000L, 900L, 600L)
        val afterDup = AccountingAndCounterEngine.applyInterimUpdate(base, duplicate)
        assertEquals(1_000L, afterDup.totalDownloadBytes)
        assertEquals(1, afterDup.duplicatePacketsIgnored)
        assertEquals(TelemetryQuality.DUPLICATE_IGNORED, afterDup.lastQuality)
    }

    @Test
    fun rootCauseAnalyzer_isolatesDownstreamSymptoms_andMarksAgentDisconnectUnknown() {
        val site = NocSite("site1", "c1", "Tower 1", "T1", "Area", tunnelId = "tun1")
        val sector = NocSector("sec1", "c1", "site1", "Sector-1", SectorTechnology.WIRELESS_SECTOR, uplinkNodeId = "ap1")
        val router = NocNode("r1", "c1", "site1", parentNodeId = null, name = "Tower Router", role = NocNodeRole.TOWER_ROUTER, vendor = "MIKROTIK", firmwareVersion = "7.15", ipAddress = "10.1.0.1", rawReachable = false)
        val ap = NocNode("ap1", "c1", "site1", sectorId = "sec1", parentNodeId = "r1", name = "Sector AP", role = NocNodeRole.ACCESS_POINT, vendor = "UBIQUITI", firmwareVersion = "8.7", ipAddress = "10.1.0.2", rawReachable = false)
        val sub = Subscriber(id = "sub1", companyId = "c1", fullName = "User 1", username = "u1", status = SubscriberStatus.ACTIVE.name, sector = "Sector-1")
        val sess = PppoeSession("sess1", "u1", "c1", "sub1", "User 1", "u1", "r1", "10.1.0.1", "site1", "sec1", "10.2.0.5", "00:11:22:33:44:55", startedAtMillis = 1000L, lastInterimMillis = System.currentTimeMillis())

        val connectedTunnel = SiteAgentTunnel("tun1", "c1", "site1", "Tower 1", TunnelType.WIREGUARD, "wg:51820", "pk", "10.9.0.1/30", listOf("10.1.0.0/24"), TunnelStatus.CONNECTED, "1.0")
        val res = RootCauseAnalyzer.evaluate(listOf(site), listOf(sector), listOf(router, ap), listOf(connectedTunnel), listOf(sub), listOf(sess))

        assertEquals(1, res.rootFailureCount)
        assertEquals(1, res.downstreamSymptomCount)
        assertEquals(NocNodeState.OFFLINE, res.evaluatedNodes.first { it.id == "r1" }.state)
        assertEquals(NocNodeState.UNREACHABLE_PARENT, res.evaluatedNodes.first { it.id == "ap1" }.state)
        assertEquals(1, res.totalAffectedSubscribers)

        // Now disconnect the WireGuard/Site Agent tunnel -> both nodes become AGENT_DISCONNECTED/UNKNOWN, zero false root hardware failures
        val disconnectedTunnel = connectedTunnel.copy(status = TunnelStatus.DISCONNECTED)
        val resTunDown = RootCauseAnalyzer.evaluate(listOf(site), listOf(sector), listOf(router, ap), listOf(disconnectedTunnel), listOf(sub), listOf(sess))
        assertEquals(0, resTunDown.rootFailureCount)
        assertEquals(2, resTunDown.unknownOrAgentDisconnectedCount)
    }

    @Test
    fun managementAccessGuard_blocksPlaintextPublicIp_andDetectsRouterOsV7() {
        val blocked = ManagementAccessGuard.validateReadOnlyTarget("8.8.8.8", useHttpsOrTunnel = false)
        assertTrue(blocked.isFailure)

        val allowed = ManagementAccessGuard.validateReadOnlyTarget("10.250.0.1", useHttpsOrTunnel = false)
        assertTrue(allowed.isSuccess)

        val capV7 = FirmwareCapabilityDetector.detect(DeviceVendor.MIKROTIK.name, "7.15.3")
        assertEquals(ManagementProtocol.ROUTEROS_REST, capV7.recommendedProtocol)
        assertTrue(capV7.supportsRestReadOnly)

        val capV6 = FirmwareCapabilityDetector.detect(DeviceVendor.MIKROTIK.name, "6.49.13")
        assertEquals(ManagementProtocol.ROUTEROS_API_TLS, capV6.recommendedProtocol)
        assertFalse(capV6.supportsRestReadOnly)
    }

    @Test
    fun readinessRegistryAndProviders_explicitlyMarkSandboxAndUnconfirmedContracts() {
        val subsystems = ArchitectureReadinessRegistry.snapshot()
        assertTrue(subsystems.isNotEmpty())
        assertTrue(subsystems.all { it.awaitingReEvidence.isNotBlank() })

        val vpn = subsystems.first { it.subsystemId == "vpn_and_relay_transport" }
        assertEquals(SpecProvenance.AWAITING_RE_SPEC, vpn.provenance)
        assertFalse(vpn.isLiveOperational)

        val sas4 = ProviderAdapterRegistry.get(ProviderType.SAS4).capabilities()
        assertEquals(SpecProvenance.SANDBOX_SIMULATION, sas4.provenance)
        assertFalse(sas4.isLiveOperational)

        val local = ProviderAdapterRegistry.get(ProviderType.LOCAL).capabilities()
        assertEquals(SpecProvenance.FIRESTORE_USER_SCOPED, local.provenance)
        assertTrue(local.isLiveOperational)

        // Default unconfirmed timing parameters remain null/disabled until Blutter evidence arrives
        val sweep = SweepScheduleConfig()
        val suppression = AlertSuppressionPolicy()
        val net = NetworkReachabilitySnapshot()
        assertEquals(SpecProvenance.AWAITING_RE_SPEC, sweep.provenance)
        assertNull(sweep.daytimeIntervalMinutes)
        assertNull(sweep.nighttimeIntervalMinutes)
        assertNull(sweep.liveDetailRefreshSeconds)
        assertNull(suppression.cooldownWindowMinutes)
        assertFalse(suppression.enforceSingleOpenMaintenanceTicketPerNode)
        assertNull(net.vpnFallbackWindowMinutes)
    }
}
