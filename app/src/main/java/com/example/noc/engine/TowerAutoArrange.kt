package com.example.noc.engine

import com.example.noc.model.NocDeviceRole
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocSector
import com.example.noc.model.TowerDevicePlacement
import com.example.noc.model.TowerLevel
import com.example.noc.model.TowerLinkMedium
import com.example.noc.model.WirelessLinkRole
import java.util.UUID

/**
 * Phase 7B.3: automatic tower arrangement (recovered original behaviour).
 * "Arrange for me": shape from model, role from node type/name, links on the
 * top level, sectors on alternating middle rings, routers/switches in the
 * cabinet (bottom). Deterministic; existing placements are left untouched by
 * the caller (idempotent skip). Pure function over snapshot data.
 */
object TowerAutoArrange {

    fun classify(node: NocNode): Pair<NocDeviceRole, WirelessLinkRole> {
        val name = node.name.lowercase()
        val vendor = node.vendor.lowercase()
        return when (node.role) {
            NocNodeRole.ACCESS_POINT -> NocDeviceRole.SECTOR_AP to WirelessLinkRole.AP
            NocNodeRole.CORE_ROUTER, NocNodeRole.TOWER_ROUTER -> NocDeviceRole.ROUTER to WirelessLinkRole.NONE
            NocNodeRole.SWITCH -> NocDeviceRole.SWITCH to WirelessLinkRole.NONE
            NocNodeRole.OLT -> NocDeviceRole.OLT to WirelessLinkRole.NONE
            NocNodeRole.UPS_POWER -> NocDeviceRole.UPS to WirelessLinkRole.NONE
            NocNodeRole.CPE_ONT -> NocDeviceRole.BACKHAUL_LINK to
                if (node.parentNodeId == null) WirelessLinkRole.MASTER else WirelessLinkRole.SLAVE
            NocNodeRole.SITE_AGENT -> NocDeviceRole.ROUTER to WirelessLinkRole.NONE
            else -> when {
                "sector" in name || "\u0633\u0643\u062a\u0631" in name -> NocDeviceRole.SECTOR_AP to WirelessLinkRole.AP
                "powerbeam" in name || "dish" in name || "link" in name || "backhaul" in name ->
                    NocDeviceRole.BACKHAUL_LINK to WirelessLinkRole.MASTER
                "sxt" in name -> NocDeviceRole.BACKHAUL_LINK to WirelessLinkRole.SLAVE
                "ccr" in name || "rb" in vendor -> NocDeviceRole.ROUTER to WirelessLinkRole.NONE
                "switch" in name || "crs" in name -> NocDeviceRole.SWITCH to WirelessLinkRole.NONE
                else -> NocDeviceRole.BACKHAUL_LINK to WirelessLinkRole.SLAVE
            }
        }
    }

    fun arrange(
        companyId: String,
        siteId: String,
        nodes: List<NocNode>,
        sectors: List<NocSector>,
        levels: List<TowerLevel>,
        alreadyPlacedNodeIds: Set<String> = emptySet()
    ): List<TowerDevicePlacement> {
        if (nodes.isEmpty()) return emptyList()
        val sortedLevels = levels.sortedByDescending { it.heightMeters }
        val top = sortedLevels.firstOrNull()
        val middle = sortedLevels.getOrNull(1) ?: top
        val bottom = sortedLevels.lastOrNull() ?: top
        fun levelFor(role: NocDeviceRole): TowerLevel? = when (role) {
            NocDeviceRole.BACKHAUL_LINK -> top
            NocDeviceRole.SECTOR_AP -> middle
            else -> bottom
        }
        val sectorById = sectors.associateBy { it.id }
        val sectorNodes = nodes.filter { it.siteId == siteId && it.id !in alreadyPlacedNodeIds }
        // Azimuth assignment: sector azimuth or name hint, else even distribution.
        val azimuths = mutableMapOf<String, Int>()
        val explicitAzimuth = mutableSetOf<String>()
        var fallbackIndex = 0
        val ordered = sectorNodes.sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
        for (node in ordered) {
            val sectorAz = node.sectorId?.let { sectorById[it]?.azimuthDeg }
            // Name-hint azimuths only make sense for directional (sector/backhaul) devices;
            // routers/switches get the even fallback and never perturb sector azimuths.
            val directional = classify(node).first == NocDeviceRole.SECTOR_AP || classify(node).first == NocDeviceRole.BACKHAUL_LINK
            val hint = if (directional) TowerAzimuth.hintAzimuthFromText(node.name)?.toInt() else null
            val explicit = sectorAz ?: hint
            if (explicit != null) explicitAzimuth += node.id
            azimuths[node.id] = explicit ?: ((fallbackIndex * 360 / ordered.size.coerceAtLeast(1)) % 360).also { fallbackIndex++ }
        }
        // Spread near-identical EXPLICIT azimuths only (original spreadApart behaviour);
        // fallback-even placements never move a configured sector azimuth.
        val ids = ordered.filter { it.id in explicitAzimuth }.map { it.id }
        for (i in ids.indices) {
            for (j in i + 1 until ids.size) {
                val a = azimuths[ids[i]]!!.toDouble(); val b = azimuths[ids[j]]!!.toDouble()
                if (TowerAzimuth.angleGap(a, b) < 20.0) {
                    val (na, nb) = TowerAzimuth.spreadApart(a, b, 20.0)
                    azimuths[ids[i]] = TowerAzimuth.normDeg(na).toInt()
                    azimuths[ids[j]] = TowerAzimuth.normDeg(nb).toInt()
                }
            }
        }
        return ordered.map { node ->
            val (role, wireless) = classify(node)
            val level = levelFor(role)
            val sector = node.sectorId?.let { sectorById[it] }
            TowerDevicePlacement(
                id = "tpl_${UUID.randomUUID().toString().take(10)}",
                companyId = companyId,
                siteId = siteId,
                levelId = level?.id.orEmpty(),
                nodeId = node.id,
                sectorId = node.sectorId,
                deviceName = node.name,
                role = role,
                azimuthDeg = azimuths[node.id] ?: 0,
                wirelessRole = wireless,
                peerNodeId = node.parentNodeId,
                linkMedium = if (role == NocDeviceRole.BACKHAUL_LINK) TowerLinkMedium.WIRELESS_PTP else TowerLinkMedium.ETHERNET,
                frequencyMhz = sector?.frequencyMhz ?: 5800,
                channelWidthMhz = sector?.channelWidthMhz ?: 40,
                heightMeters = level?.heightMeters ?: 15.0,
                notes = "Auto-arranged (7B.3)"
            )
        }
    }
}
