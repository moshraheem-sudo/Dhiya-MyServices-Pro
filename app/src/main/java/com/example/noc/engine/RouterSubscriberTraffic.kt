package com.example.noc.engine

import com.example.data.model.Subscriber
import com.example.noc.adapters.RouterOsInterfaceStats
import com.example.noc.model.*
import java.util.UUID

/** A NAS receives subscriber uploads and transmits downloads. Never substitute bridge totals. */
object RouterSubscriberTraffic {
    data class Reading(val session: PppoeSession, val rate: TelemetryPoint?)

    fun historyKey(s: PppoeSession) = "ppp:" + UUID.nameUUIDFromBytes(
        listOf(s.companyId, s.nasNodeId, s.subscriberId, s.sessionId, s.lastInterimSeq)
            .joinToString("|") { it.toString().length.toString() + ":" + it }.toByteArray()
    )

    fun snapshot(
        company: String, nas: String, sessions: List<PppoeSession>, interfaces: List<RouterOsInterfaceStats>,
        subscribers: List<Subscriber>, previous: List<PppoeSession>
    ): List<Reading> {
        require(company.isNotBlank() && nas.isNotBlank())
        val owners = subscribers.filter { it.companyId == company && it.id.isNotBlank() }
            .groupBy { it.username.trim().lowercase() }
        val byName = interfaces.groupBy { it.name }
        val counts = sessions.groupingBy { it.username.lowercase() }.eachCount()
        val old = previous.filter { it.companyId == company && it.nasNodeId == nas }.associateBy { it.sessionId }
        return sessions.map { row ->
            val user = row.username.trim()
            val owner = owners[user.lowercase()]?.singleOrNull()?.takeIf { user.isNotBlank() }
            val id = "ros:" + UUID.nameUUIDFromBytes(
                listOf(company, nas, row.sessionId, user).joinToString("\u0000").toByteArray()
            )
            val iface = byName["<pppoe-$user>"]?.singleOrNull()?.takeIf {
                counts[user.lowercase()] == 1 && it.running && !it.disabled &&
                    it.type == "pppoe-in" && it.rxBytes >= 0 && it.txBytes >= 0
            }
            val prior = old[id]?.takeIf {
                it.subscriberId == owner?.id && it.username == user &&
                    row.uptimeSeconds >= it.uptimeSeconds &&
                    kotlin.math.abs(row.startedAtMillis - it.startedAtMillis) <= 5000 &&
                    it.callingStationMac == row.callingStationMac && it.framedIpAddress == row.framedIpAddress
            }
            val elapsed = row.lastInterimMillis - (prior?.lastInterimMillis ?: 0L)
            val reset = iface != null && prior != null &&
                (iface.rxBytes < prior.rawInOctets || iface.txBytes < prior.rawOutOctets)
            val newSegment = reset || elapsed !in 1L..300_000L || prior?.lastQuality == TelemetryQuality.MISSING_INTERIM
            val session = row.copy(
                sessionId = id, companyId = company, nasNodeId = nas,
                subscriberId = owner?.id.orEmpty(), subscriberName = owner?.fullName ?: user,
                startedAtMillis = prior?.startedAtMillis ?: row.startedAtMillis,
                lastInterimSeq = if (newSegment) row.lastInterimMillis else prior?.lastInterimSeq ?: row.lastInterimMillis,
                rawInOctets = iface?.rxBytes ?: 0L, rawOutOctets = iface?.txBytes ?: 0L,
                totalDownloadBytes = iface?.txBytes ?: 0L, totalUploadBytes = iface?.rxBytes ?: 0L,
                telemetrySource = TelemetrySource.ROUTEROS_API_RO, freshness = DataFreshness.MEASURED,
                lastQuality = when {
                    iface == null -> TelemetryQuality.MISSING_INTERIM
                    reset -> TelemetryQuality.COUNTER_RESET
                    else -> TelemetryQuality.VALID
                }
            )
            val rate = if (owner != null && iface != null && prior != null && !reset &&
                prior.lastQuality != TelemetryQuality.MISSING_INTERIM && elapsed in 500L..300_000L) {
                TelemetryPoint(
                    row.lastInterimMillis, historyKey(session),
                    (iface.txBytes - prior.rawOutOctets) * 0.008 / elapsed,
                    (iface.rxBytes - prior.rawInOctets) * 0.008 / elapsed,
                    0L, 0.0, 0, 0.0, source = TelemetrySource.ROUTEROS_API_RO,
                    freshness = DataFreshness.MEASURED
                )
            } else null
            Reading(session, rate)
        }
    }
}
