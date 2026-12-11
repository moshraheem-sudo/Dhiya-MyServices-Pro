package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.noc.model.NocDeviceRole
import com.example.noc.model.NocNode
import com.example.noc.model.NocSector
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.TowerDevicePlacement
import com.example.noc.model.TowerLevel
import com.example.noc.model.TowerLinkMedium
import com.example.noc.model.WirelessLinkRole
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.NumberTextField
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TowerBuilderScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    val noc = state.noc
    val companyId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id ?: "comp_noor"
    val isLive = noc.workspaceMode == NocWorkspaceMode.LIVE_PERSISTENT
    var selectedSiteId by remember(noc.sites) { mutableStateOf(noc.sites.firstOrNull()?.id) }

    var showLevelDialog by remember { mutableStateOf(false) }
    var editingLevel by remember { mutableStateOf<TowerLevel?>(null) }
    var showPlacementDialog by remember { mutableStateOf(false) }
    var editingPlacement by remember { mutableStateOf<TowerDevicePlacement?>(null) }

    val selectedSite = noc.sites.firstOrNull { it.id == selectedSiteId }
    val siteLevels = remember(noc.towerLevels, selectedSiteId) {
        noc.towerLevels.filter { it.siteId == selectedSiteId }.sortedByDescending { it.heightMeters }
    }
    val sitePlacements = remember(noc.towerPlacements, selectedSiteId) {
        noc.towerPlacements.filter { it.siteId == selectedSiteId }
    }
    val siteSectors = remember(noc.sectors, selectedSiteId) {
        noc.sectors.filter { it.siteId == selectedSiteId }
    }
    val siteLinks = remember(noc.directionalLinks, selectedSiteId) {
        noc.directionalLinks.filter { it.fromSiteId == selectedSiteId || it.toSiteId == selectedSiteId }
    }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("مُنشئ البرج المتقدم", "Advanced Tower Builder"),
                subtitle = selectedSite?.name ?: tr("اختر برجاً لإدارة الطوابق والتموضع", "Select tower to configure layout"),
                onBack = onBack,
                actions = {
                    if (isLive && selectedSiteId != null && state.rolePermissions.canManageNocTopology) {
                        CompactOutlinedButton(
                            text = tr("+ طابق", "+ Level"),
                            icon = Icons.Filled.Layers,
                            onClick = { editingLevel = null; showLevelDialog = true },
                            modifier = Modifier.testTag("tower_add_level_btn")
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        CompactOutlinedButton(
                            text = tr("رتّب لي", "Auto-arrange"),
                            icon = Icons.Filled.SyncAlt,
                            onClick = { viewModel.nocAutoArrangeTower(selectedSiteId!!) },
                            modifier = Modifier.testTag("tower_auto_arrange_btn")
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        CompactButton(
                            text = tr("+ جهاز", "+ Device"),
                            icon = Icons.Filled.Add,
                            onClick = { editingPlacement = null; showPlacementDialog = true },
                            modifier = Modifier.testTag("tower_add_placement_btn")
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("tower_builder_screen"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    noc.sites.forEach { site ->
                        FilterChip(
                            selected = site.id == selectedSiteId,
                            onClick = { selectedSiteId = site.id },
                            label = { Text("${site.code} · ${site.name}", maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }

            if (selectedSite == null) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Filled.CellTower,
                        title = tr("لا توجد أبراج متاحة", "No Towers Available"),
                        description = tr("أضف برجاً من شاشة NOC لبدء بناء المستويات والسكترات.", "Add a site in NOC first to design its tower levels and links.")
                    )
                }
            } else {
                item {
                    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("بوصلة توجيه السكترات والوصلات", "Sector & Directional Link Azimuth Compass"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    tr("${siteSectors.size} سكترات · ${sitePlacements.size} تموضع أجهزة · ${siteLinks.size} روابط", "${siteSectors.size} sectors · ${sitePlacements.size} devices · ${siteLinks.size} links"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(text = selectedSite.code, color = CyanPrimary)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        TowerAzimuthRadarCanvas(
                            sectors = siteSectors,
                            placements = sitePlacements,
                            modifier = Modifier.fillMaxWidth().height(170.dp).testTag("tower_azimuth_radar_canvas")
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            siteSectors.forEach { sec ->
                                val subCount = noc.subscriberBindings.count { it.sectorId == sec.id }
                                StatusPill(text = "${sec.name} ${sec.azimuthDeg}° (${subCount})", color = EmeraldSecondary)
                            }
                            sitePlacements.filter { it.azimuthDeg > 0 }.forEach { plc ->
                                StatusPill(text = "${plc.deviceName} ${plc.azimuthDeg}°", color = AmberWarning)
                            }
                        }
                    }
                }

                val canEditTower = isLive && state.rolePermissions.canManageNocTopology
                item {
                    SectionHeader(
                        title = tr("هيكل ارتفاع البرج وطبقات التموضع (${siteLevels.size})", "Tower Mast Elevation & Levels"),
                        actionLabel = if (canEditTower) tr("+ طابق", "+ Level") else null,
                        onActionClick = { editingLevel = null; showLevelDialog = true }
                    )
                }

                if (siteLevels.isEmpty() && sitePlacements.isEmpty()) {
                    item {
                        EmptyStatePanel(
                            icon = Icons.Filled.Layers,
                            title = tr("لم يُصمم هيكل البرج بعد", "No Tower Levels Configured"),
                            description = tr("أضف طوابق البرج (غرفة الراك، منصة PtP، السكترات) ثم ضع الأجهزة وحدد اتجاهاتها.", "Add mast elevation levels and place radios, switches, and OLTs.")
                        )
                    }
                } else {
                    items(siteLevels, key = { it.id }) { level ->
                        val lvlPlacements = sitePlacements.filter { it.levelId == level.id }
                        ErpCard(modifier = Modifier.fillMaxWidth().testTag("tower_level_${level.id}"), accentColor = VioletTertiary) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("L${level.levelNumber} · ${level.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("${level.heightMeters} m ${level.notes?.let { "· $it" }.orEmpty()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                StatusPill(text = "${level.heightMeters}m", color = VioletTertiary)
                                if (canEditTower) {
                                    IconButton(onClick = { viewModel.nocDeleteTowerLevel(level.id) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Filled.Delete, contentDescription = tr("حذف طابق", "Delete Level"), tint = CoralDanger, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (lvlPlacements.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                lvlPlacements.forEach { plc ->
                                    TowerPlacementRow(
                                        placement = plc,
                                        peerNodeName = noc.nodes.firstOrNull { it.id == plc.peerNodeId }?.name,
                                        isLive = canEditTower,
                                        onEdit = { editingPlacement = plc; showPlacementDialog = true },
                                        onDelete = { viewModel.nocDeleteTowerPlacement(plc.id) }
                                    )
                                }
                            }
                        }
                    }

                    val ungroupedPlacements = sitePlacements.filter { plc -> siteLevels.none { it.id == plc.levelId } }
                    if (ungroupedPlacements.isNotEmpty()) {
                        items(ungroupedPlacements, key = { it.id }) { plc ->
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                TowerPlacementRow(
                                    placement = plc,
                                    peerNodeName = noc.nodes.firstOrNull { it.id == plc.peerNodeId }?.name,
                                    isLive = canEditTower,
                                    onEdit = { editingPlacement = plc; showPlacementDialog = true },
                                    onDelete = { viewModel.nocDeleteTowerPlacement(plc.id) }
                                )
                            }
                        }
                    }
                }

                if (siteLinks.isNotEmpty()) {
                    item { SectionHeader(title = tr("الوصلات اللاسلكية والضوئية المتبادلة (${siteLinks.size})", "Active Backhaul & Fiber Links")) }
                    items(siteLinks, key = { "tl_${it.id}" }) { lnk ->
                        val fromCode = noc.sites.firstOrNull { it.id == lnk.fromSiteId }?.code ?: lnk.fromSiteId
                        val toCode = noc.sites.firstOrNull { it.id == lnk.toSiteId }?.code ?: lnk.toSiteId
                        ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = EmeraldSecondary, contentPadding = PaddingValues(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Filled.SyncAlt, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(18.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${lnk.label}: $fromCode → $toCode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("${lnk.linkType.labelAr} · ${lnk.azimuthDeg}° · ${lnk.distanceMeters}m · ${lnk.capacityMbps}Mbps", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLevelDialog && selectedSiteId != null) {
        AddEditTowerLevelDialog(
            companyId = companyId,
            siteId = selectedSiteId!!,
            nextNumber = (siteLevels.maxOfOrNull { it.levelNumber } ?: 0) + 1,
            initial = editingLevel,
            onDismiss = { showLevelDialog = false },
            onSave = { viewModel.nocSaveTowerLevel(it); showLevelDialog = false }
        )
    }

    if (showPlacementDialog && selectedSiteId != null) {
        AddEditTowerPlacementDialog(
            companyId = companyId,
            siteId = selectedSiteId!!,
            levels = siteLevels,
            nodes = noc.nodes,
            sectors = siteSectors,
            initial = editingPlacement,
            onDismiss = { showPlacementDialog = false },
            onSave = { viewModel.nocSaveTowerPlacement(it); showPlacementDialog = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TowerPlacementRow(
    placement: TowerDevicePlacement,
    peerNodeName: String?,
    isLive: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Router, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(placement.deviceName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(placement.role.labelAr, style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                    Text(placement.linkMedium.labelEn, style = MaterialTheme.typography.labelSmall)
                    if (placement.wirelessRole != WirelessLinkRole.NONE) {
                        Text(placement.wirelessRole.labelEn, style = MaterialTheme.typography.labelSmall, color = EmeraldSecondary, fontWeight = FontWeight.SemiBold)
                    }
                    Text("${placement.azimuthDeg}° / ${placement.heightMeters}m", style = MaterialTheme.typography.labelSmall)
                    if (!peerNodeName.isNullOrBlank()) {
                        Text("↔ $peerNodeName", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                    }
                }
            }
            if (isLive) {
                IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = tr("تعديل", "Edit"), modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
private fun TowerAzimuthRadarCanvas(
    sectors: List<NocSector>,
    placements: List<TowerDevicePlacement>,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF0A1424))) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = (minOf(size.width, size.height) / 2f) - 16f

        listOf(0.35f, 0.7f, 1.0f).forEach { factor ->
            drawCircle(
                color = Color(0xFF284266),
                radius = radius * factor,
                center = Offset(cx, cy),
                style = Stroke(width = 2f)
            )
        }
        drawLine(Color(0xFF284266), Offset(cx - radius, cy), Offset(cx + radius, cy), strokeWidth = 1.5f)
        drawLine(Color(0xFF284266), Offset(cx, cy - radius), Offset(cx, cy + radius), strokeWidth = 1.5f)

        sectors.forEach { sec ->
            val startAngle = com.example.noc.engine.TowerAzimuth.normDeg(sec.azimuthDeg.toDouble()).toFloat() - 90f - 25f
            drawArc(
                color = Color(0x4D10B981),
                startAngle = startAngle,
                sweepAngle = 50f,
                useCenter = true,
                topLeft = Offset(cx - radius * 0.92f, cy - radius * 0.92f),
                size = Size(radius * 1.84f, radius * 1.84f)
            )
        }
        placements.filter { it.azimuthDeg > 0 }.forEach { plc ->
            val rad = ((com.example.noc.engine.TowerAzimuth.normDeg(plc.azimuthDeg.toDouble()) - 90) * PI / 180.0)
            val ex = cx + (radius * 0.88f * cos(rad)).toFloat()
            val ey = cy + (radius * 0.88f * sin(rad)).toFloat()
            val color = if (plc.wirelessRole == WirelessLinkRole.MASTER || plc.wirelessRole == WirelessLinkRole.SLAVE) AmberWarning else CyanPrimary
            drawLine(color = color, start = Offset(cx, cy), end = Offset(ex, ey), strokeWidth = 4f)
            drawCircle(color = color, radius = 6f, center = Offset(ex, ey))
        }
        drawCircle(color = CyanPrimary, radius = 8f, center = Offset(cx, cy))
    }
}

@Composable
private fun AddEditTowerLevelDialog(
    companyId: String,
    siteId: String,
    nextNumber: Int,
    initial: TowerLevel?,
    onDismiss: () -> Unit,
    onSave: (TowerLevel) -> Unit
) {
    var levelNum by remember { mutableStateOf((initial?.levelNumber ?: nextNumber).toString()) }
    var label by remember { mutableStateOf(initial?.label ?: "منصة السكترات") }
    var height by remember { mutableStateOf((initial?.heightMeters ?: (nextNumber * 8.0)).toString()) }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("إضافة / تعديل طابق في البرج", "Tower Level"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text(tr("تسمية الطابق", "Level Name")) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = levelNum, onValueChange = { levelNum = it }, label = tr("رقم الطابق", "Level #"), allowDecimal = false, modifier = Modifier.weight(1f))
                    NumberTextField(value = height, onValueChange = { height = it }, label = tr("الارتفاع (متر)", "Height (m)"), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(tr("ملاحظات", "Notes")) }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = label.isNotBlank(), onClick = {
                onSave(
                    (initial ?: TowerLevel(
                        id = "lvl_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        siteId = siteId,
                        levelNumber = levelNum.toIntOrNull() ?: nextNumber,
                        label = label.trim(),
                        heightMeters = height.toDoubleOrNull() ?: 12.0,
                        notes = notes.ifBlank { null }
                    )).copy(
                        levelNumber = levelNum.toIntOrNull() ?: nextNumber,
                        label = label.trim(),
                        heightMeters = height.toDoubleOrNull() ?: 12.0,
                        notes = notes.ifBlank { null }
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddEditTowerPlacementDialog(
    companyId: String,
    siteId: String,
    levels: List<TowerLevel>,
    nodes: List<NocNode>,
    sectors: List<NocSector>,
    initial: TowerDevicePlacement?,
    onDismiss: () -> Unit,
    onSave: (TowerDevicePlacement) -> Unit
) {
    var deviceName by remember { mutableStateOf(initial?.deviceName.orEmpty()) }
    var levelId by remember { mutableStateOf(initial?.levelId ?: levels.firstOrNull()?.id.orEmpty()) }
    var role by remember { mutableStateOf(initial?.role ?: NocDeviceRole.SECTOR_AP) }
    var medium by remember { mutableStateOf(initial?.linkMedium ?: TowerLinkMedium.WIRELESS_PTMP) }
    var wirelessRole by remember { mutableStateOf(initial?.wirelessRole ?: WirelessLinkRole.AP) }
    var peerNodeId by remember { mutableStateOf(initial?.peerNodeId) }
    var azimuth by remember { mutableStateOf((initial?.azimuthDeg ?: 90).toString()) }
    var freq by remember { mutableStateOf((initial?.frequencyMhz ?: 5540).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تموضع جهاز على البرج", "Place Device on Tower"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = deviceName, onValueChange = { deviceName = it }, label = { Text(tr("اسم الجهاز / السكتر", "Device Name")) }, modifier = Modifier.fillMaxWidth())
                if (levels.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        levels.forEach { lvl ->
                            FilterChip(selected = levelId == lvl.id, onClick = { levelId = lvl.id }, label = { Text("L${lvl.levelNumber} (${lvl.heightMeters}m)", maxLines = 1, softWrap = false) })
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(NocDeviceRole.SECTOR_AP, NocDeviceRole.BACKHAUL_LINK, NocDeviceRole.ROUTER, NocDeviceRole.SWITCH, NocDeviceRole.OLT, NocDeviceRole.UPS).forEach { r ->
                        FilterChip(selected = role == r, onClick = { role = r }, label = { Text(r.labelAr, maxLines = 1, softWrap = false) })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TowerLinkMedium.entries.forEach { m ->
                        FilterChip(selected = medium == m, onClick = { medium = m }, label = { Text(m.labelEn, maxLines = 1, softWrap = false) })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WirelessLinkRole.entries.forEach { wr ->
                        FilterChip(selected = wirelessRole == wr, onClick = { wirelessRole = wr }, label = { Text(wr.labelEn, maxLines = 1, softWrap = false) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = azimuth, onValueChange = { azimuth = it }, label = "Azimuth °", allowDecimal = false, modifier = Modifier.weight(1f))
                    NumberTextField(value = freq, onValueChange = { freq = it }, label = "Freq MHz", allowDecimal = false, modifier = Modifier.weight(1f))
                }
                val peers = nodes.filter { it.siteId != siteId }
                if (peers.isNotEmpty()) {
                    Text(tr("العقدة المقابلة (Peer Link):", "Peer Device:"), style = MaterialTheme.typography.labelSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = peerNodeId == null, onClick = { peerNodeId = null }, label = { Text(tr("بدون", "None")) })
                        peers.take(6).forEach { pn ->
                            FilterChip(selected = peerNodeId == pn.id, onClick = { peerNodeId = pn.id }, label = { Text(pn.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = deviceName.isNotBlank(), onClick = {
                val lvlHeight = levels.firstOrNull { it.id == levelId }?.heightMeters ?: 18.0
                onSave(
                    (initial ?: TowerDevicePlacement(
                        id = "plc_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        siteId = siteId,
                        levelId = levelId,
                        deviceName = deviceName.trim()
                    )).copy(
                        levelId = levelId,
                        deviceName = deviceName.trim(),
                        role = role,
                        linkMedium = medium,
                        wirelessRole = wirelessRole,
                        peerNodeId = peerNodeId,
                        azimuthDeg = azimuth.toIntOrNull() ?: 0,
                        frequencyMhz = freq.toIntOrNull() ?: 5540,
                        heightMeters = lvlHeight
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}
