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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.PaymentMode
import com.example.data.model.Subscriber
import com.example.data.model.TeamMember
import com.example.ui.components.ErpCard
import com.example.ui.components.NumberTextField
import com.example.ui.components.TinyButtonPadding
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

enum class QuickActionKind {
    ADD_SUBSCRIBER,
    RENEW_SUBSCRIPTION,
    PAY_DEBT,
    ADD_DEBT,
    ADD_EXPENSE,
    EMPLOYEE_TX
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickActionsModalSheet(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onDismiss: () -> Unit,
    onOpenAddSubscriber: () -> Unit
) {
    var activeDialog by remember { mutableStateOf<QuickActionKind?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = tr("إجراءات سريعة", "Quick Actions"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = tr(
                    "تنفيذ العمليات اليومية الفورية الصلاحية: ${state.rolePermissions.activeRole}",
                    "Execute instant daily operations (${state.rolePermissions.activeRole})"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickActionTile(
                    title = tr("إضافة مشترك", "Add Subscriber"),
                    subtitle = tr("إنشاء مشترك جديد في النظام", "Create new subscriber"),
                    icon = Icons.Filled.PersonAdd,
                    color = CyanPrimary,
                    enabled = state.rolePermissions.canAddSubscribers,
                    testTag = "qa_add_subscriber",
                    onClick = {
                        onDismiss()
                        onOpenAddSubscriber()
                    },
                    modifier = Modifier.weight(1f)
                )
                QuickActionTile(
                    title = tr("تجديد اشتراك", "Renew Plan"),
                    subtitle = tr("تجديد اشتراك مشترك موجود", "Renew existing plan"),
                    icon = Icons.Filled.Autorenew,
                    color = EmeraldSecondary,
                    enabled = state.rolePermissions.canRenewSubscribers,
                    testTag = "qa_renew",
                    onClick = { activeDialog = QuickActionKind.RENEW_SUBSCRIPTION },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickActionTile(
                    title = tr("تسديد دين", "Pay Debt"),
                    subtitle = tr("تحصيل وتسديد دين مشترك", "Collect & pay debt"),
                    icon = Icons.Filled.Payments,
                    color = EmeraldSecondary,
                    enabled = state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance,
                    testTag = "qa_pay_debt",
                    onClick = { activeDialog = QuickActionKind.PAY_DEBT },
                    modifier = Modifier.weight(1f)
                )
                QuickActionTile(
                    title = tr("إضافة دين", "Add Debt"),
                    subtitle = tr("تسجيل دين جديد على مشترك", "Record new debt"),
                    icon = Icons.Filled.AccountBalanceWallet,
                    color = AmberWarning,
                    enabled = state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance,
                    testTag = "qa_add_debt",
                    onClick = { activeDialog = QuickActionKind.ADD_DEBT },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickActionTile(
                    title = tr("إضافة مصروف", "Add Expense"),
                    subtitle = tr("تسجيل مصروف تشغيلي جديد", "Log operating expense"),
                    icon = Icons.Filled.ReceiptLong,
                    color = CoralDanger,
                    enabled = state.rolePermissions.canAddExpenses,
                    testTag = "qa_add_expense",
                    onClick = { activeDialog = QuickActionKind.ADD_EXPENSE },
                    modifier = Modifier.weight(1f)
                )
                QuickActionTile(
                    title = tr("حركة موظف", "Staff Action"),
                    subtitle = tr("سلفة، قرض، مكافأة أو خصم", "Advance, loan, bonus or deduct"),
                    icon = Icons.Filled.Badge,
                    color = VioletTertiary,
                    enabled = state.rolePermissions.canManageTeam,
                    testTag = "qa_employee_tx",
                    onClick = { activeDialog = QuickActionKind.EMPLOYEE_TX },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    when (activeDialog) {
        QuickActionKind.RENEW_SUBSCRIPTION -> QuickRenewDialog(state, viewModel) {
            activeDialog = null
            onDismiss()
        }
        QuickActionKind.PAY_DEBT -> QuickDebtDialog(state, viewModel, isAddDebt = false) {
            activeDialog = null
            onDismiss()
        }
        QuickActionKind.ADD_DEBT -> QuickDebtDialog(state, viewModel, isAddDebt = true) {
            activeDialog = null
            onDismiss()
        }
        QuickActionKind.ADD_EXPENSE -> QuickExpenseDialog(state, viewModel) {
            activeDialog = null
            onDismiss()
        }
        QuickActionKind.EMPLOYEE_TX -> QuickEmployeeTxDialog(state, viewModel) {
            activeDialog = null
            onDismiss()
        }
        else -> Unit
    }
}

@Composable
private fun QuickActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveColor = if (enabled) color else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    ErpCard(
        modifier = modifier.testTag(testTag),
        accentColor = effectiveColor,
        onClick = if (enabled) onClick else null,
        contentPadding = PaddingValues(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = title, tint = effectiveColor, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else effectiveColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun QuickRenewDialog(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onDone: () -> Unit
) {
    var selectedSub by remember { mutableStateOf(state.subscribers.firstOrNull()) }
    var selectedPkg by remember(selectedSub) {
        mutableStateOf(
            state.packages.firstOrNull { it.id == selectedSub?.packageId } ?: state.packages.firstOrNull()
        )
    }
    var paymentMode by remember { mutableStateOf(PaymentMode.CASH) }
    var paidInput by remember(selectedPkg, selectedSub) {
        val def = selectedPkg?.let { selectedSub?.effectiveRenewalPrice(it.sellingPrice) ?: it.sellingPrice } ?: 0.0
        mutableStateOf(def.toLong().toString())
    }
    var queueAfterExpiry by remember { mutableStateOf(false) }
    var subExpanded by remember { mutableStateOf(false) }
    var pkgExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(tr("تجديد اشتراك سريع", "Quick Subscription Renewal"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.subscribers.isEmpty() || state.packages.isEmpty()) {
                    Text(tr("أضف مشتركاً وباقة أولاً لإتمام التجديد.", "Add a subscriber and package first."))
                } else {
                    ExposedDropdownMenuBox(expanded = subExpanded, onExpandedChange = { subExpanded = !subExpanded }) {
                        OutlinedTextField(
                            value = selectedSub?.fullName.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(tr("المشترك", "Subscriber")) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = subExpanded) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = subExpanded, onDismissRequest = { subExpanded = false }) {
                            state.subscribers.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text("${s.fullName} (${s.username})") },
                                    onClick = {
                                        selectedSub = s
                                        subExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    ExposedDropdownMenuBox(expanded = pkgExpanded, onExpandedChange = { pkgExpanded = !pkgExpanded }) {
                        OutlinedTextField(
                            value = selectedPkg?.let { "${it.name} - ${formatIqd(it.sellingPrice)}" }.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(tr("الباقة", "Package")) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = pkgExpanded) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = pkgExpanded, onDismissRequest = { pkgExpanded = false }) {
                            state.packages.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text("${p.name} - ${formatIqd(p.sellingPrice)}") },
                                    onClick = {
                                        selectedPkg = p
                                        paidInput = (selectedSub?.effectiveRenewalPrice(p.sellingPrice) ?: p.sellingPrice).toLong().toString()
                                        pkgExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(PaymentMode.CASH, PaymentMode.CREDIT, PaymentMode.PARTIAL, PaymentMode.BALANCE).forEach { mode ->
                            TextButton(
                                onClick = { paymentMode = mode },
                                contentPadding = TinyButtonPadding,
                                modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 34.dp)
                            ) {
                                Text(
                                    mode.labelAr,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (paymentMode == mode) FontWeight.Bold else FontWeight.Normal,
                                    color = if (paymentMode == mode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    if (paymentMode == PaymentMode.PARTIAL) {
                        NumberTextField(
                            value = paidInput,
                            onValueChange = { paidInput = it },
                            label = tr("المبلغ المدفوع نقداً", "Cash Paid Amount")
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("بدء الباقة بعد انتهاء الحالية", "Start after current expiry"), modifier = Modifier.weight(1f))
                        Switch(checked = queueAfterExpiry, onCheckedChange = { queueAfterExpiry = it })
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedSub != null && selectedPkg != null,
                onClick = {
                    val s = selectedSub!!
                    val p = selectedPkg!!
                    viewModel.renewSubscriber(
                        subscriber = s,
                        pkg = p,
                        paymentMode = paymentMode,
                        paidAmount = paidInput.toDoubleOrNull() ?: p.sellingPrice,
                        startAfterExpiry = queueAfterExpiry
                    )
                    onDone()
                }
            ) { Text(tr("تأكيد التجديد", "Renew")) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickDebtDialog(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    isAddDebt: Boolean,
    onDone: () -> Unit
) {
    val candidates = remember(state.subscribers, isAddDebt) {
        if (isAddDebt) state.subscribers else state.subscribers.filter { it.debtAmount > 0.0 }.ifEmpty { state.subscribers }
    }
    var selectedSub by remember { mutableStateOf(candidates.firstOrNull()) }
    var amount by remember(selectedSub) {
        mutableStateOf(if (!isAddDebt) (selectedSub?.debtAmount ?: 0.0).toLong().toString() else "")
    }
    var notes by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDone,
        title = {
            Text(
                if (isAddDebt) tr("إضافة دين لمشترك", "Add Subscriber Debt")
                else tr("تسديد دين مشترك", "Pay Subscriber Debt"),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (candidates.isEmpty()) {
                    Text(tr("لا يوجد مشتركون حالياً.", "No subscribers found."))
                } else {
                    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                        OutlinedTextField(
                            value = selectedSub?.let { "${it.fullName} (دين: ${formatIqd(it.debtAmount)})" }.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(tr("المشترك", "Subscriber")) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            candidates.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text("${s.fullName} - ${formatIqd(s.debtAmount)}") },
                                    onClick = {
                                        selectedSub = s
                                        if (!isAddDebt) amount = s.debtAmount.toLong().toString()
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }
                    NumberTextField(value = amount, onValueChange = { amount = it }, label = tr("المبلغ (د.ع)", "Amount (IQD)"))
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(tr("ملاحظات", "Notes")) }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedSub != null && (amount.toDoubleOrNull() ?: 0.0) > 0.0,
                onClick = {
                    viewModel.payOrAddDebtOrCredit(
                        subscriber = selectedSub!!,
                        amount = amount.toDoubleOrNull() ?: 0.0,
                        isAddDebt = isAddDebt,
                        notes = notes.ifBlank { null }
                    )
                    onDone()
                }
            ) { Text(tr("تنفيذ", "Confirm")) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@Composable
private fun QuickExpenseDialog(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onDone: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    val companyId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(tr("إضافة مصروف سريع", "Quick Expense"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(tr("بيان المصروف", "Expense Title")) },
                    modifier = Modifier.fillMaxWidth()
                )
                NumberTextField(value = amount, onValueChange = { amount = it }, label = tr("المبلغ (د.ع)", "Amount"))
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text(tr("ملاحظات", "Notes")) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = companyId.isNotBlank() && title.isNotBlank() && (amount.toDoubleOrNull() ?: 0.0) > 0.0,
                onClick = {
                    viewModel.addExpense(companyId, title, amount.toDoubleOrNull() ?: 0.0, notes.ifBlank { null })
                    onDone()
                }
            ) { Text(tr("حفظ المصروف", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickEmployeeTxDialog(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onDone: () -> Unit
) {
    var selectedMember by remember { mutableStateOf<TeamMember?>(state.teamMembers.firstOrNull()) }
    var actionType by remember { mutableStateOf("ADVANCE") }
    var amount by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(tr("حركة موظف / مدير", "Staff Financial Action"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.teamMembers.isEmpty()) {
                    Text(tr("أضف أعضاء الفريق أولاً من شاشة المدراء والموظفين.", "Add team members first."))
                } else {
                    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                        OutlinedTextField(
                            value = selectedMember?.name.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(tr("الموظف / المدير", "Team Member")) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            state.teamMembers.forEach { m ->
                                DropdownMenuItem(
                                    text = { Text("${m.name} (${m.role})") },
                                    onClick = { selectedMember = m; expanded = false }
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "ADVANCE" to "سلفة",
                            "LOAN" to "قرض",
                            "BONUS" to "مكافأة",
                            "DEDUCTION" to "خصم",
                            "RECHARGE" to "شحن",
                            "PAY_DEBT" to "تسديد"
                        ).forEach { (code, label) ->
                            FilterChip(
                                selected = actionType == code,
                                onClick = { actionType = code },
                                label = { Text(label, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    NumberTextField(value = amount, onValueChange = { amount = it }, label = tr("المبلغ (د.ع)", "Amount"))
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedMember != null && (amount.toDoubleOrNull() ?: 0.0) > 0.0,
                onClick = {
                    viewModel.performTeamAction(selectedMember!!, actionType, amount.toDoubleOrNull() ?: 0.0)
                    onDone()
                }
            ) { Text(tr("تنفيذ", "Submit")) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(tr("إلغاء", "Cancel")) } }
    )
}
