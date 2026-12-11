package com.example.noc.engine

import com.example.data.model.DeviceCategory
import com.example.data.model.NetworkDevice
import com.example.data.model.Subscriber
import com.example.noc.model.BoxPortStatus
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxPort
import com.example.noc.model.NocNode
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.PonPort
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.SubscriberAssociationStatus
import com.example.noc.model.SubscriberNetworkAssociation

/**
 * Reconciles subscriber records against towers, sectors, CPEs, PPPoE sessions,
 * OLTs, PON ports, distribution boxes, box ports, and ONT identifiers.
 * Explicitly distinguishes VERIFIED, PARTIAL, AMBIGUOUS, STALE, and MISSING associations.
 */
object SubscriberAssociationEngine {

    fun reconcile(
        companyId: String,
        subscribers: List<Subscriber>,
        bindings: List<NocSubscriberBinding>,
        sites: List<NocSite>,
        sectors: List<NocSector>,
        nodes: List<NocNode>,
        networkDevices: List<NetworkDevice>,
        sessions: List<PppoeSession>,
        olts: List<OltDevice>,
        ponPorts: List<PonPort>,
        boxes: List<DistributionBox>,
        boxPorts: List<DistributionBoxPort>,
        onus: List<OnuDevice>,
        opticalReadings: List<OpticalReadingSample> = emptyList(),
        nowMillis: Long = System.currentTimeMillis(),
        staleThresholdMs: Long = 1_800_000L
    ): List<SubscriberNetworkAssociation> {
        val scopedSubs = subscribers.filter { companyId.isBlank() || it.companyId == companyId }
        val bindingBySub = bindings.associateBy { it.subscriberId }
        val siteById = sites.associateBy { it.id }
        val sectorById = sectors.associateBy { it.id }
        val sectorByName = sectors.associateBy { it.name.trim().lowercase() }
        val nodeById = nodes.associateBy { it.id }
        val oltById = olts.associateBy { it.id }
        val ponById = ponPorts.associateBy { it.id }
        val boxById = boxes.associateBy { it.id }
        val onuById = onus.associateBy { it.id }

        // Detect shared MAC/serial, ONT, or Box+Port ownership across multiple subscribers
        val macOwners = mutableMapOf<String, MutableList<String>>()
        val usernameOwners = mutableMapOf<String, MutableList<String>>()
        val onuOwners = mutableMapOf<String, MutableList<String>>()
        val boxPortOwners = mutableMapOf<String, MutableList<String>>()

        scopedSubs.forEach { sub ->
            val b = bindingBySub[sub.id]
            val mac = (b?.ontSerialOrMac?.ifBlank { null } ?: sub.macAddress)?.trim()?.uppercase().orEmpty()
            if (mac.isNotBlank()) macOwners.getOrPut(mac) { mutableListOf() }.add(sub.id)
            val uname = (b?.pppoeUsername?.ifBlank { null } ?: sub.username).trim().lowercase()
            if (uname.isNotBlank()) usernameOwners.getOrPut(uname) { mutableListOf() }.add(sub.id)

            val matchedOnu = b?.onuId?.let { onuById[it] }
                ?: onus.firstOrNull { it.subscriberId == sub.id || (mac.isNotBlank() && (it.serialNumber.equals(mac, true) || it.macAddress.equals(mac, true))) }
            if (matchedOnu != null) onuOwners.getOrPut(matchedOnu.id) { mutableListOf() }.add(sub.id)

            val bId = b?.distributionBoxId ?: matchedOnu?.boxId
            val pNum = b?.boxPortNumber ?: matchedOnu?.boxPortNumber
            if (!bId.isNullOrBlank() && pNum != null) {
                boxPortOwners.getOrPut("$bId#$pNum") { mutableListOf() }.add(sub.id)
            }
        }

        return scopedSubs.map { sub ->
            val b = bindingBySub[sub.id]
            val reasonsAr = mutableListOf<String>()
            val reasonsEn = mutableListOf<String>()
            var hasConflict = false

            // 1. PPPoE session match
            val matchedSessions = sessions.filter {
                it.status != PppoeSessionStatus.CLOSED && (
                    it.idMatches(sub, b)
                    )
            }
            val session = matchedSessions.firstOrNull()
            if (matchedSessions.size > 1) {
                hasConflict = true
                reasonsAr.add("تعدد جلسات PPPoE نشطة لنفس المشترك (${matchedSessions.size})")
                reasonsEn.add("Multiple active PPPoE sessions match this subscriber (${matchedSessions.size})")
            }

            // 2. CPE / NetworkDevice / NocNode match
            val cpeMatches = networkDevices.filter {
                it.id == b?.networkDeviceId ||
                    it.subscriberId == sub.id ||
                    (!sub.macAddress.isNullOrBlank() && it.macAddress.equals(sub.macAddress, ignoreCase = true)) ||
                    (!sub.ipAddress.isNullOrBlank() && it.ipAddress == sub.ipAddress)
            }
            val cpeDev = cpeMatches.firstOrNull()
            val cpeNode = b?.nodeId?.let { nodeById[it] }
                ?: cpeDev?.let { dev -> nodes.firstOrNull { it.linkedNetworkDeviceId == dev.id } }
                ?: session?.nasNodeId?.let { nodeById[it] }

            if (cpeMatches.size > 1) {
                hasConflict = true
                reasonsAr.add("تضارب تطابق أجهزة CPE (${cpeMatches.joinToString { it.name }})")
                reasonsEn.add("Multiple CPE devices match MAC/IP (${cpeMatches.size})")
            }

            // 3. Sector & Site match
            val secByText = sub.sector?.trim()?.lowercase()?.let { sectorByName[it] }
            val resolvedSector = b?.sectorId?.let { sectorById[it] }
                ?: secByText
                ?: session?.sectorId?.let { sectorById[it] }
                ?: cpeNode?.sectorId?.let { sectorById[it] }

            if (secByText != null && b?.sectorId != null && b.sectorId != secByText.id) {
                hasConflict = true
                reasonsAr.add("تعارض السكتر بين بطاقة المشترك (${sub.sector}) والربط المحفوظ (${resolvedSector?.name})")
                reasonsEn.add("Sector mismatch between subscriber profile (${sub.sector}) and stored binding (${resolvedSector?.name})")
            }

            val resolvedSite = b?.siteId?.let { siteById[it] }
                ?: resolvedSector?.siteId?.let { siteById[it] }
                ?: cpeNode?.siteId?.let { siteById[it] }
                ?: session?.siteId?.let { siteById[it] }

            // 4. FTTH ODN match (OLT, PON Port, Splitter, Distribution Box, Box Port, ONU)
            val subMacOrSn = (b?.ontSerialOrMac?.ifBlank { null } ?: sub.macAddress)?.trim()?.uppercase().orEmpty()
            val onuCandidates = onus.filter { onu ->
                onu.id == b?.onuId ||
                    onu.subscriberId == sub.id ||
                    (subMacOrSn.isNotBlank() && (onu.serialNumber.equals(subMacOrSn, true) || onu.macAddress.equals(subMacOrSn, true)))
            }
            val resolvedOnu = onuCandidates.firstOrNull()
            if (onuCandidates.size > 1) {
                hasConflict = true
                reasonsAr.add("تضارب أكثر من ONT بنفس الرقم التسلسلي/MAC (${onuCandidates.size})")
                reasonsEn.add("Multiple ONTs matched serial/MAC (${onuCandidates.size})")
            }

            val boxPortBySub = boxPorts.firstOrNull { it.subscriberId == sub.id || (resolvedOnu != null && it.onuId == resolvedOnu.id) }
            val resolvedBoxId = b?.distributionBoxId ?: resolvedOnu?.boxId ?: boxPortBySub?.boxId
            val resolvedBox = resolvedBoxId?.let { boxById[it] }
            val resolvedPortNum = b?.boxPortNumber ?: resolvedOnu?.boxPortNumber ?: boxPortBySub?.portNumber

            if (resolvedBox != null && resolvedPortNum != null) {
                val matchingPort = boxPorts.firstOrNull { it.boxId == resolvedBox.id && it.portNumber == resolvedPortNum }
                if (matchingPort?.status == BoxPortStatus.FAULTY) {
                    reasonsAr.add("المنفذ #$resolvedPortNum في الصندوق ${resolvedBox.name} معلّم كتالف")
                    reasonsEn.add("Box port #$resolvedPortNum on ${resolvedBox.name} is marked FAULTY")
                }
            }

            val resolvedPon = b?.ponPortId?.let { ponById[it] }
                ?: resolvedOnu?.ponPortId?.let { ponById[it] }
                ?: resolvedBox?.ponPortId?.let { ponById[it] }
                ?: sub.ponPort?.trim()?.takeIf { it.isNotBlank() }?.let { rawPon ->
                    val normalized = rawPon.removePrefix("PON").trim()
                    ponPorts.firstOrNull { it.slotPortLabel == normalized || rawPon.contains(it.slotPortLabel) }
                }

            val resolvedOlt = resolvedPon?.oltId?.let { oltById[it] }
                ?: resolvedOnu?.oltId?.let { oltById[it] }

            // Check shared ownership conflicts across other subscribers
            if (subMacOrSn.isNotBlank() && (macOwners[subMacOrSn]?.size ?: 0) > 1) {
                hasConflict = true
                reasonsAr.add("عنوان MAC / السيريال ($subMacOrSn) مكرر لدى أكثر من مشترك")
                reasonsEn.add("MAC / Serial ($subMacOrSn) shared by multiple subscribers")
            }
            val uname = (b?.pppoeUsername?.ifBlank { null } ?: sub.username).trim().lowercase()
            if (uname.isNotBlank() && (usernameOwners[uname]?.size ?: 0) > 1) {
                hasConflict = true
                reasonsAr.add("اسم مستخدم PPPoE ($uname) مكرر")
                reasonsEn.add("Duplicate PPPoE username ($uname)")
            }
            if (resolvedOnu != null && (onuOwners[resolvedOnu.id]?.size ?: 0) > 1) {
                hasConflict = true
                reasonsAr.add("جهاز ONT (${resolvedOnu.serialNumber}) مرتبط بأكثر من مشترك")
                reasonsEn.add("ONT (${resolvedOnu.serialNumber}) assigned to multiple subscribers")
            }
            if (!resolvedBoxId.isNullOrBlank() && resolvedPortNum != null && (boxPortOwners["$resolvedBoxId#$resolvedPortNum"]?.size ?: 0) > 1) {
                hasConflict = true
                reasonsAr.add("منفذ الصندوق (${resolvedBox?.name ?: resolvedBoxId} #$resolvedPortNum) محجوز لمشتركين")
                reasonsEn.add("Box port (${resolvedBox?.name ?: resolvedBoxId} #$resolvedPortNum) claimed by multiple subscribers")
            }

            if (!sub.ponPort.isNullOrBlank() && resolvedPon != null) {
                val cleanSubPon = sub.ponPort.removePrefix("PON").trim()
                if (!cleanSubPon.contains(resolvedPon.slotPortLabel)) {
                    hasConflict = true
                    reasonsAr.add("تعارض منفذ PON: المسجل (${sub.ponPort}) يختلف عن ONT (${resolvedPon.slotPortLabel})")
                    reasonsEn.add("PON mismatch: subscriber (${sub.ponPort}) vs ONT (${resolvedPon.slotPortLabel})")
                }
            }

            // Missing link checks
            val isFiberLikely = resolvedOnu != null || resolvedPon != null || !sub.ponPort.isNullOrBlank() ||
                cpeDev?.category == DeviceCategory.FIBER_ONU.name ||
                (sub.deviceModel?.contains("HG", true) == true || sub.deviceModel?.contains("F6", true) == true)

            if (resolvedSite == null) {
                reasonsAr.add("البرج / الموقع غير محدد")
                reasonsEn.add("Tower / Site not linked")
            }
            if (resolvedSector == null && resolvedPon == null) {
                reasonsAr.add("لا يوجد ربط بسكتر لاسلكي أو منفذ PON")
                reasonsEn.add("Neither Wireless Sector nor PON port linked")
            }
            if (session == null) {
                reasonsAr.add("لا توجد جلسة PPPoE نشطة/مطابقة")
                reasonsEn.add("No matched PPPoE session")
            }
            if (isFiberLikely && resolvedOnu == null) {
                reasonsAr.add("مشترك فايبر بدون ONT مربوط")
                reasonsEn.add("Fiber subscriber missing ONT binding")
            }
            if (isFiberLikely && resolvedBox == null) {
                reasonsAr.add("صندوق التوزيع (Box) ومنفذ السبلتر غير مربوطين")
                reasonsEn.add("Distribution box & port missing")
            }

            val latestOptical = resolvedOnu?.let { onu ->
                opticalReadings.filter { it.onuId == onu.id }.maxByOrNull { it.timestampMillis }
            }
            val latestMeasuredTs = listOfNotNull(
                session?.lastInterimMillis?.takeIf { it > 0L },
                b?.lastMeasuredAtMillis?.takeIf { it > 0L },
                resolvedOnu?.lastPollMillis?.takeIf { it > 0L },
                cpeNode?.lastPollMillis?.takeIf { it > 0L },
                latestOptical?.timestampMillis?.takeIf { it > 0L }
            ).maxOrNull()

            val hasFreshnessStaleFlag = session?.freshness == DataFreshness.STALE ||
                resolvedOnu?.freshness == DataFreshness.STALE ||
                cpeNode?.freshness == DataFreshness.STALE ||
                b?.freshness == DataFreshness.STALE
            val isAgeStale = latestMeasuredTs != null && (nowMillis - latestMeasuredTs) > staleThresholdMs
            val isStale = !hasConflict && (hasFreshnessStaleFlag || isAgeStale)
            if (isStale) {
                val minsAgo = latestMeasuredTs?.let { ((nowMillis - it).coerceAtLeast(0L) / 60_000L) }
                reasonsAr.add(
                    if (minsAgo != null) "آخر قياس متاح قديم منذ $minsAgo دقيقة" else "القياسات المرتبطة قديمة (Stale)"
                )
                reasonsEn.add(
                    if (minsAgo != null) "Latest telemetry measurement is stale (${minsAgo}m old)" else "Associated telemetry freshness is STALE"
                )
            }

            val status = when {
                hasConflict -> SubscriberAssociationStatus.AMBIGUOUS
                resolvedSite == null && resolvedSector == null && cpeDev == null && session == null && resolvedPon == null && resolvedOnu == null ->
                    SubscriberAssociationStatus.MISSING
                isStale -> SubscriberAssociationStatus.STALE
                resolvedSite != null && (
                    (isFiberLikely && resolvedPon != null && resolvedOnu != null && resolvedBox != null) ||
                        (!isFiberLikely && resolvedSector != null && (cpeDev != null || session != null))
                    ) -> SubscriberAssociationStatus.VERIFIED
                else -> SubscriberAssociationStatus.PARTIAL
            }

            SubscriberNetworkAssociation(
                subscriberId = sub.id,
                companyId = sub.companyId,
                subscriberName = sub.fullName,
                username = sub.username,
                status = status,
                siteId = resolvedSite?.id,
                siteName = resolvedSite?.name,
                sectorId = resolvedSector?.id,
                sectorName = resolvedSector?.name,
                cpeNodeId = cpeNode?.id,
                cpeDeviceName = cpeDev?.name ?: cpeNode?.name,
                pppoeSessionId = session?.sessionId ?: b?.pppoeSessionId,
                pppoeUsername = session?.username ?: b?.pppoeUsername,
                oltId = resolvedOlt?.id,
                oltName = resolvedOlt?.name,
                ponPortId = resolvedPon?.id,
                ponPortLabel = resolvedPon?.slotPortLabel ?: sub.ponPort,
                splitterId = resolvedOnu?.splitterId ?: resolvedBox?.splitterId,
                distributionBoxId = resolvedBox?.id,
                distributionBoxName = resolvedBox?.name,
                boxPortNumber = resolvedPortNum,
                onuId = resolvedOnu?.id,
                onuSerial = resolvedOnu?.serialNumber ?: b?.ontSerialOrMac?.ifBlank { null },
                opticalRxDbm = resolvedOnu?.rxPowerDbm ?: cpeDev?.opticalRxDbm ?: cpeNode?.opticalRxDbm,
                reasonsAr = reasonsAr,
                reasonsEn = reasonsEn
            )
        }
    }

    private fun PppoeSession.idMatches(sub: Subscriber, binding: NocSubscriberBinding?): Boolean {
        if (binding?.pppoeSessionId == sessionId) return true
        if (subscriberId == sub.id) return true
        if (username.equals(sub.username, ignoreCase = true)) return true
        val mac = sub.macAddress?.trim()
        return !mac.isNullOrBlank() && callingStationMac.equals(mac, ignoreCase = true)
    }
}
