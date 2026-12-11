package com.example.noc.engine

import com.example.noc.model.AlertLifecycleState
import com.example.noc.model.AlertTargetType
import com.example.noc.model.CapacityUtilizationReport
import com.example.noc.model.DataFreshness
import com.example.noc.model.HealthFactor
import com.example.noc.model.HealthGrade
import com.example.noc.model.HistoricalAnalyticsDashboard
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.NetworkHealthSummary
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocSnapshot
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OutageStatus
import com.example.noc.model.SubscriberAssociationStatus
import com.example.noc.model.TargetHealthAssessment
import kotlin.math.roundToInt

/**
 * Evidence-based network health, capacity intelligence, and historical analytics engine.
 * Never fabricates unavailable measurements: if signals are missing, stale, or unsupported,
 * the assessment explicitly marks HealthGrade.INSUFFICIENT_DATA and lists missingSignals.
 */
object NetworkIntelligenceEngine {

    fun assessNetworkHealth(
        snapshot: NocSnapshot,
        profile: MonitoringProfile? = null
    ): NetworkHealthSummary {
        val latencyWarn = profile?.latencyWarnMs ?: 80L
        val lossWarn = profile?.lossWarnPct ?: 5.0
        val opticalWarn = profile?.opticalWarnDbm ?: -25.0
        val ponWarn = profile?.ponUtilWarnPct ?: 80
        val sectorWarn = profile?.sectorUtilWarnPct ?: 80

        val assessments = mutableListOf<TargetHealthAssessment>()
        val capacityReports = mutableListOf<CapacityUtilizationReport>()
        val incompleteNotes = mutableListOf<String>()

        // 1. Node health assessments (reachability, latency, loss, CPU/temp)
        snapshot.nodes.forEach { node ->
            val factors = mutableListOf<HealthFactor>()
            val missing = mutableListOf<String>()
            val isMeasurable = node.freshness != DataFreshness.UNKNOWN && node.freshness != DataFreshness.UNSUPPORTED

            if (!isMeasurable) {
                missing += "لا توجد قياسات وصول حديثة (Freshness: ${node.freshness.labelEn})"
            } else {
                val reachGrade = when (node.state) {
                    NocNodeState.ONLINE -> HealthGrade.HEALTHY
                    NocNodeState.DEGRADED -> HealthGrade.DEGRADED
                    NocNodeState.OFFLINE, NocNodeState.UNREACHABLE_PARENT -> HealthGrade.CRITICAL
                    NocNodeState.AGENT_DISCONNECTED, NocNodeState.UNKNOWN -> HealthGrade.INSUFFICIENT_DATA
                }
                factors += HealthFactor(
                    labelEn = "Reachability",
                    labelAr = "الوصولية",
                    valueDisplay = node.state.labelEn,
                    grade = reachGrade,
                    freshness = node.freshness,
                    detail = if (node.rawReachable) "Reachable (${node.telemetrySource.labelEn})" else "Unreachable (failures=${node.consecutiveFailures})"
                )
            }

            if (isMeasurable && node.lastPollMillis > 0L && node.rawReachable) {
                val latGrade = when {
                    node.latencyMs >= latencyWarn * 2 -> HealthGrade.CRITICAL
                    node.latencyMs >= latencyWarn -> HealthGrade.WATCH
                    else -> HealthGrade.HEALTHY
                }
                factors += HealthFactor(
                    labelEn = "Latency",
                    labelAr = "زمن الاستجابة",
                    valueDisplay = "${node.latencyMs} ms",
                    grade = latGrade,
                    freshness = node.freshness,
                    detail = "Threshold ${latencyWarn}ms"
                )
                val lossGrade = when {
                    node.packetLossPct >= lossWarn * 2 -> HealthGrade.CRITICAL
                    node.packetLossPct >= lossWarn -> HealthGrade.DEGRADED
                    else -> HealthGrade.HEALTHY
                }
                factors += HealthFactor(
                    labelEn = "Packet Loss",
                    labelAr = "فقدان الحزم",
                    valueDisplay = "${node.packetLossPct.roundToInt()}%",
                    grade = lossGrade,
                    freshness = node.freshness,
                    detail = "Threshold ${lossWarn}%"
                )
            } else if (isMeasurable) {
                missing += "Latency / packet-loss unmeasured"
            } else {
                missing += "Latency / packet-loss unmeasured (${node.freshness.labelEn})"
            }

            val measuredCount = factors.count { it.grade != HealthGrade.INSUFFICIENT_DATA }
            val coveragePct = ((measuredCount.toDouble() / 3.0) * 100.0).roundToInt().coerceIn(0, 100)
            val scorePct = if (measuredCount == 0) null else computeScoreFromFactors(factors, node)
            val grade = deriveGrade(scorePct, factors)

            if (missing.isNotEmpty()) {
                incompleteNotes += "${node.name}: ${missing.joinToString("; ")}"
            }

            assessments += TargetHealthAssessment(
                targetType = AlertTargetType.NODE,
                targetId = node.id,
                targetName = node.name,
                scorePct = scorePct,
                grade = grade,
                freshness = node.freshness,
                coveragePct = coveragePct,
                factors = factors,
                explanation = buildExplanation(factors, missing),
                missingSignals = missing
            )
        }

        // 2. OLT & PON assessments + Capacity
        snapshot.olts.forEach { olt ->
            val oltPorts = snapshot.ponPorts.filter { it.oltId == olt.id }
            val oltOnus = snapshot.onus.filter { it.oltId == olt.id }
            val factors = mutableListOf<HealthFactor>()
            val missing = mutableListOf<String>()

            if (!olt.capabilities.isOltSupported) {
                missing += "طراز ${olt.vendor.labelAr} غير مدعوم (${olt.capabilities.unsupportedReasons.joinToString(", ")})"
                assessments += TargetHealthAssessment(
                    targetType = AlertTargetType.OLT,
                    targetId = olt.id,
                    targetName = olt.name,
                    scorePct = null,
                    grade = HealthGrade.INSUFFICIENT_DATA,
                    freshness = DataFreshness.UNSUPPORTED,
                    coveragePct = 0,
                    factors = emptyList(),
                    explanation = missing.first(),
                    missingSignals = missing
                )
                incompleteNotes += "${olt.name}: OLT driver unsupported"
                return@forEach
            }

            val isOltTelemetryAvailable = olt.freshness != DataFreshness.UNKNOWN && olt.freshness != DataFreshness.UNSUPPORTED
            if (isOltTelemetryAvailable && (olt.lastPollMillis > 0L || olt.freshness == DataFreshness.MEASURED || olt.freshness == DataFreshness.CACHED)) {
                val oltGrade = when (olt.status) {
                    NocNodeState.ONLINE -> HealthGrade.HEALTHY
                    NocNodeState.DEGRADED -> HealthGrade.DEGRADED
                    NocNodeState.OFFLINE, NocNodeState.UNREACHABLE_PARENT -> HealthGrade.CRITICAL
                    else -> HealthGrade.INSUFFICIENT_DATA
                }
                factors += HealthFactor(
                    labelEn = "OLT Status",
                    labelAr = "حالة OLT",
                    valueDisplay = olt.status.labelEn,
                    grade = oltGrade,
                    freshness = olt.freshness,
                    detail = "${olt.vendor.labelAr} · ${oltPorts.size} PON"
                )
            } else {
                missing += "OLT not polled yet"
            }

            val measuredOnus = oltOnus.filter { it.freshness == DataFreshness.MEASURED || it.freshness == DataFreshness.CACHED }
            if (measuredOnus.isNotEmpty()) {
                val worstRx = measuredOnus.minOf { it.rxPowerDbm }
                val weakCount = measuredOnus.count { it.rxPowerDbm < opticalWarn || it.status == OnuOperStatus.LOS }
                val optGrade = when {
                    measuredOnus.any { it.status == OnuOperStatus.LOS } || worstRx < (opticalWarn - 3.0) -> HealthGrade.CRITICAL
                    weakCount > 0 || worstRx < opticalWarn -> HealthGrade.DEGRADED
                    else -> HealthGrade.HEALTHY
                }
                factors += HealthFactor(
                    labelEn = "Optical RX",
                    labelAr = "الإشارة البصرية",
                    valueDisplay = "Worst ${"%.1f".format(worstRx)} dBm",
                    grade = optGrade,
                    freshness = measuredOnus.first().freshness,
                    detail = "$weakCount/${measuredOnus.size} ONUs below ${opticalWarn} dBm"
                )
            } else {
                missing += "No measured ONT optical DOM samples"
            }

            val cov = ((factors.size.toDouble() / 2.0) * 100.0).roundToInt().coerceIn(0, 100)
            val score = if (factors.isEmpty()) null else computeScoreFromFactors(factors, null)
            assessments += TargetHealthAssessment(
                targetType = AlertTargetType.OLT,
                targetId = olt.id,
                targetName = olt.name,
                scorePct = score,
                grade = deriveGrade(score, factors),
                freshness = olt.freshness,
                coveragePct = cov,
                factors = factors,
                explanation = buildExplanation(factors, missing),
                missingSignals = missing
            )
            if (missing.isNotEmpty()) incompleteNotes += "${olt.name}: ${missing.joinToString("; ")}"
        }

        // 3. PON Capacity reports
        snapshot.ponPorts.forEach { port ->
            val utilPct = if (port.maxOnus > 0) ((port.totalOnus * 100.0) / port.maxOnus).roundToInt() else null
            val capGrade = when {
                !port.operUp -> HealthGrade.CRITICAL
                utilPct == null -> HealthGrade.INSUFFICIENT_DATA
                utilPct >= 95 -> HealthGrade.CRITICAL
                utilPct >= ponWarn -> HealthGrade.WATCH
                else -> HealthGrade.HEALTHY
            }
            capacityReports += CapacityUtilizationReport(
                targetType = AlertTargetType.PON_PORT,
                targetId = port.id,
                targetName = "${port.slotPortLabel} (${port.technology.name})",
                usedCount = port.totalOnus,
                capacityCount = port.maxOnus,
                utilizationPct = utilPct,
                grade = capGrade,
                explanation = if (!port.operUp) "PON oper DOWN (${port.onlineOnus}/${port.totalOnus} online)"
                else "PON load ${port.totalOnus}/${port.maxOnus} ONUs (${utilPct ?: 0}%)"
            )
        }

        // 4. Sector Capacity & Tower Site power assessments
        snapshot.sectors.forEach { sector ->
            val boundCount = snapshot.subscriberBindings.count { it.sectorId == sector.id }
                .coerceAtLeast(snapshot.subscriberAssociations.count { it.sectorId == sector.id })
            val utilPct = if (sector.capacitySubscribers > 0) {
                ((boundCount * 100.0) / sector.capacitySubscribers).roundToInt()
            } else null
            val secGrade = when {
                utilPct == null -> HealthGrade.INSUFFICIENT_DATA
                utilPct >= 95 -> HealthGrade.CRITICAL
                utilPct >= sectorWarn -> HealthGrade.WATCH
                else -> HealthGrade.HEALTHY
            }
            capacityReports += CapacityUtilizationReport(
                targetType = AlertTargetType.SECTOR,
                targetId = sector.id,
                targetName = sector.name,
                usedCount = boundCount,
                capacityCount = sector.capacitySubscribers,
                utilizationPct = utilPct,
                grade = secGrade,
                explanation = "Sector subscribers $boundCount/${sector.capacitySubscribers} (${utilPct ?: 0}%)"
            )
        }

        // 5. Distribution box port utilization
        snapshot.distributionBoxes.forEach { box ->
            val ports = snapshot.boxPorts.filter { it.boxId == box.id }
            val assigned = ports.count { it.status.name == "ASSIGNED" || !it.subscriberId.isNullOrBlank() || !it.onuId.isNullOrBlank() }
            val utilPct = if (box.capacityPorts > 0) ((assigned * 100.0) / box.capacityPorts).roundToInt() else null
            capacityReports += CapacityUtilizationReport(
                targetType = AlertTargetType.DISTRIBUTION_BOX,
                targetId = box.id,
                targetName = "${box.name} (${box.code})",
                usedCount = assigned,
                capacityCount = box.capacityPorts,
                utilizationPct = utilPct,
                grade = when {
                    utilPct == null -> HealthGrade.INSUFFICIENT_DATA
                    utilPct >= 95 -> HealthGrade.CRITICAL
                    utilPct >= 85 -> HealthGrade.WATCH
                    else -> HealthGrade.HEALTHY
                },
                explanation = "Box ports $assigned/${box.capacityPorts}"
            )
        }

        // 6. Site power / UPS assessments
        snapshot.sites.forEach { site ->
            val factors = mutableListOf<HealthFactor>()
            val missing = mutableListOf<String>()
            if (site.freshness != DataFreshness.UNKNOWN && site.freshness != DataFreshness.UNSUPPORTED) {
                val pwrGrade = when {
                    !site.gridPowerOn && (!site.upsSupported || site.upsBatteryPct <= 25) -> HealthGrade.CRITICAL
                    !site.gridPowerOn -> HealthGrade.DEGRADED
                    else -> HealthGrade.HEALTHY
                }
                factors += HealthFactor(
                    labelEn = "Site Power & UPS",
                    labelAr = "الطاقة و UPS",
                    valueDisplay = if (site.gridPowerOn) "Grid ON" else "Battery ${site.upsBatteryPct}%",
                    grade = pwrGrade,
                    freshness = site.freshness,
                    detail = if (site.upsSupported) "UPS ${site.upsBatteryPct}% (${site.upsRuntimeMin}m)" else "No UPS"
                )
            } else {
                missing += "Site power/UPS telemetry not reported"
            }
            val score = if (factors.isEmpty()) null else computeScoreFromFactors(factors, null)
            assessments += TargetHealthAssessment(
                targetType = AlertTargetType.SITE,
                targetId = site.id,
                targetName = site.name,
                scorePct = score,
                grade = deriveGrade(score, factors),
                freshness = site.freshness,
                coveragePct = if (factors.isEmpty()) 0 else 100,
                factors = factors,
                explanation = buildExplanation(factors, missing),
                missingSignals = missing
            )
        }

        val scored = assessments.mapNotNull { it.scorePct }
        val overallScore = if (scored.isEmpty()) null else scored.average().roundToInt()
        val measuredCoverage = if (assessments.isEmpty()) 0 else {
            assessments.map { it.coveragePct }.average().roundToInt()
        }
        val overallGrade = when {
            overallScore == null -> HealthGrade.INSUFFICIENT_DATA
            assessments.any { it.grade == HealthGrade.CRITICAL } -> HealthGrade.CRITICAL
            overallScore < 65 -> HealthGrade.DEGRADED
            overallScore < 85 -> HealthGrade.WATCH
            else -> HealthGrade.HEALTHY
        }

        return NetworkHealthSummary(
            overallScorePct = overallScore,
            overallGrade = overallGrade,
            measuredCoveragePct = measuredCoverage,
            assessments = assessments.sortedBy { it.scorePct ?: Int.MAX_VALUE },
            capacityReports = capacityReports,
            incompleteCoverageNotes = incompleteNotes.distinct().take(12)
        )
    }

    fun computeHistoricalAnalytics(
        snapshot: NocSnapshot,
        nowMillis: Long = System.currentTimeMillis()
    ): HistoricalAnalyticsDashboard {
        val incomplete = mutableListOf<String>()

        // 1. Availability from historical telemetry points (plus current nodes if needed)
        val validTelemetry = snapshot.telemetryHistory.filter { it.freshness != DataFreshness.UNKNOWN }
        val availabilityPct: Double?
        val availabilityNote: String
        if (validTelemetry.isNotEmpty()) {
            val upCount = validTelemetry.count { it.packetLossPct < 100.0 }
            availabilityPct = (upCount * 100.0) / validTelemetry.size
            availabilityNote = "محسوبة من ${validTelemetry.size} عينة تاريخية"
        } else if (snapshot.nodes.any { it.freshness == DataFreshness.MEASURED || it.freshness == DataFreshness.CACHED }) {
            val polledNodes = snapshot.nodes.filter { it.freshness == DataFreshness.MEASURED || it.freshness == DataFreshness.CACHED }
            val up = polledNodes.count { it.rawReachable }
            availabilityPct = (up * 100.0) / polledNodes.size
            availabilityNote = "محسوبة من آخر حالة فحص لـ ${polledNodes.size} عقد (السجل الزمني قليل)"
        } else {
            availabilityPct = null
            availabilityNote = "لا توجد قياسات وصول تاريخية أو حية"
            incomplete += "Availability: لا توجد عينات فحص مقاسة"
        }

        // 2. Traffic utilization
        val avgRx = if (validTelemetry.isNotEmpty()) validTelemetry.map { it.rxMbps }.average() else null
        val avgTx = if (validTelemetry.isNotEmpty()) validTelemetry.map { it.txMbps }.average() else null
        val totalDl = snapshot.sessions.sumOf { it.totalDownloadBytes }
        val totalUl = snapshot.sessions.sumOf { it.totalUploadBytes }
        val trafficNote = if (validTelemetry.isNotEmpty()) {
            "متوسط الترافيك من ${validTelemetry.size} قراءة + ${snapshot.sessions.size} جلسة PPPoE"
        } else {
            incomplete += "Traffic: لا توجد عينات سرعة مسجلة في telemetryHistory"
            "لا توجد عينات ترافيك كافية (الجلسات: ${snapshot.sessions.size})"
        }

        // 3. Optical signal trends
        val opticalReadings = snapshot.opticalReadings
        val optAvg = if (opticalReadings.isNotEmpty()) opticalReadings.map { it.rxPowerDbm }.average() else null
        val optWorst = opticalReadings.minOfOrNull { it.rxPowerDbm }
        val optLowCount = opticalReadings.count { it.rxPowerDbm < -25.0 }
        val optNote = if (opticalReadings.isNotEmpty()) {
            "${opticalReadings.size} قراءة بصرية مسجلة (${optLowCount} أضعف من -25 dBm)"
        } else {
            incomplete += "Optical: لا توجد قراءات DOM بصرية تاريخية"
            "لا توجد قراءات بصرية مسجلة بعد"
        }

        // 4. Subscriber connectivity
        val assocs = snapshot.subscriberAssociations
        val verifiedSubs = assocs.count { it.status == SubscriberAssociationStatus.VERIFIED }
        val subPct = if (assocs.isNotEmpty()) ((verifiedSubs * 100.0) / assocs.size).roundToInt() else null
        val subNote = if (assocs.isNotEmpty()) {
            "$verifiedSubs من أصل ${assocs.size} مشترك مرتبط بالكامل (والبقية جزئي/مفقود/متضارب)"
        } else {
            incomplete += "Subscribers: لا توجد بيانات ربط مشتركين"
            "لا توجد بيانات مشتركين للتقييم"
        }

        // 5. Device outages & 6. Incident frequency & 7. Recovery duration
        val outages = snapshot.outages
        val alerts = snapshot.alertRecords
        val activeOutages = outages.count { it.status != OutageStatus.RESOLVED }
        val totalIncidents = (outages.size + alerts.size).coerceAtLeast(outages.size)
        val allStarts = (outages.map { it.startedAtMillis } + alerts.map { it.firstTriggeredMillis }).filter { it > 0L }
        val spanDays = if (allStarts.isNotEmpty()) {
            ((nowMillis - allStarts.min()).coerceAtLeast(86_400_000L).toDouble()) / 86_400_000.0
        } else 0.0
        val incidentFreqPerWeek = if (allStarts.isNotEmpty()) {
            (totalIncidents.toDouble() / (spanDays / 7.0).coerceAtLeast(1.0))
        } else null

        val outageRecoveryMs = outages.mapNotNull { o ->
            o.resolvedAtMillis?.let { r -> (r - o.startedAtMillis).coerceAtLeast(0L) }
        }
        val alertRecoveryMs = alerts.mapNotNull { a ->
            if (a.state == AlertLifecycleState.RESOLVED && a.resolvedAtMillis != null) {
                (a.resolvedAtMillis - a.firstTriggeredMillis).coerceAtLeast(0L)
            } else null
        }
        val allRecov = outageRecoveryMs + alertRecoveryMs
        val avgRecoveryMinutes = if (allRecov.isNotEmpty()) {
            (allRecov.average() / 60_000.0).roundToInt().toLong()
        } else null
        if (allRecov.isEmpty()) {
            incomplete += "Recovery Duration: لا توجد حوادث مُغلقة لحساب متوسط زمن الاسترداد"
        }

        // 8. Capacity utilization
        val health = assessNetworkHealth(snapshot)
        val capsWithPct = health.capacityReports.mapNotNull { it.utilizationPct }
        val capPeak = capsWithPct.maxOrNull()
        val capOverloaded = health.capacityReports.count { (it.utilizationPct ?: 0) >= 80 }
        val capNote = if (capsWithPct.isNotEmpty()) {
            "ذروة السعة ${capPeak}% عبر ${capsWithPct.size} منافذ/سكتورات (${capOverloaded} فوق 80%)"
        } else {
            incomplete += "Capacity: لم يتم تسجيل منافذ PON أو سكتورات أو صناديق بسعة محددة"
            "لا توجد سعات مسجلة"
        }

        val coverageSegments = listOfNotNull(
            availabilityPct?.let { 1 },
            avgRx?.let { 1 },
            optAvg?.let { 1 },
            subPct?.let { 1 },
            incidentFreqPerWeek?.let { 1 },
            avgRecoveryMinutes?.let { 1 },
            capPeak?.let { 1 }
        ).size
        val overallCoveragePct = ((coverageSegments.toDouble() / 7.0) * 100.0).roundToInt()

        return HistoricalAnalyticsDashboard(
            availabilityPct = availabilityPct,
            availabilityCoverageNote = availabilityNote,
            trafficAvgRxMbps = avgRx,
            trafficAvgTxMbps = avgTx,
            totalSessionDownloadBytes = totalDl,
            totalSessionUploadBytes = totalUl,
            trafficCoverageNote = trafficNote,
            opticalAvgRxDbm = optAvg,
            opticalWorstRxDbm = optWorst,
            opticalSampleCount = opticalReadings.size,
            opticalLowSignalCount = optLowCount,
            opticalCoverageNote = optNote,
            subscriberVerifiedCount = verifiedSubs,
            subscriberTotalCount = assocs.size,
            subscriberConnectivityPct = subPct,
            subscriberCoverageNote = subNote,
            deviceOutageCount = outages.size,
            activeOutageCount = activeOutages,
            outageCoverageNote = if (outages.isEmpty()) "لا توجد أعطال مسجلة" else "${outages.size} أعطال (${activeOutages} نشط)",
            incidentFrequencyPerWeek = incidentFreqPerWeek,
            incidentTotalCount = totalIncidents,
            incidentCoverageNote = if (totalIncidents == 0) "لا توجد حوادث مسجلة" else "$totalIncidents حوادث مسجلة",
            avgRecoveryDurationMinutes = avgRecoveryMinutes,
            resolvedIncidentCount = allRecov.size,
            recoveryCoverageNote = if (allRecov.isEmpty()) "لا توجد حوادث مُستردة لحساب المدة" else "متوسط ${avgRecoveryMinutes} دقيقة عبر ${allRecov.size} تعافٍ",
            capacityPeakPct = capPeak,
            capacityOverloadedCount = capOverloaded,
            capacityCoverageNote = capNote,
            measurementCoveragePct = overallCoveragePct,
            incompleteReasons = incomplete
        )
    }

    private fun computeScoreFromFactors(factors: List<HealthFactor>, node: NocNode?): Int {
        var score = 100
        factors.forEach { f ->
            when (f.grade) {
                HealthGrade.HEALTHY -> Unit
                HealthGrade.WATCH -> score -= 18
                HealthGrade.DEGRADED -> score -= 35
                HealthGrade.CRITICAL -> score -= 65
                HealthGrade.INSUFFICIENT_DATA -> score -= 10
            }
        }
        if (node != null && node.freshness == DataFreshness.STALE) {
            score = (score - 12).coerceAtLeast(10)
        }
        return score.coerceIn(0, 100)
    }

    private fun deriveGrade(score: Int?, factors: List<HealthFactor>): HealthGrade {
        if (score == null) return HealthGrade.INSUFFICIENT_DATA
        if (factors.any { it.grade == HealthGrade.CRITICAL }) return HealthGrade.CRITICAL
        if (factors.any { it.grade == HealthGrade.DEGRADED }) return HealthGrade.DEGRADED
        if (factors.any { it.grade == HealthGrade.WATCH }) return HealthGrade.WATCH
        return HealthGrade.HEALTHY
    }

    private fun buildExplanation(factors: List<HealthFactor>, missing: List<String>): String {
        val factorSummary = factors.joinToString(" · ") { "${it.labelEn}: ${it.valueDisplay}" }
        val missingSummary = if (missing.isEmpty()) "" else " | Missing: ${missing.joinToString(", ")}"
        return (factorSummary + missingSummary).trim().ifBlank { "No measurable signals yet" }
    }
}
