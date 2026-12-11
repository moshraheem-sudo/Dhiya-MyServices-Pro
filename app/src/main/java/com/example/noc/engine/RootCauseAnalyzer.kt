package com.example.noc.engine

import com.example.data.model.Subscriber
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxStatus
import com.example.noc.model.FiberSplitter
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocOutage
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OutageConfidenceLevel
import com.example.noc.model.OutageSeverity
import com.example.noc.model.OutageStatus
import com.example.noc.model.OutageTargetType
import com.example.noc.model.PonPort
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.SiteAgentTunnel
import com.example.noc.model.SubscriberNetworkAssociation
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TunnelStatus

data class RcaEvaluationResult(
    val evaluatedNodes: List<NocNode>,
    val detectedOutages: List<NocOutage>,
    val rootFailureCount: Int,
    val downstreamSymptomCount: Int,
    val unknownOrAgentDisconnectedCount: Int,
    val totalAffectedSubscribers: Int
)

/**
 * Dependency-based Root Cause Analysis (RCA) engine across Towers, Sectors, Devices,
 * OLTs, PON ports, Splitters, Distribution Boxes, ONUs, and Tunnels.
 * Enforces explicit uncertainty whenever telemetry is STALE, UNKNOWN, or single-sample.
 */
object RootCauseAnalyzer {

    fun evaluate(
        sites: List<NocSite>,
        sectors: List<NocSector>,
        nodes: List<NocNode>,
        tunnels: List<SiteAgentTunnel>,
        subscribers: List<Subscriber>,
        sessions: List<PppoeSession>,
        existingOutages: List<NocOutage> = emptyList(),
        nowMillis: Long = System.currentTimeMillis(),
        olts: List<OltDevice> = emptyList(),
        ponPorts: List<PonPort> = emptyList(),
        splitters: List<FiberSplitter> = emptyList(),
        distributionBoxes: List<DistributionBox> = emptyList(),
        onus: List<OnuDevice> = emptyList(),
        subscriberAssociations: List<SubscriberNetworkAssociation> = emptyList()
    ): RcaEvaluationResult {
        val siteById = sites.associateBy { it.id }
        val tunnelBySiteId = tunnels.associateBy { it.siteId }
        val nodeById = nodes.associateBy { it.id }
        val sectorById = sectors.associateBy { it.id }

        val resolvedStateMap = mutableMapOf<String, NocNodeState>()

        fun evaluateRecursive(n: NocNode, seen: MutableSet<String>): NocNodeState {
            resolvedStateMap[n.id]?.let { return it }
            val tunnel = tunnelBySiteId[n.siteId]
            val site = siteById[n.siteId]
            if (n.role != NocNodeRole.SITE_AGENT && n.reachableViaTunnelOnly &&
                tunnel != null && tunnel.status == TunnelStatus.DISCONNECTED
            ) {
                return NocNodeState.AGENT_DISCONNECTED.also { resolvedStateMap[n.id] = it }
            }
            val pid = n.parentNodeId
            if (pid != null && seen.add(pid)) {
                val p = nodeById[pid]
                if (p != null) {
                    val ps = evaluateRecursive(p, seen)
                    if (ps == NocNodeState.AGENT_DISCONNECTED || ps == NocNodeState.UNKNOWN) {
                        return NocNodeState.UNKNOWN.also { resolvedStateMap[n.id] = it }
                    }
                    if (ps == NocNodeState.OFFLINE || ps == NocNodeState.UNREACHABLE_PARENT) {
                        return NocNodeState.UNREACHABLE_PARENT.also { resolvedStateMap[n.id] = it }
                    }
                }
            }
            val st = when {
                site != null && !site.gridPowerOn && site.upsBatteryPct <= 0 && n.role != NocNodeRole.UPS_POWER ->
                    NocNodeState.UNREACHABLE_PARENT
                !n.rawReachable -> NocNodeState.OFFLINE
                n.packetLossPct >= 8.0 || n.latencyMs >= 120L || n.temperatureC >= 68.0 ||
                    n.signalDbm <= -78 || n.ccqPercent in 1..72 || n.opticalRxDbm <= -26.5 ->
                    NocNodeState.DEGRADED
                // Phase 7B.4: auth/protocol failures (consecutive failures without a
                // measured point) stay DEGRADED without inventing packet loss.
                n.consecutiveFailures >= 1 && n.telemetryQuality == TelemetryQuality.MISSING_INTERIM ->
                    NocNodeState.DEGRADED
                else -> NocNodeState.ONLINE
            }
            resolvedStateMap[n.id] = st
            return st
        }

        val evaluatedNodes = nodes.map { node ->
            val resolved = evaluateRecursive(node, mutableSetOf(node.id))
            val quality = when (resolved) {
                NocNodeState.AGENT_DISCONNECTED, NocNodeState.UNKNOWN -> TelemetryQuality.UNKNOWN
                else -> node.telemetryQuality
            }
            node.copy(state = resolved, telemetryQuality = quality)
        }

        val childrenByParent = evaluatedNodes.groupBy { it.parentNodeId }
        fun collectSubtreeIds(rootId: String): List<String> {
            val result = mutableListOf(rootId)
            val queue = ArrayDeque(childrenByParent[rootId].orEmpty())
            val seen = mutableSetOf(rootId)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                if (seen.add(cur.id)) {
                    result.add(cur.id)
                    queue.addAll(childrenByParent[cur.id].orEmpty())
                }
            }
            return result
        }

        fun countAffectedSubscribers(
            subtreeNodeIds: Set<String> = emptySet(),
            affectedSectorIds: Set<String> = emptySet(),
            siteId: String = "",
            oltId: String? = null,
            ponPortIds: Set<String> = emptySet(),
            boxIds: Set<String> = emptySet(),
            onuIds: Set<String> = emptySet()
        ): Int {
            val sectorNames = affectedSectorIds.mapNotNull { sectorById[it]?.name }.toSet()
            val hasSiteCoreFailure = subtreeNodeIds.any { nid ->
                val role = nodeById[nid]?.role
                role == NocNodeRole.TOWER_ROUTER || role == NocNodeRole.CORE_ROUTER
            }
            val bySession = sessions
                .filter {
                    it.status != PppoeSessionStatus.CLOSED && (
                        it.nasNodeId in subtreeNodeIds ||
                            it.sectorId in affectedSectorIds ||
                            (siteId.isNotBlank() && it.siteId == siteId && hasSiteCoreFailure)
                        )
                }
                .map { it.subscriberId }
                .toSet()

            val bySubscriberField = subscribers
                .filter { sub ->
                    (!sub.sector.isNullOrBlank() && (sub.sector in sectorNames || sub.sector in affectedSectorIds)) ||
                        (sub.id in bySession)
                }
                .map { it.id }
                .toSet()

            val byOnu = onus
                .filter { o ->
                    !o.subscriberId.isNullOrBlank() && (
                        (oltId != null && o.oltId == oltId) ||
                            o.ponPortId in ponPortIds ||
                            o.boxId in boxIds ||
                            o.id in onuIds
                        )
                }
                .mapNotNull { it.subscriberId }
                .toSet()

            val byAssoc = subscriberAssociations
                .filter { a ->
                    (a.cpeNodeId != null && a.cpeNodeId in subtreeNodeIds) ||
                        (a.sectorId != null && a.sectorId in affectedSectorIds) ||
                        (oltId != null && a.oltId == oltId) ||
                        (a.ponPortId != null && a.ponPortId in ponPortIds) ||
                        (a.distributionBoxId != null && a.distributionBoxId in boxIds) ||
                        (a.onuId != null && a.onuId in onuIds)
                }
                .map { it.subscriberId }
                .toSet()

            return (bySession + bySubscriberField + byOnu + byAssoc).size
        }

        fun evaluateConfidence(
            freshness: DataFreshness,
            corroboratingCount: Int,
            consecutiveFailures: Int = 2,
            baseHighPct: Int = 92
        ): Triple<Int, OutageConfidenceLevel, String> {
            return when {
                freshness == DataFreshness.UNKNOWN || freshness == DataFreshness.STALE -> {
                    Triple(
                        48,
                        OutageConfidenceLevel.INSUFFICIENT_EVIDENCE,
                        "بيانات القياس قديمة أو غير كافية (${freshness.labelEn}) — السبب الجذري احتمالي ويتطلب تأكيداً حياً"
                    )
                }
                consecutiveFailures <= 1 && corroboratingCount == 0 -> {
                    Triple(
                        56,
                        OutageConfidenceLevel.INSUFFICIENT_EVIDENCE,
                        "قياس منفرد غير مؤكد بتكرار الفشل أو بفحص العناصر التابعة — يرجى عدم الجزم قبل إعادة الفحص"
                    )
                }
                corroboratingCount >= 1 -> {
                    Triple(
                        baseHighPct.coerceIn(85, 97),
                        OutageConfidenceLevel.HIGH,
                        "مؤكد بترابط الأعراض التابعة ($corroboratingCount عناصر متأثرة)"
                    )
                }
                else -> {
                    Triple(
                        76,
                        OutageConfidenceLevel.MODERATE,
                        "مرصود من قياس مباشر واحد دون عناصر تابعة مبلّغة"
                    )
                }
            }
        }

        val rootFailures = evaluatedNodes.filter { it.state == NocNodeState.OFFLINE }
        val degradedNodes = evaluatedNodes.filter { it.state == NocNodeState.DEGRADED }
        val disconnectedTunnels = tunnels.filter { it.status == TunnelStatus.DISCONNECTED }

        val existingByRoot = existingOutages.associateBy { it.rootNodeId }
        val generatedOutages = mutableListOf<NocOutage>()

        val failedOltIds = mutableSetOf<String>()
        val failedPonIds = mutableSetOf<String>()
        val coveredSectorIds = mutableSetOf<String>()
        val coveredSiteIds = mutableSetOf<String>()

        rootFailures.forEach { root ->
            val site = siteById[root.siteId]
            val subtreeIds = collectSubtreeIds(root.id).toSet()
            val affectedSectors = sectors.filter {
                it.uplinkNodeId in subtreeIds ||
                    (root.sectorId == it.id) ||
                    evaluatedNodes.any { n -> n.id in subtreeIds && n.sectorId == it.id }
            }.map { it.id }.toSet()
            coveredSectorIds.addAll(affectedSectors)

            val matchedOlts = olts.filter { it.nodeId in subtreeIds || (root.role == NocNodeRole.OLT && it.siteId == root.siteId) }
            val oltPonIds = ponPorts.filter { p -> matchedOlts.any { it.id == p.oltId } }.map { it.id }.toSet()
            val oltBoxIds = distributionBoxes.filter { it.ponPortId in oltPonIds }.map { it.id }.toSet()
            failedOltIds.addAll(matchedOlts.map { it.id })
            failedPonIds.addAll(oltPonIds)

            val affectedSubs = countAffectedSubscribers(
                subtreeNodeIds = subtreeIds,
                affectedSectorIds = affectedSectors,
                siteId = root.siteId,
                oltId = matchedOlts.firstOrNull()?.id,
                ponPortIds = oltPonIds,
                boxIds = oltBoxIds
            )
            val downstreamCount = (subtreeIds.size - 1).coerceAtLeast(0)
            val powerFailed = site != null && !site.gridPowerOn && site.upsBatteryPct <= 10
            if (powerFailed || root.role == NocNodeRole.TOWER_ROUTER) {
                coveredSiteIds.add(root.siteId)
            }

            val targetType = when {
                powerFailed -> OutageTargetType.TOWER
                root.role == NocNodeRole.OLT || matchedOlts.isNotEmpty() -> OutageTargetType.OLT
                root.role == NocNodeRole.ACCESS_POINT -> OutageTargetType.SECTOR
                else -> OutageTargetType.NODE
            }

            val (confPct, confLevel, sufficiencyNote) = evaluateConfidence(
                freshness = root.freshness,
                corroboratingCount = downstreamCount + affectedSectors.size + oltPonIds.size,
                consecutiveFailures = root.consecutiveFailures.coerceAtLeast(if (root.rawReachable) 0 else 2),
                baseHighPct = if (downstreamCount > 0 || powerFailed) 95 else 88
            )

            val probableCause = when {
                powerFailed ->
                    "انقطاع الكهرباء الوطنية ونفاد بطارية UPS (${site?.upsBatteryPct}%) في موقع ${site?.name}"
                root.role == NocNodeRole.CORE_ROUTER || root.role == NocNodeRole.TOWER_ROUTER ->
                    "توقف الراوتر الرئيسي (${root.name}) — تم عزل $downstreamCount أجهزة تابعة كأعراض ثانوية"
                root.role == NocNodeRole.OLT ->
                    "انقطاع جهاز OLT (${root.name}) أو منفذ الألياف الصاعد — يؤثر على ${oltPonIds.size.coerceAtLeast(affectedSectors.size)} منافذ PON/سكترات"
                root.role == NocNodeRole.ACCESS_POINT ->
                    "توقف السكتور/الـ AP (${root.name}) في ${site?.name ?: root.siteId}"
                else ->
                    "انقطاع الاتصال بالجهاز (${root.name}) عبر ${root.ipAddress}"
            }

            val prev = existingByRoot[root.id]
            generatedOutages.add(
                NocOutage(
                    id = prev?.id ?: "out_${root.id}",
                    companyId = root.companyId,
                    siteId = root.siteId,
                    siteName = site?.name ?: root.siteId,
                    sectorId = root.sectorId,
                    rootNodeId = root.id,
                    rootNodeName = root.name,
                    title = "انقطاع جذري: ${root.name}",
                    severity = if (affectedSubs >= 2 || downstreamCount >= 1 || root.role == NocNodeRole.CORE_ROUTER || root.role == NocNodeRole.TOWER_ROUTER || root.role == NocNodeRole.OLT)
                        OutageSeverity.CRITICAL else OutageSeverity.WARNING,
                    status = if (prev != null && prev.status != OutageStatus.RESOLVED) prev.status else OutageStatus.OPEN,
                    probableCause = probableCause,
                    confidencePct = confPct,
                    affectedNodeIds = subtreeIds.toList(),
                    affectedSectorIds = affectedSectors.toList(),
                    affectedSubscribersCount = affectedSubs,
                    startedAtMillis = prev?.startedAtMillis ?: nowMillis,
                    acknowledgedBy = prev?.acknowledgedBy,
                    linkedTaskId = prev?.linkedTaskId,
                    isSynthetic = true,
                    targetType = targetType,
                    targetId = matchedOlts.firstOrNull()?.id ?: root.id,
                    confidenceLevel = confLevel,
                    measurementSufficiencyNote = sufficiencyNote,
                    notificationIds = prev?.notificationIds.orEmpty()
                )
            )
        }

        // Direct Site Power Outage when no standalone router rootFailure captured that tower
        sites.filter { !it.gridPowerOn && it.upsBatteryPct <= 0 && it.id !in coveredSiteIds }.forEach { site ->
            val siteNodes = evaluatedNodes.filter { it.siteId == site.id }
            val siteSectorIds = sectors.filter { it.siteId == site.id }.map { it.id }.toSet()
            val affectedSubs = countAffectedSubscribers(
                subtreeNodeIds = siteNodes.map { it.id }.toSet(),
                affectedSectorIds = siteSectorIds,
                siteId = site.id
            )
            val prev = existingByRoot[site.id]
            val (confPct, confLevel, note) = evaluateConfidence(site.freshness, siteNodes.size, 2, 95)
            generatedOutages.add(
                NocOutage(
                    id = prev?.id ?: "out_tower_${site.id}",
                    companyId = site.companyId,
                    siteId = site.id,
                    siteName = site.name,
                    rootNodeId = site.id,
                    rootNodeName = site.name,
                    title = "انقطاع طاقة البرج: ${site.name}",
                    severity = OutageSeverity.CRITICAL,
                    status = if (prev != null && prev.status != OutageStatus.RESOLVED) prev.status else OutageStatus.OPEN,
                    probableCause = "انقطاع الكهرباء الوطنية ونفاد بطارية UPS (0%) في البرج ${site.name}",
                    confidencePct = confPct,
                    affectedNodeIds = siteNodes.map { it.id },
                    affectedSectorIds = siteSectorIds.toList(),
                    affectedSubscribersCount = affectedSubs,
                    startedAtMillis = prev?.startedAtMillis ?: nowMillis,
                    acknowledgedBy = prev?.acknowledgedBy,
                    linkedTaskId = prev?.linkedTaskId,
                    isSynthetic = false,
                    targetType = OutageTargetType.TOWER,
                    targetId = site.id,
                    confidenceLevel = confLevel,
                    measurementSufficiencyNote = note,
                    notificationIds = prev?.notificationIds.orEmpty()
                )
            )
        }

        // OLT Outages (standalone OLTs not linked to an OFFLINE NocNode)
        olts.filter { it.id !in failedOltIds && it.status == NocNodeState.OFFLINE }.forEach { olt ->
            failedOltIds.add(olt.id)
            val oltPons = ponPorts.filter { it.oltId == olt.id }.map { it.id }.toSet()
            failedPonIds.addAll(oltPons)
            val oltBoxes = distributionBoxes.filter { it.ponPortId in oltPons }.map { it.id }.toSet()
            val oltOnus = onus.filter { it.oltId == olt.id }
            val site = olt.siteId?.let { siteById[it] }
            val affectedSubs = countAffectedSubscribers(
                siteId = olt.siteId.orEmpty(),
                oltId = olt.id,
                ponPortIds = oltPons,
                boxIds = oltBoxes,
                onuIds = oltOnus.map { it.id }.toSet()
            )
            val (confPct, confLevel, note) = evaluateConfidence(olt.freshness, oltPons.size + oltOnus.size, 2, 93)
            val prev = existingByRoot[olt.id]
            generatedOutages.add(
                NocOutage(
                    id = prev?.id ?: "out_olt_${olt.id}",
                    companyId = olt.companyId,
                    siteId = olt.siteId.orEmpty(),
                    siteName = site?.name ?: olt.name,
                    rootNodeId = olt.id,
                    rootNodeName = olt.name,
                    title = "انقطاع OLT: ${olt.name}",
                    severity = OutageSeverity.CRITICAL,
                    status = if (prev != null && prev.status != OutageStatus.RESOLVED) prev.status else OutageStatus.OPEN,
                    probableCause = "توقف جهاز الألياف ${olt.name} (${olt.vendor.labelAr}) — ${oltPons.size} منافذ PON متأثرة",
                    confidencePct = confPct,
                    affectedSubscribersCount = affectedSubs,
                    startedAtMillis = prev?.startedAtMillis ?: nowMillis,
                    acknowledgedBy = prev?.acknowledgedBy,
                    linkedTaskId = prev?.linkedTaskId,
                    isSynthetic = false,
                    targetType = OutageTargetType.OLT,
                    targetId = olt.id,
                    confidenceLevel = confLevel,
                    measurementSufficiencyNote = note,
                    notificationIds = prev?.notificationIds.orEmpty()
                )
            )
        }

        // PON Port Outages (only when parent OLT is not already in failedOltIds)
        ponPorts.filter { it.oltId !in failedOltIds }.forEach { pon ->
            val portOnus = onus.filter { it.ponPortId == pon.id }
            val downOnus = portOnus.filter { it.status == OnuOperStatus.LOS || it.status == OnuOperStatus.OFFLINE || it.status == OnuOperStatus.DYING_GASP }
            val portBoxes = distributionBoxes.filter { it.ponPortId == pon.id }
            val allOnusLost = portOnus.size >= 2 && downOnus.size == portOnus.size
            val portDown = (pon.adminUp && !pon.operUp) || allOnusLost

            if (portDown) {
                failedPonIds.add(pon.id)
                val olt = olts.firstOrNull { it.id == pon.oltId }
                val site = olt?.siteId?.let { siteById[it] }
                val boxIds = portBoxes.map { it.id }.toSet()
                val affectedSubs = countAffectedSubscribers(
                    ponPortIds = setOf(pon.id),
                    boxIds = boxIds,
                    onuIds = portOnus.map { it.id }.toSet()
                )
                val onlyFewMeasurements = (if (allOnusLost && !pon.operUp) 2 else if (allOnusLost) portOnus.size else 0)
                val (confPct, confLevel, note) = evaluateConfidence(
                    freshness = pon.freshness,
                    corroboratingCount = if (portOnus.size >= 2) onlyFewMeasurements else 0,
                    consecutiveFailures = if (!pon.operUp && allOnusLost) 2 else 1,
                    baseHighPct = 91
                )
                val allDyingGasp = portOnus.isNotEmpty() && portOnus.all { it.status == OnuOperStatus.DYING_GASP }
                val causeText = when {
                    allDyingGasp -> "انقطاع كهرباء منطقة المغذي PON ${pon.slotPortLabel} (جميع وحدات ONT أرسلت Dying Gasp)"
                    !pon.operUp -> "توقف منفذ PON ${pon.slotPortLabel} على ${olt?.name ?: "OLT"} (قطع في الكيبل الرئيسي أو SFP معطل)"
                    else -> "انقطاع جماعي محتمل على منفذ PON ${pon.slotPortLabel} (${downOnus.size}/${portOnus.size} ONT فاقدة للإشارة)"
                }
                val prev = existingByRoot[pon.id]
                generatedOutages.add(
                    NocOutage(
                        id = prev?.id ?: "out_pon_${pon.id}",
                        companyId = pon.companyId,
                        siteId = olt?.siteId.orEmpty(),
                        siteName = site?.name ?: (olt?.name ?: pon.slotPortLabel),
                        rootNodeId = pon.id,
                        rootNodeName = "${olt?.name ?: "OLT"} ${pon.slotPortLabel}",
                        title = "انقطاع منفذ ألياف PON ${pon.slotPortLabel}",
                        severity = if (affectedSubs >= 2 || portBoxes.size >= 2) OutageSeverity.CRITICAL else OutageSeverity.WARNING,
                        status = if (prev != null && prev.status != OutageStatus.RESOLVED) prev.status else OutageStatus.OPEN,
                        probableCause = causeText,
                        confidencePct = confPct,
                        affectedSectorIds = emptyList(),
                        affectedSubscribersCount = affectedSubs,
                        startedAtMillis = prev?.startedAtMillis ?: nowMillis,
                        acknowledgedBy = prev?.acknowledgedBy,
                        linkedTaskId = prev?.linkedTaskId,
                        isSynthetic = false,
                        targetType = OutageTargetType.PON_PORT,
                        targetId = pon.id,
                        confidenceLevel = confLevel,
                        measurementSufficiencyNote = note,
                        notificationIds = prev?.notificationIds.orEmpty()
                    )
                )
            }
        }

        // Distribution Box Outages (only when parent PON port is not already failed)
        distributionBoxes.filter { it.ponPortId !in failedPonIds }.forEach { box ->
            val boxOnus = onus.filter { it.boxId == box.id }
            val downBoxOnus = boxOnus.filter { it.status == OnuOperStatus.LOS || it.status == OnuOperStatus.OFFLINE }
            val isBoxOutage = box.operStatus == DistributionBoxStatus.FAULT ||
                box.operStatus == DistributionBoxStatus.OFFLINE ||
                (boxOnus.size >= 2 && downBoxOnus.size == boxOnus.size)

            if (isBoxOutage) {
                val pon = ponPorts.firstOrNull { it.id == box.ponPortId }
                val splitter = box.splitterId?.let { sid -> splitters.firstOrNull { it.id == sid } }
                val affectedSubs = countAffectedSubscribers(
                    boxIds = setOf(box.id),
                    onuIds = boxOnus.map { it.id }.toSet()
                )
                val corroborations = if (boxOnus.size >= 2 && downBoxOnus.size == boxOnus.size) boxOnus.size else 0
                val (confPct, confLevel, note) = evaluateConfidence(
                    freshness = box.freshness,
                    corroboratingCount = corroborations,
                    consecutiveFailures = if (corroborations >= 2) 2 else 1,
                    baseHighPct = 88
                )
                val site = box.siteId?.let { siteById[it] }
                val prev = existingByRoot[box.id]
                generatedOutages.add(
                    NocOutage(
                        id = prev?.id ?: "out_box_${box.id}",
                        companyId = box.companyId,
                        siteId = box.siteId.orEmpty(),
                        siteName = site?.name ?: box.area.ifBlank { box.name },
                        rootNodeId = box.id,
                        rootNodeName = box.name,
                        title = "عطل صندوق توزيع: ${box.name}",
                        severity = if (affectedSubs >= 2) OutageSeverity.CRITICAL else OutageSeverity.WARNING,
                        status = if (prev != null && prev.status != OutageStatus.RESOLVED) prev.status else OutageStatus.OPEN,
                        probableCause = "قطع أو ضعف شديد في فرع صندوق التوزيع ${box.name} (${box.code.ifBlank { "Box" }} · ${splitter?.splitRatio ?: pon?.slotPortLabel.orEmpty()})",
                        confidencePct = confPct,
                        affectedSubscribersCount = affectedSubs,
                        startedAtMillis = prev?.startedAtMillis ?: nowMillis,
                        acknowledgedBy = prev?.acknowledgedBy,
                        linkedTaskId = prev?.linkedTaskId,
                        isSynthetic = false,
                        targetType = OutageTargetType.DISTRIBUTION_BOX,
                        targetId = box.id,
                        confidenceLevel = confLevel,
                        measurementSufficiencyNote = note,
                        notificationIds = prev?.notificationIds.orEmpty()
                    )
                )
            }
        }

        disconnectedTunnels.forEach { tun ->
            val prev = existingByRoot[tun.id]
            val blindNodes = evaluatedNodes.filter { it.siteId == tun.siteId }
            generatedOutages.add(
                NocOutage(
                    id = prev?.id ?: "out_tun_${tun.id}",
                    companyId = tun.companyId,
                    siteId = tun.siteId,
                    siteName = tun.siteName,
                    rootNodeId = tun.id,
                    rootNodeName = tun.endpointLabel,
                    title = "انقطاع نفق/وكيل الموقع: ${tun.siteName}",
                    severity = OutageSeverity.WARNING,
                    status = if (prev != null && prev.status != OutageStatus.RESOLVED) prev.status else OutageStatus.OPEN,
                    probableCause = "انقطع نفق ${tun.tunnelType.labelEn} — تم تحويل ${blindNodes.size} أجهزة إلى حالة UNKNOWN لمنع الإنذارات الكاذبة",
                    confidencePct = 95,
                    affectedNodeIds = blindNodes.map { it.id },
                    affectedSubscribersCount = 0,
                    startedAtMillis = prev?.startedAtMillis ?: nowMillis,
                    acknowledgedBy = prev?.acknowledgedBy,
                    linkedTaskId = prev?.linkedTaskId,
                    isSynthetic = true,
                    targetType = OutageTargetType.TUNNEL,
                    targetId = tun.id,
                    confidenceLevel = OutageConfidenceLevel.HIGH,
                    measurementSufficiencyNote = "نفق المراقبة مقطوع — حالة الأجهزة التابعة غير معروفة حتى عودة الاتصال",
                    notificationIds = prev?.notificationIds.orEmpty()
                )
            )
        }

        degradedNodes.forEach { deg ->
            val inTransientGrace = deg.consecutiveFailures == 1 && deg.rawReachable
            if (!inTransientGrace && generatedOutages.none { deg.id in it.affectedNodeIds }) {
                val site = siteById[deg.siteId]
                val prev = existingByRoot[deg.id]
                val reason = buildList {
                    if (deg.signalDbm <= -78) add("إشارة ضعيفة ${deg.signalDbm} dBm")
                    if (deg.ccqPercent in 1..72) add("جودة ربط منخفضة CCQ ${deg.ccqPercent}%")
                    if (deg.opticalRxDbm <= -26.5) add("انخفاض إشارة ضوئية ${deg.opticalRxDbm} dBm")
                    if (deg.packetLossPct >= 8.0) add("فقدان حزم ${deg.packetLossPct}%")
                    if (deg.latencyMs >= 120L) add("ارتفاع زمن الاستجابة ${deg.latencyMs}ms")
                    if (deg.temperatureC >= 68.0) add("حرارة مرتفعة ${deg.temperatureC}°C")
                }.joinToString(" · ")
                val (confPct, confLevel, note) = evaluateConfidence(deg.freshness, 1, deg.consecutiveFailures.coerceAtLeast(2), 85)
                generatedOutages.add(
                    NocOutage(
                        id = prev?.id ?: "deg_${deg.id}",
                        companyId = deg.companyId,
                        siteId = deg.siteId,
                        siteName = site?.name ?: deg.siteId,
                        sectorId = deg.sectorId,
                        rootNodeId = deg.id,
                        rootNodeName = deg.name,
                        title = "تدهور أداء: ${deg.name}",
                        severity = OutageSeverity.WARNING,
                        status = if (prev != null && prev.status != OutageStatus.RESOLVED) prev.status else OutageStatus.OPEN,
                        probableCause = reason.ifBlank { "تراجع جودة الرابط" },
                        confidencePct = confPct,
                        affectedNodeIds = listOf(deg.id),
                        affectedSectorIds = listOfNotNull(deg.sectorId),
                        affectedSubscribersCount = countAffectedSubscribers(
                            subtreeNodeIds = setOf(deg.id),
                            affectedSectorIds = setOfNotNull(deg.sectorId),
                            siteId = deg.siteId
                        ),
                        startedAtMillis = prev?.startedAtMillis ?: nowMillis,
                        acknowledgedBy = prev?.acknowledgedBy,
                        linkedTaskId = prev?.linkedTaskId,
                        isSynthetic = true,
                        targetType = if (deg.role == NocNodeRole.ACCESS_POINT) OutageTargetType.SECTOR else OutageTargetType.NODE,
                        targetId = deg.id,
                        confidenceLevel = confLevel,
                        measurementSufficiencyNote = note,
                        notificationIds = prev?.notificationIds.orEmpty()
                    )
                )
            }
        }

        val activeIds = generatedOutages.map { it.id }.toSet()
        val resolvedHistory = existingOutages.filter { it.status == OutageStatus.RESOLVED && it.id !in activeIds }

        val symptomCount = evaluatedNodes.count { it.state == NocNodeState.UNREACHABLE_PARENT }
        val unknownCount = evaluatedNodes.count { it.state == NocNodeState.AGENT_DISCONNECTED || it.state == NocNodeState.UNKNOWN }
        val totalAffectedSubs = generatedOutages
            .filter { it.status != OutageStatus.RESOLVED }
            .sumOf { it.affectedSubscribersCount }

        return RcaEvaluationResult(
            evaluatedNodes = evaluatedNodes,
            detectedOutages = (generatedOutages + resolvedHistory).sortedByDescending { it.startedAtMillis },
            rootFailureCount = rootFailures.size + generatedOutages.count {
                it.status != OutageStatus.RESOLVED &&
                    (it.targetType == OutageTargetType.PON_PORT || it.targetType == OutageTargetType.DISTRIBUTION_BOX || it.targetType == OutageTargetType.TOWER || it.targetType == OutageTargetType.OLT) &&
                    it.id.startsWith("out_") &&
                    rootFailures.none { rf -> rf.id == it.rootNodeId }
            },
            downstreamSymptomCount = symptomCount,
            unknownOrAgentDisconnectedCount = unknownCount,
            totalAffectedSubscribers = totalAffectedSubs
        )
    }
}
