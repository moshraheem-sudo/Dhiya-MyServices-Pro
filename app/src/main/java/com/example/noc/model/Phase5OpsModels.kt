package com.example.noc.model

enum class MonitoringRunState(val labelAr: String, val labelEn: String) {
    RUNNING("قيد الفحص", "Running"),
    COMPLETED("مكتمل", "Completed"),
    PARTIAL("مكتمل جزئياً", "Partial"),
    CANCELLED("ملغى", "Cancelled"),
    FAILED("فشل", "Failed")
}

enum class MonitoringCadenceSource(val labelAr: String, val labelEn: String) {
    MANUAL_ON_DEMAND("تشغيل يدوي عند الطلب", "Manual On-Demand"),
    USER_CONFIGURED_LOCAL("جدولة محلية باختيار المستخدم (ليست RE-09)", "User-Configured Local (Not RE-09)")
}

data class MonitoringProfile(
    val id: String,
    val companyId: String,
    val name: String,
    val timeoutMs: Int = 2500,
    val retryAttempts: Int = 2,
    val retryBackoffMs: Long = 150L,
    val maxConcurrency: Int = 4,
    val includeMikrotik: Boolean = true,
    val includeOlts: Boolean = true,
    val cadenceSource: MonitoringCadenceSource = MonitoringCadenceSource.MANUAL_ON_DEMAND,
    // Always null by default — user-optional local interval only; original RE-09 scheduler remains unconfirmed.
    val userConfiguredIntervalMinutes: Int? = null,
    val latencyWarnMs: Long = 80L,
    val lossWarnPct: Double = 5.0,
    val opticalWarnDbm: Double = -25.0,
    val ponUtilWarnPct: Int = 80,
    val sectorUtilWarnPct: Int = 80,
    val active: Boolean = true,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

data class MonitoringRunRecord(
    val id: String,
    val companyId: String,
    val profileId: String,
    val profileName: String,
    val state: MonitoringRunState,
    val targetsProbed: Int,
    val reachableCount: Int,
    val failedCount: Int,
    val unsupportedCount: Int,
    val durationMs: Long,
    val summaryLog: String,
    val startedAtMillis: Long,
    val finishedAtMillis: Long? = null
)

enum class AlertSeverity(val labelAr: String, val labelEn: String) {
    INFO("معلومة", "Info"),
    WARNING("تحذير", "Warning"),
    CRITICAL("حرج", "Critical")
}

enum class AlertLifecycleState(val labelAr: String, val labelEn: String) {
    ACTIVE("نشط", "Active"),
    SUPPRESSED_MAINTENANCE("مكتوم بنافذة صيانة", "Maintenance Suppressed"),
    SUPPRESSED_DUPLICATE("مكتوم لمنع التكرار", "Duplicate Suppressed"),
    ACKNOWLEDGED("تم الاستلام", "Acknowledged"),
    ESCALATED("مصعّد", "Escalated"),
    RESOLVED("تم التعافي", "Resolved")
}

enum class AlertTargetType(val labelAr: String, val labelEn: String) {
    NODE("جهاز / راوتر", "Device / Node"),
    OLT("جهاز OLT", "OLT"),
    PON_PORT("منفذ PON", "PON Port"),
    DISTRIBUTION_BOX("صندوق توزيع", "Distribution Box"),
    SECTOR("سكتور", "Sector"),
    SITE("برج / موقع", "Tower / Site"),
    SUBSCRIBER_UPLINK("مشترك / ONT", "Subscriber / ONT")
}

data class AlertRecord(
    val id: String,
    val companyId: String,
    val dedupKey: String,
    val targetType: AlertTargetType,
    val targetId: String,
    val targetName: String,
    val severity: AlertSeverity,
    val state: AlertLifecycleState,
    val occurrenceCount: Int = 1,
    val suppressedCount: Int = 0,
    val firstTriggeredMillis: Long,
    val lastTriggeredMillis: Long,
    val acknowledgedAtMillis: Long? = null,
    val acknowledgedBy: String? = null,
    val escalatedAtMillis: Long? = null,
    val resolvedAtMillis: Long? = null,
    val linkedOutageId: String? = null,
    val linkedTaskId: String? = null,
    val assigneeId: String? = null,
    val assigneeName: String? = null,
    val summary: String,
    val measurementCoverageNote: String = "",
    val freshness: DataFreshness = DataFreshness.UNKNOWN
)

data class AlertTimelineEvent(
    val id: String,
    val companyId: String,
    val alertId: String,
    val eventType: String,
    val actor: String,
    val message: String,
    val timestampMillis: Long
)

data class MaintenanceWindow(
    val id: String,
    val companyId: String,
    val title: String,
    val targetType: AlertTargetType? = null,
    val targetId: String? = null, // null or "*" applies to whole company
    val startsAtMillis: Long,
    val endsAtMillis: Long,
    val suppressAlerts: Boolean = true,
    val reason: String = "",
    val createdBy: String = "",
    val active: Boolean = true
)

data class PreventiveMaintenanceSchedule(
    val id: String,
    val companyId: String,
    val targetType: AlertTargetType,
    val targetId: String,
    val targetName: String,
    val title: String,
    val cadenceDays: Int = 30,
    val lastExecutedMillis: Long? = null,
    val nextDueMillis: Long,
    val assignedMemberId: String? = null,
    val assignedMemberName: String? = null,
    val healthTriggerNote: String = "",
    val active: Boolean = true,
    val lastGeneratedTaskId: String? = null
)

enum class InspectionResult(val labelAr: String, val labelEn: String) {
    PASS("سليم", "Pass"),
    WARN("ملاحظات", "Warn"),
    FAIL("عطل / غير مطابق", "Fail")
}

data class DeviceInspectionRecord(
    val id: String,
    val companyId: String,
    val targetType: AlertTargetType,
    val targetId: String,
    val targetName: String,
    val inspectorName: String,
    val inspectedAtMillis: Long,
    val overallResult: InspectionResult,
    val checklistSummary: String,
    val measuredLatencyMs: Long? = null,
    val measuredOpticalRxDbm: Double? = null,
    val notes: String = "",
    val freshness: DataFreshness = DataFreshness.UNKNOWN
)

enum class HealthGrade(val labelAr: String, val labelEn: String) {
    HEALTHY("صحي", "Healthy"),
    WATCH("تحت المراقبة", "Watch"),
    DEGRADED("متراجع", "Degraded"),
    CRITICAL("حرج", "Critical"),
    INSUFFICIENT_DATA("قياسات غير كافية", "Insufficient Measurements")
}

data class HealthFactor(
    val labelEn: String,
    val labelAr: String,
    val valueDisplay: String,
    val grade: HealthGrade,
    val freshness: DataFreshness,
    val detail: String
)

data class TargetHealthAssessment(
    val targetType: AlertTargetType,
    val targetId: String,
    val targetName: String,
    val scorePct: Int?, // null if zero measurable signals are available
    val grade: HealthGrade,
    val freshness: DataFreshness,
    val coveragePct: Int,
    val factors: List<HealthFactor>,
    val explanation: String,
    val missingSignals: List<String>
)

data class CapacityUtilizationReport(
    val targetType: AlertTargetType,
    val targetId: String,
    val targetName: String,
    val usedCount: Int,
    val capacityCount: Int,
    val utilizationPct: Int?,
    val bandwidthUsedMbps: Double? = null,
    val bandwidthCapacityMbps: Double? = null,
    val grade: HealthGrade,
    val explanation: String
)

data class NetworkHealthSummary(
    val overallScorePct: Int? = null,
    val overallGrade: HealthGrade = HealthGrade.INSUFFICIENT_DATA,
    val measuredCoveragePct: Int = 0,
    val assessments: List<TargetHealthAssessment> = emptyList(),
    val capacityReports: List<CapacityUtilizationReport> = emptyList(),
    val incompleteCoverageNotes: List<String> = emptyList()
)

data class HistoricalAnalyticsDashboard(
    val availabilityPct: Double? = null,
    val availabilityCoverageNote: String = "لا توجد قياسات وصول كافية",
    val trafficAvgRxMbps: Double? = null,
    val trafficAvgTxMbps: Double? = null,
    val totalSessionDownloadBytes: Long = 0L,
    val totalSessionUploadBytes: Long = 0L,
    val trafficCoverageNote: String = "لا توجد عينات ترافيك",
    val opticalAvgRxDbm: Double? = null,
    val opticalWorstRxDbm: Double? = null,
    val opticalSampleCount: Int = 0,
    val opticalLowSignalCount: Int = 0,
    val opticalCoverageNote: String = "لا توجد قراءات بصرية مسجلة",
    val subscriberVerifiedCount: Int = 0,
    val subscriberTotalCount: Int = 0,
    val subscriberConnectivityPct: Int? = null,
    val subscriberCoverageNote: String = "لا توجد ارتباطات مشتركين",
    val deviceOutageCount: Int = 0,
    val activeOutageCount: Int = 0,
    val outageCoverageNote: String = "لا توجد أعطال مسجلة",
    val incidentFrequencyPerWeek: Double? = null,
    val incidentTotalCount: Int = 0,
    val incidentCoverageNote: String = "لا توجد حوادث تاريخية",
    val avgRecoveryDurationMinutes: Long? = null,
    val resolvedIncidentCount: Int = 0,
    val recoveryCoverageNote: String = "لا توجد حوادث منتهية لحساب زمن التعافي",
    val capacityPeakPct: Int? = null,
    val capacityOverloadedCount: Int = 0,
    val capacityCoverageNote: String = "لا توجد سعات مسجلة",
    val measurementCoveragePct: Int = 0,
    val incompleteReasons: List<String> = emptyList()
)

enum class TopologyRelationshipOrigin(val labelAr: String, val labelEn: String) {
    PERSISTED("علاقة محفوظة (Room)", "Persisted"),
    INFERRED("استنتاج هيكلي غير مؤكد", "Inferred")
}

data class NocBackupValidationReport(
    val isValid: Boolean,
    val schemaVersion: Int,
    val companyId: String,
    val exportedAtMillis: Long,
    val sha256: String,
    val credentialsExcludedVerified: Boolean,
    val entityCounts: Map<String, Int> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList()
)
