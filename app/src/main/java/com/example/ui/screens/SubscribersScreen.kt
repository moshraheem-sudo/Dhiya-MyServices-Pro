package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.NetworkProbeHelper
import com.example.core.utils.formatDate
import com.example.core.utils.formatIqd
import com.example.core.utils.formatIqdCompact
import com.example.core.utils.tr
import com.example.data.model.MessageChannel
import com.example.data.model.NotificationCategory
import com.example.data.model.PaymentMode
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.model.TeamRole
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.SearchInputField
import com.example.ui.components.StatusPill
import com.example.ui.components.TinyButtonPadding
import com.example.ui.components.VpnOutOfNetworkBanner
import com.example.ui.components.rememberVoiceSearchLauncher
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel
import com.example.viewmodel.SubscriberFilter
import com.example.viewmodel.SubscriberSort

import com.example.noc.contracts.TransportMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubscribersScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    openAddDialogTrigger: Int = 0,
    onOpenSubscriberWorkspace: (String) -> Unit = {},
    // Phase 7D.2: direct prefilled-editor entry from detail surfaces.
    editSubscriberId: String? = null,
    editRequestKey: Int = 0
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var sortBy by remember { mutableStateOf(SubscriberSort.EXPIRY_DATE) }
    var sortAsc by remember { mutableStateOf(true) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var selectedPkgId by remember { mutableStateOf<String?>(null) }
    var selectedMgrId by remember { mutableStateOf<String?>(null) }
    var pkgMenuOpen by remember { mutableStateOf(false) }
    var mgrMenuOpen by remember { mutableStateOf(false) }
    var expandAll by remember { mutableStateOf(false) }
    var pageSize by remember { mutableIntStateOf(10) }
    var currentPage by remember { mutableIntStateOf(0) }
    var showAddEditDialog by remember(openAddDialogTrigger) { mutableStateOf(openAddDialogTrigger > 0) }
    var editingSubscriber by remember { mutableStateOf<Subscriber?>(null) }
    // Phase 7D.2: open the selected subscriber's prefilled editor directly
    // (requested from the detail sheet / workspace Edit actions).
    LaunchedEffect(editRequestKey, editSubscriberId) {
        if (editRequestKey > 0 && !editSubscriberId.isNullOrBlank()) {
            state.subscribers.firstOrNull { it.id == editSubscriberId }?.let { target ->
                editingSubscriber = target
                showAddEditDialog = true
            }
        }
    }
    var detailSubscriber by remember { mutableStateOf<Subscriber?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<String>() }
    var columnsDialogOpen by remember { mutableStateOf(false) }
    var showColArea by remember { mutableStateOf(true) }
    var showColUsage by remember { mutableStateOf(true) }
    var showColDebt by remember { mutableStateOf(true) }
    var vpnBannerDismissed by remember { mutableStateOf(false) }
    var quickPayDebtTarget by remember { mutableStateOf<Subscriber?>(null) }

    val launchVoice = rememberVoiceSearchLauncher { spoken ->
        searchQuery = spoken
        currentPage = 0
    }

    val managers = remember(state.teamMembers) { state.teamMembers.filter { it.role == TeamRole.SUB_MANAGER.name } }

    val filtered = remember(state.subscribers, state.selectedSubscriberFilter, searchQuery, sortBy, sortAsc, selectedPkgId, selectedMgrId) {
        val base = state.subscribers.filter { sub ->
            val matchesFilter = when (state.selectedSubscriberFilter) {
                SubscriberFilter.ALL -> true
                SubscriberFilter.ACTIVE -> sub.status == SubscriberStatus.ACTIVE.name
                SubscriberFilter.EXPIRING -> sub.status == SubscriberStatus.EXPIRING.name
                SubscriberFilter.EXPIRED -> sub.status == SubscriberStatus.EXPIRED.name
                SubscriberFilter.ONLINE -> sub.online
                SubscriberFilter.OFFLINE -> !sub.online
                SubscriberFilter.WITHOUT_INTERNET -> sub.withoutInternet
                SubscriberFilter.WITH_DEBT -> sub.debtAmount > 0.0
                SubscriberFilter.WITH_CREDIT -> sub.creditBalance > 0.0
                SubscriberFilter.NEGLECTED -> sub.neglected
                SubscriberFilter.DISABLED -> sub.status == SubscriberStatus.DISABLED.name
                SubscriberFilter.SUSPENDED -> sub.status == SubscriberStatus.SUSPENDED.name
                SubscriberFilter.INACTIVE -> sub.status == SubscriberStatus.INACTIVE.name
                SubscriberFilter.TELEGRAM_LINKED -> sub.telegramLinked
                SubscriberFilter.FREE_TRIAL -> sub.isFreeTrial
            }
            val matchesPkg = selectedPkgId == null || sub.packageId == selectedPkgId
            val matchesMgr = selectedMgrId == null || sub.managerId == selectedMgrId
            val q = searchQuery.trim().lowercase()
            val matchesSearch = q.isEmpty() ||
                sub.fullName.lowercase().contains(q) ||
                sub.username.lowercase().contains(q) ||
                sub.phone.lowercase().contains(q) ||
                sub.area.orEmpty().lowercase().contains(q)
            matchesFilter && matchesPkg && matchesMgr && matchesSearch
        }
        val sorted = when (sortBy) {
            SubscriberSort.EXPIRY_DATE -> base.sortedBy { it.expiryDateMillis }
            SubscriberSort.REMAINING_DAYS -> base.sortedBy { it.remainingDays }
            SubscriberSort.DEBT -> base.sortedBy { it.debtAmount }
            SubscriberSort.NAME -> base.sortedBy { it.fullName }
            SubscriberSort.USERNAME -> base.sortedBy { it.username }
            SubscriberSort.PACKAGE -> base.sortedBy { it.packageName }
            SubscriberSort.PHONE -> base.sortedBy { it.phone }
            SubscriberSort.USAGE -> base.sortedBy { it.downloadGb + it.uploadGb }
            SubscriberSort.PRICE -> base.sortedBy { it.packagePrice }
        }
        if (sortAsc) sorted else sorted.reversed()
    }

    val totalPages = ((filtered.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val safePage = currentPage.coerceIn(0, totalPages - 1)
    val pageItems = filtered.drop(safePage * pageSize).take(pageSize)

    BoxWithConstraints(modifier = Modifier.fillMaxSize().testTag("subscribers_screen")) {
        val isExpandedWidth = maxWidth >= 840.dp

        Row(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = tr("المشتركين (${filtered.size})", "Subscribers (${filtered.size})"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            IconButton(onClick = { vpnBannerDismissed = !vpnBannerDismissed }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Filled.Shield,
                                    contentDescription = tr("تنبيه VPN", "VPN Banner"),
                                    tint = if (!vpnBannerDismissed) EmeraldSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { expandAll = !expandAll }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    if (expandAll) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = tr("توسيع/طي الكل", "Expand/Collapse All"),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (isExpandedWidth) {
                                IconButton(onClick = { columnsDialogOpen = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Filled.ViewColumn, contentDescription = tr("أعمدة الجدول", "Columns"), modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(
                                onClick = {
                                    selectionMode = !selectionMode
                                    if (!selectionMode) selectedIds.clear()
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    if (selectionMode) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                                    contentDescription = tr("تحديد متعدد", "Bulk Select"),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Box {
                                IconButton(onClick = { sortMenuOpen = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Filled.Sort, contentDescription = tr("ترتيب", "Sort"), modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                                    SubscriberSort.entries.forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text("${option.labelAr} (${if (sortBy == option && !sortAsc) "تنازلي" else "تصاعدي"})") },
                                            onClick = {
                                                if (sortBy == option) sortAsc = !sortAsc else { sortBy = option; sortAsc = true }
                                                sortMenuOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                            if (state.rolePermissions.canAddSubscribers) {
                                CompactButton(
                                    text = tr("إضافة", "Add"),
                                    icon = Icons.Filled.Add,
                                    onClick = { editingSubscriber = null; showAddEditDialog = true },
                                    modifier = Modifier.testTag("add_subscriber_btn")
                                )
                            }
                        }
                    }

                    SearchInputField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it; currentPage = 0 },
                        placeholder = tr("بحث بالاسم، اليوزر، الهاتف، المنطقة...", "Search name, username, phone, area..."),
                        testTag = "subscribers_search_input",
                        onVoiceClick = launchVoice
                    )

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(SubscriberFilter.entries) { filter ->
                            FilterChip(
                                selected = state.selectedSubscriberFilter == filter,
                                onClick = { viewModel.setSubscriberFilter(filter); currentPage = 0 },
                                label = { Text(tr(filter.labelAr, filter.labelEn), maxLines = 1, softWrap = false) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            val pkgLabel = state.packages.firstOrNull { it.id == selectedPkgId }?.name ?: tr("كل الباقات", "All Packages")
                            FilterChip(selected = selectedPkgId != null, onClick = { pkgMenuOpen = true }, label = { Text(pkgLabel, maxLines = 1, softWrap = false) })
                            DropdownMenu(expanded = pkgMenuOpen, onDismissRequest = { pkgMenuOpen = false }) {
                                DropdownMenuItem(text = { Text(tr("كل الباقات", "All Packages")) }, onClick = { selectedPkgId = null; currentPage = 0; pkgMenuOpen = false })
                                state.packages.forEach { p ->
                                    DropdownMenuItem(text = { Text(p.name) }, onClick = { selectedPkgId = p.id; currentPage = 0; pkgMenuOpen = false })
                                }
                            }
                        }
                        if (managers.isNotEmpty()) {
                            Box {
                                val mgrLabel = managers.firstOrNull { it.id == selectedMgrId }?.name ?: tr("كل المدراء", "All Managers")
                                FilterChip(selected = selectedMgrId != null, onClick = { mgrMenuOpen = true }, label = { Text(mgrLabel, maxLines = 1, softWrap = false) })
                                DropdownMenu(expanded = mgrMenuOpen, onDismissRequest = { mgrMenuOpen = false }) {
                                    DropdownMenuItem(text = { Text(tr("كل المدراء", "All Managers")) }, onClick = { selectedMgrId = null; currentPage = 0; mgrMenuOpen = false })
                                    managers.forEach { m ->
                                        DropdownMenuItem(text = { Text(m.name) }, onClick = { selectedMgrId = m.id; currentPage = 0; mgrMenuOpen = false })
                                    }
                                }
                            }
                        }
                        listOf(10, 25, 50).forEach { sz ->
                            FilterChip(selected = pageSize == sz, onClick = { pageSize = sz; currentPage = 0 }, label = { Text("$sz/صفحة", maxLines = 1, softWrap = false) })
                        }
                    }

                    if (selectionMode) {
                        ErpCard(accentColor = CyanPrimary, contentPadding = PaddingValues(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(tr("المحدد: ${selectedIds.size}", "Selected: ${selectedIds.size}"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                CompactOutlinedButton(
                                    text = if (selectedIds.size == filtered.size && filtered.isNotEmpty()) tr("إلغاء الكل", "Clear") else tr("تحديد الكل", "Select All"),
                                    onClick = {
                                        if (selectedIds.size == filtered.size) selectedIds.clear()
                                        else { selectedIds.clear(); selectedIds.addAll(filtered.map { it.id }) }
                                    }
                                )

                                if (selectedIds.isNotEmpty()) {
                                    val targets = state.subscribers.filter { it.id in selectedIds }
                                    if (state.rolePermissions.canRenewSubscribers) {
                                        CompactOutlinedButton(
                                            text = tr("تجديد جماعي", "Bulk Renew"),
                                            onClick = {
                                                state.packages.firstOrNull()?.let { viewModel.bulkRenewSubscribers(targets, it, PaymentMode.CASH) }
                                                selectedIds.clear(); selectionMode = false
                                            }
                                        )
                                    }
                                    if (state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance) {
                                        CompactOutlinedButton(
                                            text = tr("تسديد جماعي", "Bulk Pay"),
                                            onClick = {
                                                viewModel.bulkPaySubscribersDebt(targets)
                                                selectedIds.clear(); selectionMode = false
                                            }
                                        )
                                    }
                                    if (state.rolePermissions.canAddSubscribers || state.rolePermissions.canRenewSubscribers) {
                                        CompactOutlinedButton(
                                            text = tr("تشغيل جماعي", "Enable All"),
                                            onClick = {
                                                viewModel.bulkUpdateSubscribersStatus(targets, SubscriberStatus.ACTIVE, online = true)
                                                selectedIds.clear(); selectionMode = false
                                            }
                                        )
                                        CompactOutlinedButton(
                                            text = tr("فصل المتصلين", "Disconnect"),
                                            onClick = {
                                                viewModel.bulkUpdateSubscribersStatus(targets, SubscriberStatus.SUSPENDED, online = false)
                                                selectedIds.clear(); selectionMode = false
                                            }
                                        )
                                    }
                                    if (state.rolePermissions.canDeleteSubscribers) {
                                        CompactOutlinedButton(
                                            text = tr("حذف جماعي", "Delete All"),
                                            contentColor = CoralDanger,
                                            onClick = {
                                                viewModel.bulkDeleteSubscribers(targets, transferDebt = true)
                                                selectedIds.clear(); selectionMode = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!vpnBannerDismissed && state.noc.reachability.mode == TransportMode.OUTSIDE_NETWORK_UNROUTED) {
                        VpnOutOfNetworkBanner(onDismiss = { vpnBannerDismissed = true })
                    }
                }

                if (pageItems.isEmpty()) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        EmptyStatePanel(
                            icon = Icons.Filled.People,
                            title = tr("لا يوجد مشتركون مطابقون", "No Matching Subscribers"),
                            description = tr("أضف مشتركاً جديداً أو غيّر خيارات البحث والتصفية.", "Add a subscriber or adjust filters."),
                            actionText = if (state.rolePermissions.canAddSubscribers) tr("إضافة مشترك", "Add Subscriber") else null,
                            onAction = { editingSubscriber = null; showAddEditDialog = true }
                        )
                    }
                } else if (isExpandedWidth) {
                    LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("المشترك", "Subscriber"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.5f))
                                    Text(tr("الباقة", "Package"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(tr("الحالة", "Status"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
                                    Text(tr("الانتهاء", "Expiry"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
                                    if (showColDebt) Text(tr("الدين", "Debt"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
                                    if (showColUsage) Text(tr("الاستهلاك", "Usage"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
                                    if (showColArea) Text(tr("المنطقة", "Area"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
                                }
                            }
                        }
                        items(pageItems, key = { it.id }) { sub ->
                            val isSelected = sub.id in selectedIds
                            ErpCard(
                                onClick = {
                                    if (selectionMode) { if (isSelected) selectedIds.remove(sub.id) else selectedIds.add(sub.id) }
                                    else detailSubscriber = sub
                                },
                                accentColor = if (detailSubscriber?.id == sub.id) CyanPrimary else null,
                                contentPadding = PaddingValues(12.dp)
                            ) {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    if (selectionMode) Checkbox(checked = isSelected, onCheckedChange = { if (it) selectedIds.add(sub.id) else selectedIds.remove(sub.id) })
                                    Column(modifier = Modifier.weight(1.5f)) {
                                        Text(sub.fullName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${sub.username} · ${sub.phone}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(sub.packageName, modifier = Modifier.weight(1f), maxLines = 1)
                                    Box(modifier = Modifier.weight(0.8f)) { StatusPill(text = sub.status, color = subscriberStatusColor(sub.status)) }
                                    Text("${sub.remainingDays}ي", modifier = Modifier.weight(0.8f))
                                    if (showColDebt) Text(formatIqdCompact(sub.debtAmount), modifier = Modifier.weight(0.8f), color = if (sub.debtAmount > 0) CoralDanger else MaterialTheme.colorScheme.onSurface)
                                    if (showColUsage) Text("${(sub.downloadGb + sub.uploadGb).toInt()} GB", modifier = Modifier.weight(0.8f))
                                    if (showColArea) Text(sub.area ?: "—", modifier = Modifier.weight(0.8f), maxLines = 1)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(pageItems, key = { it.id }) { sub ->
                            val isSelected = sub.id in selectedIds
                            var cardExpanded by remember(expandAll) { mutableStateOf(expandAll) }
                            val statusColor = subscriberStatusColor(sub.status)
                            val daysTint = when {
                                sub.remainingDays <= 0L -> CoralDanger
                                sub.remainingDays <= 4L -> AmberWarning
                                else -> EmeraldSecondary
                            }
                            ErpCard(
                                modifier = Modifier.fillMaxWidth().testTag("subscriber_card_${sub.id}"),
                                accentColor = if (sub.debtAmount > 0) AmberWarning else statusColor,
                                onClick = {
                                    if (selectionMode) { if (isSelected) selectedIds.remove(sub.id) else selectedIds.add(sub.id) }
                                    else detailSubscriber = sub
                                }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (selectionMode) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = { if (it) selectedIds.add(sub.id) else selectedIds.remove(sub.id) }
                                        )
                                    }
                                    // Countdown Day Square Badge
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(daysTint.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                text = "${sub.remainingDays}",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = daysTint,
                                                maxLines = 1
                                            )
                                            Text(
                                                text = tr("يوم", "days"),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = daysTint,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sub.fullName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${sub.username} · ${sub.phone}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Column(horizontalAlignment = Alignment.End) {
                                        StatusPill(text = sub.status, color = statusColor)
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = if (sub.online) tr("متصل", "Online") else tr("غير متصل", "Offline"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (sub.online) EmeraldSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    FlowRow(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            sub.packageName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = CyanPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.align(Alignment.CenterVertically)
                                        )
                                        if (sub.remainingDays >= 29L && sub.status == SubscriberStatus.ACTIVE.name) {
                                            StatusPill(text = tr("اليوم (تفعيل)", "Activated Today"), color = EmeraldSecondary)
                                        }
                                        if (sub.isFreeTrial) {
                                            StatusPill(text = tr("يوزر فري", "Free"), color = VioletTertiary)
                                        }
                                    }
                                    TextButton(
                                        onClick = { cardExpanded = !cardExpanded },
                                        contentPadding = TinyButtonPadding,
                                        modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 32.dp)
                                    ) {
                                        Text(
                                            if (cardExpanded) tr("أقل", "Less") else tr("تفاصيل", "More"),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }

                                // Inline Debt Alert Strip with 1-tap Pay Debt + 1-tap Reminder Bell
                                if (sub.debtAmount > 0.0) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = CoralDanger.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, CoralDanger.copy(alpha = 0.4f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = tr("دين: ${formatIqd(sub.debtAmount)}", "Debt: ${formatIqd(sub.debtAmount)}"),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = CoralDanger,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (state.rolePermissions.canCollectDebt || state.rolePermissions.canManageFinance) {
                                                    IconButton(
                                                        onClick = { quickPayDebtTarget = sub },
                                                        modifier = Modifier.size(34.dp).testTag("inline_pay_debt_${sub.id}")
                                                    ) {
                                                        Icon(Icons.Filled.Payments, contentDescription = tr("تسديد الدين", "Pay Debt"), tint = EmeraldSecondary, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                                IconButton(
                                                    onClick = {
                                                        val msg = "مرحباً ${sub.fullName}، تذكير لطيف بتسديد مبلغ الاشتراك المتبقي (${formatIqd(sub.debtAmount)}) لباقة ${sub.packageName}."
                                                        NetworkProbeHelper.openWhatsApp(context, sub.phone, msg)
                                                        viewModel.logMessage(
                                                            sub.companyId,
                                                            MessageChannel.WHATSAPP,
                                                            sub.fullName,
                                                            sub.phone,
                                                            "تذكير دين",
                                                            msg,
                                                            "تذكير دين ${sub.fullName}",
                                                            NotificationCategory.EXPIRING_SOON
                                                        )
                                                    },
                                                    modifier = Modifier.size(34.dp).testTag("inline_remind_debt_${sub.id}")
                                                ) {
                                                    Icon(Icons.Filled.NotificationsActive, contentDescription = tr("تذكير واتساب", "Send Reminder"), tint = AmberWarning, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                    }
                                }

                                if (cardExpanded) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        tr("الانتهاء: ${formatDate(sub.expiryDateMillis)} · IP: ${sub.ipAddress ?: "—"} · المنطقة: ${sub.area ?: "—"}", "Expiry: ${formatDate(sub.expiryDateMillis)} · IP: ${sub.ipAddress ?: "—"}"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (totalPages > 1 || filtered.size > pageSize) {
                            item {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    CompactOutlinedButton(text = tr("السابق", "Prev"), enabled = safePage > 0, onClick = { currentPage = safePage - 1 })
                                    Text("${safePage + 1} / $totalPages ($pageSize/صفحة)", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    CompactOutlinedButton(text = tr("التالي", "Next"), enabled = safePage < totalPages - 1, onClick = { currentPage = safePage + 1 })
                                }
                            }
                        }
                    }
                }
            }

            if (isExpandedWidth && detailSubscriber != null) {
                val liveSub = state.subscribers.firstOrNull { it.id == detailSubscriber!!.id } ?: detailSubscriber!!
                Surface(modifier = Modifier.width(390.dp).fillMaxHeight(), tonalElevation = 3.dp) {
                    SubscriberDetailContent(
                        subscriber = liveSub, state = state, viewModel = viewModel,
                        onEdit = { editingSubscriber = liveSub; showAddEditDialog = true },
                        onClose = { detailSubscriber = null },
                        onOpenWorkspace = onOpenSubscriberWorkspace
                    )
                }
            }
        }

        if (!isExpandedWidth && detailSubscriber != null) {
            val liveSub = state.subscribers.firstOrNull { it.id == detailSubscriber!!.id } ?: detailSubscriber!!
            AlertDialog(
                onDismissRequest = { detailSubscriber = null },
                confirmButton = {},
                text = {
                    Box(modifier = Modifier.heightIn(max = 560.dp)) {
                        SubscriberDetailContent(
                            subscriber = liveSub, state = state, viewModel = viewModel,
                            onEdit = { editingSubscriber = liveSub; showAddEditDialog = true },
                            onClose = { detailSubscriber = null },
                            onOpenWorkspace = onOpenSubscriberWorkspace
                        )
                    }
                }
            )
        }
    }

    quickPayDebtTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { quickPayDebtTarget = null },
            title = { Text(tr("تأكيد تسديد الدين", "Confirm Debt Payment"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    tr(
                        "هل تريد تسديد كامل دين المشترك ${target.fullName} البالغ ${formatIqd(target.debtAmount)} نقداً؟",
                        "Pay full debt of ${formatIqd(target.debtAmount)} for ${target.fullName} in cash?"
                    )
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.payOrAddDebtOrCredit(target, target.debtAmount, notes = "تسديد مباشر من بطاقة المشترك")
                    quickPayDebtTarget = null
                }) { Text(tr("تسديد الآن", "Pay Now")) }
            },
            dismissButton = {
                TextButton(onClick = { quickPayDebtTarget = null }) { Text(tr("إلغاء", "Cancel")) }
            }
        )
    }

    if (showAddEditDialog) {
        AddEditSubscriberDialog(initial = editingSubscriber, state = state, viewModel = viewModel, onDismiss = { showAddEditDialog = false })
    }

    if (columnsDialogOpen) {
        AlertDialog(
            onDismissRequest = { columnsDialogOpen = false },
            title = { Text(tr("تخصيص أعمدة الجدول", "Customize Columns")) },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = showColDebt, onCheckedChange = { showColDebt = it }); Text(tr("عمود الدين", "Debt Column")) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = showColUsage, onCheckedChange = { showColUsage = it }); Text(tr("عمود الاستهلاك", "Usage Column")) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = showColArea, onCheckedChange = { showColArea = it }); Text(tr("عمود المنطقة", "Area Column")) }
                }
            },
            confirmButton = { Button(onClick = { columnsDialogOpen = false }) { Text(tr("تم", "Done")) } }
        )
    }
}

fun subscriberStatusColor(status: String) = when (status) {
    SubscriberStatus.ACTIVE.name -> EmeraldSecondary
    SubscriberStatus.EXPIRING.name -> AmberWarning
    SubscriberStatus.EXPIRED.name, SubscriberStatus.DISABLED.name, SubscriberStatus.SUSPENDED.name -> CoralDanger
    else -> CyanPrimary
}
