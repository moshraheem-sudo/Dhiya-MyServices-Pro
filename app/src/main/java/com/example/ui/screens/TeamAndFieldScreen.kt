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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Group
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.FieldTask
import com.example.data.model.TaskPriority
import com.example.data.model.TaskStatus
import com.example.data.model.TaskType
import com.example.data.model.TeamMember
import com.example.data.model.TeamRole
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.NumberTextField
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
fun TeamAndFieldScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onOpenSubscriberWorkspace: (String) -> Unit = {},
    onBack: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) } // 0 Managers, 1 Employees, 2 Field Tasks, 3 Preventive & Inspections
    var showAddMember by remember { mutableStateOf(false) }
    var showAddTask by remember { mutableStateOf(false) }
    var showAddSchedule by remember { mutableStateOf(false) }
    var showRecordInspection by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<TeamMember?>(null) }
    var payrollTarget by remember { mutableStateOf<TeamMember?>(null) }
    var permsTarget by remember { mutableStateOf<TeamMember?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val canAddCurrentTab = if (tab >= 2) state.rolePermissions.canManageFieldTasks else state.rolePermissions.canManageTeam

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("الفريق والمهام", "Team & Tasks"),
                onBack = onBack,
                actions = {
                    CompactButton(
                        text = when (tab) {
                            2 -> tr("مهمة", "Task")
                            3 -> tr("وقائي", "Schedule")
                            else -> tr("عضو", "Member")
                        },
                        icon = Icons.Filled.Add,
                        enabled = canAddCurrentTab,
                        onClick = {
                            when (tab) {
                                2 -> showAddTask = true
                                3 -> showAddSchedule = true
                                else -> showAddMember = true
                            }
                        },
                        modifier = Modifier.testTag("add_team_or_task_btn")
                    )
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(tr("المدراء", "Managers")) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(tr("الموظفون", "Employees")) })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(tr("المهام (${state.fieldTasks.size})", "Tasks")) })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text(tr("الوقائية (${state.noc.preventiveSchedules.size})", "Preventive")) }, modifier = Modifier.testTag("team_tab_preventive"))
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("team_lazy_list"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (tab) {
                    0 -> {
                        val mgrs = state.teamMembers.filter { it.role == TeamRole.SUB_MANAGER.name }
                        if (mgrs.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Group,
                                    title = tr("لا يوجد مدراء فرعيون", "No Sub-Managers"),
                                    description = tr("أضف مديراً فرعياً لإدارة المشتركين والنقاط والرصيد.", "Add a sub-manager to oversee subscribers and credit balances.")
                                )
                            }
                        } else {
                        items(mgrs, key = { it.id }) { mgr ->
                            val linkedSubs = state.subscribers.count { it.managerId == mgr.id }
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(mgr.name, fontWeight = FontWeight.Bold)
                                        Text("${mgr.phone} · مشتركين: $linkedSubs · نقاط: ${mgr.points}", style = MaterialTheme.typography.bodySmall)
                                        Text(tr("الرصيد: ${formatIqd(mgr.balance)} | الدين: ${formatIqd(mgr.debt)}", "Bal: ${formatIqd(mgr.balance)} | Debt: ${formatIqd(mgr.debt)}"), color = if (mgr.debt > 0) AmberWarning else EmeraldSecondary)
                                    }
                                    if (state.rolePermissions.canManageTeam) {
                                        IconButton(onClick = { viewModel.deleteTeamMember(mgr.id) }) {
                                            Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger)
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    CompactButton(
                                        text = tr("حركة / رصيد", "Balance & Debt"),
                                        enabled = state.rolePermissions.canManageFinance,
                                        onClick = { actionTarget = mgr },
                                        modifier = Modifier.weight(1f)
                                    )
                                    CompactOutlinedButton(
                                        text = tr("تلغرام", "Telegram"),
                                        onClick = {
                                            val msg = "كشف حساب المدير ${mgr.name}: الرصيد ${formatIqd(mgr.balance)} | الدين ${formatIqd(mgr.debt)} | النقاط ${mgr.points} | المشتركون $linkedSubs"
                                            com.example.core.utils.NetworkProbeHelper.openTelegram(context, mgr.telegramHandle ?: msg)
                                        }
                                    )
                                }
                            }
                        }
                        }
                    }

                    1 -> {
                        val emps = state.teamMembers.filter { it.role != TeamRole.SUB_MANAGER.name && it.role != TeamRole.OWNER.name }
                        if (emps.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Group,
                                    title = tr("لا يوجد موظفون أو فنيون", "No Staff Members"),
                                    description = tr("أضف مهندس شبكة أو محاسباً أو فنياً ميدانياً أو دعم مبيعات.", "Add a network engineer, accountant, field technician, or sales/support staff.")
                                )
                            }
                        } else {
                        items(emps, key = { it.id }) { emp ->
                            val roleLabel = TeamRole.entries.firstOrNull { it.name == emp.role }?.labelAr ?: emp.role
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = VioletTertiary) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${emp.name} · $roleLabel", fontWeight = FontWeight.Bold)
                                        Text(tr("الراتب: ${formatIqd(emp.salaryAmount)} · السلف/الديون: ${formatIqd(emp.debt)}", "Salary: ${formatIqd(emp.salaryAmount)} · Debt: ${formatIqd(emp.debt)}"), style = MaterialTheme.typography.bodySmall)
                                        Text(tr("سقف النقد: ${formatIqd(emp.cashLimit)} · سقف الدين: ${formatIqd(emp.debtLimit)}", "Cash limit: ${formatIqd(emp.cashLimit)}"), style = MaterialTheme.typography.labelSmall)
                                    }
                                    if (state.rolePermissions.canManageTeam) {
                                        IconButton(onClick = { viewModel.deleteTeamMember(emp.id) }) {
                                            Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger)
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CompactButton(
                                        text = tr("حركة مالية", "Advance / Bonus"),
                                        enabled = state.rolePermissions.canManageFinance,
                                        onClick = { actionTarget = emp }
                                    )
                                    CompactOutlinedButton(
                                        text = tr("كشف الراتب", "Payroll"),
                                        enabled = state.rolePermissions.canManageFinance || state.rolePermissions.canViewFinancials,
                                        onClick = { payrollTarget = emp }
                                    )
                                    CompactOutlinedButton(
                                        text = tr("الصلاحيات", "Perms"),
                                        enabled = state.rolePermissions.canManageTeam,
                                        onClick = { permsTarget = emp }
                                    )
                                }
                            }
                        }
                        }
                    }

                    2 -> {
                        if (state.fieldTasks.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Build,
                                    title = tr("لا توجد مهام ميدانية", "No Field Tasks"),
                                    description = tr("أنشئ مهمة جديدة أو حوّل أعطال NOC وملاحظات المشتركين إلى مهام.", "Create a new task or dispatch from NOC outages and subscriber workspaces.")
                                )
                            }
                        } else {
                        items(state.fieldTasks, key = { it.id }) { task ->
                            val incLink = state.noc.incidentLinks.firstOrNull { it.taskId == task.id }
                            val tint = when (task.status) {
                                TaskStatus.COMPLETED.name -> EmeraldSecondary
                                TaskStatus.IN_PROGRESS.name -> CyanPrimary
                                TaskStatus.CANCELLED.name -> CoralDanger
                                else -> AmberWarning
                            }
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = tint) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(task.title, fontWeight = FontWeight.Bold)
                                        Text("${task.taskType} · ${task.priority} · ${task.assigneeName ?: "غير معيّن"}", style = MaterialTheme.typography.bodySmall)
                                        if (incLink != null) {
                                            Spacer(modifier = Modifier.height(4.dp))
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                StatusPill(
                                                    text = tr("مرتبط بعطل NOC: ${incLink.status}", "NOC Outage: ${incLink.status}"),
                                                    color = CoralDanger
                                                )
                                                if (!incLink.notificationId.isNullOrBlank()) {
                                                    StatusPill(
                                                        text = tr("إشعار مرسل", "Notified"),
                                                        color = VioletTertiary
                                                    )
                                                }
                                            }
                                        }
                                        if (!task.description.isNullOrBlank()) {
                                            Text(task.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    StatusPill(text = task.status, color = tint)
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (!task.subscriberId.isNullOrBlank()) {
                                        CompactOutlinedButton(
                                            text = tr("مساحة المشترك", "Subscriber"),
                                            icon = Icons.Filled.AccountTree,
                                            onClick = { onOpenSubscriberWorkspace(task.subscriberId) },
                                            modifier = Modifier.testTag("task_subscriber_workspace_${task.id}")
                                        )
                                    }
                                    if (task.status == TaskStatus.NEW.name) {
                                        CompactOutlinedButton(
                                            text = tr("بدء التنفيذ", "Start"),
                                            enabled = state.rolePermissions.canManageFieldTasks,
                                            onClick = { viewModel.saveFieldTask(task.copy(status = TaskStatus.IN_PROGRESS.name)) }
                                        )
                                    }
                                    if (task.status != TaskStatus.COMPLETED.name) {
                                        CompactButton(
                                            text = tr("إكمال", "Complete"),
                                            enabled = state.rolePermissions.canManageFieldTasks,
                                            onClick = { viewModel.saveFieldTask(task.copy(status = TaskStatus.COMPLETED.name)) }
                                        )
                                    }
                                }
                            }
                        }
                        }
                    }

                    else -> {
                        preventiveMaintenanceTabContent(
                            state = state,
                            viewModel = viewModel,
                            onOpenAddSchedule = { showAddSchedule = true },
                            onOpenRecordInspection = { showRecordInspection = true }
                        )
                    }
                }
            }
        }
    }

    if (showAddMember) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var role by remember { mutableStateOf(if (tab == 0) TeamRole.SUB_MANAGER else TeamRole.EMPLOYEE) }
        var salary by remember { mutableStateOf("600000") }
        var canRenew by remember { mutableStateOf(true) }
        var canReports by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddMember = false },
            title = { Text(tr("إضافة عضو فريق", "Add Team Member")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("الاسم", "Name")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text(tr("الهاتف", "Phone")) }, modifier = Modifier.fillMaxWidth())
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TeamRole.entries.filter { it != TeamRole.OWNER }.forEach { r ->
                            FilterChip(
                                selected = role == r,
                                onClick = { role = r },
                                label = { Text(r.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    if (role != TeamRole.SUB_MANAGER) {
                        NumberTextField(value = salary, onValueChange = { salary = it }, label = tr("الراتب الشهري", "Salary"))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = canRenew, onCheckedChange = { canRenew = it })
                        Text(tr("صلاحية تجديد الاشتراكات", "Can renew plans"))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = canReports, onCheckedChange = { canReports = it })
                        Text(tr("صلاحية عرض التقارير", "Can view reports"))
                    }
                }
            },
            confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = {
                    val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                    viewModel.saveTeamMember(
                        TeamMember(
                            companyId = compId,
                            name = name.trim(),
                            phone = phone.trim(),
                            role = role.name,
                            salaryAmount = salary.toDoubleOrNull() ?: 0.0,
                            canRenew = canRenew,
                            canViewReports = canReports
                        )
                    )
                    showAddMember = false
                }) { Text(tr("حفظ", "Save")) }
            },
            dismissButton = { TextButton(onClick = { showAddMember = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    actionTarget?.let { member ->
        var action by remember { mutableStateOf(if (member.role == TeamRole.SUB_MANAGER.name) "RECHARGE" else "ADVANCE") }
        var amount by remember { mutableStateOf("") }
        var points by remember { mutableStateOf("50") }
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(member.name, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val opts = if (member.role == TeamRole.SUB_MANAGER.name) {
                            listOf("RECHARGE" to "شحن", "WITHDRAW" to "سحب", "ADD_POINTS" to "نقاط", "PAY_DEBT" to "تسديد دين")
                        } else {
                            listOf("ADVANCE" to "سلفة", "LOAN" to "قرض", "BONUS" to "مكافأة", "DEDUCTION" to "خصم", "SALARY_DEDUCT" to "استقطاع راتب")
                        }
                        opts.forEach { (k, lbl) ->
                            FilterChip(
                                selected = action == k,
                                onClick = { action = k },
                                label = { Text(lbl, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    if (action == "ADD_POINTS") {
                        NumberTextField(value = points, onValueChange = { points = it }, label = tr("النقاط", "Points"), allowDecimal = false)
                    } else {
                        NumberTextField(value = amount, onValueChange = { amount = it }, label = tr("المبلغ (د.ع)", "Amount"))
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.performTeamAction(member, action, amount.toDoubleOrNull() ?: 0.0, points.toLongOrNull() ?: 0L)
                    actionTarget = null
                }) { Text(tr("تنفيذ", "Confirm")) }
            },
            dismissButton = { TextButton(onClick = { actionTarget = null }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showAddTask) {
        var title by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var type by remember { mutableStateOf(TaskType.MAINTENANCE) }
        var priority by remember { mutableStateOf(TaskPriority.HIGH) }
        val assignee = state.teamMembers.firstOrNull()
        AlertDialog(
            onDismissRequest = { showAddTask = false },
            title = { Text(tr("مهمة ميدانية جديدة", "New Field Task")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(tr("عنوان المهمة", "Title")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text(tr("التفاصيل", "Details")) }, modifier = Modifier.fillMaxWidth())
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TaskType.entries.forEach { t ->
                            FilterChip(
                                selected = type == t,
                                onClick = { type = t },
                                label = { Text(t.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TaskPriority.entries.forEach { p ->
                            FilterChip(
                                selected = priority == p,
                                onClick = { priority = p },
                                label = { Text(p.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = title.isNotBlank(), onClick = {
                    val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                    viewModel.saveFieldTask(
                        FieldTask(
                            companyId = compId,
                            title = title.trim(),
                            description = desc.ifBlank { null },
                            taskType = type.name,
                            priority = priority.name,
                            status = TaskStatus.NEW.name,
                            assigneeId = assignee?.id,
                            assigneeName = assignee?.name
                        )
                    )
                    showAddTask = false
                }) { Text(tr("حفظ المهمة", "Save Task")) }
            },
            dismissButton = { TextButton(onClick = { showAddTask = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    payrollTarget?.let { emp ->
        val empTxs = state.transactions.filter { it.employeeId == emp.id }
        val netSalary = (emp.salaryAmount - emp.debt).coerceAtLeast(0.0)
        AlertDialog(
            onDismissRequest = { payrollTarget = null },
            title = { Text(tr("كشف راتب: ${emp.name}", "Payroll Statement: ${emp.name}"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("الراتب الأساسي: ${formatIqd(emp.salaryAmount)}", "Base Salary: ${formatIqd(emp.salaryAmount)}"))
                    Text(tr("إجمالي السلف / الديون: ${formatIqd(emp.debt)}", "Advances / Debt: ${formatIqd(emp.debt)}"), color = CoralDanger)
                    Text(tr("صافي المستحق للصرف: ${formatIqd(netSalary)}", "Net Payable: ${formatIqd(netSalary)}"), fontWeight = FontWeight.Bold, color = EmeraldSecondary)
                    if (empTxs.isNotEmpty()) {
                        Text(tr("آخر الحركات (${empTxs.size}):", "Recent Entries:"), fontWeight = FontWeight.SemiBold)
                        empTxs.take(4).forEach { tx ->
                            Text("• ${tx.title}: ${formatIqd(tx.amount)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (emp.debt > 0.0) viewModel.performTeamAction(emp, "SALARY_DEDUCT", emp.debt.coerceAtMost(emp.salaryAmount))
                    payrollTarget = null
                }) { Text(tr("استقطاع وصرف الراتب", "Deduct & Settle")) }
            },
            dismissButton = { TextButton(onClick = { payrollTarget = null }) { Text(tr("إغلاق", "Close")) } }
        )
    }

    permsTarget?.let { emp ->
        var restrict by remember(emp) { mutableStateOf(emp.restrictionsEnabled) }
        var cashLim by remember(emp) { mutableStateOf(emp.cashLimit.toLong().toString()) }
        var debtLim by remember(emp) { mutableStateOf(emp.debtLimit.toLong().toString()) }
        var canRenew by remember(emp) { mutableStateOf(emp.canRenew) }
        var canDebt by remember(emp) { mutableStateOf(emp.canCollectDebt) }
        var canRep by remember(emp) { mutableStateOf(emp.canViewReports) }
        AlertDialog(
            onDismissRequest = { permsTarget = null },
            title = { Text(tr("صلاحيات وحدود: ${emp.name}", "Permissions & Limits"), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = restrict, onCheckedChange = { restrict = it }); Text(tr("تفعيل السقوف والقيود", "Enable Limits")) }
                    NumberTextField(value = cashLim, onValueChange = { cashLim = it }, label = tr("سقف النقد اليومي", "Cash Limit"))
                    NumberTextField(value = debtLim, onValueChange = { debtLim = it }, label = tr("سقف الدين المسموح", "Debt Limit"))
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = canRenew, onCheckedChange = { canRenew = it }); Text(tr("تجديد الاشتراكات", "Renew")) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = canDebt, onCheckedChange = { canDebt = it }); Text(tr("تحصيل الديون", "Collect Debt")) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = canRep, onCheckedChange = { canRep = it }); Text(tr("عرض التقارير", "View Reports")) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveTeamMember(
                        emp.copy(
                            restrictionsEnabled = restrict,
                            cashLimit = cashLim.toDoubleOrNull() ?: emp.cashLimit,
                            debtLimit = debtLim.toDoubleOrNull() ?: emp.debtLimit,
                            canRenew = canRenew,
                            canCollectDebt = canDebt,
                            canViewReports = canRep
                        )
                    )
                    permsTarget = null
                }) { Text(tr("حفظ الصلاحيات", "Save")) }
            },
            dismissButton = { TextButton(onClick = { permsTarget = null }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showAddSchedule) {
        val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
        PreventiveScheduleDialog(
            state = state,
            companyId = compId,
            onDismiss = { showAddSchedule = false },
            onSave = { sched ->
                viewModel.nocSavePreventiveSchedule(sched)
                showAddSchedule = false
            }
        )
    }

    if (showRecordInspection) {
        val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
        DeviceInspectionDialog(
            state = state,
            companyId = compId,
            onDismiss = { showRecordInspection = false },
            onSave = { rec ->
                viewModel.nocRecordInspection(rec)
                showRecordInspection = false
            }
        )
    }
}
