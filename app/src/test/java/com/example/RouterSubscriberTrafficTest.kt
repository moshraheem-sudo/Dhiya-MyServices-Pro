package com.example

import com.example.data.model.Subscriber
import com.example.noc.adapters.MikroTikRestTransportChannel
import com.example.noc.adapters.RouterOsInterfaceStats
import com.example.noc.engine.RouterSubscriberTraffic
import com.example.noc.engine.SubscriberAnalyticsEngine
import com.example.noc.model.*
import org.junit.Assert.*
import org.junit.Test

class RouterSubscriberTrafficTest {
    private val owner = Subscriber(id = "subscriber", companyId = "A", username = "fixture")
    private val active = MikroTikRestTransportChannel.parseRestPppActive(
        """[{".id":"*1","name":"fixture","uptime":"10s"}]""", "10.0.0.1"
    )!!.single()
    private val port = RouterOsInterfaceStats("<pppoe-fixture>", "pppoe-in", true, false, 10L, 20L, 0)

    private fun sample(seconds: Int, prior: PppoeSession? = null, ports: List<RouterOsInterfaceStats> = listOf(
        port.copy(rxBytes = 10L + seconds * 125_000L, txBytes = 20L + seconds * 500_000L)
    ), owners: List<Subscriber> = listOf(owner), nas: String = "nas") =
        RouterSubscriberTraffic.snapshot("A", nas, listOf(active.copy(
            uptimeSeconds = 10L + seconds, lastInterimMillis = active.lastInterimMillis + seconds * 1000L
        )), ports, owners, listOfNotNull(prior)).single()

    @Test fun threeSamplesPopulateSubscriberChartWithCorrectDirections() {
        val a = sample(0)
        val b = sample(3, a.session)
        val c = sample(6, b.session)
        assertNull(a.rate)
        assertEquals(3_000_020L, c.session.totalDownloadBytes)
        assertEquals(750_010L, c.session.totalUploadBytes)
        val snapshot = NocSnapshot(sessions = listOf(c.session), telemetryHistory = listOf(
            c.rate!!, b.rate!!, b.rate!!.copy(nodeId = "nas", rxMbps = 900.0)))
        val result = SubscriberAnalyticsEngine.resolve(snapshot, owner, nowMillis = c.session.lastInterimMillis)
        assertEquals(listOf(4.0, 4.0), result.throughputPoints.map { it.rxMbps })
        assertEquals(listOf(1.0, 1.0), result.throughputPoints.map { it.txMbps })
        assertTrue(result.scopedPoints.isEmpty())
        assertTrue(result.consumptionFromSamples)
    }

    @Test fun rejectAmbiguousOrForeignOwnersAndNasIdCollisions() {
        val other = owner.copy(companyId = "B", id = "other")
        val a = sample(0, owners = listOf(owner, other))
        assertEquals(owner.id, a.session.subscriberId)
        assertNotEquals(a.session.sessionId, sample(0, nas = "other").session.sessionId)
        for (owners in listOf(listOf(other), listOf(owner, owner.copy(id = "duplicate")))) {
            val b = sample(3, a.session, owners = owners)
            assertNull(b.rate)
            assertNull(SubscriberAnalyticsEngine.resolveSession(NocSnapshot(sessions = listOf(b.session)), owner))
        }
    }

    @Test fun missingOrAmbiguousInterfacesDoNotBecomeZeroRates() {
        val a = sample(0)
        for (ports in listOf(listOf(port, port), listOf(port.copy(type = "bridge")),
            listOf(port.copy(rxBytes = -1)), listOf(port.copy(running = false)), emptyList())) {
            val b = sample(3, a.session, ports)
            assertNull(b.rate)
            assertEquals(TelemetryQuality.MISSING_INTERIM, b.session.lastQuality)
            assertNull(sample(6, b.session).rate)
        }
    }

    @Test fun restCountersRetain64BitPrecisionAndMissingValuesStayUnavailable() {
        val rows = MikroTikRestTransportChannel.parseRestInterfaces(
            """[{"name":"<pppoe-fixture>","type":"pppoe-in","running":"true","rx-byte":"6000000000","tx-byte":"8000000000"}]"""
        )
        val baseline = sample(0, ports = rows).session
        assertEquals(8_000_000_000L, baseline.totalDownloadBytes)
        val missing = MikroTikRestTransportChannel.parseRestInterfaces(
            """[{"name":"<pppoe-fixture>","type":"pppoe-in","running":"true"}]"""
        )
        assertEquals(TelemetryQuality.MISSING_INTERIM, sample(3, baseline, missing).session.lastQuality)
    }

    @Test fun resetAndLongGapStartFreshSegments() {
        val a = sample(3)
        val reset = sample(6, a.session, listOf(port))
        assertNull(reset.rate)
        assertEquals(TelemetryQuality.COUNTER_RESET, reset.session.lastQuality)
        assertNotEquals(RouterSubscriberTraffic.historyKey(a.session), RouterSubscriberTraffic.historyKey(reset.session))
        assertNull(sample(400, a.session).rate)
        assertNull(sample(3, a.session).rate)
    }
}
