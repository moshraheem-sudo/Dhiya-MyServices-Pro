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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.example.noc.engine.SubscriberAnalyticsEngine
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
    onBack: () -> Unit,
    // Phase 7D.2: opens the prefilled editor for this subscriber directly.
    onEditSubscriber: (String) -> Unit = {}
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
                onBack = onBack,
                // Phase 7D.1: reference toolbar copy/print actions (existing workspace PDF handler).
                actions = {
                    if (subscriber != null) {
                        IconButton(
                            onClick = { copySubscriberSummary(context, subscriber, state.prefs.language) },
                            modifier = Modifier.testTag("workspace_copy_btn")
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = tr("نسخ", "Copy"))
                        }
                        IconButton(
                            onClick = {
                                val nocNow = state.noc
                                val subBinding = nocNow.subscriberBindings.firstOrNull {
                                    it.companyId == subscriber.companyId && it.subscriberId == subscriber.id
                                }
                                val subSession = SubscriberAnalyticsEngine.resolveSession(nocNow, subscriber)
                                val subAssoc = nocNow.subscriberAssociations.firstOrNull {
                                    it.companyId == subscriber.companyId && it.subscriberId == subscriber.id
                                }
                                val subSite = nocNow.sites.firstOrNull { it.id == (subBinding?.siteId ?: subSession?.siteId ?: subAssoc?.siteId) }
                                val subSector = nocNow.sectors.firstOrNull { it.id == (subBinding?.sectorId ?: subSession?.sectorId ?: subAssoc?.sectorId) }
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
                                        "Tower/Sector" to (subSite?.name ?: subSector?.name ?: "Unbound")
                                    ),
                                    footer = state.activeCompany?.name ?: "MyServices Pro",
                                    paperSize = state.prefs.paperSize
                                )
                                ExportPrintHelper.printPdfFile(context, subscriber.fullName, pdf)
                            },
                            modifier = Modifier.testTag("workspace_print_btn")
                        ) {
                            Icon(Icons.Filled.Print, contentDescription = tr("طباعة", "Print"))
                        }
                    }
                }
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
        // Phase 7D.4: company-isolated resolution, shared session preference.
        val binding = remember(noc.subscriberBindings, subscriber.id) {
            noc.subscriberBindings.firstOrNull {
                it.companyId == subscriber.companyId && it.subscriberId == subscriber.id
            }
        }
        val assoc = remember(noc.subscriberAssociations, subscriber.id) {
            noc.subscriberAssociations.firstOrNull {
                it.companyId == subscriber.companyId && it.subscriberId == subscriber.id
            }
        }
        val session = remember(noc.sessions, subscriber.id, subscriber.username) {
            SubscriberAnalyticsEngine.resolveSession(noc, subscriber)
        }
        val boundSite = noc.sites.firstOrNull { it.id == (binding?.siteId ?: session?.siteId ?: assoc?.siteId) }
        val boundSector = noc.sectors.firstOrNull { it.id == (binding?.sectorId ?: session?.sectorId ?: assoc?.sectorId) }
        val boundNode = noc.nodes.firstOrNull { it.id == (binding?.nodeId ?: session?.nasNodeId ?: assoc?.cpeNodeId) }
        val boundOnu = noc.onus.firstOrNull {
            it.companyId == subscriber.companyId &&
                (it.id == (binding?.onuId ?: assoc?.onuId) || it.subscriberId == subscriber.id)
        }
        val boundPon = noc.ponPorts.firstOrNull { it.id == (binding?.ponPortId ?: boundOnu?.ponPortId ?: assoc?.ponPortId) }
        val boundOlt = noc.olts.firstOrNull { it.id == (boundPon?.oltId ?: boundOnu?.oltId ?: assoc?.oltId) }
        val boundBox = noc.distributionBoxes.firstOrNull { it.id == (binding?.distributionBoxId ?: boundOnu?.boxId) }

        val cpeDevices = remember(state.networkDevices, binding?.networkDeviceId, subscriber.ipAddress, subscriber.macAddress) {
            state.networkDevices.filter { dev ->
                (dev.companyId.isBlank() || dev.companyId == subscriber.companyId) &&
                    (dev.id == binding?.networkDeviceId ||
                        (!subscriber.ipAddress.isNullOrBlank() && dev.ipAddress == subscriber.ipAddress) ||
                        (!subscriber.macAddress.isNullOrBlank() && dev.macAddress.equals(subscriber.macAddress, ignoreCase = true)))
            }
        }
        // Phase 7D.3: company-checked subscriber-scoped analytics resolution.
        val analytics = remember(noc, subscriber.id, cpeDevices.firstOrNull()?.id) {
            SubscriberAnalyticsEngine.resolve(
                state = noc,
                subscriber = subscriber,
                linkedDevice = cpeDevices.firstOrNull()
            )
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
            // 1. Phase 7D.1 reference layout: green summary, debt, quick actions,
            //    expandable connection info, device info, primary renewal.
            //    Existing finance/topology/incidents sections below are unchanged.
            item {
                SubscriberSummaryCard(
                    subscriber = subscriber,
                    assocStatus = assoc?.status,
                    modifier = Modifier.testTag("workspace_account_card")
                )
            }

            item {
                SubscriberDebtCard(
                    subscriber = subscriber,
                    canManageDebt = state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance,
                    onPay = { financeMode = "PAY" },
                    onReminder = { sendSubscriberDebtReminder(context, state, viewModel, subscriber) },
                    onAddDebt = { financeMode = "ADD_DEBT" },
                    modifier = Modifier.testTag("workspace_debt_card"),
                    payTag = "workspace_debt_pay_btn",
                    reminderTag = "workspace_debt_reminder_btn",
                    addTag = "workspace_debt_add_btn"
                )
            }

            item {
                SubscriberQuickActionsRow(
                    extendEnabled = state.rolePermissions.canRenewSubscribers,
                    onExtend = { showExtendDialog = true },
                    // Phase 7D.2: open this subscriber's prefilled editor directly.
                    onEdit = { onEditSubscriber(subscriber.id) },
                    suspended = subscriber.status == SubscriberStatus.SUSPENDED.name,
                    toggleEnabled = state.rolePermissions.canRenewSubscribers,
                    onToggleSuspend = {
                        val next = if (subscriber.status == SubscriberStatus.SUSPENDED.name) SubscriberStatus.ACTIVE else SubscriberStatus.SUSPENDED
                        viewModel.updateSubscriberPricingOrStatus(subscriber.id, status = next, online = next == SubscriberStatus.ACTIVE)
                    },
                    online = subscriber.online,
                    disconnectEnabled = subscriber.online && state.rolePermissions.canRenewSubscribers,
                    onDisconnect = { viewModel.updateSubscriberPricingOrStatus(subscriber.id, online = false) },
                    moreActions = listOf(
                        SubscriberMoreAction(tr("اتصال", "Call"), Icons.Filled.Call) {
                            NetworkProbeHelper.dialPhone(context, subscriber.phone)
                        },
                        SubscriberMoreAction(tr("واتساب", "WhatsApp"), Icons.Filled.Send) {
                            val msg = "مرحباً ${subscriber.fullName}، اشتراكك ${subscriber.packageName} ينتهي ${formatDate(subscriber.expiryDateMillis)}."
                            NetworkProbeHelper.openWhatsApp(context, subscriber.phone, msg)
                            viewModel.logMessage(subscriber.companyId, MessageChannel.WHATSAPP, subscriber.fullName, subscriber.phone, "تواصل سريع", msg)
                        },
                        SubscriberMoreAction(tr("الموقع", "Map"), Icons.Filled.LocationOn) {
                            NetworkProbeHelper.openLocationInMaps(context, subscriber.latitude ?: 33.3152, subscriber.longitude ?: 44.3661, subscriber.fullName)
                        },
                        SubscriberMoreAction("PDF", Icons.Filled.PictureAsPdf) {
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
                    ),
                    modifier = Modifier.testTag("workspace_quick_actions_row"),
                    extendTag = "workspace_extend_btn",
                    editTag = "workspace_quick_edit_btn",
                    toggleTag = "workspace_toggle_status_btn",
                    disconnectTag = "workspace_disconnect_btn",
                    moreTag = "workspace_more_btn"
                )
            }

            item {
                SubscriberConnectionInfoCard(
                    subscriber = subscriber,
                    session = session,
                    modifier = Modifier.testTag("workspace_connection_info_card")
                )
            }

            item {
                val linkedCpe = cpeDevices.firstOrNull()
                SubscriberDeviceInfoCard(
                    deviceName = linkedCpe?.name ?: assoc?.cpeDeviceName,
                    deviceModel = subscriber.deviceModel ?: linkedCpe?.model?.ifBlank { null },
                    ipAddress = linkedCpe?.ipAddress?.ifBlank { null }
                        ?: session?.framedIpAddress?.ifBlank { null }
                        ?: subscriber.ipAddress,
                    sectorName = boundSector?.name ?: subscriber.sector,
                    reachable = linkedCpe?.online ?: boundNode?.rawReachable,
                    signalText = linkedCpe?.let { "${it.signalDbm} dBm" },
                    onRefresh = if (boundNode != null && state.rolePermissions.canRunNetworkProbes) {
                        { viewModel.nocProbeNodeLan(boundNode) }
                    } else null,
                    onConfigure = { showBindDialog = true },
                    modifier = Modifier.testTag("workspace_device_info_card"),
                    configureTag = "workspace_device_config_btn",
                    refreshTag = "workspace_device_refresh_btn"
                )
            }

            item {
                if (state.rolePermissions.canRenewSubscribers) {
                    val pkg = state.packages.firstOrNull { it.id == subscriber.packageId } ?: state.packages.firstOrNull()
                    if (pkg != null) {
                        var showRenewConfirm by remember { mutableStateOf(false) }
                        CompactButton(
                            text = tr("تجديد الاشتراك", "Renew Subscription"),
                            icon = Icons.Filled.Autorenew,
                            onClick = { showRenewConfirm = true },
                            modifier = Modifier.fillMaxWidth().testTag("workspace_quick_renew_btn")
                        )
                        // Phase 7D.2: renewal requires explicit confirmation
                        // (financial transaction) before the VM executes it.
                        if (showRenewConfirm) {
                            AlertDialog(
                                onDismissRequest = { showRenewConfirm = false },
                                title = { Text(tr("تأكيد التجديد", "Confirm Renewal")) },
                                text = {
                                    Text(
                                        tr(
                                            "تجديد اشتراك ${subscriber.fullName} على باقة ${pkg.name} بمبلغ ${formatIqd(subscriber.effectiveRenewalPrice(pkg.sellingPrice))} نقداً؟",
                                            "Renew ${subscriber.fullName} on ${pkg.name} for ${formatIqd(subscriber.effectiveRenewalPrice(pkg.sellingPrice))} cash?"
                                        )
                                    )
                                },
                                confirmButton = {
                                    Button(
                                        onClick = {
                                            showRenewConfirm = false
                                            viewModel.renewSubscriber(
                                                subscriber = subscriber,
                                                pkg = pkg,
                                                paymentMode = PaymentMode.CASH,
                                                paidAmount = subscriber.effectiveRenewalPrice(pkg.sellingPrice),
                                                startAfterExpiry = false
                                            )
                                        },
                                        modifier = Modifier.testTag("workspace_renew_confirm_btn")
                                    ) { Text(tr("تأكيد التجديد", "Confirm Renewal")) }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showRenewConfirm = false }) { Text(tr("إلغاء", "Cancel")) }
                                }
                            )
                        }
                    }
                }
            }

            // Phase 7D.3: subscriber-scoped analytics (existing cards below unchanged).
            item {
                SubscriberTopologyAnalyticsCard(
                    data = analytics,
                    modifier = Modifier.testTag("workspace_topology_chain_card")
                )
            }
            item {
                SubscriberThroughputAnalyticsCard(
                    data = analytics,
                    session = session,
                    modifier = Modifier.testTag("workspace_throughput_card")
                )
            }
            item {
                SubscriberConsumptionAnalyticsCard(
                    data = analytics,
                    modifier = Modifier.testTag("workspace_consumption_card")
                )
            }
            item {
                SubscriberWirelessAnalyticsCard(
                    data = analytics,
                    modifier = Modifier.testTag("workspace_wireless_card")
                )
            }
            if (analytics.linkedOnu != null) {
                item {
                    SubscriberOpticalAnalyticsCard(
                        data = analytics,
                        modifier = Modifier.testTag("workspace_optical_card")
                    )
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
                    nodeHistory = if (session?.sessionId?.startsWith("ros:") == true) analytics.throughputPoints.takeLast(18) else nodeHistory,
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
        val existingBinding = noc.subscriberBindings.firstOrNull {
            it.companyId == subscriber.companyId && it.subscriberId == subscriber.id
        }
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
