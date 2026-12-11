package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.ExportPrintHelper
import com.example.core.utils.NetworkProbeHelper
import com.example.core.utils.QrCodeCanvas
import com.example.core.utils.formatDate
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.CardStatus
import com.example.data.model.MessageChannel
import com.example.data.model.PaymentMode
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.NumberTextField
import com.example.ui.components.TinyButtonPadding
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import androidx.compose.ui.platform.testTag
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.engine.SubscriberAnalyticsEngine
import com.example.noc.model.DataFreshness
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.SubscriberAssociationStatus
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

import androidx.compose.material.icons.filled.OpenInNew
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubscriberDetailContent(
    subscriber: Subscriber,
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onEdit: () -> Unit,
    onClose: () -> Unit,
    onOpenWorkspace: (String) -> Unit = {}
) {
    val context = LocalContext.current
    var showRenewDialog by remember { mutableStateOf(false) }
    var showExtendDialog by remember { mutableStateOf(false) }
    var financeDialogMode by remember { mutableStateOf<String?>(null) } // PAY, ADD_DEBT, ADD_CREDIT, PRICING
    var showQrDialog by remember { mutableStateOf(false) }
    var showCoordsDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showNocBindDialog by remember { mutableStateOf(false) }
    var showCpeFetchDialog by remember { mutableStateOf(false) }

    // Phase 7D.4: company-isolated resolution (foreign-company records with
    // a colliding subscriber id/username must never bind to this subscriber).
    val nocBinding = remember(state.noc.subscriberBindings, subscriber.id) {
        state.noc.subscriberBindings.firstOrNull {
            it.companyId == subscriber.companyId && it.subscriberId == subscriber.id
        }
    }
    val nocSession = remember(state.noc.sessions, subscriber.id, subscriber.username) {
        SubscriberAnalyticsEngine.resolveSession(state.noc, subscriber)
    }
    val boundSite = remember(state.noc.sites, nocBinding, nocSession) {
        val sid = nocBinding?.siteId ?: nocSession?.siteId
        state.noc.sites.firstOrNull { it.id == sid }
    }
    val boundPop = remember(state.noc.pops, boundSite) {
        state.noc.pops.firstOrNull { it.id == boundSite?.popId }
    }
    val boundRegion = remember(state.noc.regions, boundSite, boundPop) {
        val rid = boundSite?.regionId ?: boundPop?.regionId
        state.noc.regions.firstOrNull { it.id == rid }
    }
    val boundSector = remember(state.noc.sectors, nocBinding, nocSession) {
        val secId = nocBinding?.sectorId ?: nocSession?.sectorId
        state.noc.sectors.firstOrNull { it.id == secId }
    }
    val boundNode = remember(state.noc.nodes, nocBinding, nocSession) {
        val nid = nocBinding?.nodeId ?: nocSession?.nasNodeId
        state.noc.nodes.firstOrNull { it.id == nid }
    }
    val assoc = remember(state.noc.subscriberAssociations, subscriber.id) {
        state.noc.subscriberAssociations.firstOrNull {
            it.companyId == subscriber.companyId && it.subscriberId == subscriber.id
        }
    }
    // Phase 7B.5: linked CPE device record for the explicit read-only fetch.
    // Phase 7D.4: explicit foreign-company devices rejected (blank-company
    // legacy records tolerated, they carry no other-company claim).
    val linkedDevice = remember(state.networkDevices, subscriber.id) {
        state.networkDevices.firstOrNull {
            it.subscriberId == subscriber.id &&
                (it.companyId.isBlank() || it.companyId == subscriber.companyId)
        }
    }
    val nodeHistory = remember(state.noc.telemetryHistory, boundNode) {
        val nid = boundNode?.id ?: return@remember emptyList()
        state.noc.telemetryHistory.filter { it.nodeId == nid }.sortedBy { it.timestampMillis }.takeLast(16)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Phase 7D.1: reference toolbar (back / copy / print) shared print handler.
        val printStatement: () -> Unit = {
            val pdf = ExportPrintHelper.generateDocumentPdf(
                context = context,
                fileName = "statement_${subscriber.username}",
                title = "Account Statement - ${subscriber.fullName}",
                subtitle = "${subscriber.username} | ${subscriber.packageName}",
                lines = listOf(
                    "Status" to subscriber.status,
                    "Expiry" to formatDate(subscriber.expiryDateMillis),
                    "Debt" to formatIqd(subscriber.debtAmount),
                    "Credit" to formatIqd(subscriber.creditBalance),
                    "Fixed Price" to formatIqd(subscriber.fixedPrice)
                ),
                footer = state.activeCompany?.name ?: "MyServices Pro",
                paperSize = state.prefs.paperSize
            )
            ExportPrintHelper.printPdfFile(context, "كشف حساب ${subscriber.fullName}", pdf)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = onClose, modifier = Modifier.testTag("subscriber_detail_back_btn")) {
                Icon(Icons.Filled.ArrowBack, contentDescription = tr("رجوع", "Back"))
            }
            Text(
                text = tr("تفاصيل المشترك", "Subscriber Details"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { copySubscriberSummary(context, subscriber, state.prefs.language) },
                modifier = Modifier.testTag("subscriber_detail_copy_btn")
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = tr("نسخ", "Copy"))
            }
            IconButton(onClick = printStatement, modifier = Modifier.testTag("subscriber_detail_print_btn")) {
                Icon(Icons.Filled.Print, contentDescription = tr("طباعة", "Print"))
            }
        }

        // Phase 7D.1: green summary card, debt card and five quick actions.
        SubscriberSummaryCard(
            subscriber = subscriber,
            assocStatus = assoc?.status,
            modifier = Modifier.testTag("subscriber_summary_card")
        )

        SubscriberDebtCard(
            subscriber = subscriber,
            canManageDebt = state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance,
            onPay = { financeDialogMode = "PAY" },
            onReminder = { sendSubscriberDebtReminder(context, state, viewModel, subscriber) },
            onAddDebt = { financeDialogMode = "ADD_DEBT" },
            modifier = Modifier.testTag("subscriber_debt_card"),
            payTag = "subscriber_debt_pay_btn",
            reminderTag = "subscriber_debt_reminder_btn",
            addTag = "subscriber_debt_add_btn"
        )

        SubscriberQuickActionsRow(
            extendEnabled = state.rolePermissions.canRenewSubscribers,
            onExtend = { showExtendDialog = true },
            onEdit = onEdit,
            suspended = subscriber.status == SubscriberStatus.SUSPENDED.name,
            toggleEnabled = state.rolePermissions.canAddSubscribers || state.rolePermissions.canRenewSubscribers,
            onToggleSuspend = {
                val nextStatus = if (subscriber.status == SubscriberStatus.SUSPENDED.name) SubscriberStatus.ACTIVE else SubscriberStatus.SUSPENDED
                viewModel.updateSubscriberPricingOrStatus(subscriber.id, status = nextStatus, online = nextStatus == SubscriberStatus.ACTIVE)
            },
            online = subscriber.online,
            disconnectEnabled = subscriber.online && (state.rolePermissions.canAddSubscribers || state.rolePermissions.canRenewSubscribers),
            onDisconnect = { viewModel.updateSubscriberPricingOrStatus(subscriber.id, online = false) },
            moreActions = listOf(
                SubscriberMoreAction(tr("اتصال", "Call"), Icons.Filled.Call) {
                    NetworkProbeHelper.dialPhone(context, subscriber.phone)
                },
                SubscriberMoreAction(tr("واتساب", "WhatsApp"), Icons.Filled.Send) {
                    val compName = state.activeCompany?.networkName ?: state.activeCompany?.name ?: "MyServices Pro"
                    val tpl = if (subscriber.debtAmount > 0.0) state.portalSettings.debtTemplate
                    else if (subscriber.remainingDays <= 3L) state.portalSettings.expiryTemplate
                    else state.portalSettings.renewalTemplate
                    val msg = (tpl ?: "مرحباً {name}، اشتراكك في {network} - {package} ينتهي في {expiry}. الدين: {debt}")
                        .replace("{name}", subscriber.fullName)
                        .replace("{network}", compName)
                        .replace("{package}", subscriber.packageName)
                        .replace("{expiry}", formatDate(subscriber.expiryDateMillis))
                        .replace("{debt}", formatIqd(subscriber.debtAmount))
                    NetworkProbeHelper.openWhatsApp(context, subscriber.phone, msg)
                    viewModel.logMessage(subscriber.companyId, MessageChannel.WHATSAPP, subscriber.fullName, subscriber.phone, "تذكير/معلومات", msg)
                },
                SubscriberMoreAction(tr("تلغرام", "Telegram")) {
                    val compName = state.activeCompany?.networkName ?: state.activeCompany?.name ?: "MyServices Pro"
                    val msg = "معلومات الاشتراك (${subscriber.fullName})\nالشبكة: $compName\nالحساب: ${subscriber.username}\nالباقة: ${subscriber.packageName}\nالانتهاء: ${formatDate(subscriber.expiryDateMillis)}\nالدين: ${formatIqd(subscriber.debtAmount)}"
                    NetworkProbeHelper.openTelegram(context, msg)
                    viewModel.logMessage(subscriber.companyId, MessageChannel.TELEGRAM, subscriber.fullName, subscriber.phone, "إرسال معلومات تلغرام", msg)
                },
                SubscriberMoreAction(tr("الموقع", "Map"), Icons.Filled.LocationOn) {
                    val lat = subscriber.latitude ?: 33.3152
                    val lng = subscriber.longitude ?: 44.3661
                    NetworkProbeHelper.openLocationInMaps(context, lat, lng, subscriber.fullName)
                },
                SubscriberMoreAction(tr("الإحداثيات", "GPS")) { showCoordsDialog = true },
                SubscriberMoreAction("QR البوابة", Icons.Filled.QrCode2) { showQrDialog = true },
                SubscriberMoreAction(tr("كشف PDF", "PDF"), Icons.Filled.PictureAsPdf) { printStatement() },
                SubscriberMoreAction(
                    label = tr("سعر ثابت/خصم", "Price/Disc"),
                    enabled = state.rolePermissions.canAddSubscribers || state.rolePermissions.canRenewSubscribers,
                    onClick = { financeDialogMode = "PRICING" }
                ),
                SubscriberMoreAction(
                    label = tr("إضافة رصيد", "Credit"),
                    enabled = state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance,
                    onClick = { financeDialogMode = "ADD_CREDIT" }
                )
            ),
            modifier = Modifier.testTag("subscriber_quick_actions_row"),
            extendTag = "subscriber_quick_extend_btn",
            editTag = "subscriber_quick_edit_btn",
            toggleTag = "subscriber_quick_toggle_btn",
            disconnectTag = "subscriber_quick_disconnect_btn",
            moreTag = "subscriber_quick_more_btn"
        )

        CompactButton(
            text = tr("فتح مساحة المشترك الموحدة (11 مصدر)", "Open Unified Subscriber Workspace"),
            icon = Icons.Filled.OpenInNew,
            onClick = {
                onClose()
                onOpenWorkspace(subscriber.id)
            },
            modifier = Modifier.fillMaxWidth().testTag("open_subscriber_workspace_btn")
        )

        // Phase 7D.1: expandable connection information (duration / traffic / session IP).
        SubscriberConnectionInfoCard(
            subscriber = subscriber,
            session = nocSession,
            modifier = Modifier.testTag("subscriber_connection_info_card")
        )

        // Phase 7D.1: device information with actual reachability, refresh
        // (existing LAN probe) and configuration (existing binding editor).
        SubscriberDeviceInfoCard(
            deviceName = assoc?.cpeDeviceName ?: linkedDevice?.name,
            deviceModel = subscriber.deviceModel ?: linkedDevice?.model?.ifBlank { null },
            ipAddress = linkedDevice?.ipAddress?.ifBlank { null }
                ?: nocSession?.framedIpAddress?.ifBlank { null }
                ?: subscriber.ipAddress,
            sectorName = boundSector?.name ?: subscriber.sector,
            reachable = linkedDevice?.online ?: boundNode?.rawReachable,
            signalText = linkedDevice?.let { "${it.signalDbm} dBm" },
            onRefresh = if (boundNode != null && state.rolePermissions.canRunNetworkProbes) {
                { viewModel.nocProbeNodeLan(boundNode) }
            } else null,
            onConfigure = { showNocBindDialog = true },
            modifier = Modifier.testTag("subscriber_device_info_card"),
            configureTag = "subscriber_device_config_btn",
            refreshTag = "subscriber_device_refresh_btn",
            fetchAction = if (linkedDevice != null && (state.rolePermissions.canManageNocTopology || state.rolePermissions.canManageCompanySettings)) {
                {
                    CompactOutlinedButton(
                        text = tr("جلب معلومات جهاز المشترك (قراءة فقط)", "Fetch subscriber CPE info (read-only)"),
                        onClick = { showCpeFetchDialog = true },
                        modifier = Modifier.fillMaxWidth().testTag("cpe_fetch_subscriber_btn")
                    )
                }
            } else null
        )

        // Phase 7D.1: primary renewal action (opens the existing renew modal).
        if (state.rolePermissions.canRenewSubscribers) {
            CompactButton(
                text = tr("تجديد الاشتراك", "Renew Subscription"),
                icon = Icons.Filled.Autorenew,
                onClick = { showRenewDialog = true },
                modifier = Modifier.fillMaxWidth().testTag("subscriber_primary_renew_btn")
            )
        }

        // NOC Association, Measured Session & Throughput History Card
        val effectiveFreshness = nocSession?.freshness
            ?: nocBinding?.freshness
            ?: boundNode?.freshness
            ?: if (state.noc.workspaceMode == NocWorkspaceMode.SYNTHETIC_DEMO) DataFreshness.SIMULATED else DataFreshness.UNKNOWN
        ErpCard(
            modifier = Modifier.fillMaxWidth().testTag("subscriber_noc_telemetry_card"),
            accentColor = when (assoc?.status) {
                SubscriberAssociationStatus.AMBIGUOUS -> CoralDanger
                SubscriberAssociationStatus.STALE -> VioletTertiary
                SubscriberAssociationStatus.MISSING -> AmberWarning
                else -> CyanPrimary
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    tr("ارتباط الشبكة والألياف وجلسة NOC", "NOC, Tower & FTTH Association"),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                DataFreshnessBadge(effectiveFreshness)
            }
            Spacer(modifier = Modifier.height(6.dp))
            val hierarchyText = listOfNotNull(
                boundRegion?.name,
                boundPop?.name,
                assoc?.siteName ?: boundSite?.name,
                assoc?.sectorName ?: boundSector?.name
            ).joinToString(" ← ")
            DetailRow(
                tr("البرج والسكتر", "Tower / Sector"),
                hierarchyText.ifBlank { tr("غير مربوط ببرج بعد", "Not bound to tower yet") }
            )
            DetailRow(
                tr("العقدة / NAS / CPE", "Node / NAS / CPE"),
                boundNode?.let { "${it.name} (${it.ipAddress})" } ?: assoc?.cpeDeviceName ?: nocSession?.nasIpAddress?.ifBlank { null } ?: "—"
            )
            val ftthChain = listOfNotNull(
                assoc?.oltName,
                assoc?.ponPortLabel?.let { "PON $it" },
                assoc?.distributionBoxName?.let { b ->
                    assoc.boxPortNumber?.let { p -> "$b#$p" } ?: b
                },
                assoc?.onuSerial
            ).joinToString(" → ")
            if (ftthChain.isNotBlank()) {
                DetailRow(tr("مسار الألياف FTTH", "FTTH ODN Path"), ftthChain)
            }
            if (assoc?.opticalRxDbm != null) {
                DetailRow(tr("الإشارة الضوئية RX", "Optical RX"), "${"%.2f".format(assoc.opticalRxDbm)} dBm")
            }
            if (nocBinding?.ontSerialOrMac?.isNotBlank() == true) {
                DetailRow("ONT / CPE", nocBinding.ontSerialOrMac)
            }
            if (nocSession != null) {
                DetailRow(
                    tr("حالة الجلسة", "Session State"),
                    "${nocSession.status.labelAr} (${nocSession.telemetrySource.labelEn} · Seq #${nocSession.lastInterimSeq})"
                )
            }
            if (nocBinding != null && (nocBinding.lastMeasuredRxMbps > 0.0 || nocBinding.lastMeasuredTxMbps > 0.0)) {
                DetailRow(
                    tr("معدل النقل المقاس", "Measured Rate"),
                    "↓ ${"%.1f".format(nocBinding.lastMeasuredRxMbps)} Mbps · ↑ ${"%.1f".format(nocBinding.lastMeasuredTxMbps)} Mbps"
                )
            }
            if (assoc != null && (assoc.status == SubscriberAssociationStatus.AMBIGUOUS || assoc.status == SubscriberAssociationStatus.STALE || assoc.status == SubscriberAssociationStatus.MISSING)) {
                Spacer(modifier = Modifier.height(6.dp))
                val diagColor = when (assoc.status) {
                    SubscriberAssociationStatus.AMBIGUOUS -> CoralDanger
                    SubscriberAssociationStatus.STALE -> VioletTertiary
                    else -> AmberWarning
                }
                Text(
                    text = assoc.reasonsAr.ifEmpty { assoc.reasonsEn }.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = diagColor,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("subscriber_assoc_warning_text")
                )
            }
            if (nodeHistory.size >= 2) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    tr("السجل الزمني لحمل العقدة (Mbps)", "Node Historical Throughput (Mbps)"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                TelemetrySparkline(points = nodeHistory, lineColor = CyanPrimary)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (state.rolePermissions.canManageNocTopology || state.rolePermissions.canAddSubscribers) {
                    CompactOutlinedButton(
                        text = tr(if (nocBinding == null) "ربط بالبرج" else "تعديل الربط", if (nocBinding == null) "Bind Tower" else "Edit Binding"),
                        onClick = { showNocBindDialog = true },
                        modifier = Modifier.weight(1f).testTag("subscriber_noc_bind_btn")
                    )
                }
                if (boundNode != null && state.rolePermissions.canRunNetworkProbes) {
                    CompactOutlinedButton(
                        text = tr("فحص العقدة", "Probe Node"),
                        onClick = { viewModel.nocProbeNodeLan(boundNode) },
                        modifier = Modifier.weight(1f).testTag("subscriber_noc_probe_btn")
                    )
                }
            }
        }

        // Phase 7D.3: subscriber-scoped analytics (CPE telemetry + session
        // counters + own-ONT optical + topology chain). Company-checked in
        // SubscriberAnalyticsEngine; tower/node totals are never substituted.
        val analytics = remember(state.noc, subscriber.id, linkedDevice?.id) {
            SubscriberAnalyticsEngine.resolve(state.noc, subscriber, linkedDevice)
        }
        val sheetSession = remember(state.noc.sessions, subscriber.id, subscriber.username) {
            SubscriberAnalyticsEngine.resolveSession(state.noc, subscriber)
        }
        Spacer(modifier = Modifier.height(12.dp))
        SubscriberTopologyAnalyticsCard(
            data = analytics,
            modifier = Modifier.testTag("subscriber_topology_chain_card")
        )
        Spacer(modifier = Modifier.height(10.dp))
        SubscriberThroughputAnalyticsCard(
            data = analytics,
            session = sheetSession,
            modifier = Modifier.testTag("subscriber_throughput_card")
        )
        Spacer(modifier = Modifier.height(10.dp))
        SubscriberConsumptionAnalyticsCard(
            data = analytics,
            modifier = Modifier.testTag("subscriber_consumption_card")
        )
        Spacer(modifier = Modifier.height(10.dp))
        SubscriberWirelessAnalyticsCard(
            data = analytics,
            modifier = Modifier.testTag("subscriber_wireless_card")
        )
        if (analytics.linkedOnu != null) {
            Spacer(modifier = Modifier.height(10.dp))
            SubscriberOpticalAnalyticsCard(
                data = analytics,
                modifier = Modifier.testTag("subscriber_optical_card")
            )
        }

        // Phase 7D.1: the former primary/finance/communication button rows
        // now live in the debt card, quick actions and More menu above;
        // handlers and permission gates are unchanged.

        if (state.rolePermissions.canDeleteSubscribers) {
            TextButton(
                onClick = { showDeleteDialog = true },
                colors = ButtonDefaults.textButtonColors(contentColor = CoralDanger),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("حذف المشترك", "Delete Subscriber"))
            }
        }
    }

    if (showRenewDialog) {
        SubscriberRenewModal(subscriber, state, viewModel) { showRenewDialog = false }
    }

    if (showExtendDialog) {
        var days by remember { mutableStateOf("3") }
        var fee by remember { mutableStateOf("0") }
        AlertDialog(
            onDismissRequest = { showExtendDialog = false },
            title = { Text(tr("تمديد الاشتراك", "Extend Subscription")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = days, onValueChange = { days = it }, label = tr("عدد الأيام", "Extra Days"), allowDecimal = false)
                    NumberTextField(value = fee, onValueChange = { fee = it }, label = tr("رسوم التمديد (اختياري)", "Extension Fee"))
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

    if (financeDialogMode != null) {
        var amt by remember { mutableStateOf(if (financeDialogMode == "PAY") subscriber.debtAmount.toLong().toString() else "") }
        var fixedInput by remember { mutableStateOf(subscriber.fixedPrice.toLong().toString()) }
        var discInput by remember { mutableStateOf(subscriber.discountAmount.toLong().toString()) }
        AlertDialog(
            onDismissRequest = { financeDialogMode = null },
            title = {
                Text(
                    when (financeDialogMode) {
                        "PAY" -> tr("تسديد دين", "Pay Debt")
                        "ADD_DEBT" -> tr("إضافة دين", "Add Debt")
                        "ADD_CREDIT" -> tr("إضافة رصيد دائن", "Add Credit")
                        else -> tr("السعر الثابت والخصم", "Fixed Price & Discount")
                    }
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (financeDialogMode == "PRICING") {
                        Text(tr("تحديد سعر ثابت يلغي الخصم الدائم تلقائياً.", "Setting a fixed price clears discount automatically."), style = MaterialTheme.typography.bodySmall)
                        NumberTextField(value = fixedInput, onValueChange = { fixedInput = it }, label = tr("السعر الثابت", "Fixed Price"))
                        NumberTextField(value = discInput, onValueChange = { discInput = it }, label = tr("الخصم", "Discount"))
                        if (subscriber.fixedPrice > 0.0) {
                            CompactOutlinedButton(
                                text = tr("إلغاء السعر الثابت", "Remove Fixed Price"),
                                onClick = {
                                    viewModel.updateSubscriberPricingOrStatus(subscriberId = subscriber.id, fixedPrice = 0.0)
                                    financeDialogMode = null
                                }
                            )
                        }
                    } else {
                        NumberTextField(value = amt, onValueChange = { amt = it }, label = tr("المبلغ (د.ع)", "Amount"))
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    when (financeDialogMode) {
                        "PAY" -> viewModel.payOrAddDebtOrCredit(subscriber, amt.toDoubleOrNull() ?: 0.0)
                        "ADD_DEBT" -> viewModel.payOrAddDebtOrCredit(subscriber, amt.toDoubleOrNull() ?: 0.0, isAddDebt = true)
                        "ADD_CREDIT" -> viewModel.payOrAddDebtOrCredit(subscriber, amt.toDoubleOrNull() ?: 0.0, isAddCredit = true)
                        else -> viewModel.updateSubscriberPricingOrStatus(
                            subscriberId = subscriber.id,
                            fixedPrice = fixedInput.toDoubleOrNull() ?: 0.0,
                            discount = discInput.toDoubleOrNull() ?: 0.0
                        )
                    }
                    financeDialogMode = null
                }) { Text(tr("تأكيد", "Confirm")) }
            },
            dismissButton = { TextButton(onClick = { financeDialogMode = null }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showCoordsDialog) {
        var latText by remember { mutableStateOf((subscriber.latitude ?: 33.3152).toString()) }
        var lngText by remember { mutableStateOf((subscriber.longitude ?: 44.3661).toString()) }
        AlertDialog(
            onDismissRequest = { showCoordsDialog = false },
            title = { Text(tr("تعديل إحداثيات GPS", "Edit GPS Coordinates")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = latText, onValueChange = { latText = it }, label = { Text("Latitude") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = lngText, onValueChange = { lngText = it }, label = { Text("Longitude") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateSubscriberPricingOrStatus(
                        subscriberId = subscriber.id,
                        lat = latText.toDoubleOrNull(),
                        lng = lngText.toDoubleOrNull()
                    )
                    showCoordsDialog = false
                }) { Text(tr("حفظ الموقع", "Save GPS")) }
            },
            dismissButton = { TextButton(onClick = { showCoordsDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showQrDialog) {
        val code = state.activeCompany?.agentCode ?: "MYSP"
        val payload = "myservices://portal?agent=$code&user=${subscriber.username}"
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text(tr("كود دخول البوابة (QR)", "Portal QR Login")) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    QrCodeCanvas(payload = payload, size = 190.dp)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(payload, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = { Button(onClick = { showQrDialog = false }) { Text(tr("إغلاق", "Close")) } }
        )
    }

    if (showDeleteDialog) {
        var transferDebt by remember { mutableStateOf(subscriber.debtAmount > 0.0) }
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(tr("حذف المشترك", "Delete Subscriber"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (subscriber.debtAmount > 0.0) {
                        Text(
                            tr(
                                "تنبيه: يوجد دين حالي (${formatIqd(subscriber.debtAmount)}) على هذا المشترك. لا يمكن الحذف إلا بترحيل الدين لسجل ديون المحذوفين.",
                                "Active debt (${formatIqd(subscriber.debtAmount)}) must be transferred to Deleted Debts ledger to proceed."
                            ),
                            color = CoralDanger
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = transferDebt, onCheckedChange = { transferDebt = it })
                            Text(tr("ترحيل الدين لسجل المحذوفين", "Transfer debt to archive"))
                        }
                    } else {
                        Text(tr("هل أنت متأكد من حذف المشترك ${subscriber.fullName}؟", "Delete ${subscriber.fullName}?"))
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = CoralDanger),
                    onClick = {
                        viewModel.deleteSubscriber(subscriber, transferDebt)
                        showDeleteDialog = false
                        onClose()
                    }
                ) { Text(tr("حذف", "Delete")) }
            },
            dismissButton = { TextButton(onClick = { showDeleteDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showCpeFetchDialog) {
        linkedDevice?.let { dev ->
            CpeFetchDialog(
                state = state,
                companyId = dev.companyId,
                label = dev.name,
                host = dev.ipAddress,
                vendorLabel = dev.vendor,
                modelLabel = dev.model,
                onFetch = { profileId, approved -> viewModel.nocFetchCpeForDevice(dev.id, profileId, approved) },
                onClearResult = { viewModel.nocClearCpeFetch() },
                onDismiss = { showCpeFetchDialog = false }
            )
        }
    }

    if (showNocBindDialog) {
        SubscriberNocBindingDialog(
            companyId = subscriber.companyId.ifBlank { state.activeCompany?.id.orEmpty() },
            subscriber = subscriber,
            sites = state.noc.sites,
            sectors = state.noc.sectors,
            nodes = state.noc.nodes,
            existing = nocBinding,
            ponPorts = state.noc.ponPorts,
            boxes = state.noc.distributionBoxes,
            onus = state.noc.onus,
            onDismiss = { showNocBindDialog = false },
            onSave = { updated ->
                viewModel.nocSaveSubscriberBinding(updated)
                showNocBindDialog = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SubscriberRenewModal(
    subscriber: Subscriber,
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onDismiss: () -> Unit
) {
    var selectedPkg by remember {
        mutableStateOf(state.packages.firstOrNull { it.id == subscriber.packageId } ?: state.packages.firstOrNull())
    }
    var mode by remember { mutableStateOf(PaymentMode.CASH) }
    var paidInput by remember(selectedPkg) {
        val eff = selectedPkg?.let { subscriber.effectiveRenewalPrice(it.sellingPrice) } ?: 0.0
        mutableStateOf(eff.toLong().toString())
    }
    var queueAfterExpiry by remember { mutableStateOf(false) }
    var isFreeTrial by remember { mutableStateOf(false) }
    val unusedCards = remember(state.cards) { state.cards.filter { it.status == CardStatus.UNUSED.name } }
    var selectedCardId by remember { mutableStateOf(unusedCards.firstOrNull()?.id) }
    var pkgMenu by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تجديد: ${subscriber.fullName}", "Renew: ${subscriber.fullName}"), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.packages.isEmpty()) {
                    Text(tr("أضف باقة أولاً من شاشة الباقات.", "Add a package first."))
                } else {
                    ExposedDropdownMenuBox(expanded = pkgMenu, onExpandedChange = { pkgMenu = !pkgMenu }) {
                        OutlinedTextField(
                            value = selectedPkg?.let { "${it.name} (${formatIqd(subscriber.effectiveRenewalPrice(it.sellingPrice))})" }.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(tr("الباقة", "Package")) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = pkgMenu) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = pkgMenu, onDismissRequest = { pkgMenu = false }) {
                            state.packages.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text("${p.name} - ${formatIqd(subscriber.effectiveRenewalPrice(p.sellingPrice))}") },
                                    onClick = {
                                        selectedPkg = p
                                        paidInput = subscriber.effectiveRenewalPrice(p.sellingPrice).toLong().toString()
                                        pkgMenu = false
                                    }
                                )
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PaymentMode.entries.forEach { m ->
                            TextButton(
                                enabled = !isFreeTrial,
                                onClick = { mode = m },
                                contentPadding = TinyButtonPadding,
                                modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 32.dp)
                            ) {
                                Text(
                                    text = m.labelAr,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (mode == m && !isFreeTrial) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (mode == PaymentMode.PARTIAL && !isFreeTrial) {
                        NumberTextField(value = paidInput, onValueChange = { paidInput = it }, label = tr("المبلغ المدفوع", "Cash Paid"))
                    }
                    if (mode == PaymentMode.CARD && unusedCards.isEmpty() && !isFreeTrial) {
                        Text(tr("لا توجد كارتات غير مستعملة متاحة.", "No unused scratch cards available."), color = CoralDanger)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("اشتراك تجريبي مجاني (7 أيام)", "Free 7-Day Trial"), modifier = Modifier.weight(1f))
                        Switch(checked = isFreeTrial, onCheckedChange = { isFreeTrial = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("البدء بعد انتهاء الباقة الحالية", "Start after current expiry"), modifier = Modifier.weight(1f))
                        Switch(checked = queueAfterExpiry, onCheckedChange = { queueAfterExpiry = it })
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedPkg != null && (isFreeTrial || mode != PaymentMode.CARD || selectedCardId != null),
                onClick = {
                    val p = selectedPkg!!
                    if (isFreeTrial) {
                        viewModel.renewSubscriber(
                            subscriber = subscriber,
                            pkg = p.copy(durationDays = 7L, sellingPrice = 0.0, purchaseCost = 0.0),
                            paymentMode = PaymentMode.CASH,
                            paidAmount = 0.0,
                            startAfterExpiry = queueAfterExpiry,
                            cardId = null
                        )
                    } else {
                        viewModel.renewSubscriber(
                            subscriber = subscriber,
                            pkg = p,
                            paymentMode = mode,
                            paidAmount = paidInput.toDoubleOrNull() ?: subscriber.effectiveRenewalPrice(p.sellingPrice),
                            startAfterExpiry = queueAfterExpiry,
                            cardId = if (mode == PaymentMode.CARD) selectedCardId else null
                        )
                    }
                    onDismiss()
                }
            ) { Text(tr("تأكيد التجديد", "Renew")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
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
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
