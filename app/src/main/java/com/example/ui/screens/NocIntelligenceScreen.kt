package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.example.core.utils.formatDateTime
import com.example.core.utils.tr
import com.example.data.model.TeamMember
import com.example.noc.model.AlertLifecycleState
import com.example.noc.model.AlertRecord
import com.example.noc.model.AlertSeverity
import com.example.noc.model.HealthGrade
import com.example.noc.model.MaintenanceWindow
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.KpiTile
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NocIntelligenceScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit,
    initialTab: Int = 0
) {
    var selectedTab by remember { mutableIntStateOf(initialTab) }
    var escalateTarget by remember { mutableStateOf<AlertRecord?>(null) }
    var showAddWindowDialog by remember { mutableStateOf(false) }

    val noc = state.noc
    val companyId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id ?: "comp_noor"
    val health = noc.healthSummary
    val activeAlertsCount = noc.alertRecords.count { it.state != AlertLifecycleState.RESOLVED }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("ذكاء العمليات والمراقبة NOC", "Operations Intelligence & Automation"),
                subtitle = state.activeCompany?.name ?: "",
                onBack = onBack,
                actions = {
                    CompactOutlinedButton(
                        text = tr("مزامنة التنبيهات", "Sync Alerts"),
                        icon = Icons.Filled.Refresh,
                        onClick = { viewModel.nocSyncAlerts() },
                        modifier = Modifier.testTag("sync_alerts_btn")
                    )
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).testTag("noc_intelligence_screen")) {
            ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text(tr("الصحة والسعة", "Health & Capacity"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("intel_tab_0"))
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(tr("التنبيهات ($activeAlertsCount)", "Alerts ($activeAlertsCount)"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("intel_tab_1"))
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text(tr("ملفات المراقبة", "Monitoring"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("intel_tab_2"))
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text(tr("التحليلات التاريخية", "Analytics"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("intel_tab_3"))
                Tab(selected = selectedTab == 4, onClick = { selectedTab = 4 }, text = { Text(tr("النسخ الاحتياطي", "Backup & Restore"), maxLines = 1, softWrap = false) }, modifier = Modifier.testTag("intel_tab_4"))
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("noc_intelligence_list"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (selectedTab) {
                    0 -> {
                        item {
                            val overallCol = gradeColor(health.overallGrade)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                KpiTile(
                                    title = tr("صحة الشبكة", "Network Health"),
                                    value = health.overallScorePct?.let { "$it%" } ?: tr("غير مقاس", "N/A"),
                                    icon = Icons.Filled.CheckCircle,
                                    tint = overallCol,
                                    subtitle = health.overallGrade.labelAr,
                                    testTag = "intel_kpi_health",
                                    modifier = Modifier.weight(1f)
                                )
                                KpiTile(
                                    title = tr("تغطية القياس", "Signal Coverage"),
                                    value = "${health.measuredCoveragePct}%",
                                    icon = Icons.Filled.Warning,
                                    tint = CyanPrimary,
                                    subtitle = tr("${health.assessments.size} عناصر مقيمة", "${health.assessments.size} targets"),
                                    testTag = "intel_kpi_coverage",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        if (health.incompleteCoverageNotes.isNotEmpty()) {
                            item {
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = AmberWarning) {
                                    Text(tr("نقص القياسات المصرّح به:", "Declared Missing Measurements:"), fontWeight = FontWeight.Bold, color = AmberWarning)
                                    health.incompleteCoverageNotes.take(5).forEach { note ->
                                        Text("• $note", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }

                        item { SectionHeader(tr("تقييم صحة الأهداف", "Target Health Assessments")) }
                        items(health.assessments, key = { "${it.targetType.name}_${it.targetId}" }) { item ->
                            val col = gradeColor(item.grade)
                            ErpCard(modifier = Modifier.fillMaxWidth().testTag("health_card_${item.targetId}"), accentColor = col) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${item.targetName} (${item.targetType.labelAr})", fontWeight = FontWeight.Bold)
                                        Text(item.explanation, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        StatusPill(text = item.scorePct?.let { "$it% ${item.grade.labelEn}" } ?: item.grade.labelEn, color = col)
                                        DataFreshnessBadge(item.freshness)
                                    }
                                }
                                if (item.missingSignals.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("Missing: ${item.missingSignals.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                                }
                            }
                        }

                        item { SectionHeader(tr("استهلاك السعات (PON / Sectors / Boxes)", "Capacity Utilization")) }
                        items(health.capacityReports, key = { "${it.targetType.name}_${it.targetId}" }) { cap ->
                            val col = gradeColor(cap.grade)
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = col) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(cap.targetName, fontWeight = FontWeight.Bold)
                                    StatusPill(text = cap.utilizationPct?.let { "$it%" } ?: "N/A", color = col)
                                }
                                Text(cap.explanation, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                cap.utilizationPct?.let { pct ->
                                    Spacer(modifier = Modifier.height(4.dp))
                                    LinearProgressIndicator(
                                        progress = { (pct.toFloat() / 100f).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = col
                                    )
                                }
                            }
                        }
                    }

                    1 -> {
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("نوافذ الصيانة (${noc.maintenanceWindows.size})", "Maintenance Windows"), fontWeight = FontWeight.Bold)
                                    CompactButton(
                                        text = tr("إضافة نافذة", "Add Window"),
                                        icon = Icons.Filled.Add,
                                        onClick = { showAddWindowDialog = true },
                                        modifier = Modifier.testTag("add_maint_window_btn")
                                    )
                                }
                                noc.maintenanceWindows.forEach { win ->
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(win.title, fontWeight = FontWeight.SemiBold)
                                            Text("${formatDateTime(win.startsAtMillis)} → ${formatDateTime(win.endsAtMillis)}", style = MaterialTheme.typography.labelSmall)
                                        }
                                        IconButton(onClick = { viewModel.nocDeleteMaintenanceWindow(win.id) }) {
                                            Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger)
                                        }
                                    }
                                }
                            }
                        }

                        item { SectionHeader(tr("التنبيهات المستمرة (${noc.alertRecords.size})", "Persistent Alert Lifecycle")) }
                        items(noc.alertRecords, key = { it.id }) { alert ->
                            val sevCol = when (alert.severity) {
                                AlertSeverity.CRITICAL -> CoralDanger
                                AlertSeverity.WARNING -> AmberWarning
                                AlertSeverity.INFO -> CyanPrimary
                            }
                            ErpCard(modifier = Modifier.fillMaxWidth().testTag("alert_card_${alert.id}"), accentColor = sevCol) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${alert.targetName} · ${alert.targetType.labelAr}", fontWeight = FontWeight.Bold)
                                        Text(alert.summary, style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            tr(
                                                "التكرار: ${alert.occurrenceCount} | المكتوم: ${alert.suppressedCount} | الفني: ${alert.assigneeName ?: "غير معيّن"}",
                                                "Hits: ${alert.occurrenceCount} · Suppressed: ${alert.suppressedCount} · Tech: ${alert.assigneeName ?: "Unassigned"}"
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        StatusPill(text = alert.state.labelEn, color = sevCol)
                                        DataFreshnessBadge(alert.freshness)
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (alert.state == AlertLifecycleState.ACTIVE || alert.state == AlertLifecycleState.SUPPRESSED_DUPLICATE) {
                                        CompactOutlinedButton(text = tr("استلام", "Ack"), onClick = { viewModel.nocAcknowledgeAlert(alert.id) })
                                    }
                                    if (alert.state != AlertLifecycleState.RESOLVED) {
                                        CompactButton(
                                            text = tr("تصعيد وتعيين فني", "Escalate & Dispatch"),
                                            icon = Icons.Filled.NotificationsActive,
                                            onClick = { escalateTarget = alert }
                                        )
                                        CompactOutlinedButton(
                                            text = tr("إغلاق", "Resolve"),
                                            onClick = { viewModel.nocResolveAlert(alert.id) },
                                            contentColor = EmeraldSecondary
                                        )
                                    }
                                }
                            }
                        }

                        if (noc.alertTimeline.isNotEmpty()) {
                            item { SectionHeader(tr("الخط الزمني للتنبيهات", "Historical Alert Timeline")) }
                            items(noc.alertTimeline.take(20), key = { it.id }) { evt ->
                                ErpCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                                    Text("${evt.eventType} · ${evt.actor}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                    Text(evt.message, style = MaterialTheme.typography.bodySmall)
                                    Text(formatDateTime(evt.timestampMillis), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }

                    2 -> nocMonitoringProfilesTab(state, viewModel, companyId)
                    3 -> nocHistoricalAnalyticsTab(state)
                    else -> nocBackupRestoreTab(state, viewModel)
                }
            }
        }
    }

    escalateTarget?.let { alert ->
        var pickedTech by remember { mutableStateOf<TeamMember?>(state.teamMembers.firstOrNull()) }
        AlertDialog(
            onDismissRequest = { escalateTarget = null },
            title = { Text(tr("تصعيد التنبيه وتعيين فني", "Escalate Alert & Assign Technician")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(alert.summary, style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        state.teamMembers.forEach { m ->
                            FilterChip(selected = pickedTech?.id == m.id, onClick = { pickedTech = m }, label = { Text(m.name) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.nocEscalateAlertWithTask(alert, pickedTech)
                    escalateTarget = null
                }) { Text(tr("تصعيد وإصدار تذكرة", "Escalate & Create Task")) }
            },
            dismissButton = { TextButton(onClick = { escalateTarget = null }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showAddWindowDialog) {
        var title by remember { mutableStateOf("Scheduled Core Maintenance") }
        var durationHours by remember { mutableStateOf("2") }
        var reason by remember { mutableStateOf("Fiber splice / planned upgrade") }
        AlertDialog(
            onDismissRequest = { showAddWindowDialog = false },
            title = { Text(tr("إضافة نافذة صيانة", "Add Maintenance Window")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(tr("العنوان", "Title")) }, modifier = Modifier.fillMaxWidth())
                    NumberTextField(value = durationHours, onValueChange = { durationHours = it }, label = tr("المدة (ساعات)", "Duration (hours)"), allowDecimal = false)
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text(tr("السبب", "Reason")) }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(enabled = title.isNotBlank(), onClick = {
                    val now = System.currentTimeMillis()
                    val hrs = (durationHours.toLongOrNull() ?: 2L).coerceIn(1L, 168L)
                    viewModel.nocSaveMaintenanceWindow(
                        MaintenanceWindow(
                            id = "mw_${UUID.randomUUID().toString().take(8)}",
                            companyId = companyId,
                            title = title.trim(),
                            targetId = "*",
                            startsAtMillis = now,
                            endsAtMillis = now + hrs * 3_600_000L,
                            suppressAlerts = true,
                            reason = reason.trim()
                        )
                    )
                    showAddWindowDialog = false
                }) { Text(tr("حفظ", "Save")) }
            },
            dismissButton = { TextButton(onClick = { showAddWindowDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
}

private fun gradeColor(grade: HealthGrade) = when (grade) {
    HealthGrade.HEALTHY -> EmeraldSecondary
    HealthGrade.WATCH -> CyanPrimary
    HealthGrade.DEGRADED -> AmberWarning
    HealthGrade.CRITICAL -> CoralDanger
    HealthGrade.INSUFFICIENT_DATA -> VioletTertiary
}
