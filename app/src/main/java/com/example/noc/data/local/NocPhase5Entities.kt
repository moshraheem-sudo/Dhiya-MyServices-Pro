package com.example.noc.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.noc.model.AlertLifecycleState
import com.example.noc.model.AlertRecord
import com.example.noc.model.AlertSeverity
import com.example.noc.model.AlertTargetType
import com.example.noc.model.AlertTimelineEvent
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceInspectionRecord
import com.example.noc.model.InspectionResult
import com.example.noc.model.MaintenanceWindow
import com.example.noc.model.MonitoringCadenceSource
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.MonitoringRunRecord
import com.example.noc.model.MonitoringRunState
import com.example.noc.model.PreventiveMaintenanceSchedule

@Entity(tableName = "noc_monitoring_profiles", indices = [Index("companyId")])
data class MonitoringProfileEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val timeoutMs: Int,
    val retryAttempts: Int,
    val retryBackoffMs: Long,
    val maxConcurrency: Int,
    val includeMikrotik: Boolean,
    val includeOlts: Boolean,
    val cadenceSource: String,
    val userConfiguredIntervalMinutes: Int?,
    val latencyWarnMs: Long,
    val lossWarnPct: Double,
    val opticalWarnDbm: Double,
    val ponUtilWarnPct: Int,
    val sectorUtilWarnPct: Int,
    val active: Boolean,
    val updatedAtMillis: Long
)

@Entity(tableName = "noc_monitoring_runs", indices = [Index("companyId"), Index("startedAtMillis")])
data class MonitoringRunEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val profileId: String,
    val profileName: String,
    val state: String,
    val targetsProbed: Int,
    val reachableCount: Int,
    val failedCount: Int,
    val unsupportedCount: Int,
    val durationMs: Long,
    val summaryLog: String,
    val startedAtMillis: Long,
    val finishedAtMillis: Long?
)

@Entity(tableName = "noc_alert_records", indices = [Index("companyId"), Index("dedupKey"), Index("state")])
data class AlertRecordEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val dedupKey: String,
    val targetType: String,
    val targetId: String,
    val targetName: String,
    val severity: String,
    val state: String,
    val occurrenceCount: Int,
    val suppressedCount: Int,
    val firstTriggeredMillis: Long,
    val lastTriggeredMillis: Long,
    val acknowledgedAtMillis: Long?,
    val acknowledgedBy: String?,
    val escalatedAtMillis: Long?,
    val resolvedAtMillis: Long?,
    val linkedOutageId: String?,
    val linkedTaskId: String?,
    val assigneeId: String?,
    val assigneeName: String?,
    val summary: String,
    val measurementCoverageNote: String,
    val freshness: String
)

@Entity(tableName = "noc_alert_timeline", indices = [Index("companyId"), Index("alertId"), Index("timestampMillis")])
data class AlertTimelineEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val alertId: String,
    val eventType: String,
    val actor: String,
    val message: String,
    val timestampMillis: Long
)

@Entity(tableName = "noc_maintenance_windows", indices = [Index("companyId"), Index("startsAtMillis"), Index("endsAtMillis")])
data class MaintenanceWindowEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val targetType: String?,
    val targetId: String?,
    val startsAtMillis: Long,
    val endsAtMillis: Long,
    val suppressAlerts: Boolean,
    val reason: String,
    val createdBy: String,
    val active: Boolean
)

@Entity(tableName = "noc_preventive_schedules", indices = [Index("companyId"), Index("nextDueMillis")])
data class PreventiveMaintenanceEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val targetType: String,
    val targetId: String,
    val targetName: String,
    val title: String,
    val cadenceDays: Int,
    val lastExecutedMillis: Long?,
    val nextDueMillis: Long,
    val assignedMemberId: String?,
    val assignedMemberName: String?,
    val healthTriggerNote: String,
    val active: Boolean,
    val lastGeneratedTaskId: String?
)

@Entity(tableName = "noc_device_inspections", indices = [Index("companyId"), Index("targetId"), Index("inspectedAtMillis")])
data class DeviceInspectionEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val targetType: String,
    val targetId: String,
    val targetName: String,
    val inspectorName: String,
    val inspectedAtMillis: Long,
    val overallResult: String,
    val checklistSummary: String,
    val measuredLatencyMs: Long?,
    val measuredOpticalRxDbm: Double?,
    val notes: String,
    val freshness: String
)

// --- Domain <-> Entity Mappers ---

fun MonitoringProfile.toEntity() = MonitoringProfileEntity(
    id = id, companyId = companyId, name = name, timeoutMs = timeoutMs,
    retryAttempts = retryAttempts, retryBackoffMs = retryBackoffMs,
    maxConcurrency = maxConcurrency, includeMikrotik = includeMikrotik, includeOlts = includeOlts,
    cadenceSource = cadenceSource.name, userConfiguredIntervalMinutes = userConfiguredIntervalMinutes,
    latencyWarnMs = latencyWarnMs, lossWarnPct = lossWarnPct, opticalWarnDbm = opticalWarnDbm,
    ponUtilWarnPct = ponUtilWarnPct, sectorUtilWarnPct = sectorUtilWarnPct,
    active = active, updatedAtMillis = updatedAtMillis
)

fun MonitoringProfileEntity.toDomain() = MonitoringProfile(
    id = id, companyId = companyId, name = name, timeoutMs = timeoutMs,
    retryAttempts = retryAttempts, retryBackoffMs = retryBackoffMs,
    maxConcurrency = maxConcurrency, includeMikrotik = includeMikrotik, includeOlts = includeOlts,
    cadenceSource = enumValues<MonitoringCadenceSource>().firstOrNull { it.name == cadenceSource }
        ?: MonitoringCadenceSource.MANUAL_ON_DEMAND,
    userConfiguredIntervalMinutes = userConfiguredIntervalMinutes,
    latencyWarnMs = latencyWarnMs, lossWarnPct = lossWarnPct, opticalWarnDbm = opticalWarnDbm,
    ponUtilWarnPct = ponUtilWarnPct, sectorUtilWarnPct = sectorUtilWarnPct,
    active = active, updatedAtMillis = updatedAtMillis
)

fun MonitoringRunRecord.toEntity() = MonitoringRunEntity(
    id = id, companyId = companyId, profileId = profileId, profileName = profileName,
    state = state.name, targetsProbed = targetsProbed, reachableCount = reachableCount,
    failedCount = failedCount, unsupportedCount = unsupportedCount, durationMs = durationMs,
    summaryLog = summaryLog, startedAtMillis = startedAtMillis, finishedAtMillis = finishedAtMillis
)

fun MonitoringRunEntity.toDomain() = MonitoringRunRecord(
    id = id, companyId = companyId, profileId = profileId, profileName = profileName,
    state = enumValues<MonitoringRunState>().firstOrNull { it.name == state } ?: MonitoringRunState.COMPLETED,
    targetsProbed = targetsProbed, reachableCount = reachableCount,
    failedCount = failedCount, unsupportedCount = unsupportedCount, durationMs = durationMs,
    summaryLog = summaryLog, startedAtMillis = startedAtMillis, finishedAtMillis = finishedAtMillis
)

fun AlertRecord.toEntity() = AlertRecordEntity(
    id = id, companyId = companyId, dedupKey = dedupKey, targetType = targetType.name,
    targetId = targetId, targetName = targetName, severity = severity.name, state = state.name,
    occurrenceCount = occurrenceCount, suppressedCount = suppressedCount,
    firstTriggeredMillis = firstTriggeredMillis, lastTriggeredMillis = lastTriggeredMillis,
    acknowledgedAtMillis = acknowledgedAtMillis, acknowledgedBy = acknowledgedBy,
    escalatedAtMillis = escalatedAtMillis, resolvedAtMillis = resolvedAtMillis,
    linkedOutageId = linkedOutageId, linkedTaskId = linkedTaskId,
    assigneeId = assigneeId, assigneeName = assigneeName, summary = summary,
    measurementCoverageNote = measurementCoverageNote, freshness = freshness.name
)

fun AlertRecordEntity.toDomain() = AlertRecord(
    id = id, companyId = companyId, dedupKey = dedupKey,
    targetType = enumValues<AlertTargetType>().firstOrNull { it.name == targetType } ?: AlertTargetType.NODE,
    targetId = targetId, targetName = targetName,
    severity = enumValues<AlertSeverity>().firstOrNull { it.name == severity } ?: AlertSeverity.WARNING,
    state = enumValues<AlertLifecycleState>().firstOrNull { it.name == state } ?: AlertLifecycleState.ACTIVE,
    occurrenceCount = occurrenceCount, suppressedCount = suppressedCount,
    firstTriggeredMillis = firstTriggeredMillis, lastTriggeredMillis = lastTriggeredMillis,
    acknowledgedAtMillis = acknowledgedAtMillis, acknowledgedBy = acknowledgedBy,
    escalatedAtMillis = escalatedAtMillis, resolvedAtMillis = resolvedAtMillis,
    linkedOutageId = linkedOutageId, linkedTaskId = linkedTaskId,
    assigneeId = assigneeId, assigneeName = assigneeName, summary = summary,
    measurementCoverageNote = measurementCoverageNote,
    freshness = enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.UNKNOWN
)

fun AlertTimelineEvent.toEntity() = AlertTimelineEntity(
    id = id, companyId = companyId, alertId = alertId, eventType = eventType,
    actor = actor, message = message, timestampMillis = timestampMillis
)

fun AlertTimelineEntity.toDomain() = AlertTimelineEvent(
    id = id, companyId = companyId, alertId = alertId, eventType = eventType,
    actor = actor, message = message, timestampMillis = timestampMillis
)

fun MaintenanceWindow.toEntity() = MaintenanceWindowEntity(
    id = id, companyId = companyId, title = title,
    targetType = targetType?.name, targetId = targetId,
    startsAtMillis = startsAtMillis, endsAtMillis = endsAtMillis,
    suppressAlerts = suppressAlerts, reason = reason, createdBy = createdBy, active = active
)

fun MaintenanceWindowEntity.toDomain() = MaintenanceWindow(
    id = id, companyId = companyId, title = title,
    targetType = targetType?.let { t -> enumValues<AlertTargetType>().firstOrNull { it.name == t } },
    targetId = targetId, startsAtMillis = startsAtMillis, endsAtMillis = endsAtMillis,
    suppressAlerts = suppressAlerts, reason = reason, createdBy = createdBy, active = active
)

fun PreventiveMaintenanceSchedule.toEntity() = PreventiveMaintenanceEntity(
    id = id, companyId = companyId, targetType = targetType.name, targetId = targetId,
    targetName = targetName, title = title, cadenceDays = cadenceDays,
    lastExecutedMillis = lastExecutedMillis, nextDueMillis = nextDueMillis,
    assignedMemberId = assignedMemberId, assignedMemberName = assignedMemberName,
    healthTriggerNote = healthTriggerNote, active = active, lastGeneratedTaskId = lastGeneratedTaskId
)

fun PreventiveMaintenanceEntity.toDomain() = PreventiveMaintenanceSchedule(
    id = id, companyId = companyId,
    targetType = enumValues<AlertTargetType>().firstOrNull { it.name == targetType } ?: AlertTargetType.NODE,
    targetId = targetId, targetName = targetName, title = title, cadenceDays = cadenceDays,
    lastExecutedMillis = lastExecutedMillis, nextDueMillis = nextDueMillis,
    assignedMemberId = assignedMemberId, assignedMemberName = assignedMemberName,
    healthTriggerNote = healthTriggerNote, active = active, lastGeneratedTaskId = lastGeneratedTaskId
)

fun DeviceInspectionRecord.toEntity() = DeviceInspectionEntity(
    id = id, companyId = companyId, targetType = targetType.name, targetId = targetId,
    targetName = targetName, inspectorName = inspectorName, inspectedAtMillis = inspectedAtMillis,
    overallResult = overallResult.name, checklistSummary = checklistSummary,
    measuredLatencyMs = measuredLatencyMs, measuredOpticalRxDbm = measuredOpticalRxDbm,
    notes = notes, freshness = freshness.name
)

fun DeviceInspectionEntity.toDomain() = DeviceInspectionRecord(
    id = id, companyId = companyId,
    targetType = enumValues<AlertTargetType>().firstOrNull { it.name == targetType } ?: AlertTargetType.NODE,
    targetId = targetId, targetName = targetName, inspectorName = inspectorName,
    inspectedAtMillis = inspectedAtMillis,
    overallResult = enumValues<InspectionResult>().firstOrNull { it.name == overallResult } ?: InspectionResult.PASS,
    checklistSummary = checklistSummary, measuredLatencyMs = measuredLatencyMs,
    measuredOpticalRxDbm = measuredOpticalRxDbm, notes = notes,
    freshness = enumValues<DataFreshness>().firstOrNull { it.name == freshness } ?: DataFreshness.UNKNOWN
)
