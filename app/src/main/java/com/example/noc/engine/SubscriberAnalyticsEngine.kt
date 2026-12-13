package com.example.noc.engine

import com.example.data.model.NetworkDevice
import com.example.data.model.Subscriber
import com.example.noc.model.DataFreshness
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TelemetrySource
import java.util.Calendar
import java.util.TimeZone

/**
 * Phase 7D.3 — subscriber-scoped analytics resolution.
 *
 * All series are filtered to the individual subscriber:
 * - Throughput/wireless history uses ONLY telemetry points of the CPE-role
 *   node bound to (or linked to) this subscriber, verified to belong to the
 *   subscriber's company. Tower/router/AP node totals are never substituted.
 * - Consumption buckets integrate those CPE samples over elapsed intervals
 *   (intervals longer than [MAX_INTEGRATION_INTERVAL_MS] are treated as
 *   missing data and skipped — never invented). Without samples, the
 *   session's own daily/monthly counters are shown as single current-period
 *   buckets; the weekly view then stays honestly unavailable.
 * - Optical readings are filtered to the subscriber's own ONT within the
 *   subscriber's company.
 * - Cross-company references (binding/node/ONT/site/...) resolve to
 *   "unknown" segments instead of leaking other companies' data.
 */
object SubscriberAnalyticsEngine {

    /** Integration intervals longer than this are treated as missing data. */
    const val MAX_INTEGRATION_INTERVAL_MS = 3_600_000L

    data class ConsumptionBucket(
        val startMillis: Long,
        val downloadGb: Double,
        val uploadGb: Double
    )

    enum class TopologySegmentKind {
        SUBSCRIBER, CPE, ONT, DISTRIBUTION_BOX, SPLITTER, PON_PORT, OLT, SECTOR, TOWER, ROUTER
    }

    data class TopologySegment(
        val kind: TopologySegmentKind,
        val name: String?
    )

    /** Phase 7C.2-E.3-B: keep subscription, session, device reachability
     *  and remote gateway/auth outcomes distinct — none substitutes another. */
    enum class DeviceReachability { ONLINE, DEGRADED, OFFLINE, UNKNOWN }

    enum class RemoteLinkState { NOT_REMOTE, MEASURED, FAILING, UNKNOWN }

    data class SubscriberAnalyticsData(
        val companyId: String,
        val cpeNode: NocNode?,
        val scopedPoints: List<TelemetryPoint>,
        val throughputFreshness: DataFreshness,
        val bindingRxMbps: Double?,
        val bindingTxMbps: Double?,
        val bindingMeasuredAtMillis: Long,
        val bindingFreshness: DataFreshness,
        val dailyBuckets: List<ConsumptionBucket>,
        val weeklyBuckets: List<ConsumptionBucket>,
        val monthlyBuckets: List<ConsumptionBucket>,
        val consumptionFromSamples: Boolean,
        val latestSignalDbm: Int?,
        val latestLatencyMs: Long?,
        val latestCcqPercent: Int?,
        val linkedOnu: OnuDevice?,
        /** Subscriber.subscription (financial/account state) — never inferred from telemetry. */
        val subscriptionStatus: String,
        /** Resolved PPPoE session status, or null when no session is known. */
        val sessionStatus: PppoeSessionStatus?,
        /** CPE/ONT node reachability, distinct from session/subscription. */
        val deviceReachability: DeviceReachability,
        /** Remote gateway poll state for the linked CPE/ONT (LAN sources => NOT_REMOTE). */
        val remoteLinkState: RemoteLinkState,
        /** Persisted last remote failure detail (gateway/auth/transport), if failing. */
        val remoteFailureDetail: String?,
        val opticalReadings: List<OpticalReadingSample>,
        val opticalFreshness: DataFreshness,
        val topologySegments: List<TopologySegment>,
        val throughputPoints: List<TelemetryPoint> = scopedPoints
    )

    fun resolve(
        state: NocSnapshot,
        subscriber: Subscriber,
        linkedDevice: NetworkDevice? = null,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): SubscriberAnalyticsData {
        val companyId = subscriber.companyId

        val binding = state.subscriberBindings.firstOrNull {
            it.companyId == companyId && it.subscriberId == subscriber.id
        }
        val session = resolveSession(state, subscriber)

        // --- Subscriber-scoped CPE node (never a tower/router/AP stand-in) ---
        fun companyNode(id: String?): NocNode? =
            id?.let { nid -> state.nodes.firstOrNull { it.id == nid && it.companyId == companyId } }

        val boundCpeNode = companyNode(binding?.nodeId)?.takeIf { it.role == NocNodeRole.CPE_ONT }
        val deviceLinkedNode = linkedDevice?.let { dev ->
            state.nodes.firstOrNull {
                it.linkedNetworkDeviceId == dev.id && it.role == NocNodeRole.CPE_ONT && it.companyId == companyId
            }
        }
        val cpeNode = boundCpeNode ?: deviceLinkedNode

        val scopedPoints = cpeNode?.let { node -> scopedTelemetryPoints(state, node) } ?: emptyList()

        val router = session?.takeIf { it.sessionId.startsWith("ros:") && it.subscriberId == subscriber.id }
        val traffic = if (router != null) {
            val key = RouterSubscriberTraffic.historyKey(router)
            state.telemetryHistory.filter { it.nodeId == key && it.source == TelemetrySource.ROUTEROS_API_RO }
                .distinctBy { it.timestampMillis }.sortedBy { it.timestampMillis }
        } else scopedPoints

        // --- Consumption buckets ---
        val fromSamples = traffic.size >= 2
        val dailyBuckets: List<ConsumptionBucket>
        val weeklyBuckets: List<ConsumptionBucket>
        val monthlyBuckets: List<ConsumptionBucket>
        if (fromSamples) {
            dailyBuckets = integrateBuckets(traffic, BucketPeriod.DAY, timeZone)
            weeklyBuckets = integrateBuckets(traffic, BucketPeriod.WEEK, timeZone)
            monthlyBuckets = integrateBuckets(traffic, BucketPeriod.MONTH, timeZone)
        } else {
            // Honest fallback: the session's own current-period counters only.
            dailyBuckets = session?.takeIf { router == null }?.let {
                listOf(
                    ConsumptionBucket(
                        startMillis = bucketStart(nowMillis, BucketPeriod.DAY, timeZone),
                        downloadGb = AccountingAndCounterEngine.bytesToGb(it.dailyDownloadBytes),
                        uploadGb = AccountingAndCounterEngine.bytesToGb(it.dailyUploadBytes)
                    )
                )
            } ?: emptyList()
            weeklyBuckets = emptyList()
            monthlyBuckets = session?.takeIf { router == null }?.let {
                listOf(
                    ConsumptionBucket(
                        startMillis = bucketStart(nowMillis, BucketPeriod.MONTH, timeZone),
                        downloadGb = AccountingAndCounterEngine.bytesToGb(it.monthlyDownloadBytes),
                        uploadGb = AccountingAndCounterEngine.bytesToGb(it.monthlyUploadBytes)
                    )
                )
            } ?: emptyList()
        }

        // --- Wireless latest values (history only from scoped points) ---
        val latestPoint = scopedPoints.lastOrNull()
        val latestSignal: Int? = latestPoint?.signalDbm ?: cpeNode?.signalDbm ?: linkedDevice?.signalDbm?.toInt()
        val latestLatency: Long? = latestPoint?.latencyMs ?: cpeNode?.latencyMs?.toLong()
        val latestCcq: Int? = cpeNode?.ccqPercent?.toInt() ?: linkedDevice?.ccqPercent?.toInt()

        // --- Subscriber's own ONT + optical readings ---
        val linkedOnu = binding?.onuId?.let { oid ->
            state.onus.firstOrNull { it.id == oid && it.companyId == companyId }
        } ?: state.onus.firstOrNull { it.subscriberId == subscriber.id && it.companyId == companyId }

        val opticalReadings = linkedOnu?.let { onu ->
            state.opticalReadings
                .filter { it.companyId == companyId && it.onuId == onu.id && it.timestampMillis > 0L }
                .sortedBy { it.timestampMillis }
                .let { sorted ->
                    // Last sample per timestamp wins (duplicate tolerance).
                    val byTs = LinkedHashMap<Long, OpticalReadingSample>()
                    sorted.forEach { byTs[it.timestampMillis] = it }
                    byTs.values.toList()
                }
        } ?: emptyList()

        // --- E.3-B status distinction (derived only from persisted state) ---
        val deviceReachability = when {
            cpeNode != null -> when (cpeNode.state) {
                NocNodeState.ONLINE -> DeviceReachability.ONLINE
                NocNodeState.DEGRADED -> DeviceReachability.DEGRADED
                NocNodeState.OFFLINE -> DeviceReachability.OFFLINE
                else -> DeviceReachability.UNKNOWN
            }
            linkedOnu != null -> when {
                linkedOnu.freshness == DataFreshness.MEASURED && linkedOnu.status == com.example.noc.model.OnuOperStatus.ONLINE -> DeviceReachability.ONLINE
                linkedOnu.freshness == DataFreshness.STALE -> DeviceReachability.DEGRADED
                else -> DeviceReachability.UNKNOWN
            }
            else -> DeviceReachability.UNKNOWN
        }
        val remoteFailureDetail = cpeNode?.snmpProfileSummary
            ?.takeIf { it.startsWith("Remote gateway probe failed:") }
            ?: linkedOnu?.lastDownReason?.takeIf { it.startsWith("Remote gateway probe failed:") }
        val remoteLinkState = when {
            remoteFailureDetail != null -> RemoteLinkState.FAILING
            cpeNode?.telemetrySource == TelemetrySource.REMOTE_GATEWAY_RO &&
                cpeNode.telemetryQuality == TelemetryQuality.VALID -> RemoteLinkState.MEASURED
            cpeNode != null && cpeNode.telemetrySource == TelemetrySource.REMOTE_GATEWAY_RO -> RemoteLinkState.UNKNOWN
            opticalReadings.lastOrNull()?.source == TelemetrySource.REMOTE_GATEWAY_RO &&
                opticalReadings.lastOrNull()?.freshness == DataFreshness.MEASURED -> RemoteLinkState.MEASURED
            cpeNode != null || linkedOnu != null -> RemoteLinkState.NOT_REMOTE
            else -> RemoteLinkState.UNKNOWN
        }

        return SubscriberAnalyticsData(
            companyId = companyId,
            cpeNode = cpeNode,
            scopedPoints = scopedPoints,
            throughputPoints = traffic,
            throughputFreshness = deriveFreshness(traffic, nowMillis),
            bindingRxMbps = binding?.takeIf { it.lastMeasuredAtMillis > 0L }?.lastMeasuredRxMbps,
            bindingTxMbps = binding?.takeIf { it.lastMeasuredAtMillis > 0L }?.lastMeasuredTxMbps,
            bindingMeasuredAtMillis = binding?.lastMeasuredAtMillis ?: 0L,
            bindingFreshness = binding?.freshness ?: DataFreshness.UNKNOWN,
            dailyBuckets = dailyBuckets,
            weeklyBuckets = weeklyBuckets,
            monthlyBuckets = monthlyBuckets,
            consumptionFromSamples = fromSamples,
            latestSignalDbm = latestSignal,
            latestLatencyMs = latestLatency,
            latestCcqPercent = latestCcq,
            linkedOnu = linkedOnu,
            subscriptionStatus = subscriber.status,
            sessionStatus = session?.status,
            deviceReachability = deviceReachability,
            remoteLinkState = remoteLinkState,
            remoteFailureDetail = remoteFailureDetail,
            opticalReadings = opticalReadings,
            opticalFreshness = deriveOpticalFreshness(opticalReadings, nowMillis),
            topologySegments = buildTopologySegments(state, subscriber, binding, session, cpeNode, linkedDevice, linkedOnu, companyId)
        )
    }

    /**
     * Phase 7D.4 acceptance: the subscriber's current session within their
     * company. Prefers an ACTIVE session, then the most recently updated
     * interim — after a reconnect the closed predecessor must not shadow
     * the live session's counters. Shared by engine + sheet + workspace
     * so every surface reads the same session.
     */
    fun resolveSession(state: NocSnapshot, subscriber: Subscriber): PppoeSession? =
        state.sessions
            .filter {
                it.companyId == subscriber.companyId &&
                    (it.subscriberId == subscriber.id && subscriber.id.isNotBlank() ||
                        !it.sessionId.startsWith("ros:") && subscriber.username.isNotBlank() &&
                        it.username.equals(subscriber.username, ignoreCase = true))
            }
            .sortedWith(
                compareByDescending<PppoeSession> { it.status == PppoeSessionStatus.ACTIVE }
                    .thenByDescending { it.lastInterimMillis }
            )
            .firstOrNull()

    /** Points of one CPE node: company already verified by caller; sorted, timestamp-deduped, duplicate-quality filtered. */
    internal fun scopedTelemetryPoints(state: NocSnapshot, cpeNode: NocNode): List<TelemetryPoint> {
        val byTs = LinkedHashMap<Long, TelemetryPoint>()
        state.telemetryHistory
            .filter {
                it.nodeId == cpeNode.id &&
                    it.timestampMillis > 0L &&
                    it.quality != TelemetryQuality.DUPLICATE_IGNORED
            }
            .sortedBy { it.timestampMillis }
            .forEach { byTs[it.timestampMillis] = it }
        return byTs.values.toList()
    }

    fun deriveFreshness(points: List<TelemetryPoint>, nowMillis: Long): DataFreshness {
        val latest = points.maxByOrNull { it.timestampMillis } ?: return DataFreshness.UNKNOWN
        if (latest.source == TelemetrySource.SYNTHETIC_DEMO || latest.freshness == DataFreshness.SIMULATED) {
            return DataFreshness.SIMULATED
        }
        return AccountingAndCounterEngine.classifyFreshness(latest.timestampMillis, nowMillis, source = latest.source)
    }

    fun deriveOpticalFreshness(readings: List<OpticalReadingSample>, nowMillis: Long): DataFreshness {
        val latest = readings.maxByOrNull { it.timestampMillis } ?: return DataFreshness.UNKNOWN
        if (latest.source == TelemetrySource.SYNTHETIC_DEMO || latest.freshness == DataFreshness.SIMULATED) {
            return DataFreshness.SIMULATED
        }
        return AccountingAndCounterEngine.classifyFreshness(latest.timestampMillis, nowMillis, source = latest.source)
    }

    enum class BucketPeriod { DAY, WEEK, MONTH }

    internal fun bucketStart(millis: Long, period: BucketPeriod, timeZone: TimeZone): Long {
        val cal = Calendar.getInstance(timeZone)
        cal.timeInMillis = millis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        when (period) {
            BucketPeriod.DAY -> Unit
            BucketPeriod.WEEK -> {
                cal.firstDayOfWeek = Calendar.MONDAY
                cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            }
            BucketPeriod.MONTH -> cal.set(Calendar.DAY_OF_MONTH, 1)
        }
        return cal.timeInMillis
    }

    /**
     * Integrates Mbps samples into per-period GB buckets using trapezoidal
     * rates over elapsed intervals. Intervals longer than
     * [MAX_INTEGRATION_INTERVAL_MS] (missing data) contribute nothing.
     */
    internal fun integrateBuckets(
        points: List<TelemetryPoint>,
        period: BucketPeriod,
        timeZone: TimeZone
    ): List<ConsumptionBucket> {
        if (points.size < 2) return emptyList()
        val acc = LinkedHashMap<Long, Pair<Double, Double>>()
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val dtMs = b.timestampMillis - a.timestampMillis
            if (dtMs <= 0L || dtMs > MAX_INTEGRATION_INTERVAL_MS) continue
            val dtSec = dtMs / 1000.0
            val downBytes = ((a.rxMbps + b.rxMbps) / 2.0) * 1_000_000.0 / 8.0 * dtSec
            val upBytes = ((a.txMbps + b.txMbps) / 2.0) * 1_000_000.0 / 8.0 * dtSec
            val start = bucketStart(a.timestampMillis, period, timeZone)
            val prev = acc[start] ?: (0.0 to 0.0)
            acc[start] = (prev.first + downBytes) to (prev.second + upBytes)
        }
        return acc.entries.sortedBy { it.key }.map { (start, pair) ->
            ConsumptionBucket(
                startMillis = start,
                downloadGb = AccountingAndCounterEngine.bytesToGb(pair.first.toLong()),
                uploadGb = AccountingAndCounterEngine.bytesToGb(pair.second.toLong())
            )
        }
    }

    private fun buildTopologySegments(
        state: NocSnapshot,
        subscriber: Subscriber,
        binding: NocSubscriberBinding?,
        session: PppoeSession?,
        cpeNode: NocNode?,
        linkedDevice: NetworkDevice?,
        linkedOnu: OnuDevice?,
        companyId: String
    ): List<TopologySegment> {
        fun seg(kind: TopologySegmentKind, name: String?) = TopologySegment(kind, name?.ifBlank { null })

        if (linkedOnu != null) {
            val box = linkedOnu.boxId?.let { id -> state.distributionBoxes.firstOrNull { it.id == id && it.companyId == companyId } }
            val boxLabel = box?.let { b ->
                if (linkedOnu.boxPortNumber != null) "${b.name} · ${linkedOnu.boxPortNumber}" else b.name
            }
            val splitter = linkedOnu.splitterId?.let { id -> state.splitters.firstOrNull { it.id == id && it.companyId == companyId } }
            val pon = linkedOnu.ponPortId.takeIf { it.isNotBlank() }?.let { id ->
                state.ponPorts.firstOrNull { it.id == id && it.companyId == companyId }
            }
            val olt = linkedOnu.oltId.takeIf { it.isNotBlank() }?.let { id ->
                state.olts.firstOrNull { it.id == id && it.companyId == companyId }
            }
            return listOf(
                seg(TopologySegmentKind.SUBSCRIBER, subscriber.fullName),
                seg(TopologySegmentKind.ONT, linkedOnu.name.ifBlank { linkedOnu.serialNumber }),
                seg(TopologySegmentKind.DISTRIBUTION_BOX, boxLabel),
                seg(TopologySegmentKind.SPLITTER, splitter?.name),
                seg(TopologySegmentKind.PON_PORT, pon?.slotPortLabel),
                seg(TopologySegmentKind.OLT, olt?.name)
            )
        }

        val sector = (binding?.sectorId ?: cpeNode?.sectorId ?: session?.sectorId)?.let { id ->
            state.sectors.firstOrNull { it.id == id && it.companyId == companyId }
        }
        val site = (binding?.siteId ?: cpeNode?.siteId ?: session?.siteId)?.let { id ->
            state.sites.firstOrNull { it.id == id && it.companyId == companyId }
        }
        val router = cpeNode?.parentNodeId?.let { pid ->
            state.nodes.firstOrNull { it.id == pid && it.companyId == companyId }
        }?.let { parent ->
            // Walk one level up for the routing node behind the AP/CPE parent.
            val grand = parent.parentNodeId?.let { gid -> state.nodes.firstOrNull { it.id == gid && it.companyId == companyId } }
            grand ?: parent
        }
        val cpeName = cpeNode?.name ?: linkedDevice?.name ?: subscriber.deviceModel
        return listOf(
            seg(TopologySegmentKind.SUBSCRIBER, subscriber.fullName),
            seg(TopologySegmentKind.CPE, cpeName),
            seg(TopologySegmentKind.SECTOR, sector?.name),
            seg(TopologySegmentKind.TOWER, site?.name),
            seg(TopologySegmentKind.ROUTER, router?.name)
        )
    }
}
