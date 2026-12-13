package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.formatDate
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.FieldTask
import com.example.data.model.FinancialTransaction
import com.example.data.model.NetworkDevice
import com.example.data.model.SaleRecord
import com.example.data.model.Subscriber
import com.example.data.model.TeamMember
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.model.AlertRecord
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceInspectionRecord
import com.example.noc.model.DistributionBox
import com.example.noc.model.HealthGrade
import com.example.noc.model.IncidentLinkRecord
import com.example.noc.model.NocNode
import com.example.noc.model.NocOutage
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.OutageSeverity
import com.example.noc.model.OutageStatus
import com.example.noc.model.PonPort
import com.example.noc.model.PppoeSession
import com.example.noc.model.SubscriberAssociationStatus
import com.example.noc.model.SubscriberNetworkAssociation
import com.example.noc.model.TargetHealthAssessment
import com.example.noc.model.TelemetryPoint
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.NumberTextField
import com.example.ui.components.StatusPill
import com.example.ui.navigation.AppRoutes
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@Composable
internal fun WorkspaceKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

internal fun associationStatusColor(status: SubscriberAssociationStatus) = when (status) {
    SubscriberAssociationStatus.VERIFIED -> EmeraldSecondary
    SubscriberAssociationStatus.PARTIAL -> CyanPrimary
    SubscriberAssociationStatus.AMBIGUOUS -> CoralDanger
    SubscriberAssociationStatus.STALE -> VioletTertiary
    SubscriberAssociationStatus.MISSING -> AmberWarning
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceFinanceAndBillingCard(
    subscriber: Subscriber,
    transactions: List<FinancialTransaction>,
    sales: List<SaleRecord>,
    state: MainErpUiState,
    onOpenFinanceAction: (String) -> Unit,
    onNavigate: (String) -> Unit
) {
    ErpCard(
        modifier = Modifier.fillMaxWidth().testTag("workspace_billing_card"),
        accentColor = if (subscriber.debtAmount > 0.0) AmberWarning else EmeraldSecondary
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                tr("الفوترة والمدفوعات والحساب", "Billing, Payments & Ledger"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            CompactOutlinedButton(
                text = tr("سجل المالية", "Finance"),
                icon = Icons.Filled.Payments,
                onClick = { onNavigate(AppRoutes.FINANCE) },
                modifier = Modifier.testTag("workspace_nav_finance_btn")
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        WorkspaceKeyValueRow(tr("الباقة الحالية", "Package"), subscriber.packageName)
        WorkspaceKeyValueRow(
            tr("تاريخ الانتهاء", "Expiry"),
            "${formatDate(subscriber.expiryDateMillis)} (${subscriber.remainingDays}ي)"
        )
        WorkspaceKeyValueRow(tr("الدين المتراكم", "Active Debt"), formatIqd(subscriber.debtAmount))
        WorkspaceKeyValueRow(tr("الرصيد الدائن", "Credit Balance"), formatIqd(subscriber.creditBalance))
        if (subscriber.fixedPrice > 0.0 || subscriber.discountAmount > 0.0) {
            WorkspaceKeyValueRow(
                tr("سعر ثابت / خصم", "Fixed / Discount"),
                "${formatIqd(subscriber.fixedPrice)} / ${formatIqd(subscriber.discountAmount)}"
            )
        }
        if (state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance) {
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactOutlinedButton(
                    text = tr("تسديد دين", "Pay Debt"),
                    onClick = { onOpenFinanceAction("PAY") },
                    modifier = Modifier.testTag("workspace_pay_debt_btn")
                )
                CompactOutlinedButton(
                    text = tr("إضافة دين", "Add Debt"),
                    onClick = { onOpenFinanceAction("ADD_DEBT") },
                    modifier = Modifier.testTag("workspace_add_debt_btn")
                )
                CompactOutlinedButton(
                    text = tr("إضافة رصيد", "Credit"),
                    onClick = { onOpenFinanceAction("ADD_CREDIT") },
                    modifier = Modifier.testTag("workspace_add_credit_btn")
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (transactions.isEmpty() && sales.isEmpty()) {
            Text(
                tr("لا توجد حركات مالية أو فواتير مسجلة لهذا المشترك.", "No recorded billing or POS entries for this subscriber."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                tr("آخر الحركات (${transactions.size + sales.size})", "Recent Ledger (${transactions.size + sales.size})"),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            transactions.take(5).forEach { tx ->
                Text(
                    "• ${formatDate(tx.occurredAtMillis)} · ${tx.title}: ${formatIqd(tx.amount)}${if (tx.cancelled) tr(" [ملغى]", " [VOID]") else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (tx.cancelled) CoralDanger else MaterialTheme.colorScheme.onSurface
                )
            }
            sales.take(3).forEach { sale ->
                Text(
                    "• POS ${formatDate(sale.soldAtMillis)} · ${formatIqd(sale.totalAmount)} (${sale.paymentType})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceTopologyAndTelemetryCard(
    subscriber: Subscriber,
    assoc: SubscriberNetworkAssociation?,
    binding: NocSubscriberBinding?,
    session: PppoeSession?,
    cpeDevices: List<NetworkDevice>,
    boundSite: NocSite?,
    boundSector: NocSector?,
    boundNode: NocNode?,
    boundOlt: OltDevice?,
    boundPon: PonPort?,
    boundBox: DistributionBox?,
    boundOnu: OnuDevice?,
    nodeHistory: List<TelemetryPoint>,
    opticalHistory: List<OpticalReadingSample>,
    healthAssessment: TargetHealthAssessment?,
    canManageTopology: Boolean,
    canRunProbes: Boolean,
    onBindClick: () -> Unit,
    onProbeNode: (NocNode) -> Unit,
    onNavigate: (String) -> Unit
) {
    val assocColor = assoc?.let { associationStatusColor(it.status) } ?: AmberWarning
    ErpCard(
        modifier = Modifier.fillMaxWidth().testTag("workspace_network_topology_card"),
        accentColor = assocColor
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                tr("الارتباط الشبكي والبرج والألياف والصحة", "Network, Tower, FTTH & Health"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (assoc != null) {
                StatusPill(
                    text = tr(assoc.status.labelAr, assoc.status.labelEn),
                    color = assocColor
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        // Association diagnostics (honest reporting of VERIFIED / PARTIAL / AMBIGUOUS / STALE / MISSING)
        if (assoc != null && (assoc.reasonsAr.isNotEmpty() || assoc.reasonsEn.isNotEmpty())) {
            Text(
                text = assoc.reasonsAr.ifEmpty { assoc.reasonsEn }.joinToString(" • "),
                style = MaterialTheme.typography.labelSmall,
                color = assocColor,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("workspace_assoc_reasons_text")
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        // PPPoE Session
        WorkspaceKeyValueRow(
            tr("جلسة PPPoE", "PPPoE Session"),
            session?.let { "${it.status.labelAr} · ${it.framedIpAddress.ifBlank { "—" }} (${it.telemetrySource.labelEn})" }
                ?: tr("لا توجد جلسة نشطة مقترنة", "No correlated PPPoE session")
        )
        WorkspaceKeyValueRow(
            "MAC / IP",
            "${session?.callingStationMac?.ifBlank { null } ?: subscriber.macAddress ?: "—"} / ${session?.framedIpAddress?.ifBlank { null } ?: subscriber.ipAddress ?: "—"}"
        )
        WorkspaceKeyValueRow(
            tr("الاستهلاك", "Traffic Counters"),
            if (session?.sessionId?.startsWith("ros:") == true &&
                session.lastQuality == com.example.noc.model.TelemetryQuality.MISSING_INTERIM) {
                tr("عدادات الواجهة غير متاحة", "Interface counters unavailable")
            } else if (session != null) {
                "↓ ${AccountingAndCounterEngine.formatBytesCompact(session.totalDownloadBytes)} · ↑ ${AccountingAndCounterEngine.formatBytesCompact(session.totalUploadBytes)}"
            } else {
                "↓ ${subscriber.downloadGb} GB · ↑ ${subscriber.uploadGb} GB"
            }
        )

        // CPE & Network Devices
        val cpeText = if (cpeDevices.isNotEmpty()) {
            cpeDevices.joinToString(", ") { "${it.name} (${it.ipAddress})" }
        } else {
            boundNode?.let { "${it.name} (${it.ipAddress})" } ?: subscriber.deviceModel ?: "—"
        }
        WorkspaceKeyValueRow(tr("أجهزة المشترك / CPE", "CPE & Devices"), cpeText)

        // Tower & Sector
        val towerPath = listOfNotNull(boundSite?.name, boundSector?.name).joinToString(" ← ")
        WorkspaceKeyValueRow(
            tr("البرج والسكتر", "Tower & Sector"),
            towerPath.ifBlank { subscriber.sector ?: tr("غير مرتبط ببرج", "Unbound") }
        )

        // OLT / PON / Distribution Box / ONT
        val odnPath = listOfNotNull(
            boundOlt?.name,
            boundPon?.slotPortLabel?.let { "PON $it" },
            boundBox?.name?.let { b -> binding?.boxPortNumber?.let { p -> "$b#$p" } ?: b },
            boundOnu?.serialNumber ?: binding?.ontSerialOrMac?.ifBlank { null }
        ).joinToString(" → ")
        WorkspaceKeyValueRow(
            tr("مسار OLT / PON / ONT", "OLT / PON / Box / ONT"),
            odnPath.ifBlank { subscriber.ponPort ?: tr("لا يوجد ربط ضوئي", "No FTTH ODN link") }
        )
        if (boundOnu != null) {
            WorkspaceKeyValueRow(
                tr("حالة ONT والانقطاع", "ONT State"),
                "${boundOnu.status.labelAr} · RX ${boundOnu.rxPowerDbm} dBm${boundOnu.lastDownReason?.let { " ($it)" } ?: ""}"
            )
        }

        // Network Health Assessment
        WorkspaceKeyValueRow(
            tr("التقييم الصحي", "Network Health"),
            if (healthAssessment != null && healthAssessment.scorePct != null) {
                "${healthAssessment.grade.labelAr} (${healthAssessment.scorePct}% · تغطية ${healthAssessment.coveragePct}%)"
            } else {
                HealthGrade.INSUFFICIENT_DATA.labelAr
            }
        )

        // Traffic History Sparkline
        Spacer(modifier = Modifier.height(6.dp))
        if (nodeHistory.size >= 2) {
            Text(
                tr("سجل الترافيك التاريخي (${nodeHistory.size} عينة Mbps)", "Historical Traffic (${nodeHistory.size} samples Mbps)"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            TelemetrySparkline(points = nodeHistory, lineColor = CyanPrimary)
        } else {
            Text(
                tr("لا توجد عينات ترافيك كافية للعقدة المرتبطة.", "No sufficient node traffic samples recorded yet."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Optical Measurements
        Spacer(modifier = Modifier.height(6.dp))
        if (opticalHistory.isNotEmpty()) {
            val latest = opticalHistory.last()
            Text(
                tr(
                    "القياسات الضوئية (${opticalHistory.size}): أحدث قراءة RX ${"%.2f".format(latest.rxPowerDbm)} dBm / TX ${"%.2f".format(latest.txPowerDbm)} dBm (${latest.freshness.labelAr})",
                    "Optical Samples (${opticalHistory.size}): Latest RX ${"%.2f".format(latest.rxPowerDbm)} dBm / TX ${"%.2f".format(latest.txPowerDbm)} dBm"
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (latest.rxPowerDbm <= -25.0) CoralDanger else EmeraldSecondary,
                fontWeight = FontWeight.SemiBold
            )
        } else if (boundOnu != null) {
            Text(
                tr("آخر قياس ONT: RX ${boundOnu.rxPowerDbm} dBm (${boundOnu.freshness.labelAr})", "Latest ONT RX: ${boundOnu.rxPowerDbm} dBm"),
                style = MaterialTheme.typography.labelSmall,
                color = CyanPrimary
            )
        } else {
            Text(
                tr("لا توجد قياسات ضوئية مسجلة لهذا المشترك.", "No optical measurements recorded."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (canManageTopology) {
                CompactOutlinedButton(
                    text = tr(if (binding == null) "ربط بالشبكة" else "تعديل الربط", if (binding == null) "Bind Network" else "Edit Binding"),
                    icon = Icons.Filled.Lan,
                    onClick = onBindClick,
                    modifier = Modifier.testTag("workspace_bind_btn")
                )
            }
            if (boundNode != null && canRunProbes) {
                CompactOutlinedButton(
                    text = tr("فحص العقدة", "Probe Node"),
                    icon = Icons.Filled.NetworkPing,
                    onClick = { onProbeNode(boundNode) },
                    modifier = Modifier.testTag("workspace_probe_btn")
                )
            }
            CompactOutlinedButton(
                text = "NOC",
                icon = Icons.Filled.CellTower,
                onClick = { onNavigate(AppRoutes.NOC) },
                modifier = Modifier.testTag("workspace_nav_noc_btn")
            )
            CompactOutlinedButton(
                text = tr("الألياف", "Fiber"),
                icon = Icons.Filled.Sensors,
                onClick = { onNavigate(AppRoutes.FIBER_MANAGEMENT) },
                modifier = Modifier.testTag("workspace_nav_fiber_btn")
            )
            CompactOutlinedButton(
                text = tr("معمارية البرج", "Tower"),
                icon = Icons.Filled.Router,
                onClick = { onNavigate(AppRoutes.TOWER_BUILDER) },
                modifier = Modifier.testTag("workspace_nav_tower_btn")
            )
            CompactOutlinedButton(
                text = tr("الأجهزة", "Devices"),
                icon = Icons.Filled.Router,
                onClick = { onNavigate(AppRoutes.DEVICES) },
                modifier = Modifier.testTag("workspace_nav_devices_btn")
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceIncidentsAndMaintenanceCard(
    subscriber: Subscriber,
    outages: List<NocOutage>,
    alerts: List<AlertRecord>,
    incidentLinks: List<IncidentLinkRecord>,
    tasks: List<FieldTask>,
    inspections: List<DeviceInspectionRecord>,
    canManageFieldTasks: Boolean,
    onCreateIncidentClick: () -> Unit,
    onCompleteTask: (FieldTask) -> Unit,
    onNavigate: (String) -> Unit
) {
    val activeOutages = outages.count { it.status != OutageStatus.RESOLVED }
    ErpCard(
        modifier = Modifier.fillMaxWidth().testTag("workspace_incidents_card"),
        accentColor = if (activeOutages > 0) CoralDanger else CyanPrimary
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                tr("الأعطال والتنبيهات والصيانة الميدانية", "Incidents, Alerts & Maintenance"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            CompactOutlinedButton(
                text = tr("المهام", "Field"),
                icon = Icons.Filled.Build,
                onClick = { onNavigate(AppRoutes.TEAM_FIELD) },
                modifier = Modifier.testTag("workspace_nav_field_btn")
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            tr(
                "أعطال: ${outages.size} (مفتوح $activeOutages) · تنبيهات: ${alerts.size} · زيارات ميدانية: ${tasks.size} · فحوصات: ${inspections.size}",
                "Outages: ${outages.size} ($activeOutages open) · Alerts: ${alerts.size} · Visits: ${tasks.size} · Inspections: ${inspections.size}"
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (outages.isEmpty() && alerts.isEmpty() && tasks.isEmpty() && inspections.isEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                tr("لا توجد أعطال أو زيارات صيانة مسجلة لهذا المشترك.", "No recorded outages or technician visits for this subscriber."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Spacer(modifier = Modifier.height(6.dp))
            outages.take(4).forEach { out ->
                val link = incidentLinks.firstOrNull { it.outageId == out.id }
                Text(
                    "• [${out.status.labelAr}] ${out.title} — ${out.probableCause}${link?.assigneeName?.let { " ($it)" } ?: ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (out.status == OutageStatus.RESOLVED) EmeraldSecondary else CoralDanger
                )
            }
            alerts.take(3).forEach { al ->
                Text(
                    "• [${al.state.labelAr}] ${al.targetName}: ${al.summary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberWarning
                )
            }
            tasks.take(5).forEach { t ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${t.title} (${t.status})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text("${t.assigneeName ?: tr("بدون فني", "Unassigned")} · ${t.description ?: ""}", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (t.status != "COMPLETED" && canManageFieldTasks) {
                        CompactOutlinedButton(
                            text = tr("إكمال", "Complete"),
                            onClick = { onCompleteTask(t) },
                            modifier = Modifier.testTag("workspace_complete_task_${t.id}")
                        )
                    }
                }
            }
            inspections.take(3).forEach { ins ->
                Text(
                    "• ${formatDate(ins.inspectedAtMillis)} · ${ins.overallResult.labelAr}: ${ins.checklistSummary} (${ins.inspectorName})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (canManageFieldTasks) {
            Spacer(modifier = Modifier.height(8.dp))
            CompactButton(
                text = tr("فتح بلاغ عطل وتعيين فني صيانة", "Open Incident & Dispatch Technician"),
                icon = Icons.Filled.WarningAmber,
                onClick = onCreateIncidentClick,
                modifier = Modifier.fillMaxWidth().testTag("workspace_create_incident_btn")
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CreateSubscriberIncidentDialog(
    subscriber: Subscriber,
    teamMembers: List<TeamMember>,
    onDismiss: () -> Unit,
    onCreate: (summary: String, assignee: TeamMember?, severity: OutageSeverity) -> Unit
) {
    var summary by remember { mutableStateOf("") }
    var selectedMemberId by remember { mutableStateOf(teamMembers.firstOrNull()?.id) }
    var severity by remember { mutableStateOf(OutageSeverity.WARNING) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("فتح بلاغ عطل: ${subscriber.fullName}", "Open Incident: ${subscriber.fullName}"), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = summary,
                    onValueChange = { summary = it },
                    label = { Text(tr("وصف العطل / الشكوى", "Issue Summary")) },
                    modifier = Modifier.fillMaxWidth().testTag("incident_summary_input")
                )
                Text(tr("مستوى الخطورة", "Severity"), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutageSeverity.entries.forEach { s ->
                        FilterChip(
                            selected = severity == s,
                            onClick = { severity = s },
                            label = { Text(s.labelAr, maxLines = 1, softWrap = false) }
                        )
                    }
                }
                if (teamMembers.isNotEmpty()) {
                    Text(tr("تعيين الفني / الموظف", "Assign Technician"), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        teamMembers.forEach { member ->
                            FilterChip(
                                selected = selectedMemberId == member.id,
                                onClick = { selectedMemberId = member.id },
                                label = { Text(member.name, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val member = teamMembers.firstOrNull { it.id == selectedMemberId }
                    onCreate(summary, member, severity)
                },
                modifier = Modifier.testTag("confirm_create_incident_btn")
            ) { Text(tr("إنشاء وتعيين", "Create & Dispatch")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) }
        }
    )
}
