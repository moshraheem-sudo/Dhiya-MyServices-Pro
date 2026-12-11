package com.example.noc.engine

import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeState
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.RadiusInterimUpdate
import com.example.noc.model.TelemetryQuality

/**
 * Handles cumulative SNMP/RADIUS byte counters, 32-bit wraps, router reboot resets,
 * duplicate interim-update deduplication, missing updates, stale sessions, and expiry checks.
 */
object AccountingAndCounterEngine {

    private const val UINT32_MAX = 4_294_967_296L // 2^32
    const val DEFAULT_STALE_TIMEOUT_MS = 15L * 60_000L // 15 minutes without interim update

    /**
     * Computes a safe non-negative byte delta from cumulative counters.
     * - If newRaw >= prevRaw -> standard delta = newRaw - prevRaw
     * - If newRaw < prevRaw on a 32-bit counter where prevRaw is high (>2GB) -> assume 32-bit wrap
     * - Otherwise -> assume device reboot / counter reset -> delta = newRaw
     */
    fun computeSafeCounterDelta(
        prevRaw: Long,
        newRaw: Long,
        is32BitCounter: Boolean = false
    ): Pair<Long, TelemetryQuality> {
        val safePrev = prevRaw.coerceAtLeast(0L)
        val safeNew = newRaw.coerceAtLeast(0L)
        return when {
            safeNew >= safePrev -> (safeNew - safePrev) to TelemetryQuality.VALID
            is32BitCounter && safePrev > (UINT32_MAX / 2L) -> {
                val wrapped = (UINT32_MAX - safePrev) + safeNew
                wrapped.coerceAtLeast(0L) to TelemetryQuality.WRAP_CORRECTED
            }
            else -> safeNew to TelemetryQuality.COUNTER_RESET
        }
    }

    /**
     * Applies an incoming RADIUS Accounting Interim-Update packet cleanly:
     * - Ignores duplicates (same acctUniqueId & interimSeq <= lastInterimSeq, or identical seq+octets).
     * - Handles counter resets safely without producing negative consumption.
     */
    fun applyInterimUpdate(
        session: PppoeSession,
        update: RadiusInterimUpdate
    ): PppoeSession {
        // Deduplication check
        if (update.acctUniqueId == session.acctUniqueId && update.interimSeq <= session.lastInterimSeq) {
            return session.copy(
                duplicatePacketsIgnored = session.duplicatePacketsIgnored + 1,
                lastQuality = TelemetryQuality.DUPLICATE_IGNORED
            )
        }

        val (deltaIn, inQuality) = computeSafeCounterDelta(
            prevRaw = session.rawInOctets,
            newRaw = update.rawInOctets,
            is32BitCounter = update.is32BitCounter
        )
        val (deltaOut, outQuality) = computeSafeCounterDelta(
            prevRaw = session.rawOutOctets,
            newRaw = update.rawOutOctets,
            is32BitCounter = update.is32BitCounter
        )

        val resetHappened = inQuality == TelemetryQuality.COUNTER_RESET || outQuality == TelemetryQuality.COUNTER_RESET
        val effectiveQuality = when {
            resetHappened -> TelemetryQuality.COUNTER_RESET
            inQuality == TelemetryQuality.WRAP_CORRECTED || outQuality == TelemetryQuality.WRAP_CORRECTED -> TelemetryQuality.WRAP_CORRECTED
            else -> TelemetryQuality.VALID
        }

        return session.copy(
            lastInterimMillis = maxOf(session.lastInterimMillis, update.timestampMillis),
            lastInterimSeq = update.interimSeq,
            uptimeSeconds = update.uptimeSeconds.coerceAtLeast(0L),
            rawInOctets = update.rawInOctets.coerceAtLeast(0L),
            rawOutOctets = update.rawOutOctets.coerceAtLeast(0L),
            totalDownloadBytes = session.totalDownloadBytes + deltaIn,
            totalUploadBytes = session.totalUploadBytes + deltaOut,
            dailyDownloadBytes = session.dailyDownloadBytes + deltaIn,
            dailyUploadBytes = session.dailyUploadBytes + deltaOut,
            monthlyDownloadBytes = session.monthlyDownloadBytes + deltaIn,
            monthlyUploadBytes = session.monthlyUploadBytes + deltaOut,
            counterResetCount = session.counterResetCount + if (resetHappened) 1 else 0,
            lastQuality = effectiveQuality,
            status = if (session.subscriptionExpired) PppoeSessionStatus.EXPIRED_BLOCKED else PppoeSessionStatus.ACTIVE
        )
    }

    /**
     * Sweeps sessions for missing interim updates, stale timeouts, NAS/agent disconnect -> UNKNOWN,
     * and subscriber billing expiration synchronization.
     */
    fun sweepSessions(
        sessions: List<PppoeSession>,
        subscribers: List<Subscriber>,
        nodes: List<NocNode>,
        nowMillis: Long = System.currentTimeMillis(),
        staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS
    ): List<PppoeSession> {
        val subById = subscribers.associateBy { it.id }
        val nodeById = nodes.associateBy { it.id }

        return sessions.map { session ->
            if (session.status == PppoeSessionStatus.CLOSED) return@map session

            val sub = subById[session.subscriberId]
            val nas = nodeById[session.nasNodeId]
            val isSubExpired = sub != null && (
                sub.status == SubscriberStatus.EXPIRED.name ||
                    sub.status == SubscriberStatus.DISABLED.name ||
                    sub.status == SubscriberStatus.SUSPENDED.name ||
                    (sub.expiryDateMillis > 0L && sub.expiryDateMillis < nowMillis)
                )

            val nasUnknown = nas != null && (
                nas.state == NocNodeState.AGENT_DISCONNECTED ||
                    nas.state == NocNodeState.UNKNOWN
                )

            val missingInterim = (nowMillis - session.lastInterimMillis) > staleTimeoutMs

            when {
                nasUnknown -> session.copy(
                    status = PppoeSessionStatus.UNKNOWN,
                    lastQuality = TelemetryQuality.UNKNOWN,
                    subscriptionExpired = isSubExpired
                )
                isSubExpired -> session.copy(
                    status = PppoeSessionStatus.EXPIRED_BLOCKED,
                    subscriptionExpired = true
                )
                missingInterim -> session.copy(
                    status = PppoeSessionStatus.STALE,
                    lastQuality = TelemetryQuality.MISSING_INTERIM,
                    subscriptionExpired = false
                )
                else -> session.copy(
                    status = PppoeSessionStatus.ACTIVE,
                    subscriptionExpired = false
                )
            }
        }
    }

    fun formatBytesCompact(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1_000_000_000_000L -> String.format("%.2f TB", safe / 1_000_000_000_000.0)
            safe >= 1_000_000_000L -> String.format("%.2f GB", safe / 1_000_000_000.0)
            safe >= 1_000_000L -> String.format("%.1f MB", safe / 1_000_000.0)
            safe >= 1_000L -> String.format("%.0f KB", safe / 1_000.0)
            else -> "$safe B"
        }
    }

    fun bytesToGb(bytes: Long): Double = (bytes.coerceAtLeast(0L) / 1_000_000_000.0)
    fun bytesToGib(bytes: Long): Double = (bytes.coerceAtLeast(0L) / 1_073_741_824.0)

    fun computeRateBps(deltaBytes: Long, elapsedMillis: Long): Long {
        if (deltaBytes <= 0L || elapsedMillis <= 0L) return 0L
        return ((deltaBytes * 8.0 * 1000.0) / elapsedMillis.toDouble()).toLong().coerceAtLeast(0L)
    }

    fun formatBpsHuman(bps: Long): String {
        val safe = bps.coerceAtLeast(0L)
        return when {
            safe >= 1_000_000_000L -> String.format("%.2f Gbps", safe / 1_000_000_000.0)
            safe >= 1_000_000L -> String.format("%.2f Mbps", safe / 1_000_000.0)
            safe >= 1_000L -> String.format("%.1f Kbps", safe / 1_000.0)
            else -> "$safe bps"
        }
    }

    fun classifyFreshness(
        lastMeasuredMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
        measuredWindowMs: Long = 120_000L,
        staleAfterMs: Long = DEFAULT_STALE_TIMEOUT_MS,
        source: com.example.noc.model.TelemetrySource = com.example.noc.model.TelemetrySource.RADIUS_ACCT
    ): com.example.noc.model.DataFreshness {
        if (source == com.example.noc.model.TelemetrySource.SYNTHETIC_DEMO) {
            return com.example.noc.model.DataFreshness.SIMULATED
        }
        if (lastMeasuredMillis <= 0L) return com.example.noc.model.DataFreshness.UNKNOWN
        val age = (nowMillis - lastMeasuredMillis).coerceAtLeast(0L)
        return when {
            age <= measuredWindowMs -> com.example.noc.model.DataFreshness.MEASURED
            age <= staleAfterMs -> com.example.noc.model.DataFreshness.CACHED
            else -> com.example.noc.model.DataFreshness.STALE
        }
    }

    data class TrafficCounterSample(
        val timestampMillis: Long,
        val seqNumber: Long,
        val rawInOctets: Long,
        val rawOutOctets: Long,
        val is32BitCounter: Boolean = false,
        val freshness: com.example.noc.model.DataFreshness = com.example.noc.model.DataFreshness.MEASURED
    )

    data class ProcessedTrafficPoint(
        val timestampMillis: Long,
        val deltaDownloadBytes: Long,
        val deltaUploadBytes: Long,
        val downloadBps: Long,
        val uploadBps: Long,
        val quality: TelemetryQuality,
        val freshness: com.example.noc.model.DataFreshness,
        val missedIntervals: Int
    )

    data class TrafficSeriesSummary(
        val points: List<ProcessedTrafficPoint>,
        val totalDownloadBytes: Long,
        val totalUploadBytes: Long,
        val peakDownloadBps: Long,
        val peakUploadBps: Long,
        val resetCount: Int,
        val duplicateCount: Int,
        val missingSampleGaps: Int,
        val seriesFreshness: com.example.noc.model.DataFreshness
    )

    fun processHistoricalTrafficSeries(
        samples: List<TrafficCounterSample>,
        expectedIntervalMs: Long = 300_000L,
        nowMillis: Long = System.currentTimeMillis()
    ): TrafficSeriesSummary {
        if (samples.isEmpty()) {
            return TrafficSeriesSummary(
                points = emptyList(),
                totalDownloadBytes = 0L,
                totalUploadBytes = 0L,
                peakDownloadBps = 0L,
                peakUploadBps = 0L,
                resetCount = 0,
                duplicateCount = 0,
                missingSampleGaps = 0,
                seriesFreshness = com.example.noc.model.DataFreshness.UNKNOWN
            )
        }
        val ordered = samples.sortedWith(compareBy<TrafficCounterSample> { it.timestampMillis }.thenBy { it.seqNumber })
        val processed = mutableListOf<ProcessedTrafficPoint>()
        var totalDown = 0L
        var totalUp = 0L
        var peakDownBps = 0L
        var peakUpBps = 0L
        var resets = 0
        var dupes = 0
        var missingGaps = 0

        var prev = ordered.first()
        var lastValidSeq = prev.seqNumber
        for (i in 1 until ordered.size) {
            val cur = ordered[i]
            val elapsed = cur.timestampMillis - prev.timestampMillis
            // Duplicate timestamp/sequence or identical redundant reading
            if (cur.seqNumber <= lastValidSeq || elapsed <= 0L) {
                dupes += 1
                processed.add(
                    ProcessedTrafficPoint(
                        timestampMillis = cur.timestampMillis,
                        deltaDownloadBytes = 0L,
                        deltaUploadBytes = 0L,
                        downloadBps = 0L,
                        uploadBps = 0L,
                        quality = TelemetryQuality.DUPLICATE_IGNORED,
                        freshness = cur.freshness,
                        missedIntervals = 0
                    )
                )
                continue
            }

            val missed = if (expectedIntervalMs > 0L && elapsed > (expectedIntervalMs * 1.75)) {
                ((elapsed / expectedIntervalMs) - 1L).toInt().coerceAtLeast(1)
            } else 0
            if (missed > 0) missingGaps += missed

            val (dIn, qIn) = computeSafeCounterDelta(prev.rawInOctets, cur.rawInOctets, cur.is32BitCounter)
            val (dOut, qOut) = computeSafeCounterDelta(prev.rawOutOctets, cur.rawOutOctets, cur.is32BitCounter)
            if (qIn == TelemetryQuality.COUNTER_RESET || qOut == TelemetryQuality.COUNTER_RESET) resets += 1

            val quality = when {
                missed > 0 && (qIn == TelemetryQuality.COUNTER_RESET || qOut == TelemetryQuality.COUNTER_RESET) -> TelemetryQuality.COUNTER_RESET
                missed > 0 -> TelemetryQuality.MISSING_INTERIM
                qIn == TelemetryQuality.COUNTER_RESET || qOut == TelemetryQuality.COUNTER_RESET -> TelemetryQuality.COUNTER_RESET
                qIn == TelemetryQuality.WRAP_CORRECTED || qOut == TelemetryQuality.WRAP_CORRECTED -> TelemetryQuality.WRAP_CORRECTED
                else -> TelemetryQuality.VALID
            }
            val downBps = computeRateBps(dIn, elapsed)
            val upBps = computeRateBps(dOut, elapsed)
            totalDown += dIn
            totalUp += dOut
            if (downBps > peakDownBps) peakDownBps = downBps
            if (upBps > peakUpBps) peakUpBps = upBps

            processed.add(
                ProcessedTrafficPoint(
                    timestampMillis = cur.timestampMillis,
                    deltaDownloadBytes = dIn,
                    deltaUploadBytes = dOut,
                    downloadBps = downBps,
                    uploadBps = upBps,
                    quality = quality,
                    freshness = if (missed > 0 && cur.freshness == com.example.noc.model.DataFreshness.MEASURED)
                        com.example.noc.model.DataFreshness.CACHED else cur.freshness,
                    missedIntervals = missed
                )
            )
            prev = cur
            lastValidSeq = cur.seqNumber
        }

        val lastTs = ordered.last().timestampMillis
        val latestFreshness = if (ordered.last().freshness == com.example.noc.model.DataFreshness.SIMULATED) {
            com.example.noc.model.DataFreshness.SIMULATED
        } else {
            classifyFreshness(lastTs, nowMillis)
        }

        return TrafficSeriesSummary(
            points = processed,
            totalDownloadBytes = totalDown,
            totalUploadBytes = totalUp,
            peakDownloadBps = peakDownBps,
            peakUploadBps = peakUpBps,
            resetCount = resets,
            duplicateCount = dupes,
            missingSampleGaps = missingGaps,
            seriesFreshness = latestFreshness
        )
    }
}
