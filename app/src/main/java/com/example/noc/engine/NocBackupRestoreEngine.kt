package com.example.noc.engine

import com.example.data.model.DeviceVendor
import com.example.noc.adapters.FiberOltDriverRegistry
import com.example.noc.model.AlertLifecycleState
import com.example.noc.model.AlertRecord
import com.example.noc.model.AlertSeverity
import com.example.noc.model.AlertTargetType
import com.example.noc.model.AlertTimelineEvent
import com.example.noc.model.BoxPortStatus
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceInspectionRecord
import com.example.noc.model.DirectionalLinkType
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxPort
import com.example.noc.model.DistributionBoxStatus
import com.example.noc.model.FiberSplitter
import com.example.noc.model.IncidentLinkRecord
import com.example.noc.model.InspectionResult
import com.example.noc.model.MaintenanceWindow
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.MonitoringCadenceSource
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.NocBackupValidationReport
import com.example.noc.model.NocDeviceRole
import com.example.noc.model.NocDirectionalLink
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocPop
import com.example.noc.model.NocRegion
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.PonPort
import com.example.noc.model.PonTechnology
import com.example.noc.model.PreventiveMaintenanceSchedule
import com.example.noc.model.SectorTechnology
import com.example.noc.model.TelemetrySource
import com.example.noc.model.TowerDevicePlacement
import com.example.noc.model.TowerLevel
import com.example.noc.model.TowerLinkMedium
import com.example.noc.model.TunnelStatus
import com.example.noc.model.WirelessLinkRole
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class ParsedNocBackupPayload(
    val companyId: String,
    val schemaVersion: Int,
    val regions: List<NocRegion>,
    val pops: List<NocPop>,
    val sites: List<NocSite>,
    val directionalLinks: List<NocDirectionalLink>,
    val sectors: List<NocSector>,
    val nodes: List<NocNode>,
    val subscriberBindings: List<NocSubscriberBinding>,
    val olts: List<OltDevice>,
    val ponPorts: List<PonPort>,
    val splitters: List<FiberSplitter>,
    val distributionBoxes: List<DistributionBox>,
    val boxPorts: List<DistributionBoxPort>,
    val onus: List<OnuDevice>,
    val towerLevels: List<TowerLevel>,
    val towerPlacements: List<TowerDevicePlacement>,
    val incidentLinks: List<IncidentLinkRecord>,
    val monitoringProfiles: List<MonitoringProfile>,
    val alertRecords: List<AlertRecord>,
    val alertTimeline: List<AlertTimelineEvent>,
    val maintenanceWindows: List<MaintenanceWindow>,
    val preventiveSchedules: List<PreventiveMaintenanceSchedule>,
    val deviceInspections: List<DeviceInspectionRecord>
)

/**
 * Company-scoped NOC & Operations JSON Backup, Integrity Validation, and Safe Restore engine.
 * - Strictly EXCLUDES device credentials, encrypted secrets, passwords, and AndroidKeyStore material.
 * - Computes SHA-256 over the serialized data object and rejects tampered/malformed payloads on restore.
 */
object NocBackupRestoreEngine {

    const val CURRENT_SCHEMA_VERSION = 3

    private val FORBIDDEN_SECRET_KEYS = setOf(
        "credentialprofiles", "encryptedsecret", "secret", "password", "authpassword",
        "privpassword", "keystore", "privatekey", "private_key", "apitoken", "token",
        "bearer", "passphrase", "androidkeystore", "credentials", "secretkey"
    )

    fun exportCompanyBackupJson(
        companyId: String,
        snapshot: NocSnapshot,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val data = JSONObject()
        data.put("regions", JSONArray(snapshot.regions.filter { it.companyId == companyId }.map { r ->
            JSONObject().put("id", r.id).put("name", r.name).put("code", r.code).put("notes", r.notes)
        }))
        data.put("pops", JSONArray(snapshot.pops.filter { it.companyId == companyId }.map { p ->
            JSONObject().put("id", p.id).put("regionId", p.regionId ?: "").put("name", p.name)
                .put("code", p.code).put("address", p.address).put("latitude", p.latitude).put("longitude", p.longitude)
        }))
        data.put("sites", JSONArray(snapshot.sites.filter { it.companyId == companyId }.map { s ->
            JSONObject().put("id", s.id).put("regionId", s.regionId ?: "").put("popId", s.popId ?: "")
                .put("name", s.name).put("code", s.code).put("area", s.area)
                .put("latitude", s.latitude).put("longitude", s.longitude)
                .put("upsSupported", s.upsSupported)
        }))
        data.put("directionalLinks", JSONArray(snapshot.directionalLinks.filter { it.companyId == companyId }.map { l ->
            JSONObject().put("id", l.id).put("fromSiteId", l.fromSiteId).put("toSiteId", l.toSiteId)
                .put("fromNodeId", l.fromNodeId ?: "").put("toNodeId", l.toNodeId ?: "")
                .put("label", l.label).put("linkType", l.linkType.name)
                .put("azimuthDeg", l.azimuthDeg).put("distanceMeters", l.distanceMeters).put("capacityMbps", l.capacityMbps)
        }))
        data.put("sectors", JSONArray(snapshot.sectors.filter { it.companyId == companyId }.map { sec ->
            JSONObject().put("id", sec.id).put("siteId", sec.siteId).put("name", sec.name)
                .put("technology", sec.technology.name).put("azimuthDeg", sec.azimuthDeg)
                .put("frequencyMhz", sec.frequencyMhz).put("channelWidthMhz", sec.channelWidthMhz)
                .put("uplinkNodeId", sec.uplinkNodeId ?: "").put("capacitySubscribers", sec.capacitySubscribers)
        }))
        data.put("nodes", JSONArray(snapshot.nodes.filter { it.companyId == companyId }.map { n ->
            JSONObject().put("id", n.id).put("siteId", n.siteId).put("sectorId", n.sectorId ?: "")
                .put("parentNodeId", n.parentNodeId ?: "").put("linkedNetworkDeviceId", n.linkedNetworkDeviceId ?: "")
                .put("name", n.name).put("role", n.role.name).put("vendor", n.vendor)
                .put("firmwareVersion", n.firmwareVersion).put("ipAddress", n.ipAddress).put("macAddress", n.macAddress)
                .put("managementProtocol", n.managementProtocol.name).put("readOnlyEnforced", true)
        }))
        data.put("subscriberBindings", JSONArray(snapshot.subscriberBindings.filter { it.companyId == companyId }.map { b ->
            JSONObject().put("id", b.id).put("subscriberId", b.subscriberId)
                .put("siteId", b.siteId ?: "").put("sectorId", b.sectorId ?: "")
                .put("nodeId", b.nodeId ?: "").put("ontSerialOrMac", b.ontSerialOrMac)
                .put("ponPortId", b.ponPortId ?: "").put("distributionBoxId", b.distributionBoxId ?: "")
                .put("boxPortNumber", b.boxPortNumber ?: -1).put("onuId", b.onuId ?: "")
                .put("pppoeUsername", b.pppoeUsername ?: "")
        }))
        data.put("olts", JSONArray(snapshot.olts.filter { it.companyId == companyId }.map { o ->
            // Explicitly omit credentialProfileId secret payloads; preserve host/port/vendor only
            JSONObject().put("id", o.id).put("siteId", o.siteId ?: "").put("nodeId", o.nodeId ?: "")
                .put("name", o.name).put("vendor", o.vendor.name).put("model", o.model)
                .put("firmwareVersion", o.firmwareVersion).put("host", o.host).put("port", o.port)
                .put("protocol", o.protocol.name).put("ponSlotCount", o.ponSlotCount).put("portsPerSlot", o.portsPerSlot)
        }))
        data.put("ponPorts", JSONArray(snapshot.ponPorts.filter { it.companyId == companyId }.map { p ->
            JSONObject().put("id", p.id).put("oltId", p.oltId).put("slotPortLabel", p.slotPortLabel)
                .put("frame", p.frame).put("slot", p.slot).put("port", p.port)
                .put("technology", p.technology.name).put("maxOnus", p.maxOnus)
        }))
        data.put("splitters", JSONArray(snapshot.splitters.filter { it.companyId == companyId }.map { sp ->
            JSONObject().put("id", sp.id).put("siteId", sp.siteId ?: "").put("oltId", sp.oltId)
                .put("ponPortId", sp.ponPortId).put("parentSplitterId", sp.parentSplitterId ?: "")
                .put("name", sp.name).put("splitRatio", sp.splitRatio).put("level", sp.level)
                .put("insertionLossDb", sp.insertionLossDb)
        }))
        data.put("distributionBoxes", JSONArray(snapshot.distributionBoxes.filter { it.companyId == companyId }.map { bx ->
            JSONObject().put("id", bx.id).put("siteId", bx.siteId ?: "").put("ponPortId", bx.ponPortId)
                .put("splitterId", bx.splitterId ?: "").put("name", bx.name).put("code", bx.code)
                .put("area", bx.area).put("capacityPorts", bx.capacityPorts)
        }))
        data.put("boxPorts", JSONArray(snapshot.boxPorts.filter { it.companyId == companyId }.map { bp ->
            JSONObject().put("id", bp.id).put("boxId", bp.boxId).put("portNumber", bp.portNumber)
                .put("status", bp.status.name).put("onuId", bp.onuId ?: "").put("subscriberId", bp.subscriberId ?: "")
        }))
        data.put("onus", JSONArray(snapshot.onus.filter { it.companyId == companyId }.map { u ->
            JSONObject().put("id", u.id).put("oltId", u.oltId).put("ponPortId", u.ponPortId)
                .put("splitterId", u.splitterId ?: "").put("boxId", u.boxId ?: "")
                .put("boxPortNumber", u.boxPortNumber ?: -1).put("subscriberId", u.subscriberId ?: "")
                .put("onuIndex", u.onuIndex).put("serialNumber", u.serialNumber).put("macAddress", u.macAddress ?: "")
                .put("vendor", u.vendor.name).put("model", u.model).put("name", u.name)
        }))
        data.put("towerLevels", JSONArray(snapshot.towerLevels.filter { it.companyId == companyId }.map { tl ->
            JSONObject().put("id", tl.id).put("siteId", tl.siteId).put("levelNumber", tl.levelNumber)
                .put("label", tl.label).put("heightMeters", tl.heightMeters)
        }))
        data.put("towerPlacements", JSONArray(snapshot.towerPlacements.filter { it.companyId == companyId }.map { tp ->
            JSONObject().put("id", tp.id).put("siteId", tp.siteId).put("levelId", tp.levelId)
                .put("nodeId", tp.nodeId ?: "").put("sectorId", tp.sectorId ?: "").put("oltId", tp.oltId ?: "")
                .put("deviceName", tp.deviceName).put("role", tp.role.name).put("azimuthDeg", tp.azimuthDeg)
                .put("elevationDeg", tp.elevationDeg).put("wirelessRole", tp.wirelessRole.name)
                .put("linkMedium", tp.linkMedium.name).put("frequencyMhz", tp.frequencyMhz)
                .put("channelWidthMhz", tp.channelWidthMhz).put("heightMeters", tp.heightMeters)
        }))
        data.put("monitoringProfiles", JSONArray(snapshot.monitoringProfiles.filter { it.companyId == companyId }.map { mp ->
            JSONObject().put("id", mp.id).put("name", mp.name).put("timeoutMs", mp.timeoutMs)
                .put("retryAttempts", mp.retryAttempts).put("retryBackoffMs", mp.retryBackoffMs)
                .put("maxConcurrency", mp.maxConcurrency).put("includeMikrotik", mp.includeMikrotik)
                .put("includeOlts", mp.includeOlts).put("cadenceSource", mp.cadenceSource.name)
                .put("userConfiguredIntervalMinutes", mp.userConfiguredIntervalMinutes ?: -1)
                .put("latencyWarnMs", mp.latencyWarnMs).put("lossWarnPct", mp.lossWarnPct)
                .put("opticalWarnDbm", mp.opticalWarnDbm).put("ponUtilWarnPct", mp.ponUtilWarnPct)
                .put("sectorUtilWarnPct", mp.sectorUtilWarnPct).put("active", mp.active)
        }))
        data.put("maintenanceWindows", JSONArray(snapshot.maintenanceWindows.filter { it.companyId == companyId }.map { mw ->
            JSONObject().put("id", mw.id).put("title", mw.title).put("targetType", mw.targetType?.name ?: "")
                .put("targetId", mw.targetId ?: "").put("startsAtMillis", mw.startsAtMillis)
                .put("endsAtMillis", mw.endsAtMillis).put("suppressAlerts", mw.suppressAlerts)
                .put("reason", mw.reason).put("createdBy", mw.createdBy).put("active", mw.active)
        }))
        data.put("preventiveSchedules", JSONArray(snapshot.preventiveSchedules.filter { it.companyId == companyId }.map { ps ->
            JSONObject().put("id", ps.id).put("targetType", ps.targetType.name).put("targetId", ps.targetId)
                .put("targetName", ps.targetName).put("title", ps.title).put("cadenceDays", ps.cadenceDays)
                .put("lastExecutedMillis", ps.lastExecutedMillis ?: -1L).put("nextDueMillis", ps.nextDueMillis)
                .put("assignedMemberId", ps.assignedMemberId ?: "").put("assignedMemberName", ps.assignedMemberName ?: "")
                .put("healthTriggerNote", ps.healthTriggerNote).put("active", ps.active)
        }))
        data.put("deviceInspections", JSONArray(snapshot.deviceInspections.filter { it.companyId == companyId }.map { di ->
            JSONObject().put("id", di.id).put("targetType", di.targetType.name).put("targetId", di.targetId)
                .put("targetName", di.targetName).put("inspectorName", di.inspectorName)
                .put("inspectedAtMillis", di.inspectedAtMillis).put("overallResult", di.overallResult.name)
                .put("checklistSummary", di.checklistSummary).put("notes", di.notes)
        }))
        data.put("alertRecords", JSONArray(snapshot.alertRecords.filter { it.companyId == companyId }.map { al ->
            JSONObject().put("id", al.id).put("dedupKey", al.dedupKey).put("targetType", al.targetType.name)
                .put("targetId", al.targetId).put("targetName", al.targetName).put("severity", al.severity.name)
                .put("state", al.state.name).put("occurrenceCount", al.occurrenceCount)
                .put("suppressedCount", al.suppressedCount).put("firstTriggeredMillis", al.firstTriggeredMillis)
                .put("lastTriggeredMillis", al.lastTriggeredMillis).put("summary", al.summary)
        }))
        data.put("alertTimeline", JSONArray(snapshot.alertTimeline.filter { it.companyId == companyId }.map { ev ->
            JSONObject().put("id", ev.id).put("alertId", ev.alertId).put("eventType", ev.eventType)
                .put("actor", ev.actor).put("message", ev.message).put("timestampMillis", ev.timestampMillis)
        }))
        data.put("incidentLinks", JSONArray(snapshot.incidentLinks.filter { it.companyId == companyId }.map { il ->
            JSONObject().put("id", il.id).put("outageId", il.outageId).put("taskId", il.taskId)
                .put("assigneeId", il.assigneeId ?: "").put("assigneeName", il.assigneeName ?: "")
                .put("notificationId", il.notificationId ?: "").put("createdAtMillis", il.createdAtMillis)
                .put("status", il.status)
        }))

        val sha256 = sha256Hex(data.toString())
        val envelope = JSONObject()
        envelope.put("format", "myservices_noc_backup")
        envelope.put("schemaVersion", CURRENT_SCHEMA_VERSION)
        envelope.put("companyId", companyId)
        envelope.put("exportedAtMillis", nowMillis)
        envelope.put("credentialsExcluded", true)
        envelope.put("securityNotice", "Credentials, encrypted secrets, and AndroidKeyStore material are excluded by design.")
        envelope.put("sha256", sha256)
        envelope.put("data", data)
        return envelope.toString(2)
    }

    fun validateBackupJson(
        rawJson: String,
        expectedCompanyId: String? = null
    ): Pair<NocBackupValidationReport, ParsedNocBackupPayload?> {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val root = try {
            JSONObject(rawJson)
        } catch (t: Throwable) {
            return NocBackupValidationReport(
                isValid = false,
                schemaVersion = 0,
                companyId = "",
                exportedAtMillis = 0L,
                sha256 = "",
                credentialsExcludedVerified = false,
                errors = listOf("ملف JSON غير صالح: ${t.message}")
            ) to null
        }

        val format = root.optString("format", "")
        if (format != "myservices_noc_backup") {
            errors += "صيغة النسخة الاحتياطية غير معروفة ($format)"
        }
        val schemaVersion = root.optInt("schemaVersion", 0)
        if (schemaVersion !in 1..CURRENT_SCHEMA_VERSION) {
            errors += "إصدار مخطط النسخة غير مدعوم ($schemaVersion)"
        }
        val companyId = root.optString("companyId", "").trim()
        if (companyId.isBlank()) {
            errors += "معرّف الشركة مفقود في ملف النسخة الاحتياطية"
        } else if (!expectedCompanyId.isNullOrBlank() && companyId != expectedCompanyId) {
            errors += "رفض الاستيراد لحماية عزل الشركات: ملف النسخة يعود للشركة ($companyId) وليس للشركة النشطة ($expectedCompanyId)"
        }

        val data = root.optJSONObject("data")
        if (data == null) {
            errors += "قسم البيانات (data) مفقود"
            return NocBackupValidationReport(
                isValid = false, schemaVersion = schemaVersion, companyId = companyId,
                exportedAtMillis = root.optLong("exportedAtMillis", 0L), sha256 = "",
                credentialsExcludedVerified = false, errors = errors, warnings = warnings
            ) to null
        }

        val declaredHash = root.optString("sha256", "")
        val actualHash = sha256Hex(data.toString())
        if (declaredHash.isBlank() || !declaredHash.equals(actualHash, ignoreCase = true)) {
            errors += "فشل التحقق من التكامل (SHA-256 mismatch): الملف معدّل أو تالف"
        }

        val foundSecretKey = scanForForbiddenKeys(root)
        val flagExcluded = root.optBoolean("credentialsExcluded", false)
        val credsVerified = flagExcluded && foundSecretKey == null
        if (!credsVerified) {
            errors += "تم رفض الملف لاحتوائه على حقول أسرار/كلمات مرور غير مسموحة (${foundSecretKey ?: "flag=false"})"
        }

        if (errors.isNotEmpty()) {
            return NocBackupValidationReport(
                isValid = false, schemaVersion = schemaVersion, companyId = companyId,
                exportedAtMillis = root.optLong("exportedAtMillis", 0L), sha256 = actualHash,
                credentialsExcludedVerified = credsVerified, errors = errors, warnings = warnings
            ) to null
        }

        val targetCompId = expectedCompanyId?.takeIf { it.isNotBlank() } ?: companyId
        val payload = parsePayload(targetCompId, schemaVersion, data)
        val counts = mapOf(
            "sites" to payload.sites.size,
            "sectors" to payload.sectors.size,
            "nodes" to payload.nodes.size,
            "olts" to payload.olts.size,
            "ponPorts" to payload.ponPorts.size,
            "onus" to payload.onus.size,
            "incidentLinks" to payload.incidentLinks.size,
            "monitoringProfiles" to payload.monitoringProfiles.size,
            "alertRecords" to payload.alertRecords.size,
            "alertTimeline" to payload.alertTimeline.size,
            "maintenanceWindows" to payload.maintenanceWindows.size,
            "preventiveSchedules" to payload.preventiveSchedules.size,
            "deviceInspections" to payload.deviceInspections.size
        )

        return NocBackupValidationReport(
            isValid = true,
            schemaVersion = schemaVersion,
            companyId = targetCompId,
            exportedAtMillis = root.optLong("exportedAtMillis", 0L),
            sha256 = actualHash,
            credentialsExcludedVerified = true,
            entityCounts = counts,
            warnings = warnings,
            errors = emptyList()
        ) to payload
    }

    private fun parsePayload(
        companyId: String,
        schemaVersion: Int,
        data: JSONObject
    ): ParsedNocBackupPayload {
        fun arr(name: String): JSONArray = data.optJSONArray(name) ?: JSONArray()

        val regions = (0 until arr("regions").length()).map { i ->
            val o = arr("regions").getJSONObject(i)
            NocRegion(o.getString("id"), companyId, o.getString("name"), o.optString("code", ""), o.optString("notes", ""))
        }
        val pops = (0 until arr("pops").length()).map { i ->
            val o = arr("pops").getJSONObject(i)
            NocPop(o.getString("id"), companyId, o.optString("regionId").ifBlank { null }, o.getString("name"), o.optString("code", ""), o.optString("address", ""), o.optDouble("latitude", 33.3152), o.optDouble("longitude", 44.3661))
        }
        val sites = (0 until arr("sites").length()).map { i ->
            val o = arr("sites").getJSONObject(i)
            NocSite(
                id = o.getString("id"), companyId = companyId, name = o.getString("name"),
                code = o.optString("code", ""), area = o.optString("area", ""),
                latitude = o.optDouble("latitude", 33.3152), longitude = o.optDouble("longitude", 44.3661),
                upsSupported = o.optBoolean("upsSupported", false),
                agentStatus = TunnelStatus.UNCONFIGURED, telemetrySource = TelemetrySource.LAN_ICMP_TCP,
                regionId = o.optString("regionId").ifBlank { null }, popId = o.optString("popId").ifBlank { null },
                freshness = DataFreshness.CACHED
            )
        }
        val links = (0 until arr("directionalLinks").length()).map { i ->
            val o = arr("directionalLinks").getJSONObject(i)
            NocDirectionalLink(
                id = o.getString("id"), companyId = companyId,
                fromSiteId = o.getString("fromSiteId"), toSiteId = o.getString("toSiteId"),
                fromNodeId = o.optString("fromNodeId").ifBlank { null }, toNodeId = o.optString("toNodeId").ifBlank { null },
                label = o.optString("label", "Link"),
                linkType = enumValues<DirectionalLinkType>().firstOrNull { it.name == o.optString("linkType") } ?: DirectionalLinkType.WIRELESS_BACKHAUL,
                azimuthDeg = o.optInt("azimuthDeg", 0), distanceMeters = o.optInt("distanceMeters", 0),
                capacityMbps = o.optInt("capacityMbps", 1000), freshness = DataFreshness.CACHED
            )
        }
        val sectors = (0 until arr("sectors").length()).map { i ->
            val o = arr("sectors").getJSONObject(i)
            NocSector(
                id = o.getString("id"), companyId = companyId, siteId = o.getString("siteId"), name = o.getString("name"),
                technology = enumValues<SectorTechnology>().firstOrNull { it.name == o.optString("technology") } ?: SectorTechnology.WIRELESS_SECTOR,
                azimuthDeg = o.optInt("azimuthDeg", 0), frequencyMhz = o.optInt("frequencyMhz", 5500),
                channelWidthMhz = o.optInt("channelWidthMhz", 40), uplinkNodeId = o.optString("uplinkNodeId").ifBlank { null },
                capacitySubscribers = o.optInt("capacitySubscribers", 60),
                telemetrySource = TelemetrySource.LAN_ICMP_TCP, freshness = DataFreshness.CACHED
            )
        }
        val nodes = (0 until arr("nodes").length()).map { i ->
            val o = arr("nodes").getJSONObject(i)
            NocNode(
                id = o.getString("id"), companyId = companyId, siteId = o.getString("siteId"),
                sectorId = o.optString("sectorId").ifBlank { null },
                parentNodeId = o.optString("parentNodeId").ifBlank { null },
                linkedNetworkDeviceId = o.optString("linkedNetworkDeviceId").ifBlank { null },
                name = o.getString("name"),
                role = enumValues<NocNodeRole>().firstOrNull { it.name == o.optString("role") } ?: NocNodeRole.TOWER_ROUTER,
                vendor = o.optString("vendor", "MikroTik"),
                firmwareVersion = o.optString("firmwareVersion", ""),
                ipAddress = o.optString("ipAddress", ""),
                macAddress = o.optString("macAddress", ""),
                managementProtocol = enumValues<ManagementProtocol>().firstOrNull { it.name == o.optString("managementProtocol") } ?: ManagementProtocol.ICMP_TCP,
                readOnlyEnforced = true,
                state = NocNodeState.UNKNOWN,
                telemetrySource = TelemetrySource.LAN_ICMP_TCP,
                freshness = DataFreshness.UNKNOWN
            )
        }
        val bindings = (0 until arr("subscriberBindings").length()).map { i ->
            val o = arr("subscriberBindings").getJSONObject(i)
            NocSubscriberBinding(
                id = o.getString("id"), companyId = companyId, subscriberId = o.getString("subscriberId"),
                siteId = o.optString("siteId").ifBlank { null }, sectorId = o.optString("sectorId").ifBlank { null },
                nodeId = o.optString("nodeId").ifBlank { null }, ontSerialOrMac = o.optString("ontSerialOrMac", ""),
                ponPortId = o.optString("ponPortId").ifBlank { null },
                distributionBoxId = o.optString("distributionBoxId").ifBlank { null },
                boxPortNumber = o.optInt("boxPortNumber", -1).takeIf { it > 0 },
                onuId = o.optString("onuId").ifBlank { null },
                pppoeUsername = o.optString("pppoeUsername").ifBlank { null },
                freshness = DataFreshness.CACHED
            )
        }
        val olts = (0 until arr("olts").length()).map { i ->
            val o = arr("olts").getJSONObject(i)
            val vendor = enumValues<DeviceVendor>().firstOrNull { it.name == o.optString("vendor") } ?: DeviceVendor.HUAWEI
            OltDevice(
                id = o.getString("id"), companyId = companyId,
                siteId = o.optString("siteId").ifBlank { null }, nodeId = o.optString("nodeId").ifBlank { null },
                name = o.getString("name"), vendor = vendor, model = o.optString("model", ""),
                firmwareVersion = o.optString("firmwareVersion", ""), host = o.optString("host", ""),
                port = o.optInt("port", 161),
                protocol = enumValues<ManagementProtocol>().firstOrNull { it.name == o.optString("protocol") } ?: ManagementProtocol.SNMPV2C,
                credentialProfileId = null,
                ponSlotCount = o.optInt("ponSlotCount", 1), portsPerSlot = o.optInt("portsPerSlot", 8),
                capabilities = FiberOltDriverRegistry.capabilityMatrixFor(vendor),
                freshness = DataFreshness.UNKNOWN
            )
        }
        val ponPorts = (0 until arr("ponPorts").length()).map { i ->
            val o = arr("ponPorts").getJSONObject(i)
            PonPort(
                id = o.getString("id"), companyId = companyId, oltId = o.getString("oltId"),
                slotPortLabel = o.getString("slotPortLabel"), frame = o.optInt("frame", 0),
                slot = o.optInt("slot", 0), port = o.optInt("port", 1),
                technology = enumValues<PonTechnology>().firstOrNull { it.name == o.optString("technology") } ?: PonTechnology.GPON,
                maxOnus = o.optInt("maxOnus", 128), freshness = DataFreshness.UNKNOWN
            )
        }
        val splitters = (0 until arr("splitters").length()).map { i ->
            val o = arr("splitters").getJSONObject(i)
            FiberSplitter(
                id = o.getString("id"), companyId = companyId, siteId = o.optString("siteId").ifBlank { null },
                oltId = o.getString("oltId"), ponPortId = o.getString("ponPortId"),
                parentSplitterId = o.optString("parentSplitterId").ifBlank { null },
                name = o.getString("name"), splitRatio = o.optString("splitRatio", "1:8"),
                level = o.optInt("level", 1), insertionLossDb = o.optDouble("insertionLossDb", 10.5),
                freshness = DataFreshness.CACHED
            )
        }
        val boxes = (0 until arr("distributionBoxes").length()).map { i ->
            val o = arr("distributionBoxes").getJSONObject(i)
            DistributionBox(
                id = o.getString("id"), companyId = companyId, siteId = o.optString("siteId").ifBlank { null },
                ponPortId = o.getString("ponPortId"), splitterId = o.optString("splitterId").ifBlank { null },
                name = o.getString("name"), code = o.optString("code", ""), area = o.optString("area", ""),
                capacityPorts = o.optInt("capacityPorts", 8), operStatus = DistributionBoxStatus.OK,
                freshness = DataFreshness.CACHED
            )
        }
        val boxPorts = (0 until arr("boxPorts").length()).map { i ->
            val o = arr("boxPorts").getJSONObject(i)
            DistributionBoxPort(
                id = o.getString("id"), companyId = companyId, boxId = o.getString("boxId"),
                portNumber = o.optInt("portNumber", i + 1),
                status = enumValues<BoxPortStatus>().firstOrNull { it.name == o.optString("status") } ?: BoxPortStatus.FREE,
                onuId = o.optString("onuId").ifBlank { null }, subscriberId = o.optString("subscriberId").ifBlank { null }
            )
        }
        val onus = (0 until arr("onus").length()).map { i ->
            val o = arr("onus").getJSONObject(i)
            OnuDevice(
                id = o.getString("id"), companyId = companyId, oltId = o.getString("oltId"),
                ponPortId = o.getString("ponPortId"), splitterId = o.optString("splitterId").ifBlank { null },
                boxId = o.optString("boxId").ifBlank { null },
                boxPortNumber = o.optInt("boxPortNumber", -1).takeIf { it > 0 },
                subscriberId = o.optString("subscriberId").ifBlank { null },
                onuIndex = o.optInt("onuIndex", 1), serialNumber = o.optString("serialNumber", ""),
                macAddress = o.optString("macAddress").ifBlank { null },
                vendor = enumValues<DeviceVendor>().firstOrNull { it.name == o.optString("vendor") } ?: DeviceVendor.HUAWEI,
                model = o.optString("model", ""), name = o.optString("name", ""),
                status = OnuOperStatus.UNKNOWN, freshness = DataFreshness.UNKNOWN
            )
        }
        val levels = (0 until arr("towerLevels").length()).map { i ->
            val o = arr("towerLevels").getJSONObject(i)
            TowerLevel(o.getString("id"), companyId, o.getString("siteId"), o.optInt("levelNumber", 1), o.getString("label"), o.optDouble("heightMeters", 12.0))
        }
        val placements = (0 until arr("towerPlacements").length()).map { i ->
            val o = arr("towerPlacements").getJSONObject(i)
            TowerDevicePlacement(
                id = o.getString("id"), companyId = companyId, siteId = o.getString("siteId"),
                levelId = o.getString("levelId"), nodeId = o.optString("nodeId").ifBlank { null },
                sectorId = o.optString("sectorId").ifBlank { null }, oltId = o.optString("oltId").ifBlank { null },
                deviceName = o.getString("deviceName"),
                role = enumValues<NocDeviceRole>().firstOrNull { it.name == o.optString("role") } ?: NocDeviceRole.SECTOR_AP,
                azimuthDeg = o.optInt("azimuthDeg", 0), elevationDeg = o.optInt("elevationDeg", 0),
                wirelessRole = enumValues<WirelessLinkRole>().firstOrNull { it.name == o.optString("wirelessRole") } ?: WirelessLinkRole.NONE,
                linkMedium = enumValues<TowerLinkMedium>().firstOrNull { it.name == o.optString("linkMedium") } ?: TowerLinkMedium.WIRELESS_PTMP,
                frequencyMhz = o.optInt("frequencyMhz", 5500), channelWidthMhz = o.optInt("channelWidthMhz", 40),
                heightMeters = o.optDouble("heightMeters", 12.0)
            )
        }
        val profiles = (0 until arr("monitoringProfiles").length()).map { i ->
            val o = arr("monitoringProfiles").getJSONObject(i)
            MonitoringProfile(
                id = o.getString("id"), companyId = companyId, name = o.getString("name"),
                timeoutMs = o.optInt("timeoutMs", 2500), retryAttempts = o.optInt("retryAttempts", 2),
                retryBackoffMs = o.optLong("retryBackoffMs", 150L), maxConcurrency = o.optInt("maxConcurrency", 4),
                includeMikrotik = o.optBoolean("includeMikrotik", true), includeOlts = o.optBoolean("includeOlts", true),
                cadenceSource = enumValues<MonitoringCadenceSource>().firstOrNull { it.name == o.optString("cadenceSource") }
                    ?: MonitoringCadenceSource.MANUAL_ON_DEMAND,
                userConfiguredIntervalMinutes = o.optInt("userConfiguredIntervalMinutes", -1).takeIf { it >= 15 },
                latencyWarnMs = o.optLong("latencyWarnMs", 80L), lossWarnPct = o.optDouble("lossWarnPct", 5.0),
                opticalWarnDbm = o.optDouble("opticalWarnDbm", -25.0), ponUtilWarnPct = o.optInt("ponUtilWarnPct", 80),
                sectorUtilWarnPct = o.optInt("sectorUtilWarnPct", 80), active = o.optBoolean("active", true)
            )
        }
        val windows = (0 until arr("maintenanceWindows").length()).map { i ->
            val o = arr("maintenanceWindows").getJSONObject(i)
            MaintenanceWindow(
                id = o.getString("id"), companyId = companyId, title = o.getString("title"),
                targetType = o.optString("targetType").takeIf { it.isNotBlank() }?.let { t ->
                    enumValues<AlertTargetType>().firstOrNull { it.name == t }
                },
                targetId = o.optString("targetId").ifBlank { null },
                startsAtMillis = o.optLong("startsAtMillis", 0L), endsAtMillis = o.optLong("endsAtMillis", 0L),
                suppressAlerts = o.optBoolean("suppressAlerts", true), reason = o.optString("reason", ""),
                createdBy = o.optString("createdBy", ""), active = o.optBoolean("active", true)
            )
        }
        val schedules = (0 until arr("preventiveSchedules").length()).map { i ->
            val o = arr("preventiveSchedules").getJSONObject(i)
            PreventiveMaintenanceSchedule(
                id = o.getString("id"), companyId = companyId,
                targetType = enumValues<AlertTargetType>().firstOrNull { it.name == o.optString("targetType") } ?: AlertTargetType.NODE,
                targetId = o.getString("targetId"), targetName = o.optString("targetName"),
                title = o.getString("title"), cadenceDays = o.optInt("cadenceDays", 30),
                lastExecutedMillis = o.optLong("lastExecutedMillis", -1L).takeIf { it > 0L },
                nextDueMillis = o.optLong("nextDueMillis", System.currentTimeMillis()),
                assignedMemberId = o.optString("assignedMemberId").ifBlank { null },
                assignedMemberName = o.optString("assignedMemberName").ifBlank { null },
                healthTriggerNote = o.optString("healthTriggerNote", ""),
                active = o.optBoolean("active", true)
            )
        }
        val inspections = (0 until arr("deviceInspections").length()).map { i ->
            val o = arr("deviceInspections").getJSONObject(i)
            DeviceInspectionRecord(
                id = o.getString("id"), companyId = companyId,
                targetType = enumValues<AlertTargetType>().firstOrNull { it.name == o.optString("targetType") } ?: AlertTargetType.NODE,
                targetId = o.getString("targetId"), targetName = o.optString("targetName"),
                inspectorName = o.optString("inspectorName", ""),
                inspectedAtMillis = o.optLong("inspectedAtMillis", System.currentTimeMillis()),
                overallResult = enumValues<InspectionResult>().firstOrNull { it.name == o.optString("overallResult") } ?: InspectionResult.PASS,
                checklistSummary = o.optString("checklistSummary", ""),
                notes = o.optString("notes", ""),
                freshness = DataFreshness.CACHED
            )
        }
        val alerts = (0 until arr("alertRecords").length()).map { i ->
            val o = arr("alertRecords").getJSONObject(i)
            AlertRecord(
                id = o.getString("id"), companyId = companyId, dedupKey = o.getString("dedupKey"),
                targetType = enumValues<AlertTargetType>().firstOrNull { it.name == o.optString("targetType") } ?: AlertTargetType.NODE,
                targetId = o.getString("targetId"), targetName = o.getString("targetName"),
                severity = enumValues<AlertSeverity>().firstOrNull { it.name == o.optString("severity") } ?: AlertSeverity.WARNING,
                state = enumValues<AlertLifecycleState>().firstOrNull { it.name == o.optString("state") } ?: AlertLifecycleState.ACTIVE,
                occurrenceCount = o.optInt("occurrenceCount", 1), suppressedCount = o.optInt("suppressedCount", 0),
                firstTriggeredMillis = o.optLong("firstTriggeredMillis", 0L),
                lastTriggeredMillis = o.optLong("lastTriggeredMillis", 0L),
                summary = o.optString("summary", ""),
                freshness = DataFreshness.CACHED
            )
        }
        val alertTimeline = (0 until arr("alertTimeline").length()).map { i ->
            val o = arr("alertTimeline").getJSONObject(i)
            AlertTimelineEvent(
                id = o.getString("id"), companyId = companyId,
                alertId = o.optString("alertId", ""),
                eventType = o.optString("eventType", "RESTORED"),
                actor = o.optString("actor", ""),
                message = o.optString("message", ""),
                timestampMillis = o.optLong("timestampMillis", 0L)
            )
        }
        val incidentLinks = (0 until arr("incidentLinks").length()).map { i ->
            val o = arr("incidentLinks").getJSONObject(i)
            IncidentLinkRecord(
                id = o.getString("id"), companyId = companyId,
                outageId = o.optString("outageId", ""),
                taskId = o.optString("taskId", ""),
                assigneeId = o.optString("assigneeId").ifBlank { null },
                assigneeName = o.optString("assigneeName").ifBlank { null },
                notificationId = o.optString("notificationId").ifBlank { null },
                createdAtMillis = o.optLong("createdAtMillis", 0L),
                status = o.optString("status", "OPEN")
            )
        }

        return ParsedNocBackupPayload(
            companyId = companyId, schemaVersion = schemaVersion, regions = regions, pops = pops,
            sites = sites, directionalLinks = links, sectors = sectors, nodes = nodes,
            subscriberBindings = bindings, olts = olts, ponPorts = ponPorts, splitters = splitters,
            distributionBoxes = boxes, boxPorts = boxPorts, onus = onus, towerLevels = levels,
            towerPlacements = placements, incidentLinks = incidentLinks, monitoringProfiles = profiles,
            alertRecords = alerts, alertTimeline = alertTimeline, maintenanceWindows = windows,
            preventiveSchedules = schedules, deviceInspections = inspections
        )
    }

    private fun scanForForbiddenKeys(obj: Any?): String? {
        when (obj) {
            is JSONObject -> {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key.lowercase() in FORBIDDEN_SECRET_KEYS) return key
                    val nested = scanForForbiddenKeys(obj.opt(key))
                    if (nested != null) return nested
                }
            }
            is JSONArray -> {
                for (i in 0 until obj.length()) {
                    val nested = scanForForbiddenKeys(obj.opt(i))
                    if (nested != null) return nested
                }
            }
        }
        return null
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
