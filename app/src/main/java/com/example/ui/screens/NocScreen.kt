package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.PowerOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.data.model.TeamMember
import com.example.noc.model.NocDirectionalLink
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocOutage
import com.example.noc.model.NocPop
import com.example.noc.model.NocRegion
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.OutageConfidenceLevel
import com.example.noc.model.OutageSeverity
import com.example.noc.model.OutageStatus
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.TunnelStatus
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
fun NocScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit,
    onOpenFiber: () -> Unit = {},
    onOpenTowerBuilder: () -> Unit = {},
    onOpenIntelligence: () -> Unit = {}
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 Hierarchy, 1 Topology & RCA, 2 PPPoE, 3 Collectors & Adapters
    var selectedSiteId by remember { mutableStateOf<String?>(null) }
    var sessionFilter by remember { mutableStateOf<PppoeSessionStatus?>(null) }

    var editingRegion by remember { mutableStateOf<NocRegion?>(null) }
    var showRegionDialog by remember { mutableStateOf(false) }
    var editingPop by remember { mutableStateOf<NocPop?>(null) }
    var showPopDialog by remember { mutableStateOf(false) }
    var editingSite by remember { mutableStateOf<NocSite?>(null) }
    var showSiteDialog by remember { mutableStateOf(false) }
    var editingSector by remember { mutableStateOf<NocSector?>(null) }
    var showSectorDialog by remember { mutableStateOf(false) }
    var editingLink by remember { mutableStateOf<NocDirectionalLink?>(null) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var editingNode by remember { mutableStateOf<NocNode?>(null) }
    var showNodeDialog by remember { mutableStateOf(false) }
    var cpeFetchNode by remember { mutableStateOf<NocNode?>(null) }
    var ticketOutage by remember { mutableStateOf<NocOutage?>(null) }
    var showSafeDiag by remember { mutableStateOf(false) }

    val noc = state.noc
    val companyId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id ?: "comp_noor"
    val isLiveMode = noc.workspaceMode == NocWorkspaceMode.LIVE_PERSISTENT
    if (showSafeDiag) {
        SafeDiagnosticsDialog(onDismiss = { showSafeDiag = false }) { target, approved, allowlist ->
            viewModel.nocRunSafeDiagnostic(target, approved, allowlist)
        }
    }
    val openOutages = noc.outages.filter { it.status != OutageStatus.RESOLVED }
    val activeSessions = noc.sessions.count { it.status == PppoeSessionStatus.ACTIVE }
    val affectedSubs = openOutages.sumOf { it.affectedSubscribersCount }
    val rootFailures = noc.nodes.count { it.state == NocNodeState.OFFLINE }
    val symptomNodes = noc.nodes.count { it.state == NocNodeState.UNREACHABLE_PARENT }
    val unknownNodes = noc.nodes.count { it.state == NocNodeState.AGENT_DISCONNECTED || it.state == NocNodeState.UNKNOWN }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("مركز عمليات الشبكة NOC", "Network Operations Center"),
                subtitle = if (isLiveMode) tr("بيانات فعلية محفوظة (Room)", "Live Persistent Engine") else tr("وضع المحاكاة التجريبية المعزول", "Synthetic Demo Sandbox"),
                onBack = onBack,
                actions = {
                    if (noc.isProbeSweepRunning) {
                        CompactOutlinedButton(
                            text = tr("إيقاف", "Stop"),
                            icon = Icons.Filled.WarningAmber,
                            contentColor = CoralDanger,
                            onClick = { viewModel.nocCancelSweep() },
                            modifier = Modifier.testTag("noc_stop_sweep_topbar_btn")
                        )
                    } else {
                        CompactOutlinedButton(
                            text = tr("فحص شامل", "Sweep"),
                            icon = Icons.Filled.NetworkPing,
                            enabled = state.rolePermissions.canRunNetworkProbes,
                            onClick = { viewModel.nocRunBoundedSweep() },
                            modifier = Modifier.testTag("noc_sweep_btn")
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    if (!isLiveMode) {
                        CompactOutlinedButton(
                            text = tr("ضبط", "Reset"),
                            icon = Icons.Filled.Refresh,
                            enabled = state.rolePermissions.canManageNocTopology,
                            onClick = { viewModel.nocResetSyntheticDemo() }
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    CompactButton(
                        text = tr("برج", "Site"),
                        icon = Icons.Filled.Add,
                        enabled = state.rolePermissions.canManageNocTopology,
                        onClick = { editingSite = null; showSiteDialog = true },
                        modifier = Modifier.testTag("noc_add_site_btn")
                    )
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).testTag("noc_screen")) {
            ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text(tr("الأبراج والروابط", "Towers & Hierarchy"), maxLines = 1, softWrap = false) })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(tr("الطوبولوجيا والأعطال (${openOutages.size})", "Topology & RCA (${openOutages.size})"), maxLines = 1, softWrap = false) })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text(tr("جلسات PPPoE (${noc.sessions.size})", "PPPoE / RADIUS (${noc.sessions.size})"), maxLines = 1, softWrap = false) })
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text(tr("الجامعات و SNMP و VPN", "Collectors & Adapters"), maxLines = 1, softWrap = false) })
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("noc_lazy_list"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Workspace Isolation Banner & Switcher
                item {
                    ErpCard(
                        modifier = Modifier.fillMaxWidth(),
                        accentColor = if (isLiveMode) EmeraldSecondary else AmberWarning,
                        contentPadding = PaddingValues(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                imageVector = if (isLiveMode) Icons.Filled.Storage else Icons.Filled.Science,
                                contentDescription = null,
                                tint = if (isLiveMode) EmeraldSecondary else AmberWarning,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isLiveMode) tr("الشبكة الفعلية المحفوظة (معزولة لكل شركة)", "LIVE PERSISTENT NOC (Company-Isolated)")
                                    else tr("وضع المحاكاة التجريبية (معزول عن الإنتاج)", "SYNTHETIC TELEMETRY SANDBOX"),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isLiveMode) EmeraldSecondary else AmberWarning
                                )
                                Text(
                                    text = if (isLiveMode) tr("يتم حفظ الأبراج والروابط والعقد وبيانات Keystore والقياسات في Room مع تمييز حداثة البيانات.", "Stores towers, links, dependencies & encrypted credentials in Room with explicit freshness badges.")
                                    else tr("بيانات تجريبية معزولة لاختبار RCA وعدّادات RADIUS دون خلطها مع الشبكة الفعلية.", "Isolated synthetic topology & RADIUS counters; never mixed into production Room tables."),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = isLiveMode,
                                onClick = { viewModel.nocSetWorkspaceMode(NocWorkspaceMode.LIVE_PERSISTENT) },
                                label = { Text(tr("الوضع الفعلي (Room)", "Live Persistent"), maxLines = 1, softWrap = false) },
                                modifier = Modifier.testTag("noc_mode_live_chip")
                            )
                            FilterChip(
                                selected = !isLiveMode,
                                onClick = { viewModel.nocSetWorkspaceMode(NocWorkspaceMode.SYNTHETIC_DEMO) },
                                label = { Text(tr("وضع المحاكاة", "Synthetic Demo"), maxLines = 1, softWrap = false) },
                                modifier = Modifier.testTag("noc_mode_demo_chip")
                            )
                            FilterChip(
                                selected = false,
                                onClick = { showSafeDiag = true },
                                label = { Text(tr("تشخيص آمن", "Safe Diagnostic"), maxLines = 1, softWrap = false) },
                                modifier = Modifier.testTag("noc_safe_diag_chip")
                            )
                        }
                    }
                }

                when (selectedTab) {
                    0 -> {
                        item {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                KpiTile(
                                    title = tr("الأبراج والروابط", "Towers & Links"),
                                    value = "${noc.sites.size} / ${noc.directionalLinks.size}",
                                    icon = Icons.Filled.CellTower,
                                    tint = CyanPrimary,
                                    subtitle = tr("${noc.sectors.size} سكتور · ${noc.regions.size} مناطق", "${noc.sectors.size} sectors · ${noc.regions.size} reg"),
                                    testTag = "noc_kpi_sites",
                                    modifier = Modifier.weight(1f)
                                )
                                KpiTile(
                                    title = tr("جلسات PPPoE", "PPPoE Sessions"),
                                    value = "$activeSessions / ${noc.sessions.size}",
                                    icon = Icons.Filled.Hub,
                                    tint = EmeraldSecondary,
                                    subtitle = tr("روابط مشتركين: ${noc.subscriberBindings.size}", "Bindings: ${noc.subscriberBindings.size}"),
                                    testTag = "noc_kpi_sessions",
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedTab = 2 }
                                )
                            }
                        }
                        item {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                KpiTile(
                                    title = tr("الأعطال الجذرية", "Root Outages"),
                                    value = "${openOutages.size}",
                                    icon = Icons.Filled.WarningAmber,
                                    tint = if (openOutages.isEmpty()) EmeraldSecondary else CoralDanger,
                                    subtitle = tr("جذر: $rootFailures · عرض: $symptomNodes", "Root: $rootFailures · Sym: $symptomNodes"),
                                    testTag = "noc_kpi_outages",
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedTab = 1 }
                                )
                                KpiTile(
                                    title = tr("المشتركون المتأثرون", "Impacted Subs"),
                                    value = "$affectedSubs",
                                    icon = Icons.Filled.Router,
                                    tint = if (affectedSubs > 0) AmberWarning else EmeraldSecondary,
                                    subtitle = tr("مجهول: $unknownNodes", "Unknown: $unknownNodes"),
                                    testTag = "noc_kpi_impacted",
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedTab = 1 }
                                )
                            }
                        }

                        // Quick Creation Actions Bar
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                                Text(tr("إدارة البنية التحتية الهرمية", "Infrastructure Management"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    CompactButton(
                                        text = tr("الألياف OLT/ODN (${noc.olts.size})", "Fiber OLT (${noc.olts.size})"),
                                        icon = Icons.Filled.Lan,
                                        onClick = onOpenFiber,
                                        containerColor = VioletTertiary,
                                        modifier = Modifier.testTag("noc_open_fiber_btn")
                                    )
                                    CompactButton(
                                        text = tr("منشئ الأبراج (${noc.towerPlacements.size})", "Tower Builder (${noc.towerPlacements.size})"),
                                        icon = Icons.Filled.CellTower,
                                        onClick = onOpenTowerBuilder,
                                        containerColor = CyanPrimary,
                                        modifier = Modifier.testTag("noc_open_tower_builder_btn")
                                    )
                                    CompactButton(
                                        text = tr("الذكاء والمراقبة (${noc.alertRecords.size})", "Ops Intelligence"),
                                        icon = Icons.Filled.WarningAmber,
                                        onClick = onOpenIntelligence,
                                        containerColor = EmeraldSecondary,
                                        modifier = Modifier.testTag("noc_open_intelligence_btn")
                                    )
                                    CompactOutlinedButton(text = tr("+ منطقة", "+ Region"), enabled = state.rolePermissions.canManageNocTopology, onClick = { editingRegion = null; showRegionDialog = true })
                                    CompactOutlinedButton(text = tr("+ POP", "+ POP"), enabled = state.rolePermissions.canManageNocTopology, onClick = { editingPop = null; showPopDialog = true })
                                    CompactOutlinedButton(text = tr("+ برج", "+ Tower"), enabled = state.rolePermissions.canManageNocTopology, onClick = { editingSite = null; showSiteDialog = true })
                                    CompactOutlinedButton(text = tr("+ سكتور", "+ Sector"), enabled = state.rolePermissions.canManageNocTopology && noc.sites.isNotEmpty(), onClick = { editingSector = null; showSectorDialog = true })
                                    CompactOutlinedButton(text = tr("+ رابط اتجاهي", "+ Link"), enabled = state.rolePermissions.canManageNocTopology && noc.sites.isNotEmpty(), onClick = { editingLink = null; showLinkDialog = true })
                                    CompactOutlinedButton(text = tr("+ عقدة جهاز", "+ Node"), enabled = state.rolePermissions.canManageNocTopology && noc.sites.isNotEmpty(), onClick = { editingNode = null; showNodeDialog = true })
                                }
                            }
                        }

                        if (noc.regions.isNotEmpty() || noc.pops.isNotEmpty()) {
                            item { SectionHeader(title = tr("المناطق ونقاط التوزيع (Regions & POPs)", "Regions & POPs")) }
                            items(noc.regions, key = { "reg_${it.id}" }) { reg ->
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = VioletTertiary, contentPadding = PaddingValues(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${reg.name} (${reg.code})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            val popCnt = noc.pops.count { it.regionId == reg.id }
                                            val siteCnt = noc.sites.count { it.regionId == reg.id }
                                            Text(tr("$popCnt POP · $siteCnt أبراج", "$popCnt POPs · $siteCnt sites"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (state.rolePermissions.canManageNocTopology) {
                                            IconButton(onClick = { editingRegion = reg; showRegionDialog = true }, modifier = Modifier.size(34.dp)) {
                                                Icon(Icons.Filled.Edit, contentDescription = tr("تعديل", "Edit"), modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(onClick = { viewModel.nocDeleteRegion(reg.id) }, modifier = Modifier.size(34.dp)) {
                                                Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                            items(noc.pops, key = { "pop_${it.id}" }) { pop ->
                                val regName = noc.regions.firstOrNull { it.id == pop.regionId }?.name ?: tr("عام", "General")
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary, contentPadding = PaddingValues(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${pop.name} (${pop.code})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            Text("$regName · ${pop.address.ifBlank { "POP" }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (state.rolePermissions.canManageNocTopology) {
                                            IconButton(onClick = { editingPop = pop; showPopDialog = true }, modifier = Modifier.size(34.dp)) {
                                                Icon(Icons.Filled.Edit, contentDescription = tr("تعديل", "Edit"), modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(onClick = { viewModel.nocDeletePop(pop.id) }, modifier = Modifier.size(34.dp)) {
                                                Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (noc.directionalLinks.isNotEmpty()) {
                            item { SectionHeader(title = tr("الروابط الاتجاهية بين الأبراج (Directional Links)", "Directional Tower Links")) }
                            items(noc.directionalLinks, key = { "lnk_${it.id}" }) { link ->
                                val fromCode = noc.sites.firstOrNull { it.id == link.fromSiteId }?.code ?: link.fromSiteId
                                val toCode = noc.sites.firstOrNull { it.id == link.toSiteId }?.code ?: link.toSiteId
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = EmeraldSecondary, contentPadding = PaddingValues(10.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                            Icon(Icons.Filled.SyncAlt, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Column {
                                                Text("${link.label}: $fromCode → $toCode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                Text("${link.linkType.labelAr} · ${link.azimuthDeg}° · ${link.distanceMeters}m · ${link.capacityMbps}Mbps", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        DataFreshnessBadge(link.freshness)
                                        if (state.rolePermissions.canManageNocTopology) {
                                            IconButton(onClick = { editingLink = link; showLinkDialog = true }, modifier = Modifier.size(32.dp)) {
                                                Icon(Icons.Filled.Edit, contentDescription = tr("تعديل", "Edit"), modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(onClick = { viewModel.nocDeleteDirectionalLink(link.id) }, modifier = Modifier.size(32.dp)) {
                                                Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item { SectionHeader(title = tr("الأبراج والقطاعات والطاقة (${noc.sites.size})", "Towers, Sectors & UPS Power")) }
                        if (noc.sites.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.CellTower,
                                    title = tr("لا توجد أبراج مضافة بعد", "No Live Towers Configured"),
                                    description = tr("أضف أول برج أو راوتر من الأزرار أعلاه، أو انتقل مؤقتاً إلى وضع المحاكاة لاستعراض الطوبولوجيا.", "Add your first tower or switch to Synthetic Demo to explore."),
                                    actionText = tr("إضافة برج", "Add Tower"),
                                    onAction = { editingSite = null; showSiteDialog = true }
                                )
                            }
                        } else {
                            items(noc.sites, key = { it.id }) { site ->
                                val siteSectors = noc.sectors.filter { it.siteId == site.id }
                                val siteNodes = noc.nodes.filter { it.siteId == site.id }
                                val siteSessions = noc.sessions.count { it.siteId == site.id && it.status == PppoeSessionStatus.ACTIVE }
                                val siteBoundSubs = noc.subscriberBindings.count { it.siteId == site.id }
                                val mainNode = siteNodes.firstOrNull()
                                val mainHistory = noc.telemetryHistory.filter { it.nodeId == mainNode?.id }
                                val siteDown = siteNodes.any { it.state == NocNodeState.OFFLINE || it.state == NocNodeState.UNREACHABLE_PARENT }
                                val accent = when {
                                    site.agentStatus == TunnelStatus.DISCONNECTED -> VioletTertiary
                                    siteDown -> CoralDanger
                                    !site.gridPowerOn -> AmberWarning
                                    else -> EmeraldSecondary
                                }

                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = accent) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(site.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${site.code} · ${site.area}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        DataFreshnessBadge(site.freshness)
                                        if (isLiveMode && state.rolePermissions.canManageNocTopology) {
                                            IconButton(onClick = { editingSite = site; showSiteDialog = true }, modifier = Modifier.size(32.dp)) {
                                                Icon(Icons.Filled.Edit, contentDescription = tr("تعديل البرج", "Edit Site"), modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(tr("عقد: ${siteNodes.size}", "Nodes: ${siteNodes.size}"), style = MaterialTheme.typography.labelSmall)
                                        Text(tr("سكترات: ${siteSectors.size}", "Sectors: ${siteSectors.size}"), style = MaterialTheme.typography.labelSmall)
                                        Text(tr("جلسات: $siteSessions · مشتركين: $siteBoundSubs", "Sessions: $siteSessions · Subs: $siteBoundSubs"), style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                                        if (site.upsSupported) {
                                            Text(tr("UPS: ${site.upsBatteryPct}%", "UPS: ${site.upsBatteryPct}%"), style = MaterialTheme.typography.labelSmall, color = if (site.upsBatteryPct <= 20) CoralDanger else EmeraldSecondary)
                                        }
                                    }
                                    if (mainHistory.size >= 2) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        TelemetrySparkline(points = mainHistory, lineColor = CyanPrimary)
                                    }
                                    if (siteSectors.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            siteSectors.forEach { sec ->
                                                val secSubCount = noc.subscriberBindings.count { it.sectorId == sec.id }
                                                StatusPill(text = "${sec.name} (${secSubCount})", color = CyanPrimary)
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        CompactOutlinedButton(
                                            text = if (!site.gridPowerOn && site.upsBatteryPct <= 0) tr("استعادة الطاقة", "Restore Power") else tr("اختبار انقطاع طاقة", "Power Test"),
                                            icon = if (!site.gridPowerOn && site.upsBatteryPct <= 0) Icons.Filled.BatteryChargingFull else Icons.Filled.PowerOff,
                                            enabled = state.rolePermissions.canManageNocTopology,
                                            onClick = { viewModel.nocToggleSitePowerOutage(site.id) },
                                            contentColor = if (!site.gridPowerOn && site.upsBatteryPct <= 0) EmeraldSecondary else CoralDanger
                                        )
                                        CompactOutlinedButton(
                                            text = tr("الطوبولوجيا", "Topology"),
                                            icon = Icons.Filled.AccountTree,
                                            onClick = { selectedSiteId = site.id; selectedTab = 1 }
                                        )
                                        if (isLiveMode && state.rolePermissions.canManageNocTopology) {
                                            CompactOutlinedButton(
                                                text = tr("حذف", "Delete"),
                                                icon = Icons.Filled.Delete,
                                                onClick = { viewModel.nocDeleteSite(site.id) },
                                                contentColor = CoralDanger
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        item {
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = selectedSiteId == null, onClick = { selectedSiteId = null }, label = { Text(tr("كل المواقع", "All Sites"), maxLines = 1, softWrap = false) })
                                noc.sites.forEach { s ->
                                    FilterChip(selected = selectedSiteId == s.id, onClick = { selectedSiteId = s.id }, label = { Text(s.code, maxLines = 1, softWrap = false) })
                                }
                            }
                        }

                        item { SectionHeader(title = tr("تحليل السبب الجذري والأعطال (RCA)", "Root Cause Analysis & Outages")) }
                        if (noc.outages.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.CheckCircle,
                                    title = tr("الشبكة مستقرة", "No Active Outages"),
                                    description = tr("اضغط على أي عقدة في الرسم الشجري لاختبار الأعطال أو تعديل التبعية.", "Tap any node below to probe or test dependency RCA.")
                                )
                            }
                        } else {
                            items(noc.outages, key = { it.id }) { out ->
                                val sevColor = when (out.status) {
                                    OutageStatus.RESOLVED -> EmeraldSecondary
                                    else -> when (out.severity) {
                                        OutageSeverity.CRITICAL -> CoralDanger
                                        OutageSeverity.WARNING -> AmberWarning
                                        OutageSeverity.INFO -> CyanPrimary
                                    }
                                }
                                val incRecord = noc.incidentLinks.firstOrNull { it.outageId == out.id }
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = sevColor) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(out.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${out.siteName} · ${out.targetType.labelAr} · ثقة RCA: ${out.confidencePct}% (${out.confidenceLevel.labelAr})",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        StatusPill(text = out.status.labelAr, color = sevColor)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(out.probableCause, style = MaterialTheme.typography.bodySmall)
                                    if (out.confidenceLevel == OutageConfidenceLevel.INSUFFICIENT_EVIDENCE && out.measurementSufficiencyNote.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = out.measurementSufficiencyNote,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AmberWarning,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusPill(tr("المتأثرون: ${out.affectedSubscribersCount}", "Subs: ${out.affectedSubscribersCount}"), CoralDanger)
                                        if (!out.linkedTaskId.isNullOrBlank()) {
                                            StatusPill(
                                                tr("مهمة: ${incRecord?.assigneeName ?: out.linkedTaskId}", "Task: ${incRecord?.assigneeName ?: out.linkedTaskId}"),
                                                CyanPrimary
                                            )
                                        }
                                        if (out.notificationIds.isNotEmpty()) {
                                            StatusPill(tr("إشعارات: ${out.notificationIds.size}", "Notifs: ${out.notificationIds.size}"), VioletTertiary)
                                        }
                                        if (out.status != OutageStatus.RESOLVED) {
                                            if (out.status == OutageStatus.OPEN) CompactOutlinedButton(
                                                text = tr("استلام", "Ack"),
                                                enabled = state.rolePermissions.canManageNocTopology || state.rolePermissions.canManageFieldTasks,
                                                onClick = { viewModel.nocAcknowledgeOutage(out.id) }
                                            )
                                            if (out.linkedTaskId.isNullOrBlank()) CompactOutlinedButton(
                                                text = tr("تذكرة فني", "Dispatch"),
                                                icon = Icons.Filled.Engineering,
                                                enabled = state.rolePermissions.canManageFieldTasks || state.rolePermissions.canManageNocTopology,
                                                onClick = { ticketOutage = out }
                                            )
                                            CompactButton(
                                                text = tr("حل", "Resolve"),
                                                enabled = state.rolePermissions.canManageNocTopology || state.rolePermissions.canManageFieldTasks,
                                                onClick = { viewModel.nocResolveOutage(out.id) },
                                                containerColor = EmeraldSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        val shownNodes = if (selectedSiteId == null) noc.nodes else noc.nodes.filter { it.siteId == selectedSiteId }
                        item {
                            NocInteractiveTopologyGraph(
                                nodes = shownNodes,
                                directionalLinks = noc.directionalLinks,
                                onProbeNode = { if (state.rolePermissions.canRunNetworkProbes) viewModel.nocProbeNodeLan(it) },
                                onEditNode = { if (state.rolePermissions.canManageNocTopology) { editingNode = it; showNodeDialog = true } },
                                onToggleOutage = { if (state.rolePermissions.canManageNocTopology) viewModel.nocToggleNodeOutage(it.id) },
                                onFetchCpe = { cpeFetchNode = it },
                                cpeFetchEnabled = state.rolePermissions.canManageNocTopology || state.rolePermissions.canManageCompanySettings,
                                snapshot = noc,
                                companyName = state.activeCompany?.name ?: ""
                            )
                        }

                        item {
                            SectionHeader(
                                title = tr("تفاصيل العقد والتبعية (${shownNodes.size})", "Node Dependency List"),
                                actionLabel = if (isLiveMode && noc.sites.isNotEmpty() && state.rolePermissions.canManageNocTopology) tr("+ عقدة", "+ Node") else null,
                                onActionClick = { editingNode = null; showNodeDialog = true }
                            )
                        }
                        items(shownNodes, key = { it.id }) { node ->
                            TopologyNodeCard(
                                node = node,
                                parentName = noc.nodes.firstOrNull { it.id == node.parentNodeId }?.name,
                                history = noc.telemetryHistory.filter { it.nodeId == node.id },
                                isLiveMode = isLiveMode,
                                canManageTopology = state.rolePermissions.canManageNocTopology,
                                canRunProbe = state.rolePermissions.canRunNetworkProbes,
                                onEdit = { editingNode = node; showNodeDialog = true },
                                onDelete = { viewModel.nocDeleteNode(node.id) },
                                viewModel = viewModel
                            )
                        }
                    }

                    2 -> nocSessionsTabContent(state = state, viewModel = viewModel, sessionFilter = sessionFilter, onSelectFilter = { sessionFilter = it })
                    else -> nocTunnelsAndAdaptersTabContent(state = state, viewModel = viewModel)
                }
            }
        }
    }

    if (showRegionDialog) {
        AddEditRegionDialog(companyId = companyId, initial = editingRegion, onDismiss = { showRegionDialog = false }) {
            viewModel.nocSaveRegion(it); showRegionDialog = false
        }
    }
    if (showPopDialog) {
        AddEditPopDialog(companyId = companyId, regions = noc.regions, initial = editingPop, onDismiss = { showPopDialog = false }) {
            viewModel.nocSavePop(it); showPopDialog = false
        }
    }
    if (showSiteDialog) {
        AddEditSiteDialog(companyId = companyId, regions = noc.regions, pops = noc.pops, initial = editingSite, onDismiss = { showSiteDialog = false }) {
            viewModel.nocSaveSite(it); showSiteDialog = false
        }
    }
    if (showSectorDialog) {
        AddEditSectorDialog(companyId = companyId, sites = noc.sites, nodes = noc.nodes, initial = editingSector, onDismiss = { showSectorDialog = false }) {
            viewModel.nocSaveSector(it); showSectorDialog = false
        }
    }
    if (showLinkDialog) {
        AddEditDirectionalLinkDialog(companyId = companyId, sites = noc.sites, nodes = noc.nodes, initial = editingLink, onDismiss = { showLinkDialog = false }) {
            viewModel.nocSaveDirectionalLink(it); showLinkDialog = false
        }
    }
    cpeFetchNode?.let { node ->
        CpeFetchDialog(
            state = state,
            companyId = node.companyId,
            label = node.name,
            host = node.ipAddress,
            vendorLabel = node.vendor,
            modelLabel = node.firmwareVersion,
            onFetch = { profileId, approved -> viewModel.nocFetchCpeForNode(node.id, profileId, approved) },
            onClearResult = { viewModel.nocClearCpeFetch() },
            onDismiss = { cpeFetchNode = null }
        )
    }
    if (showNodeDialog) {
        AddEditNocNodeDialog(companyId = companyId, sites = noc.sites, sectors = noc.sectors, existingNodes = noc.nodes, erpDevices = state.networkDevices, initial = editingNode, onDismiss = { showNodeDialog = false }) {
            viewModel.nocSaveNode(it); showNodeDialog = false
        }
    }
    ticketOutage?.let { out ->
        DispatchTicketDialog(outage = out, teamMembers = state.teamMembers, onDismiss = { ticketOutage = null }) { member ->
            viewModel.nocCreateTicketFromOutage(out, member); ticketOutage = null
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopologyNodeCard(
    node: NocNode,
    parentName: String?,
    history: List<com.example.noc.model.TelemetryPoint>,
    isLiveMode: Boolean,
    canManageTopology: Boolean,
    canRunProbe: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    viewModel: MainErpViewModel
) {
    val stateColor = when (node.state) {
        NocNodeState.ONLINE -> EmeraldSecondary
        NocNodeState.DEGRADED -> AmberWarning
        NocNodeState.OFFLINE -> CoralDanger
        NocNodeState.UNREACHABLE_PARENT -> AmberWarning
        NocNodeState.AGENT_DISCONNECTED, NocNodeState.UNKNOWN -> VioletTertiary
    }
    ErpCard(modifier = Modifier.fillMaxWidth().padding(start = if (node.parentNodeId == null) 0.dp else 10.dp), accentColor = stateColor) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(node.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${node.role.labelAr} · ${node.vendor} ${node.firmwareVersion} · ${node.ipAddress}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!parentName.isNullOrBlank()) Text(tr("يتبع: $parentName", "Upstream: $parentName"), style = MaterialTheme.typography.labelSmall, color = CyanPrimary, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                StatusPill(text = node.state.labelAr, color = stateColor)
                // Phase 7B.1: repeated unreachable alone does NOT prove physical failure — OFFLINE
                // is an operational state; physical confirmation needs parent/agent corroboration.
                when (node.state) {
                    NocNodeState.DEGRADED -> StatusPill(text = tr("مشتبه - يحتاج إعادة فحص", "Suspected - re-probe"), color = AmberWarning)
                    NocNodeState.OFFLINE -> StatusPill(text = tr("غير قابل للوصول متكرراً — مشتبه، يحتاج تأكيداً", "Repeated unreachable — suspected, needs corroboration"), color = CoralDanger)
                    else -> Unit
                }
                DataFreshnessBadge(node.freshness)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("CPU ${node.cpuPct}%", style = MaterialTheme.typography.labelSmall)
            Text("Temp ${node.temperatureC}°C", style = MaterialTheme.typography.labelSmall)
            Text("Ping ${node.latencyMs}ms", style = MaterialTheme.typography.labelSmall)
            Text("Fail ${node.consecutiveFailures}", style = MaterialTheme.typography.labelSmall, color = if (node.consecutiveFailures > 0) CoralDanger else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (history.size >= 2) {
            Spacer(modifier = Modifier.height(4.dp))
            TelemetrySparkline(points = history, lineColor = stateColor)
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactOutlinedButton(text = tr("فحص حي", "Live Probe"), icon = Icons.Filled.NetworkPing, enabled = canRunProbe, onClick = { viewModel.nocProbeNodeLan(node) })
            CompactOutlinedButton(
                text = if (node.rawReachable) tr("اختبار عطل", "Test Fail") else tr("استعادة", "Restore"),
                icon = if (node.rawReachable) Icons.Filled.ElectricBolt else Icons.Filled.CheckCircle,
                enabled = canManageTopology,
                onClick = { viewModel.nocToggleNodeOutage(node.id) },
                contentColor = if (node.rawReachable) CoralDanger else EmeraldSecondary
            )
            if (isLiveMode && canManageTopology) {
                CompactOutlinedButton(text = tr("تعديل", "Edit"), icon = Icons.Filled.Edit, onClick = onEdit)
                CompactOutlinedButton(text = tr("حذف", "Del"), icon = Icons.Filled.Delete, onClick = onDelete, contentColor = CoralDanger)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DispatchTicketDialog(
    outage: NocOutage,
    teamMembers: List<TeamMember>,
    onDismiss: () -> Unit,
    onCreate: (TeamMember?) -> Unit
) {
    var selectedMember by remember { mutableStateOf(teamMembers.firstOrNull()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تعيين فني لصيانة العطل", "Assign Maintenance Technician"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${outage.title}\n${outage.probableCause}", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    teamMembers.forEach { member ->
                        FilterChip(selected = selectedMember?.id == member.id, onClick = { selectedMember = member }, label = { Text(member.name, maxLines = 1, softWrap = false) })
                    }
                    FilterChip(selected = selectedMember == null, onClick = { selectedMember = null }, label = { Text(tr("بدون تعيين", "Unassigned"), maxLines = 1, softWrap = false) })
                }
            }
        },
        confirmButton = { Button(onClick = { onCreate(selectedMember) }) { Text(tr("إنشاء التذكرة", "Create Ticket")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}
