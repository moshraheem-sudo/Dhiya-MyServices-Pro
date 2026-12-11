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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.utils.ExportPrintHelper
import com.example.core.utils.NetworkProbeHelper
import com.example.core.utils.formatDate
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.MessageChannel
import com.example.data.model.PaymentMode
import com.example.data.model.SubscriberStatus
import com.example.data.model.TaskStatus
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.NumberTextField
import com.example.ui.components.StatusPill
import com.example.ui.navigation.AppRoutes
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubscriberWorkspaceScreen(
    subscriberId: String,
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onNavigate: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val subscriber = state.subscribers.firstOrNull { it.id == subscriberId }

    var showBindDialog by remember { mutableStateOf(false) }
    var showCreateIncident by remember { mutableStateOf(false) }
    var showExtendDialog by remember { mutableStateOf(false) }
    var financeMode by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = subscriber?.fullName ?: tr("ملف المشترك الموحد", "Subscriber Workspace"),
                subtitle = subscriber?.let { "${it.username} · ${it.packageName}" } ?: tr("سجل غير متاح", "Unavailable"),
                onBack = onBack
            )
        }
    ) { padding ->
        if (subscriber == null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp).testTag("subscriber_workspace_missing"),
                verticalArrangement = Arrangement.Center
            ) {
                EmptyStatePanel(
                    icon = Icons.Filled.People,
                    title = tr("لم يتم العثور على المشترك", "Subscriber Not Found"),
                    description = tr("ربما تم حذف المشترك أو تغيير الشركة النشطة.", "Subscriber may have been deleted or belongs to another company."),
                    actionText = tr("رجوع", "Back"),
                    onAction = onBack
                )
            }
            return@Scaffold
        }

        val noc = state.noc
        val binding = remember(noc.subscriberBindings, subscriber.id) {
            noc.subscriberBindings.firstOrNull { it.subscriberId == subscriber.id }
        }
        val assoc = remember(noc.subscriberAssociations, subscriber.id) {
            noc.subscriberAssociations.firstOrNull { it.subscriberId == subscriber.id }
        }
        val session = remember(noc.sessions, subscriber.id, subscriber.username) {
            noc.sessions.firstOrNull {
                it.subscriberId == subscriber.id || it.username.equals(subscriber.username, ignoreCase = true)
            }
        }
        val boundSite = noc.sites.firstOrNull { it.id == (binding?.siteId ?: session?.siteId ?: assoc?.siteId) }
        val boundSector = noc.sectors.firstOrNull { it.id == (binding?.sectorId ?: session?.sectorId ?: assoc?.sectorId) }
        val boundNode = noc.nodes.firstOrNull { it.id == (binding?.nodeId ?: session?.nasNodeId ?: assoc?.cpeNodeId) }
        val boundOnu = noc.onus.firstOrNull { it.id == (binding?.onuId ?: assoc?.onuId) || it.subscriberId == subscriber.id }
        val boundPon = noc.ponPorts.firstOrNull { it.id == (binding?.ponPortId ?: boundOnu?.ponPortId ?: assoc?.ponPortId) }
        val boundOlt = noc.olts.firstOrNull { it.id == (boundPon?.oltId ?: boundOnu?.oltId ?: assoc?.oltId) }
        val boundBox = noc.distributionBoxes.firstOrNull { it.id == (binding?.distributionBoxId ?: boundOnu?.boxId) }

        val cpeDevices = remember(state.networkDevices, binding?.networkDeviceId, subscriber.ipAddress, subscriber.macAddress) {
            state.networkDevices.filter { dev ->
                dev.id == binding?.networkDeviceId ||
                    (!subscriber.ipAddress.isNullOrBlank() && dev.ipAddress == subscriber.ipAddress) ||
                    (!subscriber.macAddress.isNullOrBlank() && dev.macAddress.equals(subscriber.macAddress, ignoreCase = true))
            }
        }
        val nodeHistory = remember(noc.telemetryHistory, boundNode?.id) {
            val nid = boundNode?.id ?: return@remember emptyList()
            noc.telemetryHistory.filter { it.nodeId == nid }.sortedBy { it.timestampMillis }.takeLast(18)
        }
        val opticalHistory = remember(noc.opticalReadings, boundOnu?.id) {
            val oid = boundOnu?.id ?: return@remember emptyList()
            noc.opticalReadings.filter { it.onuId == oid }.sortedBy { it.timestampMillis }.takeLast(12)
        }
        val healthAssessment = remember(noc.healthSummary.assessments, boundNode?.id, boundOlt?.id, boundSector?.id) {
            val targetIds = listOfNotNull(boundNode?.id, boundOlt?.id, boundSector?.id).toSet()
            noc.healthSummary.assessments.firstOrNull { it.targetId in targetIds }
        }

        val subTransactions = remember(state.transactions, subscriber.id) {
            state.transactions.filter { it.subscriberId == subscriber.id }.sortedByDescending { it.occurredAtMillis }
        }
        val subSales = remember(state.sales, subscriber.id) {
            state.sales.filter { it.subscriberId == subscriber.id }.sortedByDescending { it.soldAtMillis }
        }
        val subTasks = remember(state.fieldTasks, subscriber.id, noc.incidentLinks) {
            val linkedIds = noc.incidentLinks.map { it.taskId }.toSet()
            state.fieldTasks.filter { it.subscriberId == subscriber.id || (it.id in linkedIds && it.subscriberId == subscriber.id) }
                .sortedByDescending { it.status == "NEW" || it.status == "IN_PROGRESS" }
        }
        val subTaskIds = remember(subTasks) { subTasks.map { it.id }.toSet() }
        val subOutages = remember(noc.outages, subscriber.id, boundSite?.id, boundSector?.id, boundNode?.id, subTaskIds) {
            noc.outages.filter { out ->
                out.targetId == subscriber.id ||
                    out.rootNodeId == subscriber.id ||
                    (out.linkedTaskId != null && out.linkedTaskId in subTaskIds) ||
                    (boundNode != null && (out.rootNodeId == boundNode.id || boundNode.id in out.affectedNodeIds)) ||
                    (boundSector != null && (out.sectorId == boundSector.id || boundSector.id in out.affectedSectorIds))
            }.sortedByDescending { it.startedAtMillis }
        }
        val subOutageIds = remember(subOutages) { subOutages.map { it.id }.toSet() }
        val subAlerts = remember(noc.alertRecords, boundNode?.id, boundOlt?.id, boundPon?.id, boundOnu?.id, subOutageIds, subTaskIds) {
            val ids = listOfNotNull(boundNode?.id, boundOlt?.id, boundPon?.id, boundOnu?.id, subscriber.id).toSet()
            noc.alertRecords.filter { al ->
                al.targetId in ids || (al.linkedOutageId in subOutageIds) || (al.linkedTaskId in subTaskIds)
            }.sortedByDescending { it.lastTriggeredMillis }
        }
        val subInspections = remember(noc.deviceInspections, boundNode?.id, boundOlt?.id, boundSite?.id) {
            val ids = listOfNotNull(boundNode?.id, boundOlt?.id, boundSite?.id).toSet()
            noc.deviceInspections.filter { it.targetId in ids }.sortedByDescending { it.inspectedAtMillis }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("subscriber_workspace_screen"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Account, Subscription Status & Direct Lifecycle Actions
            item {
                ErpCard(modifier = Modifier.fillMaxWidth().testTag("workspace_account_card"), accentColor = CyanPrimary) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(subscriber.fullName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("${subscriber.username} · ${subscriber.phone} · ${subscriber.area ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusPill(text = subscriber.status, color = subscriberStatusColor(subscriber.status))
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusPill(
                            text = if (subscriber.online) tr("متصل", "Online") else tr("منقطع", "Offline"),
                            color = if (subscriber.online) EmeraldSecondary else AmberWarning
                        )
                        if (assoc != null) {
                            StatusPill(
                                text = tr("الارتباط: ${assoc.status.labelAr}", "Assoc: ${assoc.status.labelEn}"),
                                color = associationStatusColor(assoc.status)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (state.rolePermissions.canRenewSubscribers) {
                            val pkg = state.packages.firstOrNull { it.id == subscriber.packageId } ?: state.packages.firstOrNull()
                            if (pkg != null) {
                                CompactButton(
                                    text = tr("تجديد فوري", "Quick Renew"),
                                    icon = Icons.Filled.Autorenew,
                                    onClick = {
                                        viewModel.renewSubscriber(
                                            subscriber = subscriber,
                                            pkg = pkg,
                                            paymentMode = PaymentMode.CASH,
                                            paidAmount = subscriber.effectiveRenewalPrice(pkg.sellingPrice),
                                            startAfterExpiry = false
                                        )
                                    },
                                    modifier = Modifier.testTag("workspace_quick_renew_btn")
                                )
                            }
                            CompactOutlinedButton(
                                text = tr("تمديد", "Extend"),
                                icon = Icons.Filled.MoreTime,
                                onClick = { showExtendDialog = true },
                                modifier = Modifier.testTag("workspace_extend_btn")
                            )
                            CompactOutlinedButton(
                                text = if (subscriber.status == SubscriberStatus.SUSPENDED.name) tr("تفعيل", "Enable") else tr("إيقاف", "Suspend"),
                                onClick = {
                                    val next = if (subscriber.status == SubscriberStatus.SUSPENDED.name) SubscriberStatus.ACTIVE else SubscriberStatus.SUSPENDED
                                    viewModel.updateSubscriberPricingOrStatus(subscriber.id, status = next, online = next == SubscriberStatus.ACTIVE)
                                },
                                modifier = Modifier.testTag("workspace_toggle_status_btn")
                            )
                        }
                        CompactOutlinedButton(
                            text = tr("اتصال", "Call"),
                            icon = Icons.Filled.Call,
                            onClick = { NetworkProbeHelper.dialPhone(context, subscriber.phone) }
                        )
                        CompactOutlinedButton(
                            text = tr("واتساب", "WhatsApp"),
                            icon = Icons.Filled.Send,
                            onClick = {
                                val msg = "مرحباً ${subscriber.fullName}، اشتراكك ${subscriber.packageName} ينتهي ${formatDate(subscriber.expiryDateMillis)}."
                                NetworkProbeHelper.openWhatsApp(context, subscriber.phone, msg)
                                viewModel.logMessage(subscriber.companyId, MessageChannel.WHATSAPP, subscriber.fullName, subscriber.phone, "تواصل سريع", msg)
                            }
                        )
                        CompactOutlinedButton(
                            text = tr("الموقع", "Map"),
                            icon = Icons.Filled.LocationOn,
                            onClick = { NetworkProbeHelper.openLocationInMaps(context, subscriber.latitude ?: 33.3152, subscriber.longitude ?: 44.3661, subscriber.fullName) }
                        )
                        CompactOutlinedButton(
                            text = "PDF",
                            icon = Icons.Filled.PictureAsPdf,
                            onClick = {
                                val pdf = ExportPrintHelper.generateDocumentPdf(
                                    context = context,
                                    fileName = "workspace_${subscriber.username}",
                                    title = "Subscriber Workspace - ${subscriber.fullName}",
                                    subtitle = "${subscriber.username} | ${subscriber.packageName}",
                                    lines = listOf(
                                        "Status" to subscriber.status,
                                        "Expiry" to formatDate(subscriber.expiryDateMillis),
                                        "Debt" to formatIqd(subscriber.debtAmount),
                                        "Credit" to formatIqd(subscriber.creditBalance),
                                        "Tower/Sector" to (boundSite?.name ?: boundSector?.name ?: "Unbound")
                                    ),
                                    footer = state.activeCompany?.name ?: "MyServices Pro",
                                    paperSize = state.prefs.paperSize
                                )
                                ExportPrintHelper.printPdfFile(context, subscriber.fullName, pdf)
                            }
                        )
                    }
                }
            }

            // 2. Billing & Payments
            item {
                WorkspaceFinanceAndBillingCard(
                    subscriber = subscriber,
                    transactions = subTransactions,
                    sales = subSales,
                    state = state,
                    onOpenFinanceAction = { financeMode = it },
                    onNavigate = onNavigate
                )
            }

            // 3. Network Topology, PPPoE, CPE, Tower, OLT/PON/Box/ONT, Traffic, Optical & Health
            item {
                WorkspaceTopologyAndTelemetryCard(
                    subscriber = subscriber,
                    assoc = assoc,
                    binding = binding,
                    session = session,
                    cpeDevices = cpeDevices,
                    boundSite = boundSite,
                    boundSector = boundSector,
                    boundNode = boundNode,
                    boundOlt = boundOlt,
                    boundPon = boundPon,
                    boundBox = boundBox,
                    boundOnu = boundOnu,
                    nodeHistory = nodeHistory,
                    opticalHistory = opticalHistory,
                    healthAssessment = healthAssessment,
                    canManageTopology = state.rolePermissions.canManageNocTopology || state.rolePermissions.canAddSubscribers,
                    canRunProbes = state.rolePermissions.canRunNetworkProbes,
                    onBindClick = { showBindDialog = true },
                    onProbeNode = { viewModel.nocProbeNodeLan(it) },
                    onNavigate = onNavigate
                )
            }

            // 4. Incidents, Alerts, Maintenance & Technician Visits
            item {
                WorkspaceIncidentsAndMaintenanceCard(
                    subscriber = subscriber,
                    outages = subOutages,
                    alerts = subAlerts,
                    incidentLinks = noc.incidentLinks,
                    tasks = subTasks,
                    inspections = subInspections,
                    canManageFieldTasks = state.rolePermissions.canManageFieldTasks,
                    onCreateIncidentClick = { showCreateIncident = true },
                    onCompleteTask = { task -> viewModel.saveFieldTask(task.copy(status = TaskStatus.COMPLETED.name)) },
                    onNavigate = onNavigate
                )
            }
        }
    }

    if (showBindDialog && subscriber != null) {
        val noc = state.noc
        val existingBinding = noc.subscriberBindings.firstOrNull { it.subscriberId == subscriber.id }
        SubscriberNocBindingDialog(
            companyId = subscriber.companyId.ifBlank { state.activeCompany?.id.orEmpty() },
            subscriber = subscriber,
            sites = noc.sites,
            sectors = noc.sectors,
            nodes = noc.nodes,
            existing = existingBinding,
            ponPorts = noc.ponPorts,
            boxes = noc.distributionBoxes,
            onus = noc.onus,
            onDismiss = { showBindDialog = false },
            onSave = { updated ->
                viewModel.nocSaveSubscriberBinding(updated)
                showBindDialog = false
            }
        )
    }

    if (showCreateIncident && subscriber != null) {
        CreateSubscriberIncidentDialog(
            subscriber = subscriber,
            teamMembers = state.teamMembers,
            onDismiss = { showCreateIncident = false },
            onCreate = { summary, assignee, severity ->
                viewModel.nocCreateSubscriberIncident(subscriber, summary, assignee, severity)
                showCreateIncident = false
            }
        )
    }

    if (showExtendDialog && subscriber != null) {
        var days by remember { mutableStateOf("3") }
        var fee by remember { mutableStateOf("0") }
        AlertDialog(
            onDismissRequest = { showExtendDialog = false },
            title = { Text(tr("تمديد الاشتراك", "Extend Subscription")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = days, onValueChange = { days = it }, label = tr("الأيام", "Days"), allowDecimal = false)
                    NumberTextField(value = fee, onValueChange = { fee = it }, label = tr("الرسوم", "Fee"))
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.extendSubscriber(subscriber, days.toLongOrNull() ?: 3L, fee.toDoubleOrNull() ?: 0.0)
                    showExtendDialog = false
                }) { Text(tr("تمديد", "Extend")) }
            },
            dismissButton = { TextButton(onClick = { showExtendDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (financeMode != null && subscriber != null) {
        var amt by remember(financeMode) {
            mutableStateOf(if (financeMode == "PAY") subscriber.debtAmount.toLong().toString() else "")
        }
        AlertDialog(
            onDismissRequest = { financeMode = null },
            title = {
                Text(
                    when (financeMode) {
                        "PAY" -> tr("تسديد دين", "Pay Debt")
                        "ADD_DEBT" -> tr("إضافة دين", "Add Debt")
                        else -> tr("إضافة رصيد دائن", "Add Credit")
                    }
                )
            },
            text = { NumberTextField(value = amt, onValueChange = { amt = it }, label = tr("المبلغ (د.ع)", "Amount")) },
            confirmButton = {
                Button(onClick = {
                    val value = amt.toDoubleOrNull() ?: 0.0
                    when (financeMode) {
                        "PAY" -> viewModel.payOrAddDebtOrCredit(subscriber, value)
                        "ADD_DEBT" -> viewModel.payOrAddDebtOrCredit(subscriber, value, isAddDebt = true)
                        else -> viewModel.payOrAddDebtOrCredit(subscriber, value, isAddCredit = true)
                    }
                    financeMode = null
                }) { Text(tr("تأكيد", "Confirm")) }
            },
            dismissButton = { TextButton(onClick = { financeMode = null }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
}
