package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.noc.adapters.FiberOltDriverRegistry
import com.example.noc.model.BoxPortStatus
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxStatus
import com.example.noc.model.FiberSplitter
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.OutageConfidenceLevel
import com.example.noc.model.OutageTargetType
import com.example.noc.model.PonPort
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.KpiTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FiberManagementScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onOpenSubscriberWorkspace: (String) -> Unit = {},
    onBack: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 OLT, 1 PON Matrix, 2 ONTs & Optical, 3 ODN & Diagnosis
    var selectedOltId by remember { mutableStateOf<String?>(null) }
    var selectedOnuForHistory by remember { mutableStateOf<String?>(null) }

    var editingOlt by remember { mutableStateOf<OltDevice?>(null) }
    var showOltDialog by remember { mutableStateOf(false) }
    var editingPon by remember { mutableStateOf<PonPort?>(null) }
    var showPonDialog by remember { mutableStateOf(false) }
    var editingSplitter by remember { mutableStateOf<FiberSplitter?>(null) }
    var showSplitterDialog by remember { mutableStateOf(false) }
    var editingBox by remember { mutableStateOf<DistributionBox?>(null) }
    var showBoxDialog by remember { mutableStateOf(false) }
    var editingOnu by remember { mutableStateOf<OnuDevice?>(null) }
    var showOnuDialog by remember { mutableStateOf(false) }

    val noc = state.noc
    val companyId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id ?: "comp_noor"
    val isLive = noc.workspaceMode == NocWorkspaceMode.LIVE_PERSISTENT
    val lowOpticalOnus = noc.onus.count { it.rxPowerDbm <= state.prefs.opticalRxAlertDbm || it.status != OnuOperStatus.ONLINE }
    val fiberOutages = noc.outages.filter {
        it.targetType in setOf(OutageTargetType.OLT, OutageTargetType.PON_PORT, OutageTargetType.DISTRIBUTION_BOX)
    }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("إدارة الألياف FTTH / ODN", "Fiber OLT & ODN Management"),
                subtitle = if (isLive) tr("قراءة فقط · تخزين Room", "Read-Only · Persistent Room") else tr("محاكاة ODN/OLT معزولة", "Synthetic OLT/ODN Sandbox"),
                onBack = onBack,
                actions = {
                    CompactButton(
                        text = tr("OLT", "+ OLT"),
                        icon = Icons.Filled.Add,
                        enabled = state.rolePermissions.canManageNocTopology,
                        onClick = { editingOlt = null; showOltDialog = true },
                        modifier = Modifier.testTag("fiber_add_olt_btn")
                    )
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).testTag("fiber_management_screen")) {
            ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text(tr("أجهزة OLT (${noc.olts.size})", "OLTs (${noc.olts.size})"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("fiber_tab_olt"))
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(tr("مصفوفة PON (${noc.ponPorts.size})", "PON Matrix (${noc.ponPorts.size})"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("fiber_tab_pon"))
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text(tr("ONT والقياسات (${noc.onus.size})", "ONT & Optical (${noc.onus.size})"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("fiber_tab_ont"))
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text(tr("صناديق ODN والأعطال", "ODN Boxes & RCA"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("fiber_tab_odn"))
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiTile(
                            title = tr("OLT / PON", "OLTs / PONs"),
                            value = "${noc.olts.size} / ${noc.ponPorts.size}",
                            icon = Icons.Filled.Router,
                            tint = CyanPrimary,
                            subtitle = tr("صناديق: ${noc.distributionBoxes.size} · سبلتر: ${noc.splitters.size}", "Boxes: ${noc.distributionBoxes.size} · Spl: ${noc.splitters.size}"),
                            testTag = "fiber_kpi_olt_pon",
                            modifier = Modifier.weight(1f)
                        )
                        KpiTile(
                            title = tr("ONT / تنبيه ضوئي", "ONTs / Alerts"),
                            value = "${noc.onus.size} / $lowOpticalOnus",
                            icon = Icons.Filled.Sensors,
                            tint = if (lowOpticalOnus > 0) AmberWarning else EmeraldSecondary,
                            subtitle = tr("أعطال ألياف: ${fiberOutages.size}", "Fiber Outages: ${fiberOutages.size}"),
                            testTag = "fiber_kpi_ont_alerts",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (!noc.routerOsProbeLog.isNullOrBlank()) {
                    item {
                        ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary, contentPadding = PaddingValues(10.dp)) {
                            Text(tr("سجل فحص OLT الأخير (قراءة فقط):", "Latest Read-Only OLT Probe Log:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(noc.routerOsProbeLog.orEmpty(), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                when (selectedTab) {
                    0 -> {
                        item { SectionHeader(title = tr("مخزون أجهزة OLT وسائقات القراءة فقط", "OLT Inventory & Vendor Drivers")) }
                        if (noc.olts.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Router,
                                    title = tr("لا توجد أجهزة OLT محفوظة", "No OLTs Configured"),
                                    description = tr("أضف جهاز Huawei / ZTE / BDCOM / C-Data / HSGQ / V-SOL لبدء فحص PON و ONT.", "Add an OLT to inspect PON ports and ONT optical telemetry."),
                                    actionText = if (state.rolePermissions.canManageNocTopology) tr("إضافة OLT", "Add OLT") else null,
                                    onAction = if (state.rolePermissions.canManageNocTopology) {
                                        { editingOlt = null; showOltDialog = true }
                                    } else null
                                )
                            }
                        } else {
                            items(noc.olts, key = { it.id }) { olt ->
                                val caps = FiberOltDriverRegistry.capabilityMatrixFor(olt.vendor)
                                val accent = when {
                                    !caps.isOltSupported -> CoralDanger
                                    caps.isPartialSupport -> AmberWarning
                                    else -> EmeraldSecondary
                                }
                                ErpCard(modifier = Modifier.fillMaxWidth().testTag("olt_card_${olt.id}"), accentColor = accent) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(olt.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${olt.vendor.labelAr} ${olt.model} · ${olt.host}:${olt.port}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            StatusPill(
                                                text = if (!caps.isOltSupported) "UNSUPPORTED" else if (caps.isPartialSupport) tr("دعم جزئي", "Partial") else tr("قراءة فقط", "RO Full"),
                                                color = accent
                                            )
                                            DataFreshnessBadge(olt.freshness)
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(caps.driverSummary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        CapabilityTag("SNMPv2c", caps.supportsSnmpV2c)
                                        CapabilityTag("SNMPv3", caps.supportsSnmpV3)
                                        CapabilityTag("PON Matrix", caps.supportsPonMatrix)
                                        CapabilityTag("Optical DOM", caps.supportsOpticalDom)
                                        CapabilityTag("Autofind", caps.supportsUnconfiguredOntDiscovery)
                                        CapabilityTag("Distance", caps.supportsOntDistance)
                                    }
                                    if (caps.unsupportedReasons.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        caps.unsupportedReasons.forEach { reason ->
                                            Text("• $reason", style = MaterialTheme.typography.labelSmall, color = CoralDanger)
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        CompactOutlinedButton(
                                            text = if (caps.isOltSupported) tr("فحص SNMP RO", "Probe RO") else tr("فحص الدعم", "Check Support"),
                                            icon = if (caps.isOltSupported) Icons.Filled.NetworkPing else Icons.Filled.Block,
                                            enabled = state.rolePermissions.canRunNetworkProbes,
                                            onClick = { viewModel.nocProbeOltReadOnly(olt) },
                                            modifier = Modifier.testTag("fiber_probe_olt_${olt.id}")
                                        )
                                        if (isLive && state.rolePermissions.canManageNocTopology) {
                                            IconButton(onClick = { editingOlt = olt; showOltDialog = true }, modifier = Modifier.size(48.dp)) {
                                                Icon(Icons.Filled.Edit, contentDescription = tr("تعديل OLT", "Edit OLT"), modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { viewModel.nocDeleteOlt(olt.id) }, modifier = Modifier.size(48.dp)) {
                                                Icon(Icons.Filled.Delete, contentDescription = tr("حذف OLT", "Delete OLT"), tint = CoralDanger, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item { SectionHeader(title = tr("مصفوفة دعم المصنّعين (7 سائقين موثقين)", "Vendor OLT Driver Capability Matrix")) }
                        items(FiberOltDriverRegistry.supportedOltVendors, key = { it.name }) { v ->
                            val matrix = FiberOltDriverRegistry.capabilityMatrixFor(v)
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = if (matrix.isOltSupported) CyanPrimary else CoralDanger, contentPadding = PaddingValues(10.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(v.labelAr, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    StatusPill(
                                        text = when {
                                            !matrix.isOltSupported -> "UNSUPPORTED"
                                            matrix.isPartialSupport -> tr("جزئي RO", "Partial RO")
                                            else -> tr("كامل RO", "Full RO")
                                        },
                                        color = if (!matrix.isOltSupported) CoralDanger else if (matrix.isPartialSupport) AmberWarning else EmeraldSecondary
                                    )
                                }
                                Text(matrix.driverSummary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    1 -> {
                        item {
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = selectedOltId == null, onClick = { selectedOltId = null }, label = { Text(tr("كل OLTs", "All OLTs"), maxLines = 1, softWrap = false) })
                                noc.olts.filter { FiberOltDriverRegistry.capabilityMatrixFor(it.vendor).isOltSupported }.forEach { o ->
                                    FilterChip(selected = selectedOltId == o.id, onClick = { selectedOltId = o.id }, label = { Text(o.name, maxLines = 1, softWrap = false) })
                                }
                                if (isLive && noc.olts.isNotEmpty() && state.rolePermissions.canManageNocTopology) {
                                    CompactOutlinedButton(text = tr("+ منفذ PON", "+ PON"), onClick = { editingPon = null; showPonDialog = true })
                                }
                            }
                        }
                        val shownPons = noc.ponPorts.filter { selectedOltId == null || it.oltId == selectedOltId }
                        if (shownPons.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Lan,
                                    title = tr("لا توجد منافذ PON", "No PON Ports"),
                                    description = tr("أضف منافذ GPON/EPON لعرض حالات ONUs والطاقة الضوئية.", "Add GPON/EPON ports to monitor ONUs and optical TX power."),
                                    actionText = if (isLive && noc.olts.isNotEmpty() && state.rolePermissions.canManageNocTopology) tr("+ منفذ PON", "+ PON") else null,
                                    onAction = if (isLive && noc.olts.isNotEmpty() && state.rolePermissions.canManageNocTopology) {
                                        { editingPon = null; showPonDialog = true }
                                    } else null
                                )
                            }
                        } else {
                        items(shownPons, key = { it.id }) { pon ->
                            val oltName = noc.olts.firstOrNull { it.id == pon.oltId }?.name ?: pon.oltId
                            val portColor = when {
                                !pon.operUp || !pon.adminUp -> CoralDanger
                                pon.txPowerDbm < 1.0 -> AmberWarning
                                else -> EmeraldSecondary
                            }
                            ErpCard(modifier = Modifier.fillMaxWidth().testTag("pon_card_${pon.id}"), accentColor = portColor) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("PON ${pon.slotPortLabel} · ${pon.technology.labelEn}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(oltName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        StatusPill(text = if (pon.operUp && pon.adminUp) "UP" else "DOWN", color = portColor)
                                        DataFreshnessBadge(pon.freshness)
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("ONUs: ${pon.onlineOnus}/${pon.totalOnus} (Max ${pon.maxOnus})", style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                                    Text("TX: ${pon.txPowerDbm} dBm", style = MaterialTheme.typography.labelSmall)
                                    Text("Temp: ${pon.temperatureC}°C", style = MaterialTheme.typography.labelSmall)
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                CompactOutlinedButton(
                                    text = if (pon.operUp) tr("اختبار انقطاع PON", "Test PON Down") else tr("استعادة PON", "Restore PON"),
                                    enabled = state.rolePermissions.canManageNocTopology,
                                    onClick = { viewModel.nocTogglePonPortFault(pon) },
                                    contentColor = if (pon.operUp) CoralDanger else EmeraldSecondary,
                                    modifier = Modifier.testTag("fiber_toggle_pon_${pon.id}")
                                )
                            }
                        }
                        }
                    }

                    2 -> {
                        item {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                SectionHeader(title = tr("أجهزة ONT وسجل القوة الضوئية", "ONT Inventory & Optical History"), modifier = Modifier.weight(1f))
                                if (isLive && noc.olts.isNotEmpty() && state.rolePermissions.canManageNocTopology) {
                                    CompactOutlinedButton(text = tr("+ ONT", "+ ONT"), onClick = { editingOnu = null; showOnuDialog = true })
                                }
                            }
                        }
                        if (noc.onus.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Sensors,
                                    title = tr("لا توجد أجهزة ONT مسجلة", "No ONT Devices"),
                                    description = tr("سجّل أجهزة ONT الخاصة بالمشتركين لمتابعة RX dBm والانقطاعات الضوئية.", "Register subscriber ONTs to track RX optical levels and link status."),
                                    actionText = if (isLive && noc.olts.isNotEmpty() && state.rolePermissions.canManageNocTopology) tr("+ ONT", "+ ONT") else null,
                                    onAction = if (isLive && noc.olts.isNotEmpty() && state.rolePermissions.canManageNocTopology) {
                                        { editingOnu = null; showOnuDialog = true }
                                    } else null
                                )
                            }
                        } else {
                        items(noc.onus, key = { it.id }) { onu ->
                            val rxBad = onu.rxPowerDbm <= state.prefs.opticalRxAlertDbm
                            val statusColor = when (onu.status) {
                                OnuOperStatus.ONLINE -> if (rxBad) AmberWarning else EmeraldSecondary
                                OnuOperStatus.LOS, OnuOperStatus.OFFLINE -> CoralDanger
                                OnuOperStatus.DYING_GASP -> AmberWarning
                                OnuOperStatus.UNCONFIGURED, OnuOperStatus.UNKNOWN -> VioletTertiary
                            }
                            val history = noc.opticalReadings.filter { it.onuId == onu.id }.sortedBy { it.timestampMillis }.takeLast(14)
                            val subName = state.subscribers.firstOrNull { it.id == onu.subscriberId }?.fullName
                            val expanded = selectedOnuForHistory == onu.id

                            ErpCard(modifier = Modifier.fillMaxWidth().testTag("onu_card_${onu.id}"), accentColor = statusColor) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${onu.serialNumber} ${onu.model}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(
                                            subName ?: onu.name.ifBlank { tr("غير معين لمشترك", "Unassigned") },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CyanPrimary
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        StatusPill(text = onu.status.labelAr, color = statusColor)
                                        DataFreshnessBadge(onu.freshness)
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("RX: ${onu.rxPowerDbm} dBm", style = MaterialTheme.typography.labelSmall, color = if (rxBad) CoralDanger else EmeraldSecondary, fontWeight = FontWeight.Bold)
                                    Text("TX: ${onu.txPowerDbm} dBm", style = MaterialTheme.typography.labelSmall)
                                    onu.oltRxDbm?.let { Text("OLT-RX: $it dBm", style = MaterialTheme.typography.labelSmall) }
                                    if (onu.distanceMeters > 0) Text("${onu.distanceMeters} m", style = MaterialTheme.typography.labelSmall)
                                }
                                if (!onu.lastDownReason.isNullOrBlank()) {
                                    Text(tr("آخر سبب انقطاع: ${onu.lastDownReason}", "Last Down: ${onu.lastDownReason}"), style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                                }
                                if (history.size >= 2 && expanded) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(tr("تاريخ القياس الضوئي RX (dBm)", "Optical RX Trend (dBm)"), style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                                    OpticalHistoryChart(samples = history, lineColor = statusColor)
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (history.size >= 2) {
                                        CompactOutlinedButton(
                                            text = if (expanded) tr("إخفاء الرسم", "Hide Chart") else tr("السجل التاريخي (${history.size})", "History (${history.size})"),
                                            icon = Icons.Filled.ShowChart,
                                            onClick = { selectedOnuForHistory = if (expanded) null else onu.id }
                                        )
                                    }
                                    if (!onu.subscriberId.isNullOrBlank()) {
                                        CompactOutlinedButton(
                                            text = tr("مساحة المشترك", "Subscriber"),
                                            icon = Icons.Filled.AccountTree,
                                            onClick = { onOpenSubscriberWorkspace(onu.subscriberId) },
                                            modifier = Modifier.testTag("onu_workspace_btn_${onu.id}")
                                        )
                                    }
                                    if (isLive && state.rolePermissions.canManageNocTopology) {
                                        CompactOutlinedButton(text = tr("تعديل", "Edit"), onClick = { editingOnu = onu; showOnuDialog = true })
                                    }
                                }
                            }
                        }
                        }
                    }

                    else -> {
                        if (isLive && noc.ponPorts.isNotEmpty() && state.rolePermissions.canManageNocTopology) {
                            item {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CompactOutlinedButton(text = tr("+ سبلتر", "+ Splitter"), onClick = { editingSplitter = null; showSplitterDialog = true }, modifier = Modifier.weight(1f))
                                    CompactButton(text = tr("+ صندوق توزيع", "+ Dist. Box"), onClick = { editingBox = null; showBoxDialog = true }, modifier = Modifier.weight(1f))
                                }
                            }
                        }

                        if (fiberOutages.isNotEmpty()) {
                            item { SectionHeader(title = tr("تشخيص أعطال الألياف (RCA)", "Fiber Outage Diagnosis")) }
                            items(fiberOutages, key = { "fout_${it.id}" }) { out ->
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CoralDanger) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(out.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            Text("${out.targetType.labelAr} · ${out.confidenceLevel.labelAr} (${out.confidencePct}%)", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                                        }
                                        StatusPill(text = tr("متأثرون: ${out.affectedSubscribersCount}", "Subs: ${out.affectedSubscribersCount}"), color = CoralDanger)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(out.probableCause, style = MaterialTheme.typography.bodySmall)
                                    if (out.confidenceLevel == OutageConfidenceLevel.INSUFFICIENT_EVIDENCE && out.measurementSufficiencyNote.isNotBlank()) {
                                        Text(out.measurementSufficiencyNote, style = MaterialTheme.typography.labelSmall, color = VioletTertiary)
                                    }
                                }
                            }
                        }

                        if (noc.splitters.isNotEmpty()) {
                            item { SectionHeader(title = tr("السبلترات الضوئية (${noc.splitters.size})", "Fiber Splitters")) }
                            items(noc.splitters, key = { it.id }) { spl ->
                                val ponLabel = noc.ponPorts.firstOrNull { it.id == spl.ponPortId }?.slotPortLabel ?: spl.ponPortId
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary, contentPadding = PaddingValues(10.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(spl.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            Text("PON $ponLabel · ${spl.splitRatio} (L${spl.level}) · Loss ${spl.insertionLossDb} dB", style = MaterialTheme.typography.labelSmall)
                                        }
                                        DataFreshnessBadge(spl.freshness)
                                    }
                                }
                            }
                        }

                        item { SectionHeader(title = tr("صناديق التوزيع ومنافذها (${noc.distributionBoxes.size})", "Distribution Boxes & Ports")) }
                        if (noc.distributionBoxes.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.AccountTree,
                                    title = tr("لا توجد صناديق توزيع ODN", "No ODN Distribution Boxes"),
                                    description = tr("أضف صناديق التوزيع FAT لربط منافذ المشتركين وتتبع الأعطال.", "Add distribution boxes to track port assignments and faults.")
                                )
                            }
                        } else {
                        items(noc.distributionBoxes, key = { it.id }) { box ->
                            val ports = noc.boxPorts.filter { it.boxId == box.id }.sortedBy { it.portNumber }
                            val ponLabel = noc.ponPorts.firstOrNull { it.id == box.ponPortId }?.slotPortLabel ?: box.ponPortId
                            val boxColor = when (box.operStatus) {
                                DistributionBoxStatus.OK -> EmeraldSecondary
                                DistributionBoxStatus.DEGRADED -> AmberWarning
                                DistributionBoxStatus.FAULT, DistributionBoxStatus.OFFLINE -> CoralDanger
                            }
                            ErpCard(modifier = Modifier.fillMaxWidth().testTag("box_card_${box.id}"), accentColor = boxColor) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${box.name} (${box.code})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text("PON $ponLabel · ${box.area} · ${box.capacityPorts} Ports", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    StatusPill(text = box.operStatus.labelAr, color = boxColor)
                                }
                                if (ports.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        ports.forEach { bp ->
                                            val pCol = when (bp.status) {
                                                BoxPortStatus.ASSIGNED -> CyanPrimary
                                                BoxPortStatus.FREE -> EmeraldSecondary
                                                BoxPortStatus.FAULTY -> CoralDanger
                                                BoxPortStatus.RESERVED -> AmberWarning
                                            }
                                            val owner = state.subscribers.firstOrNull { it.id == bp.subscriberId }?.username
                                            Box(
                                                modifier = if (!bp.subscriberId.isNullOrBlank()) {
                                                    Modifier.clickable { onOpenSubscriberWorkspace(bp.subscriberId) }
                                                } else Modifier
                                            ) {
                                                StatusPill(
                                                    text = "#${bp.portNumber} ${owner ?: bp.status.labelAr}",
                                                    color = pCol
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                CompactOutlinedButton(
                                    text = if (box.operStatus == DistributionBoxStatus.FAULT) tr("إصلاح الصندوق", "Restore Box") else tr("اختبار عطل الصندوق", "Test Box Fault"),
                                    icon = Icons.Filled.WarningAmber,
                                    enabled = state.rolePermissions.canManageNocTopology,
                                    onClick = { viewModel.nocToggleDistributionBoxFault(box) },
                                    contentColor = if (box.operStatus == DistributionBoxStatus.FAULT) EmeraldSecondary else CoralDanger,
                                    modifier = Modifier.testTag("fiber_toggle_box_${box.id}")
                                )
                            }
                        }
                        }
                    }
                }
            }
        }
    }

    if (showOltDialog) {
        AddEditOltDialog(companyId = companyId, sites = noc.sites, initial = editingOlt, onDismiss = { showOltDialog = false }) {
            viewModel.nocSaveOlt(it); showOltDialog = false
        }
    }
    if (showPonDialog) {
        AddEditPonPortDialog(companyId = companyId, olts = noc.olts, initial = editingPon, onDismiss = { showPonDialog = false }) {
            viewModel.nocSavePonPort(it); showPonDialog = false
        }
    }
    if (showSplitterDialog) {
        AddEditSplitterDialog(companyId = companyId, ponPorts = noc.ponPorts, initial = editingSplitter, onDismiss = { showSplitterDialog = false }) {
            viewModel.nocSaveSplitter(it); showSplitterDialog = false
        }
    }
    if (showBoxDialog) {
        AddEditDistributionBoxDialog(companyId = companyId, ponPorts = noc.ponPorts, splitters = noc.splitters, initial = editingBox, onDismiss = { showBoxDialog = false }) {
            viewModel.nocSaveDistributionBox(it); showBoxDialog = false
        }
    }
    if (showOnuDialog) {
        AddEditOnuDialog(
            companyId = companyId,
            olts = noc.olts,
            ponPorts = noc.ponPorts,
            boxes = noc.distributionBoxes,
            subscribers = state.subscribers,
            initial = editingOnu,
            onDismiss = { showOnuDialog = false }
        ) {
            viewModel.nocSaveOnu(it); showOnuDialog = false
        }
    }
}

@Composable
private fun CapabilityTag(label: String, supported: Boolean) {
    StatusPill(
        text = if (supported) "✓ $label" else "✕ $label",
        color = if (supported) EmeraldSecondary else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun OpticalHistoryChart(
    samples: List<OpticalReadingSample>,
    lineColor: Color
) {
    val values = samples.map { it.rxPowerDbm.toFloat() }
    val minV = (values.minOrNull() ?: -30f) - 1f
    val maxV = (values.maxOrNull() ?: -15f) + 1f
    Canvas(modifier = Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)).padding(6.dp)) {
        val stepX = size.width / (values.size - 1).coerceAtLeast(1)
        val path = Path()
        values.forEachIndexed { idx, v ->
            val x = idx * stepX
            val norm = (v - minV) / (maxV - minV).coerceAtLeast(0.1f)
            val y = size.height - norm * size.height
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path = path, color = lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))
        values.forEachIndexed { idx, v ->
            val x = idx * stepX
            val norm = (v - minV) / (maxV - minV).coerceAtLeast(0.1f)
            val y = size.height - norm * size.height
            drawCircle(color = lineColor, radius = 5f, center = Offset(x, y))
        }
    }
}
