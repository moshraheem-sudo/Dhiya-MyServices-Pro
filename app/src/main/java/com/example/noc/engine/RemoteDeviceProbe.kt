package com.example.noc.engine

import com.example.noc.model.DataFreshness
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeState
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TelemetrySource
import com.example.noc.transport.RemoteOperationOutcome
import com.example.noc.transport.RemoteOperationParams

/**
 * Phase 7C.2-E.3-A: explicit app-node -> gateway-device mapping for remote
 * monitoring. A mapping is configuration, never derived from device/network
 * data: the coordinator only ever uses a mapping whose company/site exactly
 * match the node's, and the broker re-derives authority from its enrolled
 * record regardless. [params] is the closed typed operation set — it cannot
 * represent credentials, arbitrary commands, or raw relay channel traffic.
 */
data class RemoteDeviceMapping(
    /** Device id as enrolled at the broker/gateway (not the app node id). */
    val remoteDeviceId: String,
    val companyId: String,
    val siteId: String,
    /** Optional explicit gateway pin; the broker still selects by record. */
    val gatewayId: String? = null,
    /** Phase 7C.2-E.3-B: explicit ONT record for optical persistence when
     *  the operation is an ONT optical read. The coordinator only writes
     *  the ONU whose company matches the node/company scope. */
    val onuId: String? = null,
    val params: RemoteOperationParams
) {
    init {
        require(remoteDeviceId.isNotBlank() && remoteDeviceId.length <= 128) { "remoteDeviceId" }
        require(companyId.isNotBlank()) { "remote mapping companyId" }
        require(siteId.isNotBlank()) { "remote mapping siteId" }
        require(params.validate() == null) { "remote mapping params invalid" }
    }
}

/** Keys that carry an actual measurement (E.3-B.1). Vendor/httpStatus/rows
 *  alone or an all-blank map is NOT a measurement and must never renew
 *  freshness. SNMP walk/get keys are OIDs (leading '.') or `value`. */
private val GENUINE_READING_KEYS = setOf(
    "version", "board-name", "boardname", "cpu-load", "cpuload", "cpu",
    "uptime", "uptimeseconds", "signaldbm", "signal", "rssi", "signalstrength",
    "ccq", "txccq", "ccqpercent", "temperature", "temperaturec", "rxdbm",
    "rxpower", "rxpwr", "stdout", "ssid", "firmware", "firmwareversion",
    "identity", "sysname", "name", "value", "voltage", "voltagev", "oid"
)

fun isGenuineReading(reading: Map<String, String>): Boolean =
    reading.entries.any { (k, v) ->
        v.isNotBlank() && (k.lowercase() in GENUINE_READING_KEYS || k.startsWith("."))
    }

/** Accurate one-line state for a non-success remote outcome (never synthesized success). */
fun remoteOutcomeSummary(outcome: RemoteOperationOutcome): String = when (outcome) {
    is RemoteOperationOutcome.Success -> "remote success"
    is RemoteOperationOutcome.Denied -> "denied:${outcome.reason}"
    is RemoteOperationOutcome.InvalidRequest -> "invalid:${outcome.error}"
    RemoteOperationOutcome.AuthFailed -> "auth-failed"
    is RemoteOperationOutcome.Unconfigured -> "unconfigured:${outcome.detail}"
    RemoteOperationOutcome.GatewayOffline -> "gateway-offline"
    RemoteOperationOutcome.GatewayStale -> "gateway-stale"
    RemoteOperationOutcome.HandlerUnavailable -> "handler-unavailable"
    is RemoteOperationOutcome.Timeout -> "timeout"
    RemoteOperationOutcome.DuplicateRequest -> "duplicate-request"
    is RemoteOperationOutcome.Failed -> "failed:${outcome.detail}"
    is RemoteOperationOutcome.TransportFailure -> "transport:${outcome.detail}"
    is RemoteOperationOutcome.ProtocolError -> "protocol:${outcome.detail}"
}

private fun Map<String, String>.firstOf(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { this[it]?.takeIf { v -> v.isNotBlank() } }

private fun Map<String, String>.intOf(vararg keys: String): Int? =
    firstOf(*keys)?.trim()?.toDoubleOrNull()?.toInt()

private fun Map<String, String>.longOf(vararg keys: String): Long? =
    firstOf(*keys)?.trim()?.toDoubleOrNull()?.toLong()

private fun Map<String, String>.doubleOf(vararg keys: String): Double? =
    firstOf(*keys)?.trim()?.toDoubleOrNull()

/**
 * Maps a genuine gateway reading onto the node. Only fields actually present
 * in the reading change; absent fields keep their last measured values
 * (never fabricated). Source/freshness/quality are set by the coordinator.
 */
fun applyRemoteReading(
    node: NocNode,
    reading: Map<String, String>,
    now: Long,
    durationMs: Long
): NocNode {
    val board = reading.firstOf("board-name", "boardName", "identity", "sysName", "name")
    val extras = buildList {
        reading.firstOf("voltage", "voltageV")?.let { add("voltage $it") }
        reading.firstOf("ssid")?.let { add("ssid $it") }
        reading.firstOf("stdout")?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { add(it.take(80)) }
    }
    val summary = buildString {
        append("Remote gateway")
        if (!board.isNullOrBlank()) append(": ").append(board)
        if (extras.isNotEmpty()) append(" · ").append(extras.joinToString(" · "))
    }.take(160)
    return node.copy(
        firmwareVersion = reading.firstOf("version", "firmware", "firmwareVersion") ?: node.firmwareVersion,
        rawReachable = true,
        state = NocNodeState.ONLINE,
        telemetrySource = TelemetrySource.REMOTE_GATEWAY_RO,
        telemetryQuality = TelemetryQuality.VALID,
        cpuPct = reading.intOf("cpu-load", "cpuLoad", "cpu")?.coerceIn(0, 100) ?: node.cpuPct,
        temperatureC = reading.doubleOf("temperature", "temperatureC") ?: node.temperatureC,
        signalDbm = reading.intOf("signalDbm", "signal", "signalStrength", "rssi") ?: node.signalDbm,
        ccqPercent = reading.intOf("ccq", "txCcq", "ccqPercent")?.coerceIn(0, 100) ?: node.ccqPercent,
        opticalRxDbm = reading.doubleOf("rxDbm", "rxPower", "rxPwr", "opticalRxDbm") ?: node.opticalRxDbm,
        uptimeSeconds = reading.longOf("uptime", "upTime", "uptimeSeconds") ?: node.uptimeSeconds,
        latencyMs = durationMs.coerceAtLeast(1L),
        packetLossPct = 0.0,
        lastPollMillis = now,
        freshness = DataFreshness.MEASURED,
        consecutiveFailures = 0,
        snmpProfileSummary = summary
    )
}

/** Failure outcome for a remote poll: accurate error state, last measured values kept. */
fun remoteFailureOutcome(
    node: NocNode,
    summaryState: String,
    now: Long,
    failureThreshold: Int
): NodeProbeOutcome {
    val nextFailures = node.consecutiveFailures + 1
    // E.3-B.1: a remote poll failure (gateway/auth/transport/device-error)
    // never confirms a device outage by itself: reachability stays at its
    // last measured value and state caps at DEGRADED (RCA's MISSING_INTERIM
    // rule), so remote failures cannot aggregate into false outages. Only
    // direct measurement evidence can mark a node OFFLINE. The threshold
    // parameter is retained for call-site symmetry but intentionally unused.
    @Suppress("UNUSED_PARAMETER") val unusedThreshold = failureThreshold
    val freshness = if (node.lastPollMillis > 0L) DataFreshness.STALE else DataFreshness.UNKNOWN
    val updated = node.copy(
        rawReachable = node.rawReachable,
        state = NocNodeState.DEGRADED,
        // No new measurement: node keeps its last genuine source; the point
        // records the attempted remote source with MISSING_INTERIM quality.
        telemetryQuality = TelemetryQuality.MISSING_INTERIM,
        packetLossPct = node.packetLossPct,
        freshness = freshness,
        consecutiveFailures = nextFailures,
        // Persisted last-error text: analytics/UI distinguish a remote
        // gateway/auth failure from device reachability without inventing
        // a measurement. Genuine field values above are preserved intact.
        snmpProfileSummary = "Remote gateway probe failed: $summaryState"
    )
    val pt = TelemetryPoint(
        timestampMillis = now,
        nodeId = node.id,
        rxMbps = updated.rxMbps,
        txMbps = updated.txMbps,
        latencyMs = updated.latencyMs,
        packetLossPct = updated.packetLossPct,
        signalDbm = updated.signalDbm,
        temperatureC = updated.temperatureC,
        quality = TelemetryQuality.MISSING_INTERIM,
        source = TelemetrySource.REMOTE_GATEWAY_RO,
        freshness = freshness
    )
    return NodeProbeOutcome(
        node = updated,
        point = pt,
        summary = "Remote gateway probe failed: $summaryState",
        transportKind = null
    )
}
