package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.example.noc.model.AlertTargetType
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceInspectionRecord
import com.example.noc.model.HealthGrade
import com.example.noc.model.InspectionResult
import com.example.noc.model.PreventiveMaintenanceSchedule
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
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
fun LazyListScope.preventiveMaintenanceTabContent(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onOpenAddSchedule: () -> Unit,
    onOpenRecordInspection: () -> Unit
) {
    val noc = state.noc
    val now = System.currentTimeMillis()
    val healthWarnings = noc.healthSummary.assessments.filter {
        it.grade == HealthGrade.DEGRADED || it.grade == HealthGrade.CRITICAL || it.grade == HealthGrade.WATCH
    }

    item {
        ErpCard(modifier = Modifier.fillMaxWidth().testTag("preventive_maint_header"), accentColor = CyanPrimary) {
            Text(tr("الصيانة الوقائية وسجل الفحص الدوري", "Preventive Maintenance & Device Inspections"), fontWeight = FontWeight.Bold)
            Text(
                tr(
                    "مؤشرات الصحة القابلة للتفسير: ${healthWarnings.size} عناصر بحاجة لفحص وقائي · الجداول: ${noc.preventiveSchedules.size} · الفحوصات: ${noc.deviceInspections.size}",
                    "Explainable health indicators: ${healthWarnings.size} targets flagged · Schedules: ${noc.preventiveSchedules.size} · Inspections: ${noc.deviceInspections.size}"
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (state.rolePermissions.canManageFieldTasks) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton(
                        text = tr("جدول وقائي جديد", "Add Schedule"),
                        icon = Icons.Filled.Add,
                        onClick = onOpenAddSchedule,
                        modifier = Modifier.testTag("add_preventive_schedule_btn")
                    )
                    CompactOutlinedButton(
                        text = tr("تسجيل فحص ميداني", "Record Inspection"),
                        icon = Icons.Filled.FactCheck,
                        onClick = onOpenRecordInspection,
                        modifier = Modifier.testTag("record_inspection_btn")
                    )
                }
            }
        }
    }

    if (healthWarnings.isNotEmpty()) {
        item { SectionHeader(tr("توصيات وقائية مبنية على القياسات", "Evidence-Based Health Indicators")) }
        items(healthWarnings.take(5), key = { "pm_ind_${it.targetType.name}_${it.targetId}" }) { h ->
            val col = if (h.grade == HealthGrade.CRITICAL) CoralDanger else AmberWarning
            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = col) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${h.targetName} (${h.targetType.labelAr})", fontWeight = FontWeight.Bold)
                    StatusPill(text = h.scorePct?.let { "$it% ${h.grade.labelEn}" } ?: h.grade.labelEn, color = col)
                }
                Text(h.explanation, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    item { SectionHeader(tr("جداول الصيانة المتكررة (${noc.preventiveSchedules.size})", "Recurring Schedules")) }
    items(noc.preventiveSchedules, key = { it.id }) { sched ->
        val isDue = sched.active && sched.nextDueMillis <= now
        ErpCard(modifier = Modifier.fillMaxWidth().testTag("pm_schedule_${sched.id}"), accentColor = if (isDue) AmberWarning else EmeraldSecondary) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${sched.title} · ${sched.targetName}", fontWeight = FontWeight.Bold)
                    Text(
                        tr(
                            "كل ${sched.cadenceDays} يوم · الموعد القادم: ${formatDateTime(sched.nextDueMillis)} · الفني: ${sched.assignedMemberName ?: "غير معيّن"}",
                            "Every ${sched.cadenceDays}d · Next: ${formatDateTime(sched.nextDueMillis)} · Tech: ${sched.assignedMemberName ?: "Any"}"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (sched.healthTriggerNote.isNotBlank()) {
                        Text(sched.healthTriggerNote, style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                    }
                }
                if (isDue) StatusPill(text = tr("مستحق", "DUE"), color = CoralDanger)
                if (state.rolePermissions.canManageFieldTasks) {
                    IconButton(onClick = { viewModel.nocDeletePreventiveSchedule(sched.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger)
                    }
                }
            }
            if (state.rolePermissions.canManageFieldTasks) {
                Spacer(modifier = Modifier.height(6.dp))
                CompactButton(
                    text = tr("توليد مهمة صيانة وقائية الآن", "Generate Maintenance Task"),
                    icon = Icons.Filled.Build,
                    onClick = { viewModel.nocTriggerPreventiveTask(sched) },
                    modifier = Modifier.fillMaxWidth().testTag("trigger_pm_${sched.id}")
                )
            }
        }
    }

    item { SectionHeader(tr("سجل فحوصات الأجهزة (${noc.deviceInspections.size})", "Device Inspection Records")) }
    items(noc.deviceInspections.take(20), key = { it.id }) { insp ->
        val resCol = when (insp.overallResult) {
            InspectionResult.PASS -> EmeraldSecondary
            InspectionResult.WARN -> AmberWarning
            InspectionResult.FAIL -> CoralDanger
        }
        ErpCard(modifier = Modifier.fillMaxWidth().testTag("inspection_card_${insp.id}"), accentColor = resCol) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${insp.targetName} (${insp.targetType.labelAr})", fontWeight = FontWeight.Bold)
                    Text(
                        "${insp.inspectorName} · ${formatDateTime(insp.inspectedAtMillis)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    StatusPill(text = insp.overallResult.labelEn, color = resCol)
                    DataFreshnessBadge(insp.freshness)
                }
            }
            Text(insp.checklistSummary, style = MaterialTheme.typography.bodySmall)
            if (insp.measuredLatencyMs != null || insp.measuredOpticalRxDbm != null) {
                Text(
                    "Latency: ${insp.measuredLatencyMs ?: "—"} ms · Optical RX: ${insp.measuredOpticalRxDbm ?: "—"} dBm",
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanPrimary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreventiveScheduleDialog(
    state: MainErpUiState,
    companyId: String,
    onDismiss: () -> Unit,
    onSave: (PreventiveMaintenanceSchedule) -> Unit
) {
    var title by remember { mutableStateOf("فحص البرج والوصلات والألياف") }
    var cadenceDays by remember { mutableStateOf("30") }
    val firstTargetId = state.noc.nodes.firstOrNull()?.id ?: state.noc.olts.firstOrNull()?.id ?: "site_default"
    val firstTargetName = state.noc.nodes.firstOrNull()?.name ?: state.noc.olts.firstOrNull()?.name ?: "Core Tower"
    var targetName by remember { mutableStateOf(firstTargetName) }
    var pickedTech by remember { mutableStateOf(state.teamMembers.firstOrNull()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("جدول صيانة وقائية متكرر", "Recurring Preventive Schedule")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(tr("العنوان", "Title")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = targetName, onValueChange = { targetName = it }, label = { Text(tr("الهدف (برج/جهاز/OLT)", "Target Name")) }, modifier = Modifier.fillMaxWidth())
                NumberTextField(value = cadenceDays, onValueChange = { cadenceDays = it }, label = tr("التكرار بالأيام", "Cadence (days)"), allowDecimal = false)
                if (state.teamMembers.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.teamMembers.take(4).forEach { m ->
                            FilterChip(selected = pickedTech?.id == m.id, onClick = { pickedTech = m }, label = { Text(m.name) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            val triggerFormat = tr("مجدول وقائياً كل %d يوم", "Scheduled every %d days")
            Button(enabled = title.isNotBlank(), onClick = {
                val days = (cadenceDays.toIntOrNull() ?: 30).coerceIn(1, 365)
                val now = System.currentTimeMillis()
                onSave(
                    PreventiveMaintenanceSchedule(
                        id = "pm_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        targetType = AlertTargetType.NODE,
                        targetId = firstTargetId,
                        targetName = targetName.trim().ifBlank { firstTargetName },
                        title = title.trim(),
                        cadenceDays = days,
                        nextDueMillis = now, // immediately visible as actionable/due
                        assignedMemberId = pickedTech?.id,
                        assignedMemberName = pickedTech?.name,
                        healthTriggerNote = triggerFormat.replace("%d", days.toString())
                    )
                )
            }) { Text(tr("حفظ الجدول", "Save Schedule")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceInspectionDialog(
    state: MainErpUiState,
    companyId: String,
    onDismiss: () -> Unit,
    onSave: (DeviceInspectionRecord) -> Unit
) {
    val firstTargetId = state.noc.nodes.firstOrNull()?.id ?: state.noc.olts.firstOrNull()?.id ?: "device_1"
    val firstTargetName = state.noc.nodes.firstOrNull()?.name ?: state.noc.olts.firstOrNull()?.name ?: "Core Device"
    var targetName by remember { mutableStateOf(firstTargetName) }
    var checklist by remember { mutableStateOf("تأريض سليم، نظافة الكونكترات، حرارة مستقرة، اختبار UPS") }
    var result by remember { mutableStateOf(InspectionResult.PASS) }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تسجيل فحص جهاز ميداني", "Record Device Inspection")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = targetName, onValueChange = { targetName = it }, label = { Text(tr("الجهاز / الموقع", "Target")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = checklist, onValueChange = { checklist = it }, label = { Text(tr("بنود الفحص", "Checklist")) }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InspectionResult.entries.forEach { r ->
                        FilterChip(selected = result == r, onClick = { result = r }, label = { Text(r.labelAr) })
                    }
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(tr("ملاحظات", "Notes")) }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = targetName.isNotBlank(), onClick = {
                onSave(
                    DeviceInspectionRecord(
                        id = "insp_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        targetType = AlertTargetType.NODE,
                        targetId = firstTargetId,
                        targetName = targetName.trim(),
                        inspectorName = state.prefs.customActorName.ifBlank { state.userAccount?.displayName ?: "Technician" },
                        inspectedAtMillis = System.currentTimeMillis(),
                        overallResult = result,
                        checklistSummary = checklist.trim(),
                        notes = notes.trim(),
                        freshness = DataFreshness.MEASURED
                    )
                )
            }) { Text(tr("حفظ الفحص", "Save Inspection")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}
