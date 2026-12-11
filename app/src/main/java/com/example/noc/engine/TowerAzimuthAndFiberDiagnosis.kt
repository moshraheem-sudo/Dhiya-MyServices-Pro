package com.example.noc.engine

import com.example.noc.adapters.RouterOsWirelessStation
import java.util.Locale
import kotlin.math.abs

/**
 * Phase 7B.1 — recovered-original pure helpers (portable evidence: tower builder analysis).
 * Original names/behaviour (Blutter `tower_builder`): normDeg, angleGap, hintAzimuthFromText,
 * spreadApart, naturalCompare. Clean-room Kotlin port, no original code copied.
 */
object TowerAzimuth {
    /** Normalize any degree value into [0,360). */
    fun normDeg(deg: Double): Double {
        var d = deg % 360.0
        if (d < 0) d += 360.0
        return d
    }
    fun normDegInt(deg: Int): Int = normDeg(deg.toDouble()).toInt()

    /** Smallest angular gap between two azimuths, in [0,180]. */
    fun angleGap(a: Double, b: Double): Double {
        val d = abs(normDeg(a) - normDeg(b))
        return if (d > 180.0) 360.0 - d else d
    }

    private val cardinalWords = mapOf(
        "north" to 0.0, "n" to 0.0, "شمال" to 0.0,
        "northeast" to 45.0, "ne" to 45.0,
        "east" to 90.0, "e" to 90.0, "شرق" to 90.0,
        "southeast" to 135.0, "se" to 135.0,
        "south" to 180.0, "s" to 180.0, "جنوب" to 180.0,
        "southwest" to 225.0, "sw" to 225.0,
        "west" to 270.0, "w" to 270.0, "غرب" to 270.0,
        "northwest" to 315.0, "nw" to 315.0
    )

    /** Hint azimuth from free text: explicit number ° wins, then cardinal words (EN/AR). */
    fun hintAzimuthFromText(text: String): Double? {
        val m = Regex("(\\d{1,3}(?:\\.\\d+)?)\\s*(?:°|deg|درجة)", RegexOption.IGNORE_CASE).find(text)
        if (m != null) return m.groupValues[1].toDoubleOrNull()?.let { normDeg(it) }
        val lower = text.lowercase(Locale.ROOT)
        for ((word, deg) in cardinalWords) {
            if (lower.contains(word)) return deg
        }
        return null
    }

    /**
     * If two sectors are placed closer than [minGapDeg], push them symmetrically apart
     * (keeping their midpoint) so radar/labels stay readable. Returns nudged pair.
     */
    fun spreadApart(a: Double, b: Double, minGapDeg: Double = 20.0): Pair<Double, Double> {
        var x = normDeg(a); var y = normDeg(b)
        if (angleGap(x, y) >= minGapDeg) return x to y
        var mid = normDeg((x + y) / 2.0)
        // Handle wrap-around midpoint correctly.
        if (abs(x - y) > 180.0) mid = normDeg((normDeg(x + 360.0) + y) / 2.0 + 180.0)
        x = normDeg(mid - minGapDeg / 2.0); y = normDeg(mid + minGapDeg / 2.0)
        return x to y
    }

    /** Natural ordering key: splits digit runs so "sector2" < "sector10". */
    fun naturalCompare(a: String, b: String): Int {
        val ta = tokenize(a); val tb = tokenize(b)
        for (i in 0 until minOf(ta.size, tb.size)) {
            val x = ta[i]; val y = tb[i]
            val c = if (x is Long && y is Long) x.compareTo(y) else x.toString().compareTo(y.toString())
            if (c != 0) return c
        }
        return ta.size.compareTo(tb.size)
    }
    private fun tokenize(s: String): List<Any> {
        val out = mutableListOf<Any>(); var i = 0
        while (i < s.length) {
            if (s[i].isDigit()) {
                var j = i; while (j < s.length && s[j].isDigit()) j++
                out += s.substring(i, j).toLongOrNull() ?: 0L; i = j
            } else { out += s[i].lowercaseChar().toString(); i++ }
        }
        return out
    }
}

/** Recovered fiber optical diagnosis ladder (portable evidence `fiber_light` analysis):
 *  daily-book median baseline; latest reading vs baseline; -27 dBm recovered verdict gate.
 *  Thresholds below -27 are local policy derived from that anchor — marked accordingly. */
object FiberDiagnosis {
    const val CRITICAL_DBM = -30.0
    const val WEAK_DBM = -27.0

    enum class Verdict { NO_DATA, OK, WEAK, CRITICAL, DEGRADING, IMPROVING }
    data class Result(
        val verdict: Verdict,
        val medianDbm: Double?,
        val latestDbm: Double?,
        val deltaVsMedianDb: Double?,
        val sampleCount: Int,
        val summaryEn: String
    )

    fun analyze(rxDbmSamples: List<Double>): Result {
        val clean = rxDbmSamples.filter { it.isFinite() && it in -60.0..0.0 }
        if (clean.isEmpty()) return Result(Verdict.NO_DATA, null, null, null, 0, "No optical readings yet.")
        val sorted = clean.sorted()
        val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2]
            else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0
        val latest = clean.last()
        val delta = latest - median
        val verdict = when {
            latest <= CRITICAL_DBM -> Verdict.CRITICAL
            latest < WEAK_DBM && delta <= -3.0 -> Verdict.DEGRADING
            latest < WEAK_DBM -> Verdict.WEAK
            delta >= 3.0 -> Verdict.IMPROVING
            else -> Verdict.OK
        }
        val summary = when (verdict) {
            Verdict.NO_DATA -> "No optical readings yet."
            Verdict.OK -> "Rx ${fmt(latest)} dBm within tolerance of daily median ${fmt(median)} dBm."
            Verdict.WEAK -> "Rx ${fmt(latest)} dBm below -27 dBm gate (median ${fmt(median)} dBm) - inspect connector/splitter."
            Verdict.CRITICAL -> "Rx ${fmt(latest)} dBm critically low (<= -30 dBm, median ${fmt(median)} dBm) - likely fiber break/connector loss."
            Verdict.DEGRADING -> "Rx falling: ${fmt(delta)} dB below daily median ${fmt(median)} dBm - trend deteriorating."
            Verdict.IMPROVING -> "Rx recovered: ${fmt(delta)} dB above daily median ${fmt(median)} dBm."
        }
        return Result(verdict, median, latest, delta, clean.size, summary)
    }
    private fun fmt(v: Double) = String.format(Locale.US, "%.1f", v)
}

/** Sector-flow live reader (recovered workflow): groups RouterOS wireless registration-table
 *  stations by interface so a sector shows its currently-associated clients. Pure parser over
 *  the existing MikroTik bundle — no new network calls. */
object SectorFlowReader {
    data class SectorSessions(val interfaceName: String, val stations: List<RouterOsWirelessStation>) {
        val onlineCount: Int get() = stations.size
        val weakestSignalDbm: Int? get() = stations.minOfOrNull { it.signalStrengthDbm }
        val avgCcqPct: Double? get() = if (stations.isEmpty()) null else stations.map { it.txCcqPct }.average()
    }

    fun groupByInterface(stations: List<RouterOsWirelessStation>): List<SectorSessions> =
        stations.groupBy { it.interfaceName }
            .entries
            .sortedBy { it.key }
            .map { (iface, list) -> SectorSessions(iface, list.sortedByDescending { it.signalStrengthDbm }) }
}
