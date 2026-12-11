package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.noc.model.DataFreshness
import com.example.noc.model.NocDirectionalLink
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocOutage
import com.example.noc.model.NocSnapshot
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OutageStatus
import com.example.noc.model.SubscriberAssociationStatus
import com.example.noc.model.TopologyRelationshipOrigin
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import androidx.compose.material3.FilterChip
import kotlin.math.roundToInt

@Composable
fun DataFreshnessBadge(freshness: DataFreshness) {
    val (color, label) = when (freshness) {
        DataFreshness.MEASURED -> EmeraldSecondary to tr("مقاس", "Measured")
        DataFreshness.CACHED -> CyanPrimary to tr("مخزّن", "Cached")
        DataFreshness.STALE -> AmberWarning to tr("قديم", "Stale")
        DataFreshness.SIMULATED -> VioletTertiary to tr("محاكاة", "Demo")
        DataFreshness.UNSUPPORTED -> CoralDanger to tr("غير مدعوم", "Unsupported")
        DataFreshness.UNKNOWN -> Color(0xFF78909C) to tr("غير معروف", "Unknown")
    }
    StatusPill(text = label, color = color)
}

private data class PositionedNode(
    val node: NocNode,
    val level: Int,
    val xDp: Float,
    val yDp: Float
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NocInteractiveTopologyGraph(
    nodes: List<NocNode>,
    directionalLinks: List<NocDirectionalLink>,
    onProbeNode: (NocNode) -> Unit,
    onEditNode: (NocNode) -> Unit,
    onToggleOutage: (NocNode) -> Unit,
    snapshot: NocSnapshot? = null,
    companyName: String = "",
    onFetchCpe: (NocNode) -> Unit = {},
    cpeFetchEnabled: Boolean = false
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var selectedNodeId by remember { mutableStateOf<String?>(null) }
    var viewMode by remember { mutableStateOf(0) } // 0 Graph Canvas, 1 Tower Hierarchy, 2 Fiber ODN Hierarchy

    val cardW = 166f * zoom
    val cardH = 74f * zoom
    val gapX = 18f * zoom
    val gapY = 44f * zoom

    val positioned = remember(nodes, zoom) {
        computeHierarchyPositions(nodes, cardW, cardH, gapX, gapY)
    }
    val posById = remember(positioned) { positioned.associateBy { it.node.id } }

    val canvasW: Dp = ((positioned.maxOfOrNull { it.xDp + cardW } ?: 320f) + 24f).dp
    val canvasH: Dp = ((positioned.maxOfOrNull { it.yDp + cardH } ?: 180f) + 24f).dp

    ErpCard(modifier = Modifier.fillMaxWidth().testTag("noc_topology_graph"), accentColor = CyanPrimary) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    tr("الرسم التفاعلي والتسلسل الهرمي للشبكة", "Interactive Topology & Hierarchy Explorer"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    tr("تمييز الروابط المحفوظة عن المستنتجة مع تحليل المشتركين المتأثرين", "Persisted vs. inferred links & affected-subscriber impact analysis"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (viewMode == 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { zoom = (zoom - 0.15f).coerceAtLeast(0.7f) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.ZoomOut, contentDescription = tr("تصغير", "Zoom Out"), modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { zoom = (zoom + 0.15f).coerceAtMost(1.35f) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.ZoomIn, contentDescription = tr("تكبير", "Zoom In"), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(
                selected = viewMode == 0,
                onClick = { viewMode = 0 },
                label = { Text(tr("مخطط العقد", "Dependency Canvas"), maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("topo_mode_canvas")
            )
            FilterChip(
                selected = viewMode == 1,
                onClick = { viewMode = 1 },
                label = { Text(tr("شجرة الأبراج", "Tower Hierarchy"), maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("topo_mode_tower")
            )
            FilterChip(
                selected = viewMode == 2,
                onClick = { viewMode = 2 },
                label = { Text(tr("شجرة الألياف FTTH", "Fiber ODN Tree"), maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("topo_mode_fiber")
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StatusPill(tr("جذر عطل (OFFLINE)", "Root Cause"), CoralDanger)
            StatusPill(tr("عرض تبعي (SYMPTOM)", "Downstream"), AmberWarning)
            StatusPill(tr("متصل (ONLINE)", "Online"), EmeraldSecondary)
            StatusPill(TopologyRelationshipOrigin.PERSISTED.labelEn, CyanPrimary)
            StatusPill(TopologyRelationshipOrigin.INFERRED.labelEn, VioletTertiary)
        }
        Spacer(modifier = Modifier.height(8.dp))

        when (viewMode) {
            1 -> {
                TowerHierarchyExplorer(
                    snapshot = snapshot,
                    fallbackNodes = nodes,
                    companyName = companyName.ifBlank { tr("الشركة النشطة", "Active Company") },
                    onSelectNode = { selectedNodeId = it.id }
                )
            }
            2 -> {
                FiberOdnHierarchyExplorer(snapshot = snapshot)
            }
            else -> {
                if (positioned.isEmpty()) {
                    Text(
                        tr("أضف أجهزة أو عقد شبكة لعرض الرسم الشجري التفاعلي.", "Add NOC nodes to visualize the dependency graph."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                            .padding(6.dp)
                    ) {
                        Box(modifier = Modifier.width(canvasW).height(canvasH)) {
                            Canvas(modifier = Modifier.width(canvasW).height(canvasH)) {
                                val density = this.density
                                fun centerBottom(p: PositionedNode) = Offset(
                                    (p.xDp + cardW / 2f) * density,
                                    (p.yDp + cardH) * density
                                )
                                fun centerTop(p: PositionedNode) = Offset(
                                    (p.xDp + cardW / 2f) * density,
                                    p.yDp * density
                                )

                                // Parent -> Child persisted edges
                                positioned.forEach { child ->
                                    val parent = child.node.parentNodeId?.let { posById[it] } ?: return@forEach
                                    val start = centerBottom(parent)
                                    val end = centerTop(child)
                                    val isBroken = !parent.node.rawReachable || child.node.state == NocNodeState.UNREACHABLE_PARENT
                                    val edgeColor = when {
                                        isBroken -> CoralDanger
                                        child.node.state == NocNodeState.OFFLINE -> CoralDanger
                                        child.node.state == NocNodeState.DEGRADED -> AmberWarning
                                        else -> CyanPrimary.copy(alpha = 0.75f)
                                    }
                                    drawLine(
                                        color = edgeColor,
                                        start = start,
                                        end = end,
                                        strokeWidth = (2.2f * zoom) * density,
                                        pathEffect = if (isBroken) PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) else null
                                    )
                                }

                                // Directional tower/node backhaul links
                                directionalLinks.forEach { link ->
                                    val fromNode = link.fromNodeId?.let { posById[it] }
                                        ?: positioned.firstOrNull { it.node.siteId == link.fromSiteId && it.level == 0 }
                                        ?: positioned.firstOrNull { it.node.siteId == link.fromSiteId }
                                    val toNode = link.toNodeId?.let { posById[it] }
                                        ?: positioned.firstOrNull { it.node.siteId == link.toSiteId && it.level == 1 }
                                        ?: positioned.firstOrNull { it.node.siteId == link.toSiteId }
                                    if (fromNode != null && toNode != null && fromNode.node.id != toNode.node.id) {
                                        val start = Offset((fromNode.xDp + cardW / 2f) * density, (fromNode.yDp + cardH / 2f) * density)
                                        val end = Offset((toNode.xDp + cardW / 2f) * density, (toNode.yDp + cardH / 2f) * density)
                                        drawLine(
                                            color = EmeraldSecondary.copy(alpha = 0.7f),
                                            start = start,
                                            end = end,
                                            strokeWidth = (1.6f * zoom) * density,
                                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 6f), 0f)
                                        )
                                    }
                                }
                            }

                            positioned.forEach { p ->
                                val node = p.node
                                val nodeColor = when (node.state) {
                                    NocNodeState.ONLINE -> EmeraldSecondary
                                    NocNodeState.DEGRADED -> AmberWarning
                                    NocNodeState.OFFLINE -> CoralDanger
                                    NocNodeState.UNREACHABLE_PARENT -> AmberWarning
                                    NocNodeState.AGENT_DISCONNECTED, NocNodeState.UNKNOWN -> VioletTertiary
                                }
                                val selected = selectedNodeId == node.id
                                Surface(
                                    modifier = Modifier
                                        .offset { IntOffset(p.xDp.dp.toPx().roundToInt(), p.yDp.dp.toPx().roundToInt()) }
                                        .width(cardW.dp)
                                        .height(cardH.dp)
                                        .clickable { selectedNodeId = if (selected) null else node.id }
                                        .testTag("graph_node_${node.id}"),
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        width = if (selected || node.state == NocNodeState.OFFLINE) 2.dp else 1.dp,
                                        color = nodeColor
                                    ),
                                    shadowElevation = if (selected) 5.dp else 2.dp
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = node.name,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "${node.latencyMs}ms",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = nodeColor,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        Text(
                                            text = "${shortRoleLabel(node.role)} · ${node.ipAddress}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = node.freshness.labelEn,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (node.freshness == DataFreshness.MEASURED) EmeraldSecondary else AmberWarning,
                                                maxLines = 1
                                            )
                                            Text(
                                                text = node.state.labelEn.substringBefore(" "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = nodeColor,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val activeNode = nodes.firstOrNull { it.id == selectedNodeId }
        if (activeNode != null) {
            val downstreamNodes = remember(nodes, activeNode.id) { collectDownstreamNodes(nodes, activeNode.id) }
            val impactSubs = snapshot?.subscriberAssociations?.count { assoc ->
                assoc.cpeNodeId == activeNode.id ||
                    downstreamNodes.any { it.id == assoc.cpeNodeId } ||
                    (activeNode.sectorId != null && assoc.sectorId == activeNode.sectorId)
            } ?: snapshot?.subscriberBindings?.count {
                it.nodeId == activeNode.id || downstreamNodes.any { dn -> dn.id == it.nodeId }
            } ?: 0

            Spacer(modifier = Modifier.height(10.dp))
            ErpCard(
                modifier = Modifier.fillMaxWidth().testTag("topology_impact_inspector"),
                accentColor = if (!activeNode.rawReachable) CoralDanger else CyanPrimary,
                contentPadding = PaddingValues(10.dp)
            ) {
                Text(
                    "${activeNode.name} (${activeNode.ipAddress})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${activeNode.role.labelAr} · ${activeNode.vendor} ${activeNode.firmwareVersion} · ${activeNode.managementProtocol.labelEn}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    tr(
                        "تحليل الأثر التبعي: ${downstreamNodes.size} أجهزة تابعة | $impactSubs مشترك متأثر محتمل",
                        "Outage Impact: ${downstreamNodes.size} downstream nodes · $impactSubs linked subscribers"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (impactSubs > 0 && !activeNode.rawReachable) CoralDanger else CyanPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactOutlinedButton(
                        text = tr("فحص حي", "Live Probe"),
                        icon = Icons.Filled.NetworkPing,
                        onClick = { onProbeNode(activeNode) }
                    )
                    if (cpeFetchEnabled) {
                        CompactOutlinedButton(
                            text = tr("جلب معلومات CPE", "Fetch CPE Info"),
                            icon = Icons.Filled.Router,
                            onClick = { onFetchCpe(activeNode) },
                            modifier = Modifier.testTag("cpe_fetch_node_btn")
                        )
                    }
                    CompactOutlinedButton(
                        text = tr("تعديل التبعية والبيانات", "Edit Node & Parent"),
                        icon = Icons.Filled.Edit,
                        onClick = { onEditNode(activeNode) }
                    )
                    CompactOutlinedButton(
                        text = if (activeNode.rawReachable) tr("اختبار عطل", "Test Outage") else tr("استعادة", "Restore"),
                        icon = Icons.Filled.ElectricBolt,
                        onClick = { onToggleOutage(activeNode) },
                        contentColor = if (activeNode.rawReachable) CoralDanger else EmeraldSecondary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TowerHierarchyExplorer(
    snapshot: NocSnapshot?,
    fallbackNodes: List<NocNode>,
    companyName: String,
    onSelectNode: (NocNode) -> Unit
) {
    if (snapshot == null) {
        Text(
            tr("بيانات التسلسل الهرمي غير متوفرة.", "Hierarchy snapshot unavailable."),
            style = MaterialTheme.typography.bodySmall
        )
        return
    }
    var selectedRegionId by remember(snapshot.regions) { mutableStateOf<String?>(null) }
    var selectedPopId by remember(snapshot.pops) { mutableStateOf<String?>(null) }
    var selectedSiteId by remember(snapshot.sites) { mutableStateOf<String?>(null) }
    var selectedSectorId by remember(snapshot.sectors) { mutableStateOf<String?>(null) }

    val filteredPops = snapshot.pops.filter { selectedRegionId == null || it.regionId == selectedRegionId }
    val filteredSites = snapshot.sites.filter { s ->
        (selectedRegionId == null || s.regionId == selectedRegionId) &&
            (selectedPopId == null || s.popId == selectedPopId)
    }
    val filteredSectors = snapshot.sectors.filter { sec ->
        selectedSiteId == null || sec.siteId == selectedSiteId
    }
    val filteredNodes = fallbackNodes.filter { n ->
        (selectedSiteId == null || n.siteId == selectedSiteId) &&
            (selectedSectorId == null || n.sectorId == selectedSectorId)
    }
    val linkedAssocs = snapshot.subscriberAssociations.filter { assoc ->
        when {
            selectedSectorId != null -> assoc.sectorId == selectedSectorId
            selectedSiteId != null -> assoc.siteId == selectedSiteId
            else -> true
        }
    }

    Column(modifier = Modifier.fillMaxWidth().testTag("tower_hierarchy_explorer"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Company ($companyName) → Region → POP → Tower → Sector → Device → Subscriber",
            style = MaterialTheme.typography.labelSmall,
            color = CyanPrimary,
            fontWeight = FontWeight.Bold
        )

        if (snapshot.regions.isNotEmpty()) {
            Text(tr("المناطق (${snapshot.regions.size}):", "Regions:"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(selected = selectedRegionId == null, onClick = { selectedRegionId = null; selectedPopId = null; selectedSiteId = null }, label = { Text(tr("الكل", "All")) })
                snapshot.regions.forEach { reg ->
                    FilterChip(
                        selected = selectedRegionId == reg.id,
                        onClick = { selectedRegionId = reg.id; selectedPopId = null; selectedSiteId = null },
                        label = { Text("${reg.name} (${TopologyRelationshipOrigin.PERSISTED.labelEn})") }
                    )
                }
            }
        }

        if (filteredPops.isNotEmpty()) {
            Text(tr("نقاط التواجد POP (${filteredPops.size}):", "POPs:"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                filteredPops.forEach { pop ->
                    val origin = if (pop.regionId != null) TopologyRelationshipOrigin.PERSISTED else TopologyRelationshipOrigin.INFERRED
                    FilterChip(
                        selected = selectedPopId == pop.id,
                        onClick = { selectedPopId = if (selectedPopId == pop.id) null else pop.id; selectedSiteId = null },
                        label = { Text("${pop.name} [${origin.labelEn}]") }
                    )
                }
            }
        }

        Text(tr("الأبراج والمواقع (${filteredSites.size}):", "Towers/Sites:"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            filteredSites.forEach { site ->
                val isPersistedParent = site.regionId != null || site.popId != null
                FilterChip(
                    selected = selectedSiteId == site.id,
                    onClick = { selectedSiteId = if (selectedSiteId == site.id) null else site.id; selectedSectorId = null },
                    label = { Text("${site.name} (${if (isPersistedParent) "Persisted" else "Inferred"})") }
                )
            }
        }

        if (filteredSectors.isNotEmpty()) {
            Text(tr("السكتورات (${filteredSectors.size}):", "Sectors:"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                filteredSectors.forEach { sec ->
                    FilterChip(
                        selected = selectedSectorId == sec.id,
                        onClick = { selectedSectorId = if (selectedSectorId == sec.id) null else sec.id },
                        label = { Text("${sec.name} (${sec.azimuthDeg}°)") }
                    )
                }
            }
        }

        Text(tr("الأجهزة (${filteredNodes.size}) · المشتركين المرتبطين (${linkedAssocs.size}):", "Devices & Subscribers:"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        filteredNodes.take(6).forEach { n ->
            val stCol = if (n.rawReachable) EmeraldSecondary else CoralDanger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                    .clickable { onSelectNode(n) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${n.name} (${n.ipAddress})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "${if (n.parentNodeId != null || n.sectorId != null) "Persisted link" else "Inferred site link"} · ${n.state.labelAr}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(text = n.freshness.labelEn, color = stCol)
            }
        }
        linkedAssocs.take(5).forEach { assoc ->
            val isExplicit = assoc.status == SubscriberAssociationStatus.VERIFIED
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "• ${assoc.subscriberName} (${assoc.pppoeUsername ?: "no PPPoE"})",
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    text = if (isExplicit) "Persisted (${assoc.status.labelEn})" else "Inferred (${assoc.status.labelEn})",
                    color = if (isExplicit) EmeraldSecondary else AmberWarning
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FiberOdnHierarchyExplorer(snapshot: NocSnapshot?) {
    if (snapshot == null || snapshot.olts.isEmpty()) {
        Text(
            tr("لا توجد أجهزة OLT مسجلة في شجرة الألياف بعد.", "No OLT devices registered in the ODN tree yet."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    var selectedOltId by remember(snapshot.olts) { mutableStateOf<String?>(snapshot.olts.firstOrNull()?.id) }
    var selectedPonId by remember(snapshot.ponPorts) { mutableStateOf<String?>(null) }

    val activeOlt = snapshot.olts.firstOrNull { it.id == selectedOltId } ?: snapshot.olts.first()
    val pons = snapshot.ponPorts.filter { it.oltId == activeOlt.id }
    val splitters = snapshot.splitters.filter { it.oltId == activeOlt.id && (selectedPonId == null || it.ponPortId == selectedPonId) }
    val boxes = snapshot.distributionBoxes.filter { b -> selectedPonId == null || b.ponPortId == selectedPonId }
    val onus = snapshot.onus.filter { u -> u.oltId == activeOlt.id && (selectedPonId == null || u.ponPortId == selectedPonId) }

    Column(modifier = Modifier.fillMaxWidth().testTag("fiber_hierarchy_explorer"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "OLT → PON → Splitter → Distribution Box → ONT → Subscriber",
            style = MaterialTheme.typography.labelSmall,
            color = CyanPrimary,
            fontWeight = FontWeight.Bold
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            snapshot.olts.forEach { olt ->
                FilterChip(
                    selected = olt.id == activeOlt.id,
                    onClick = { selectedOltId = olt.id; selectedPonId = null },
                    label = { Text("${olt.name} (${olt.vendor.labelAr})") }
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(selected = selectedPonId == null, onClick = { selectedPonId = null }, label = { Text(tr("كل المنافذ", "All PONs")) })
            pons.forEach { pon ->
                FilterChip(
                    selected = selectedPonId == pon.id,
                    onClick = { selectedPonId = pon.id },
                    label = { Text("${pon.slotPortLabel} (${pon.onlineOnus}/${pon.totalOnus})") }
                )
            }
        }
        Text(
            tr(
                "المقسّمات: ${splitters.size} | الصناديق: ${boxes.size} | أجهزة ONT: ${onus.size}",
                "Splitters: ${splitters.size} · Boxes: ${boxes.size} · ONTs: ${onus.size}"
            ),
            style = MaterialTheme.typography.labelSmall,
            color = CyanPrimary,
            fontWeight = FontWeight.SemiBold
        )
        onus.take(8).forEach { onu ->
            val sub = snapshot.subscriberAssociations.firstOrNull { it.subscriberId == onu.subscriberId || it.onuId == onu.id }
            val box = boxes.firstOrNull { it.id == onu.boxId }
            val statusColor = when (onu.status) {
                OnuOperStatus.ONLINE -> EmeraldSecondary
                OnuOperStatus.LOS, OnuOperStatus.DYING_GASP, OnuOperStatus.OFFLINE -> CoralDanger
                else -> AmberWarning
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${onu.name.ifBlank { onu.serialNumber }} · RX ${"%.1f".format(onu.rxPowerDbm)} dBm", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Box: ${box?.code ?: "Unassigned (Inferred)"} · Sub: ${sub?.subscriberName ?: "Unlinked"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(text = onu.status.labelEn, color = statusColor)
            }
        }
    }
}

private fun collectDownstreamNodes(nodes: List<NocNode>, rootId: String): List<NocNode> {
    val result = mutableListOf<NocNode>()
    val queue = ArrayDeque<String>()
    val seen = hashSetOf(rootId)
    queue.add(rootId)
    while (queue.isNotEmpty()) {
        val cur = queue.removeFirst()
        nodes.filter { it.parentNodeId == cur }.forEach { child ->
            if (seen.add(child.id)) {
                result += child
                queue.add(child.id)
            }
        }
    }
    return result
}

private fun shortRoleLabel(role: NocNodeRole): String = when (role) {
    NocNodeRole.CORE_ROUTER -> "Core"
    NocNodeRole.TOWER_ROUTER -> "Tower"
    NocNodeRole.SWITCH -> "Switch"
    NocNodeRole.OLT -> "OLT"
    NocNodeRole.ACCESS_POINT -> "AP/Sec"
    NocNodeRole.CPE_ONT -> "CPE/ONT"
    NocNodeRole.UPS_POWER -> "UPS"
    NocNodeRole.SITE_AGENT -> "Agent"
}

private fun computeHierarchyPositions(
    nodes: List<NocNode>,
    cardW: Float,
    cardH: Float,
    gapX: Float,
    gapY: Float
): List<PositionedNode> {
    if (nodes.isEmpty()) return emptyList()
    val byId = nodes.associateBy { it.id }

    fun depthOf(n: NocNode): Int {
        var d = 0
        var cur: NocNode? = n
        val seen = hashSetOf<String>()
        while (cur?.parentNodeId != null && cur.id !in seen && d < 6) {
            seen.add(cur.id)
            cur = byId[cur.parentNodeId]
            if (cur != null) d++
        }
        return d
    }

    val grouped = nodes.groupBy { depthOf(it) }.toSortedMap()
    val result = mutableListOf<PositionedNode>()
    grouped.forEach { (level, list) ->
        list.forEachIndexed { idx, node ->
            val x = 12f + idx * (cardW + gapX)
            val y = 12f + level * (cardH + gapY)
            result.add(PositionedNode(node = node, level = level, xDp = x, yDp = y))
        }
    }
    return result
}

