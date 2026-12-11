package com.example.noc.engine

import com.example.noc.model.AlertLifecycleState
import com.example.noc.model.AlertRecord
import com.example.noc.model.AlertSeverity
import com.example.noc.model.AlertTargetType
import com.example.noc.model.AlertTimelineEvent
import com.example.noc.model.DataFreshness
import com.example.noc.model.MaintenanceWindow
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocSnapshot
import com.example.noc.model.OutageSeverity
import com.example.noc.model.OutageStatus
import com.example.noc.model.PreventiveMaintenanceSchedule
import java.util.UUID

data class AlertCandidate(
    val dedupKey: String,
    val targetType: AlertTargetType,
    val targetId: String,
    val targetName: String,
    val severity: AlertSeverity,
    val summary: String,
    val coverageNote: String,
    val freshness: DataFreshness,
    val linkedOutageId: String? = null
)

data class AlertSyncResult(
    val updatedAlerts: List<AlertRecord>,
    val newTimelineEvents: List<AlertTimelineEvent>
)

/**
 * Persistent alert lifecycle engine supporting:
 * - Configurable thresholds via MonitoringProfile
 * - Duplicate suppression by dedupKey (increments suppressedCount instead of creating duplicate cards)
 * - Maintenance-window suppression (company-wide or target-specific)
 * - Acknowledgement, Escalation, Technician assignment, and automatic Recovery detection
 * - Preventive maintenance schedule due evaluation
 */
object AlertAndMaintenanceEngine {

    fun evaluateAndSyncAlerts(
        companyId: String,
        snapshot: NocSnapshot,
        existingAlerts: List<AlertRecord>,
        windows: List<MaintenanceWindow>,
        profile: MonitoringProfile?,
        nowMillis: Long = System.currentTimeMillis()
    ): AlertSyncResult {
        val candidates = collectCandidates(snapshot, profile)
        val candidateByKey = candidates.associateBy { it.dedupKey }
        val timeline = mutableListOf<AlertTimelineEvent>()
        val resultAlerts = mutableListOf<AlertRecord>()

        val companyExisting = existingAlerts.filter { it.companyId == companyId }
        val handledKeys = hashSetOf<String>()

        // 1. Update existing non-resolved alerts (dedup suppression, maintenance suppression, or recovery)
        companyExisting.forEach { existing ->
            val candidate = candidateByKey[existing.dedupKey]
            val activeWindow = findMatchingMaintenanceWindow(windows, companyId, existing.targetType, existing.targetId, nowMillis)

            if (existing.state == AlertLifecycleState.RESOLVED) {
                if (candidate != null) {
                    // Re-opened condition creates or reactivates alert cleanly
                    handledKeys += existing.dedupKey
                    val nextState = if (activeWindow != null) AlertLifecycleState.SUPPRESSED_MAINTENANCE else AlertLifecycleState.ACTIVE
                    val reopened = existing.copy(
                        severity = candidate.severity,
                        state = nextState,
                        occurrenceCount = existing.occurrenceCount + 1,
                        lastTriggeredMillis = nowMillis,
                        resolvedAtMillis = null,
                        summary = candidate.summary,
                        measurementCoverageNote = candidate.coverageNote,
                        freshness = candidate.freshness,
                        linkedOutageId = candidate.linkedOutageId ?: existing.linkedOutageId
                    )
                    resultAlerts += reopened
                    timeline += AlertTimelineEvent(
                        id = newId("evt"),
                        companyId = companyId,
                        alertId = reopened.id,
                        eventType = if (activeWindow != null) "REOPENED_MAINT_SUPPRESSED" else "REOPENED",
                        actor = "MonitorEngine",
                        message = if (activeWindow != null) "تكرر التنبيه وكُتم بنافذة الصيانة: ${activeWindow.title}" else "عودة التنبيه للنشاط: ${candidate.summary}",
                        timestampMillis = nowMillis
                    )
                } else {
                    resultAlerts += existing
                }
                return@forEach
            }

            if (candidate != null) {
                handledKeys += existing.dedupKey
                val escalatedOrNext = when {
                    activeWindow != null -> AlertLifecycleState.SUPPRESSED_MAINTENANCE
                    existing.state == AlertLifecycleState.SUPPRESSED_MAINTENANCE -> AlertLifecycleState.ACTIVE
                    existing.state == AlertLifecycleState.ACTIVE && existing.occurrenceCount >= 2 -> AlertLifecycleState.SUPPRESSED_DUPLICATE
                    else -> existing.state
                }
                val isSuppressed = escalatedOrNext == AlertLifecycleState.SUPPRESSED_MAINTENANCE ||
                    escalatedOrNext == AlertLifecycleState.SUPPRESSED_DUPLICATE ||
                    existing.state == AlertLifecycleState.ACKNOWLEDGED ||
                    existing.state == AlertLifecycleState.ESCALATED
                val updated = existing.copy(
                    severity = maxSeverity(existing.severity, candidate.severity),
                    state = escalatedOrNext,
                    occurrenceCount = existing.occurrenceCount + 1,
                    suppressedCount = if (isSuppressed) existing.suppressedCount + 1 else existing.suppressedCount,
                    lastTriggeredMillis = nowMillis,
                    summary = candidate.summary,
                    measurementCoverageNote = candidate.coverageNote,
                    freshness = candidate.freshness,
                    linkedOutageId = candidate.linkedOutageId ?: existing.linkedOutageId
                )
                resultAlerts += updated
                if (activeWindow != null && existing.state != AlertLifecycleState.SUPPRESSED_MAINTENANCE) {
                    timeline += AlertTimelineEvent(
                        id = newId("evt"),
                        companyId = companyId,
                        alertId = updated.id,
                        eventType = "MAINTENANCE_SUPPRESSED",
                        actor = "MaintenanceWindow",
                        message = "تم كتم التنبيه خلال نافذة الصيانة: ${activeWindow.title}",
                        timestampMillis = nowMillis
                    )
                } else if (escalatedOrNext == AlertLifecycleState.SUPPRESSED_DUPLICATE && existing.state == AlertLifecycleState.ACTIVE) {
                    timeline += AlertTimelineEvent(
                        id = newId("evt"),
                        companyId = companyId,
                        alertId = updated.id,
                        eventType = "DUPLICATE_SUPPRESSED",
                        actor = "MonitorEngine",
                        message = "منع تكرار التنبيه (التكرار #${updated.occurrenceCount})",
                        timestampMillis = nowMillis
                    )
                }
            } else {
                // Target no longer triggers threshold/outage -> verify target isn't purely UNKNOWN before resolving
                val targetIsUnknown = isTargetPurelyUnknown(snapshot, existing.targetType, existing.targetId)
                if (!targetIsUnknown) {
                    val resolved = existing.copy(
                        state = AlertLifecycleState.RESOLVED,
                        resolvedAtMillis = nowMillis,
                        freshness = DataFreshness.MEASURED
                    )
                    resultAlerts += resolved
                    timeline += AlertTimelineEvent(
                        id = newId("evt"),
                        companyId = companyId,
                        alertId = resolved.id,
                        eventType = "RECOVERED",
                        actor = "MonitorEngine",
                        message = "تم اكتشاف التعافي تلقائياً لـ ${resolved.targetName}",
                        timestampMillis = nowMillis
                    )
                } else {
                    resultAlerts += existing
                }
            }
        }

        // 2. Create newly discovered alerts
        candidates.filter { it.dedupKey !in handledKeys }.forEach { cand ->
            val activeWindow = findMatchingMaintenanceWindow(windows, companyId, cand.targetType, cand.targetId, nowMillis)
            val alertId = newId("alrt")
            val state = if (activeWindow != null) AlertLifecycleState.SUPPRESSED_MAINTENANCE else AlertLifecycleState.ACTIVE
            val created = AlertRecord(
                id = alertId,
                companyId = companyId,
                dedupKey = cand.dedupKey,
                targetType = cand.targetType,
                targetId = cand.targetId,
                targetName = cand.targetName,
                severity = cand.severity,
                state = state,
                occurrenceCount = 1,
                suppressedCount = if (activeWindow != null) 1 else 0,
                firstTriggeredMillis = nowMillis,
                lastTriggeredMillis = nowMillis,
                linkedOutageId = cand.linkedOutageId,
                summary = cand.summary,
                measurementCoverageNote = cand.coverageNote,
                freshness = cand.freshness
            )
            resultAlerts += created
            timeline += AlertTimelineEvent(
                id = newId("evt"),
                companyId = companyId,
                alertId = alertId,
                eventType = if (activeWindow != null) "CREATED_SUPPRESSED" else "TRIGGERED",
                actor = "MonitorEngine",
                message = if (activeWindow != null) {
                    "تنبيه جديد مكتوم بنافذة الصيانة (${activeWindow.title}): ${cand.summary}"
                } else {
                    "تنبيه جديد (${cand.severity.labelAr}): ${cand.summary}"
                },
                timestampMillis = nowMillis
            )
        }

        return AlertSyncResult(
            updatedAlerts = resultAlerts,
            newTimelineEvents = timeline
        )
    }

    fun acknowledgeAlert(
        alert: AlertRecord,
        actor: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Pair<AlertRecord, AlertTimelineEvent> {
        val updated = alert.copy(
            state = AlertLifecycleState.ACKNOWLEDGED,
            acknowledgedAtMillis = nowMillis,
            acknowledgedBy = actor
        )
        val evt = AlertTimelineEvent(
            id = newId("evt"),
            companyId = alert.companyId,
            alertId = alert.id,
            eventType = "ACKNOWLEDGED",
            actor = actor,
            message = "تم استلام التنبيه ومراجعته بواسطة $actor",
            timestampMillis = nowMillis
        )
        return updated to evt
    }

    fun escalateAlert(
        alert: AlertRecord,
        actor: String,
        linkedTaskId: String? = alert.linkedTaskId,
        assigneeId: String? = alert.assigneeId,
        assigneeName: String? = alert.assigneeName,
        nowMillis: Long = System.currentTimeMillis()
    ): Pair<AlertRecord, AlertTimelineEvent> {
        val updated = alert.copy(
            severity = AlertSeverity.CRITICAL,
            state = AlertLifecycleState.ESCALATED,
            escalatedAtMillis = nowMillis,
            linkedTaskId = linkedTaskId,
            assigneeId = assigneeId,
            assigneeName = assigneeName
        )
        val evt = AlertTimelineEvent(
            id = newId("evt"),
            companyId = alert.companyId,
            alertId = alert.id,
            eventType = "ESCALATED",
            actor = actor,
            message = buildString {
                append("تم تصعيد التنبيه لحرج")
                if (!assigneeName.isNullOrBlank()) append(" وتعيين الفني: $assigneeName")
                if (!linkedTaskId.isNullOrBlank()) append(" (تذكرة: $linkedTaskId)")
            },
            timestampMillis = nowMillis
        )
        return updated to evt
    }

    fun resolveAlert(
        alert: AlertRecord,
        actor: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Pair<AlertRecord, AlertTimelineEvent> {
        val updated = alert.copy(
            state = AlertLifecycleState.RESOLVED,
            resolvedAtMillis = nowMillis
        )
        val evt = AlertTimelineEvent(
            id = newId("evt"),
            companyId = alert.companyId,
            alertId = alert.id,
            eventType = "RESOLVED",
            actor = actor,
            message = "تم إغلاق التنبيه يدوياً بواسطة $actor",
            timestampMillis = nowMillis
        )
        return updated to evt
    }

    fun findMatchingMaintenanceWindow(
        windows: List<MaintenanceWindow>,
        companyId: String,
        targetType: AlertTargetType,
        targetId: String,
        nowMillis: Long
    ): MaintenanceWindow? {
        return windows.firstOrNull { w ->
            w.companyId == companyId &&
                w.active &&
                w.suppressAlerts &&
                nowMillis in w.startsAtMillis..w.endsAtMillis &&
                (w.targetId.isNullOrBlank() || w.targetId == "*" || w.targetId == targetId) &&
                (w.targetType == null || w.targetType == targetType)
        }
    }

    fun findDuePreventiveSchedules(
        schedules: List<PreventiveMaintenanceSchedule>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<PreventiveMaintenanceSchedule> {
        return schedules.filter { it.active && it.nextDueMillis <= nowMillis }
    }

    private fun collectCandidates(
        snapshot: NocSnapshot,
        profile: MonitoringProfile?
    ): List<AlertCandidate> {
        val latencyWarn = profile?.latencyWarnMs ?: 80L
        val lossWarn = profile?.lossWarnPct ?: 5.0
        val opticalWarn = profile?.opticalWarnDbm ?: -25.0
        val ponWarn = profile?.ponUtilWarnPct ?: 80
        val list = mutableListOf<AlertCandidate>()

        snapshot.outages.filter { it.status != OutageStatus.RESOLVED }.forEach { outage ->
            val mappedType = when (outage.targetType.name) {
                "OLT" -> AlertTargetType.OLT
                "PON_PORT" -> AlertTargetType.PON_PORT
                "DISTRIBUTION_BOX" -> AlertTargetType.DISTRIBUTION_BOX
                "SECTOR" -> AlertTargetType.SECTOR
                "TOWER" -> AlertTargetType.SITE
                else -> AlertTargetType.NODE
            }
            list += AlertCandidate(
                dedupKey = "${mappedType.name}:${outage.targetId}:OUTAGE",
                targetType = mappedType,
                targetId = outage.targetId,
                targetName = outage.rootNodeName,
                severity = when (outage.severity) {
                    OutageSeverity.CRITICAL -> AlertSeverity.CRITICAL
                    OutageSeverity.WARNING -> AlertSeverity.WARNING
                    OutageSeverity.INFO -> AlertSeverity.INFO
                },
                summary = "${outage.title} — ${outage.probableCause}",
                coverageNote = outage.measurementSufficiencyNote.ifBlank { "Confidence ${outage.confidenceLevel.labelEn}" },
                freshness = if (outage.isSynthetic) DataFreshness.SIMULATED else DataFreshness.MEASURED,
                linkedOutageId = outage.id
            )
        }

        snapshot.nodes.forEach { node ->
            if (node.rawReachable && (node.freshness == DataFreshness.MEASURED || node.freshness == DataFreshness.CACHED)) {
                if (node.latencyMs >= latencyWarn) {
                    list += AlertCandidate(
                        dedupKey = "NODE:${node.id}:HIGH_LATENCY",
                        targetType = AlertTargetType.NODE,
                        targetId = node.id,
                        targetName = node.name,
                        severity = if (node.latencyMs >= latencyWarn * 2) AlertSeverity.CRITICAL else AlertSeverity.WARNING,
                        summary = "ارتفاع زمن الاستجابة في ${node.name}: ${node.latencyMs}ms (الحد ${latencyWarn}ms)",
                        coverageNote = "${node.telemetrySource.labelEn} · ${node.freshness.labelEn}",
                        freshness = node.freshness
                    )
                }
                if (node.packetLossPct >= lossWarn) {
                    list += AlertCandidate(
                        dedupKey = "NODE:${node.id}:PACKET_LOSS",
                        targetType = AlertTargetType.NODE,
                        targetId = node.id,
                        targetName = node.name,
                        severity = if (node.packetLossPct >= lossWarn * 2) AlertSeverity.CRITICAL else AlertSeverity.WARNING,
                        summary = "فقدان حزم في ${node.name}: ${node.packetLossPct}%",
                        coverageNote = "${node.telemetrySource.labelEn} · ${node.freshness.labelEn}",
                        freshness = node.freshness
                    )
                }
            } else if (node.state == NocNodeState.DEGRADED) {
                list += AlertCandidate(
                    dedupKey = "NODE:${node.id}:DEGRADED",
                    targetType = AlertTargetType.NODE,
                    targetId = node.id,
                    targetName = node.name,
                    severity = AlertSeverity.WARNING,
                    summary = "تراجع استقرار ${node.name} (فشل مؤقت #${node.consecutiveFailures})",
                    coverageNote = node.freshness.labelEn,
                    freshness = node.freshness
                )
            }
        }

        snapshot.onus.forEach { onu ->
            if ((onu.freshness == DataFreshness.MEASURED || onu.freshness == DataFreshness.CACHED) && onu.rxPowerDbm < opticalWarn) {
                list += AlertCandidate(
                    dedupKey = "SUBSCRIBER_UPLINK:${onu.id}:LOW_OPTICAL_RX",
                    targetType = AlertTargetType.SUBSCRIBER_UPLINK,
                    targetId = onu.id,
                    targetName = onu.name.ifBlank { onu.serialNumber },
                    severity = if (onu.rxPowerDbm < opticalWarn - 3.0) AlertSeverity.CRITICAL else AlertSeverity.WARNING,
                    summary = "ضعف إشارة بصرية ONT (${onu.serialNumber}): ${"%.1f".format(onu.rxPowerDbm)} dBm",
                    coverageNote = "DOM ${onu.freshness.labelEn}",
                    freshness = onu.freshness
                )
            }
        }

        snapshot.ponPorts.forEach { port ->
            if (port.maxOnus > 0) {
                val pct = (port.totalOnus * 100) / port.maxOnus
                if (pct >= ponWarn) {
                    list += AlertCandidate(
                        dedupKey = "PON_PORT:${port.id}:HIGH_UTILIZATION",
                        targetType = AlertTargetType.PON_PORT,
                        targetId = port.id,
                        targetName = port.slotPortLabel,
                        severity = if (pct >= 95) AlertSeverity.CRITICAL else AlertSeverity.WARNING,
                        summary = "امتلاء منفذ PON ${port.slotPortLabel}: ${port.totalOnus}/${port.maxOnus} ($pct%)",
                        coverageNote = port.freshness.labelEn,
                        freshness = port.freshness
                    )
                }
            }
        }

        return list.distinctBy { it.dedupKey }
    }

    private fun isTargetPurelyUnknown(
        snapshot: NocSnapshot,
        targetType: AlertTargetType,
        targetId: String
    ): Boolean {
        return when (targetType) {
            AlertTargetType.NODE -> snapshot.nodes.firstOrNull { it.id == targetId }?.freshness == DataFreshness.UNKNOWN
            AlertTargetType.OLT -> snapshot.olts.firstOrNull { it.id == targetId }?.freshness == DataFreshness.UNKNOWN
            AlertTargetType.PON_PORT -> snapshot.ponPorts.firstOrNull { it.id == targetId }?.freshness == DataFreshness.UNKNOWN
            AlertTargetType.SUBSCRIBER_UPLINK -> snapshot.onus.firstOrNull { it.id == targetId }?.freshness == DataFreshness.UNKNOWN
            else -> false
        }
    }

    private fun maxSeverity(a: AlertSeverity, b: AlertSeverity): AlertSeverity =
        if (a.ordinal >= b.ordinal) a else b

    private fun newId(prefix: String): String = "${prefix}_${UUID.randomUUID().toString().take(8)}"
}
