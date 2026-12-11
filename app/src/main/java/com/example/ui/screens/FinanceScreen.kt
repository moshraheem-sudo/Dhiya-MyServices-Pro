package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.ExportPrintHelper
import com.example.core.utils.formatDate
import com.example.core.utils.formatDateTime
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.ExpenseCategory
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.RecurringExpense
import com.example.data.model.TransactionType
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.NumberTextField
import com.example.ui.components.StatusPill
import com.example.ui.components.TinyButtonPadding
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinanceScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) } // 0 Overview, 1 Debts, 2 Expenses, 3 Recurring, 4 Cashbox, 5 Archive
    var expenseDateFilter by remember { mutableStateOf("ALL") } // ALL, TODAY, WEEK, MONTH
    var showAddExpense by remember { mutableStateOf(false) }
    var showAddRecurring by remember { mutableStateOf(false) }
    var showSettleDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("المالية والصندوق", "Finance & Cashbox"),
                onBack = onBack,
                actions = {
                    when (tab) {
                        2 -> if (state.rolePermissions.canAddExpenses) {
                            CompactButton(text = tr("مصروف", "Expense"), onClick = { showAddExpense = true }, modifier = Modifier.testTag("finance_add_expense_btn"))
                        }
                        3 -> if (state.rolePermissions.canAddExpenses) {
                            CompactButton(text = tr("ثابت", "Recurring"), onClick = { showAddRecurring = true }, modifier = Modifier.testTag("finance_add_recurring_btn"))
                        }
                        4 -> if (state.rolePermissions.canSettleCashbox) {
                            CompactButton(
                                text = tr("تسوية", "Settle"),
                                onClick = { showSettleDialog = true },
                                modifier = Modifier.testTag("settle_cashbox_btn")
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(tr("النظرة المالية", "Overview")) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(tr("الديون", "Debts")) })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(tr("المصاريف", "Expenses")) })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text(tr("المصاريف الثابتة", "Recurring")) })
                Tab(selected = tab == 4, onClick = { tab = 4 }, text = { Text(tr("تسوية الصندوق", "Cashbox")) })
                Tab(selected = tab == 5, onClick = { tab = 5 }, text = { Text(tr("الأرشيف", "Archive")) })
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (tab) {
                    0 -> {
                        val k = state.kpis
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = EmeraldSecondary) {
                                Text(tr("معادلة صافي الربح", "Net Profit Formula"), fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(tr("إجمالي المبيعات: ${formatIqd(k.totalSalesRevenue)}", "Sales: ${formatIqd(k.totalSalesRevenue)}"))
                                Text(tr("(-) المصاريف: ${formatIqd(k.expensesTotal)}", "(-) Expenses: ${formatIqd(k.expensesTotal)}"), color = CoralDanger)
                                Text(tr("(-) كلفة الباقات والمواد: ${formatIqd(k.packagesCostTotal)}", "(-) Packages Cost: ${formatIqd(k.packagesCostTotal)}"), color = AmberWarning)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    tr("(=) صافي الربح: ${formatIqd(k.netProfit)}", "(=) Net Profit: ${formatIqd(k.netProfit)}"),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (k.netProfit >= 0) EmeraldSecondary else CoralDanger
                                )
                            }
                        }
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                Text(tr("ملخص السيولة والديون", "Liquidity & Debts Summary"), fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(tr("الرصيد المتوقع بالصندوق: ${formatIqd(k.expectedCashboxBalance)}", "Expected Cashbox: ${formatIqd(k.expectedCashboxBalance)}"))
                                Text(tr("ديون المشتركين: ${formatIqd(k.totalSubscriberDebt)}", "Subscriber Debts: ${formatIqd(k.totalSubscriberDebt)}"))
                                Text(tr("ديون المحذوفين: ${formatIqd(k.totalDeletedDebt)}", "Deleted Debts: ${formatIqd(k.totalDeletedDebt)}"))
                                Text(tr("ديون المدراء: ${formatIqd(k.totalManagerDebt)}", "Manager Debts: ${formatIqd(k.totalManagerDebt)}"))
                                Text(tr("أرصدة المشتركين الدائنة: ${formatIqd(k.totalCredits)}", "Subscriber Credits: ${formatIqd(k.totalCredits)}"))
                            }
                        }
                    }

                    1 -> {
                        val debtors = state.subscribers.filter { it.debtAmount > 0 }
                        item { Text(tr("ديون المشتركين الحاليين (${debtors.size})", "Active Subscriber Debts"), fontWeight = FontWeight.Bold) }
                        items(debtors, key = { "sub_${it.id}" }) { sub ->
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = AmberWarning) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sub.fullName, fontWeight = FontWeight.Bold)
                                        Text("${sub.phone} · ${formatIqd(sub.debtAmount)}", color = CoralDanger)
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    if (state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance) {
                                        CompactButton(
                                            text = tr("تسديد كامل", "Pay Full"),
                                            onClick = { viewModel.payOrAddDebtOrCredit(sub, sub.debtAmount) }
                                        )
                                    }
                                }
                            }
                        }
                        if (state.deletedDebts.isNotEmpty()) {
                            item { Text(tr("ديون المشتركين المحذوفين (${state.deletedDebts.size})", "Deleted Subscriber Debts"), fontWeight = FontWeight.Bold) }
                            items(state.deletedDebts, key = { "del_${it.id}" }) { dd ->
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CoralDanger) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(dd.subscriberName, fontWeight = FontWeight.Bold)
                                            Text("${dd.username} · المتبقي: ${formatIqd(dd.remainingDebt)}", color = CoralDanger)
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        if (dd.remainingDebt > 0 && (state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance)) {
                                            CompactButton(
                                                text = tr("تحصيل", "Collect"),
                                                onClick = { viewModel.payDeletedDebt(dd, dd.remainingDebt) }
                                            )
                                        } else if (dd.remainingDebt <= 0) {
                                            StatusPill(text = tr("مسدد", "Cleared"), color = EmeraldSecondary)
                                        }
                                    }
                                }
                            }
                        }
                        val managerDebtors = state.teamMembers.filter { it.role == com.example.data.model.TeamRole.SUB_MANAGER.name && it.debt > 0.0 }
                        if (managerDebtors.isNotEmpty()) {
                            item { Text(tr("ديون المدراء (${managerDebtors.size})", "Sub-Manager Debts"), fontWeight = FontWeight.Bold) }
                            items(managerDebtors, key = { "mgrd_${it.id}" }) { mgr ->
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(mgr.name, fontWeight = FontWeight.Bold)
                                            Text("${mgr.phone} · دين: ${formatIqd(mgr.debt)}", color = AmberWarning)
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        if (state.rolePermissions.canManageFinance) {
                                            CompactButton(
                                                text = tr("تسديد", "Settle Debt"),
                                                onClick = { viewModel.performTeamAction(mgr, "PAY_DEBT", mgr.debt) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (debtors.isEmpty() && state.deletedDebts.isEmpty() && managerDebtors.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.AccountBalance,
                                    title = tr("لا توجد ديون مستحقة", "No Outstanding Debts"),
                                    description = tr("جميع حسابات المشتركين والمدراء مسددة حالياً.", "All subscriber and manager ledgers are clear.")
                                )
                            }
                        }
                    }

                    2 -> {
                        val now = System.currentTimeMillis()
                        val cutoff = when (expenseDateFilter) {
                            "TODAY" -> now - 86_400_000L
                            "WEEK" -> now - 7L * 86_400_000L
                            "MONTH" -> now - 30L * 86_400_000L
                            else -> 0L
                        }
                        val expenses = state.transactions.filter {
                            (it.type == TransactionType.EXPENSE.name || it.type == TransactionType.RECURRING_EXPENSE.name) &&
                                it.occurredAtMillis >= cutoff
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("ALL" to tr("الكل", "All"), "TODAY" to tr("اليوم", "Today"), "WEEK" to tr("أسبوع", "Week"), "MONTH" to tr("شهر", "Month")).forEach { (k, lbl) ->
                                    FilterChip(
                                        selected = expenseDateFilter == k,
                                        onClick = { expenseDateFilter = k },
                                        label = { Text(lbl, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                    )
                                }
                            }
                        }
                        items(expenses, key = { it.id }) { tx ->
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = if (tx.cancelled) MaterialTheme.colorScheme.outline else CoralDanger) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(tx.title, fontWeight = FontWeight.Bold)
                                        Text("${formatDateTime(tx.occurredAtMillis)} · ${tx.actorName}", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(formatIqd(tx.amount), color = CoralDanger, fontWeight = FontWeight.Bold)
                                        if (!tx.cancelled && state.rolePermissions.canManageFinance) {
                                            TextButton(
                                                onClick = { viewModel.cancelTransaction(tx.id, cancelOnly = true) },
                                                contentPadding = TinyButtonPadding,
                                                modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 30.dp)
                                            ) {
                                                Text(tr("إلغاء", "Cancel"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                            }
                                        } else if (tx.cancelled) {
                                            StatusPill(text = tr("ملغى", "Cancelled"), color = AmberWarning)
                                        }
                                    }
                                }
                            }
                        }
                        if (expenses.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.ReceiptLong,
                                    title = tr("لا توجد مصاريف في هذه الفترة", "No Expenses Found"),
                                    description = tr("سجّل مصروفاً تشغيلياً أو غيّر مرشح التاريخ.", "Add an expense or adjust the date filter."),
                                    actionText = if (state.rolePermissions.canAddExpenses) tr("إضافة مصروف", "Add Expense") else null,
                                    onAction = { showAddExpense = true }
                                )
                            }
                        }
                    }

                    3 -> {
                        if (state.recurringExpenses.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.ReceiptLong,
                                    title = tr("لا توجد مصاريف ثابتة", "No Recurring Expenses"),
                                    description = tr("أضف التزامات الإيجار أو الرواتب الدورية لتنبيهك عند الاستحقاق.", "Add recurring monthly rent or utility items."),
                                    actionText = if (state.rolePermissions.canAddExpenses) tr("إضافة مصروف ثابت", "Add Recurring") else null,
                                    onAction = { showAddRecurring = true }
                                )
                            }
                        }
                        items(state.recurringExpenses, key = { it.id }) { rec ->
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = if (rec.paused) AmberWarning else CyanPrimary) {
                                Text(rec.title, fontWeight = FontWeight.Bold)
                                Text("${formatIqd(rec.amount)} · ${rec.frequency} · الاستحقاق: ${formatDate(rec.nextDueMillis)}", style = MaterialTheme.typography.bodySmall)
                                if (state.rolePermissions.canAddExpenses) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CompactButton(
                                            text = tr("تسجيل الآن", "Record"),
                                            onClick = { viewModel.processRecurringExpense(rec, recordNow = true, skipNext = false, togglePause = false) }
                                        )
                                        CompactOutlinedButton(
                                            text = tr("تخطي", "Skip"),
                                            icon = Icons.Filled.SkipNext,
                                            onClick = { viewModel.processRecurringExpense(rec, recordNow = false, skipNext = true, togglePause = false) }
                                        )
                                        CompactOutlinedButton(
                                            text = if (rec.paused) tr("تشغيل", "Resume") else tr("إيقاف", "Pause"),
                                            icon = if (rec.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                            onClick = { viewModel.processRecurringExpense(rec, recordNow = false, skipNext = false, togglePause = true) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    4 -> {
                        item {
                            val unsettledByActor = state.transactions.filter { !it.cancelled && !it.settled }.groupBy { it.actorName }
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                Text(tr("الصندوق الحالي وحصة كل منفّذ", "Current Cashbox & Actor Breakdown"), fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(tr("الرصيد الافتتاحي / المدور: ${formatIqd(state.kpis.openingCashbox)}", "Opening: ${formatIqd(state.kpis.openingCashbox)}"))
                                Text(tr("الرصيد المتوقع عند الاستلام: ${formatIqd(state.kpis.expectedCashboxBalance)}", "Expected: ${formatIqd(state.kpis.expectedCashboxBalance)}"), color = EmeraldSecondary, fontWeight = FontWeight.Bold)
                                if (unsettledByActor.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    unsettledByActor.forEach { (actor, txs) ->
                                        val net = txs.sumOf { tx ->
                                            if (tx.type == TransactionType.EXPENSE.name || tx.type == TransactionType.RECURRING_EXPENSE.name || tx.type == TransactionType.PURCHASE.name || tx.type == TransactionType.CARD_ORDER.name) -tx.amount
                                            else tx.amount
                                        }
                                        Text("• $actor: ${formatIqd(net)} (${txs.size} حركة)", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        if (state.settlements.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.AccountBalance,
                                    title = tr("لا توجد تسويات صندوق سابقة", "No Settlements Yet"),
                                    description = tr("نفّذ أول تسوية صندوق لتثبيت الرصيد المدور وإصدار سند استلام.", "Create a settlement voucher to close the current shift."),
                                    actionText = if (state.rolePermissions.canSettleCashbox) tr("تسوية الصندوق", "Settle Cashbox") else null,
                                    onAction = { showSettleDialog = true }
                                )
                            }
                        }
                        items(state.settlements, key = { it.id }) { stl ->
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Text(tr("سند تسوية #${stl.id.takeLast(6)}", "Settlement #${stl.id.takeLast(6)}"), fontWeight = FontWeight.Bold)
                                Text("${formatDateTime(stl.settledAtMillis)} · ${stl.actorName}", style = MaterialTheme.typography.bodySmall)
                                Text(tr("المتوقع: ${formatIqd(stl.expectedAmount)} | المستلم: ${formatIqd(stl.actualReceived)} | الفرق: ${formatIqd(stl.differenceAmount)}", "Expected: ${formatIqd(stl.expectedAmount)} | Actual: ${formatIqd(stl.actualReceived)}"), style = MaterialTheme.typography.bodySmall)
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CompactOutlinedButton(
                                        text = tr("طباعة السند", "Print Voucher"),
                                        onClick = {
                                            val pdf = ExportPrintHelper.generateDocumentPdf(
                                                context, "settlement_${stl.id.take(6)}",
                                                "Cashbox Settlement Voucher",
                                                formatDateTime(stl.settledAtMillis),
                                                listOf(
                                                    "Actor" to stl.actorName,
                                                    "Expected" to formatIqd(stl.expectedAmount),
                                                    "Received" to formatIqd(stl.actualReceived),
                                                    "Difference" to formatIqd(stl.differenceAmount)
                                                ),
                                                state.activeCompany?.name ?: "MyServices Pro",
                                                state.prefs.paperSize
                                            )
                                            ExportPrintHelper.printPdfFile(context, "سند تسوية", pdf)
                                        }
                                    )
                                    if (!stl.cancelled && state.rolePermissions.canSettleCashbox) {
                                        TextButton(
                                            onClick = { viewModel.cancelSettlement(stl) },
                                            colors = ButtonDefaults.textButtonColors(contentColor = CoralDanger),
                                            contentPadding = TinyButtonPadding,
                                            modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 36.dp)
                                        ) { Text(tr("إلغاء التسوية", "Cancel"), maxLines = 1, softWrap = false) }
                                    } else if (stl.cancelled) {
                                        StatusPill(text = tr("ملغى", "Cancelled"), color = CoralDanger)
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        val archived = state.transactions.filter { it.settled || it.cancelled }
                        if (archived.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.ReceiptLong,
                                    title = tr("الأرشيف فارغ", "Archive is Empty"),
                                    description = tr("تظهر هنا الحركات المسوّاة أو الملغاة تلقائياً.", "Settled or voided financial transactions appear here.")
                                )
                            }
                        }
                        items(archived, key = { it.id }) { tx ->
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(tx.title, fontWeight = FontWeight.SemiBold)
                                        Text("${formatDateTime(tx.occurredAtMillis)} · ${if (tx.settled) "مسوّى" else "ملغى"}", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(formatIqd(tx.amount), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddExpense) {
        var title by remember { mutableStateOf("") }
        var amount by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddExpense = false },
            title = { Text(tr("إضافة مصروف", "Add Expense")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(tr("البيان", "Title")) }, modifier = Modifier.fillMaxWidth())
                    NumberTextField(value = amount, onValueChange = { amount = it }, label = tr("المبلغ", "Amount"))
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(tr("ملاحظات", "Notes")) }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = title.isNotBlank() && (amount.toDoubleOrNull() ?: 0.0) > 0,
                    onClick = {
                        val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                        viewModel.addExpense(compId, title, amount.toDoubleOrNull() ?: 0.0, notes.ifBlank { null })
                        showAddExpense = false
                    }
                ) { Text(tr("حفظ", "Save")) }
            },
            dismissButton = { TextButton(onClick = { showAddExpense = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showAddRecurring) {
        var title by remember { mutableStateOf("") }
        var amount by remember { mutableStateOf("") }
        var freq by remember { mutableStateOf(RecurrenceFrequency.MONTHLY) }
        var autoAdd by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAddRecurring = false },
            title = { Text(tr("إضافة مصروف ثابت دوري", "Add Recurring Expense")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(tr("العنوان", "Title")) }, modifier = Modifier.fillMaxWidth())
                    NumberTextField(value = amount, onValueChange = { amount = it }, label = tr("المبلغ", "Amount"))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        RecurrenceFrequency.entries.take(3).forEach { f ->
                            FilterChip(
                                selected = freq == f,
                                onClick = { freq = f },
                                label = { Text(f.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("إضافة تلقائية عند الاستحقاق", "Auto add when due"), modifier = Modifier.weight(1f))
                        Switch(checked = autoAdd, onCheckedChange = { autoAdd = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = title.isNotBlank() && (amount.toDoubleOrNull() ?: 0.0) > 0,
                    onClick = {
                        val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                        viewModel.saveRecurringExpense(
                            RecurringExpense(
                                companyId = compId,
                                title = title.trim(),
                                category = ExpenseCategory.RENT.name,
                                amount = amount.toDoubleOrNull() ?: 0.0,
                                frequency = freq.name,
                                autoAdd = autoAdd
                            )
                        )
                        showAddRecurring = false
                    }
                ) { Text(tr("حفظ", "Save")) }
            },
            dismissButton = { TextButton(onClick = { showAddRecurring = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showSettleDialog) {
        var actual by remember { mutableStateOf(state.kpis.expectedCashboxBalance.toLong().toString()) }
        var notes by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSettleDialog = false },
            title = { Text(tr("تسوية الصندوق", "Settle Cashbox")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("المبلغ المتوقع: ${formatIqd(state.kpis.expectedCashboxBalance)}", "Expected: ${formatIqd(state.kpis.expectedCashboxBalance)}"))
                    NumberTextField(value = actual, onValueChange = { actual = it }, label = tr("المبلغ المستلم فعلياً", "Actual Received"))
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(tr("ملاحظات التسوية", "Notes")) }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                    viewModel.createSettlement(compId, actual.toDoubleOrNull() ?: 0.0, notes.ifBlank { null })
                    showSettleDialog = false
                }) { Text(tr("إتمام التسوية", "Settle")) }
            },
            dismissButton = { TextButton(onClick = { showSettleDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
}
