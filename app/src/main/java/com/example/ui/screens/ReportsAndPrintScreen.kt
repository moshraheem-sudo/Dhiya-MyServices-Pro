package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.example.core.preferences.PaperSize
import com.example.core.utils.ExportPrintHelper
import com.example.core.utils.formatDateTime
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.ProviderType
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.model.DataFreshness
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.PppoeSessionStatus
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.ReportTimeRange

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportsAndPrintScreen(
    state: MainErpUiState,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var reportTab by remember { mutableIntStateOf(0) } // 0 Fin, 1 Subscribers, 2 Activity, 3 Sessions, 4 Accounts, 5 Earthlink
    var timeRange by remember { mutableStateOf(ReportTimeRange.THIS_MONTH) }
    var customFromDays by remember { mutableStateOf("14") }
    var customToDays by remember { mutableStateOf("0") }
    var sessionSearch by remember { mutableStateOf("") }
    var thermalPreviewText by remember { mutableStateOf<String?>(null) }

    val (startMillis, endMillis) = remember(timeRange, customFromDays, customToDays) {
        val now = System.currentTimeMillis()
        if (timeRange == ReportTimeRange.CUSTOM) {
            val fromD = (customFromDays.toLongOrNull() ?: 14L).coerceAtLeast(0L)
            val toD = (customToDays.toLongOrNull() ?: 0L).coerceAtLeast(0L)
            (now - fromD * 86_400_000L) to (now - toD * 86_400_000L)
        } else {
            (timeRange.days?.let { now - it * 86_400_000L } ?: 0L) to Long.MAX_VALUE
        }
    }
    val rangedTxs = remember(state.transactions, startMillis, endMillis) {
        state.transactions.filter { it.occurredAtMillis in startMillis..endMillis }
    }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("التقارير والطباعة", "Reports & Print"),
                onBack = onBack
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = reportTab, edgePadding = 12.dp) {
                Tab(selected = reportTab == 0, onClick = { reportTab = 0 }, text = { Text(tr("مالية", "Financial")) })
                Tab(selected = reportTab == 1, onClick = { reportTab = 1 }, text = { Text(tr("المشتركين", "Subscribers")) })
                Tab(selected = reportTab == 2, onClick = { reportTab = 2 }, text = { Text(tr("النشاط", "Activity")) })
                Tab(selected = reportTab == 3, onClick = { reportTab = 3 }, text = { Text(tr("الجلسات IP/MAC", "Sessions")) })
                Tab(selected = reportTab == 4, onClick = { reportTab = 4 }, text = { Text(tr("الحسابات", "Accounts")) })
                Tab(selected = reportTab == 5, onClick = { reportTab = 5 }, text = { Text("Earthlink") })
                Tab(selected = reportTab == 6, onClick = { reportTab = 6 }, text = { Text(tr("تحليلات NOC", "NOC Analytics")) }, modifier = Modifier.testTag("reports_tab_noc_analytics"))
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("reports_screen"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ReportTimeRange.entries) { range ->
                            FilterChip(
                                selected = timeRange == range,
                                onClick = { timeRange = range },
                                label = { Text(tr(range.labelAr, range.labelEn), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    if (timeRange == ReportTimeRange.CUSTOM) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            com.example.ui.components.NumberTextField(value = customFromDays, onValueChange = { customFromDays = it }, label = tr("منذ (يوم)", "From (days ago)"), allowDecimal = false, modifier = Modifier.weight(1f))
                            com.example.ui.components.NumberTextField(value = customToDays, onValueChange = { customToDays = it }, label = tr("إلى (يوم)", "To (days ago)"), allowDecimal = false, modifier = Modifier.weight(1f))
                        }
                    }
                }

                // Export / Print Action Strip
                item {
                    val compName = state.activeCompany?.name ?: "MyServices Pro"
                    val showFinancials = state.rolePermissions.canViewFinancials && !state.prefs.privacyHideProfits
                    val summaryLines = listOfNotNull(
                        "Report" to "Tab #$reportTab (${timeRange.labelEn})",
                        "Subscribers" to "${state.subscribers.size}",
                        "NOC PPPoE Sessions" to "${state.noc.sessions.size} (${state.noc.workspaceMode.name})",
                        if (showFinancials) "Revenue" to formatIqd(rangedTxs.filter { !it.cancelled }.sumOf { it.amount }) else null,
                        if (showFinancials) "Net Profit" to formatIqd(state.kpis.netProfit) else null,
                        "Debts" to formatIqd(state.kpis.totalSubscriberDebt),
                        if (showFinancials) "Cashbox" to formatIqd(state.kpis.expectedCashboxBalance) else null
                    )
                    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                        Text(tr("تصدير وطباعة التقرير (${state.prefs.paperSize.labelAr})", "Export & Print (${state.prefs.paperSize.labelEn})"), fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CompactButton(
                                text = "PDF / طباعة",
                                icon = Icons.Filled.Print,
                                onClick = {
                                    val pdf = ExportPrintHelper.generateDocumentPdf(
                                        context, "erp_report_${timeRange.name.lowercase()}",
                                        "MyServices Pro Report",
                                        "$compName - ${timeRange.labelEn}",
                                        summaryLines,
                                        "Generated ${formatDateTime(System.currentTimeMillis())}",
                                        state.prefs.paperSize
                                    )
                                    ExportPrintHelper.printPdfFile(context, "تقرير MyServices Pro", pdf)
                                },
                                modifier = Modifier.weight(1f).testTag("print_pdf_btn")
                            )
                            CompactOutlinedButton(
                                text = "Excel CSV",
                                icon = Icons.Filled.TableChart,
                                onClick = {
                                    if (reportTab == 3 && state.noc.sessions.isNotEmpty()) {
                                        val sessionRows = state.noc.sessions.map { s ->
                                            listOf(
                                                s.username,
                                                s.subscriberName,
                                                s.framedIpAddress,
                                                s.callingStationMac,
                                                s.nasIpAddress,
                                                s.status.name,
                                                s.freshness.name,
                                                AccountingAndCounterEngine.formatBytesCompact(s.totalDownloadBytes),
                                                AccountingAndCounterEngine.formatBytesCompact(s.totalUploadBytes)
                                            )
                                        }
                                        ExportPrintHelper.exportCsvAndShare(
                                            context, "noc_sessions_report",
                                            listOf("Username", "Subscriber", "FramedIP", "MAC", "NAS", "Status", "Freshness", "Download", "Upload"),
                                            sessionRows
                                        )
                                    } else {
                                        val rows = rangedTxs.map { tx ->
                                            listOf(tx.title, tx.type, tx.amount.toString(), tx.actorName, formatDateTime(tx.occurredAtMillis))
                                        }
                                        ExportPrintHelper.exportCsvAndShare(
                                            context, "erp_transactions",
                                            listOf("Title", "Type", "Amount", "Actor", "Date"),
                                            rows
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f).testTag("export_csv_btn")
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CompactOutlinedButton(
                                text = tr("مشاركة PDF", "Share PDF"),
                                icon = Icons.Filled.PictureAsPdf,
                                onClick = {
                                    val pdf = ExportPrintHelper.generateDocumentPdf(
                                        context, "share_report",
                                        "MyServices Pro Report", compName, summaryLines, "MyServices Pro", state.prefs.paperSize
                                    )
                                    ExportPrintHelper.shareFile(context, pdf, "application/pdf", "مشاركة PDF")
                                },
                                modifier = Modifier.weight(1f)
                            )
                            CompactOutlinedButton(
                                text = tr("معاينة POS", "POS Preview"),
                                icon = Icons.Filled.ReceiptLong,
                                onClick = {
                                    val paper = if (state.prefs.paperSize == PaperSize.A4) PaperSize.POS_80 else state.prefs.paperSize
                                    thermalPreviewText = ExportPrintHelper.buildThermalReceiptPreview(
                                        compName, "تقرير (${timeRange.labelAr})", summaryLines, "شكراً لتعاملكم", paper
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                when (reportTab) {
                    0 -> {
                        if (!state.rolePermissions.canViewFinancials) {
                            item {
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = AmberWarning) {
                                    Text(tr("التفاصيل المالية مقيدة للدور الحالي", "Financial Reports Restricted"), fontWeight = FontWeight.Bold, color = AmberWarning)
                                    Text(
                                        tr("دورك (${state.rolePermissions.activeRole}) لا يملك صلاحية عرض التقارير المالية والصندوق.", "Role ${state.rolePermissions.activeRole} does not have financial viewing access."),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        } else {
                            val rev = rangedTxs.filter { !it.cancelled }.sumOf { it.amount }
                            val profit = rangedTxs.filter { !it.cancelled }.sumOf { it.profitAmount }
                            item {
                                ErpCard(modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("الملخص المالي للفترة", "Period Financial Summary"), fontWeight = FontWeight.Bold)
                                    Text(tr("عدد الحركات: ${rangedTxs.size}", "Transactions: ${rangedTxs.size}"))
                                    if (!state.prefs.privacyHideProfits) {
                                        Text(tr("الإيرادات: ${formatIqd(rev)}", "Revenue: ${formatIqd(rev)}"), color = EmeraldSecondary)
                                        Text(tr("الأرباح: ${formatIqd(profit)}", "Profit: ${formatIqd(profit)}"), color = CyanPrimary)
                                    } else {
                                        Text(tr("الأرباح مخفية حسب إعدادات الخصوصية", "Profits hidden by privacy scope"), style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                                    }
                                }
                            }
                            items(rangedTxs.take(20), key = { it.id }) { tx ->
                                ErpCard(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(tx.title, fontWeight = FontWeight.SemiBold)
                                            Text("${tx.type} · ${formatDateTime(tx.occurredAtMillis)}", style = MaterialTheme.typography.labelSmall)
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(formatIqd(tx.amount), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Text(tr("ملخص اشتراكات المشتركين", "Subscribers Breakdown"), fontWeight = FontWeight.Bold)
                                Text(tr("الإجمالي: ${state.kpis.totalSubscribers} | نشط: ${state.kpis.activeCount} | منتهي: ${state.kpis.expiredCount}", "Total: ${state.kpis.totalSubscribers}"))
                                Text(tr("إجمالي الديون: ${formatIqd(state.kpis.totalSubscriberDebt)}", "Debts: ${formatIqd(state.kpis.totalSubscriberDebt)}"))
                            }
                        }
                    }

                    2 -> {
                        items(state.messageLogs.take(15), key = { it.id }) { log ->
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Text("${log.channel}: ${log.recipientName}", fontWeight = FontWeight.Bold)
                                Text(log.previewText, style = MaterialTheme.typography.bodySmall)
                                Text(formatDateTime(log.sentAtMillis), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    3 -> {
                        val qSess = sessionSearch.trim().lowercase()
                        val nocMatched = state.noc.sessions.filter { s ->
                            qSess.isEmpty() ||
                                s.subscriberName.lowercase().contains(qSess) ||
                                s.username.lowercase().contains(qSess) ||
                                s.framedIpAddress.lowercase().contains(qSess) ||
                                s.callingStationMac.lowercase().contains(qSess) ||
                                s.nasIpAddress.lowercase().contains(qSess)
                        }
                        val coveredSubs = nocMatched.flatMap { listOfNotNull(it.subscriberId, it.username.lowercase()) }.toSet()
                        val fallbackSubs = state.subscribers.filter { sub ->
                            sub.id !in coveredSubs && sub.username.lowercase() !in coveredSubs && (
                                qSess.isEmpty() ||
                                    sub.fullName.lowercase().contains(qSess) ||
                                    sub.username.lowercase().contains(qSess) ||
                                    sub.ipAddress.orEmpty().lowercase().contains(qSess) ||
                                    sub.macAddress.orEmpty().lowercase().contains(qSess)
                                )
                        }
                        item {
                            com.example.ui.components.SearchInputField(
                                query = sessionSearch,
                                onQueryChange = { sessionSearch = it },
                                placeholder = tr("بحث بالاسم، اليوزر، IP، MAC، أو NAS...", "Search user, IP, MAC, or NAS..."),
                                testTag = "reports_sessions_search"
                            )
                        }
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        tr("جلسات NOC المقاسة (${nocMatched.size}) · المشتركين (${fallbackSubs.size})", "NOC Sessions (${nocMatched.size}) · Fallback (${fallbackSubs.size})"),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    StatusPill(
                                        text = if (state.noc.workspaceMode == NocWorkspaceMode.LIVE_PERSISTENT) tr("فعلي", "Live") else tr("محاكاة", "Demo"),
                                        color = if (state.noc.workspaceMode == NocWorkspaceMode.LIVE_PERSISTENT) EmeraldSecondary else AmberWarning
                                    )
                                }
                            }
                        }
                        items(nocMatched, key = { "noc_sess_${it.sessionId}" }) { sess ->
                            val site = state.noc.sites.firstOrNull { it.id == sess.siteId }
                            val sector = state.noc.sectors.firstOrNull { it.id == sess.sectorId }
                            val stColor = when (sess.status) {
                                PppoeSessionStatus.ACTIVE -> EmeraldSecondary
                                PppoeSessionStatus.STALE -> AmberWarning
                                PppoeSessionStatus.EXPIRED_BLOCKED -> CoralDanger
                                PppoeSessionStatus.UNKNOWN, PppoeSessionStatus.CLOSED -> VioletTertiary
                            }
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = stColor) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${sess.subscriberName} (@${sess.username})", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "IP: ${sess.framedIpAddress.ifBlank { "—" }} · MAC: ${sess.callingStationMac.ifBlank { "—" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        StatusPill(text = sess.status.labelAr, color = stColor)
                                        DataFreshnessBadge(sess.freshness)
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("NAS: ${sess.nasIpAddress.ifBlank { sess.nasNodeId }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (site != null || sector != null) {
                                        Text("${site?.name ?: ""} ${sector?.name ?: ""}".trim(), style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                                    }
                                    Text(
                                        "↓ ${AccountingAndCounterEngine.formatBytesCompact(sess.totalDownloadBytes)} · ↑ ${AccountingAndCounterEngine.formatBytesCompact(sess.totalUploadBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldSecondary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        items(fallbackSubs, key = { "sess_${it.id}" }) { sub ->
                            val binding = state.noc.subscriberBindings.firstOrNull { it.subscriberId == sub.id }
                            val freshness = binding?.freshness
                                ?: if (state.noc.workspaceMode == NocWorkspaceMode.SYNTHETIC_DEMO) DataFreshness.SIMULATED else DataFreshness.UNKNOWN
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${sub.fullName} (${sub.username})", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("IP: ${sub.ipAddress ?: "—"} · MAC: ${sub.macAddress ?: "—"}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    DataFreshnessBadge(freshness)
                                }
                                Text("Session: ${sub.sessionDurationText ?: "—"} · ↓${sub.downloadGb}GB ↑${sub.uploadGb}GB", style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                            }
                        }
                    }

                    4 -> {
                        items(state.teamMembers, key = { "acc_${it.id}" }) { member ->
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Text("${member.name} (${member.role})", fontWeight = FontWeight.Bold)
                                Text("الرصيد: ${formatIqd(member.balance)} · الدين: ${formatIqd(member.debt)} · النقاط: ${member.points}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    5 -> {
                        val elSubs = state.subscribers.filter { sub ->
                            state.companies.firstOrNull { it.id == sub.companyId }?.providerType == ProviderType.EARTHLINK.name ||
                                state.activeCompany?.providerType == ProviderType.EARTHLINK.name
                        }
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Text("Earthlink Consumption Report (${elSubs.size})", fontWeight = FontWeight.Bold)
                                Text(tr("إجمالي التحميل: ${elSubs.sumOf { it.downloadGb }.toInt()} GB", "Total Download: ${elSubs.sumOf { it.downloadGb }.toInt()} GB"))
                            }
                        }
                    }

                    else -> nocHistoricalAnalyticsTab(state)
                }
            }
        }
    }

    thermalPreviewText?.let { txt ->
        AlertDialog(
            onDismissRequest = { thermalPreviewText = null },
            title = { Text(tr("معاينة الوصل الحراري (POS)", "Thermal Receipt Preview")) },
            text = {
                Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(txt, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = { thermalPreviewText = null }) { Text(tr("إغلاق", "Close")) } }
        )
    }
}
