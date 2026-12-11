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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import com.example.data.model.CardStatus
import com.example.data.model.PaymentMode
import com.example.data.model.ProviderType
import com.example.data.model.ScratchCard
import com.example.data.model.ServicePackage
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
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackagesAndCardsScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) } // 0 Packages, 1 Cards, 2 Fixed & Discounts
    var cardFilter by remember { mutableStateOf<CardStatus?>(null) }
    var showBulkTransferDialog by remember { mutableStateOf(false) }
    var showAddPkg by remember { mutableStateOf(false) }
    var showBuyCards by remember { mutableStateOf(false) }
    var transferCard by remember { mutableStateOf<ScratchCard?>(null) }
    var renewWithCard by remember { mutableStateOf<ScratchCard?>(null) }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("الباقات والكارتات", "Packages & Cards"),
                onBack = onBack,
                actions = {
                    if (tab == 0 && state.rolePermissions.canManageCompanySettings) {
                        CompactButton(
                            text = tr("باقة", "Pkg"),
                            icon = Icons.Filled.Add,
                            onClick = { showAddPkg = true },
                            modifier = Modifier.testTag("add_package_btn")
                        )
                    } else if (tab == 1 && (state.rolePermissions.canManageSalesAndInventory || state.rolePermissions.canManageInventory)) {
                        CompactButton(
                            text = tr("كارتات", "Buy Cards"),
                            icon = Icons.Filled.Add,
                            onClick = { showBuyCards = true },
                            modifier = Modifier.testTag("buy_cards_btn")
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(tr("الباقات (${state.packages.size})", "Packages")) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(tr("الكارتات (${state.cards.size})", "Cards")) })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(tr("الخصومات والثابت", "Pricing Rules")) })
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (tab) {
                    0 -> {
                        if (state.packages.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Wifi,
                                    title = tr("لا توجد باقات", "No Packages"),
                                    description = tr("أضف باقات الإنترنت مع سعر الشراء والبيع لحساب الأرباح تلقائياً.", "Add service packages with cost & selling price."),
                                    actionText = tr("إضافة باقة", "Add Package"),
                                    onAction = { showAddPkg = true }
                                )
                            }
                        } else {
                            items(state.packages, key = { it.id }) { pkg ->
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(pkg.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                            Text("${pkg.speedMbps} Mbps · ${pkg.durationDays} يوم · ${pkg.providerType}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (state.rolePermissions.canManageCompanySettings) {
                                            IconButton(onClick = { viewModel.deletePackage(pkg.id) }) {
                                                Icon(Icons.Filled.Delete, contentDescription = tr("حذف الباقة", "Delete Package"), tint = CoralDanger)
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            tr("بيع: ${formatIqd(pkg.sellingPrice)}", "Sell: ${formatIqd(pkg.sellingPrice)}"),
                                            color = EmeraldSecondary,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                        Text(
                                            tr("شراء: ${formatIqd(pkg.purchaseCost)}", "Cost: ${formatIqd(pkg.purchaseCost)}"),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                        Text(
                                            tr("مدير: ${formatIqd(pkg.subManagerPrice)}", "Mgr: ${formatIqd(pkg.subManagerPrice)}"),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(tr("الربح الصافي للوحدة: ${formatIqd(pkg.profitPerUnit)}", "Unit Profit: ${formatIqd(pkg.profitPerUnit)}"), style = MaterialTheme.typography.labelMedium, color = CyanPrimary)
                                }
                            }
                        }
                    }

                    1 -> {
                        val filteredCards = if (cardFilter == null) state.cards else state.cards.filter { it.status == cardFilter!!.name }
                        val unassignedUnused = state.cards.filter { it.status == CardStatus.UNUSED.name && it.assignedManagerId.isNullOrBlank() }
                        val cardOrders = state.transactions.filter { it.type == com.example.data.model.TransactionType.CARD_ORDER.name }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = cardFilter == null,
                                    onClick = { cardFilter = null },
                                    label = { Text(tr("الكل (${state.cards.size})", "All"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                )
                                CardStatus.entries.forEach { st ->
                                    FilterChip(
                                        selected = cardFilter == st,
                                        onClick = { cardFilter = st },
                                        label = { Text(st.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                    )
                                }
                            }
                        }
                        if (unassignedUnused.isNotEmpty() && (state.rolePermissions.canManageSalesAndInventory || state.rolePermissions.canManageInventory)) {
                            item {
                                CompactOutlinedButton(
                                    text = tr("تحويل جماعي (${unassignedUnused.size} كارت)", "Bulk Assign (${unassignedUnused.size} cards)"),
                                    onClick = { showBulkTransferDialog = true },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        if (cardOrders.isNotEmpty()) {
                            item {
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                    Text(tr("سجل طلبات الكارتات (${cardOrders.size})", "Card Orders (${cardOrders.size})"), fontWeight = FontWeight.Bold)
                                    cardOrders.take(3).forEach { ord ->
                                        Text("• ${ord.title} (${formatIqd(ord.amount)})", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        if (filteredCards.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.ConfirmationNumber,
                                    title = tr("لا توجد كارتات", "No Scratch Cards"),
                                    description = tr("قم بشراء دفعة كارتات وتوزيعها للمدراء الفرعيين أو تجديد اشتراكات بها.", "Purchase card batches to assign or redeem."),
                                    actionText = if (state.rolePermissions.canManageSalesAndInventory || state.rolePermissions.canManageInventory) tr("شراء دفعة", "Purchase Batch") else null,
                                    onAction = { showBuyCards = true }
                                )
                            }
                        } else {
                            items(filteredCards, key = { it.id }) { card ->
                                val statusColor = when (card.status) {
                                    CardStatus.UNUSED.name -> EmeraldSecondary
                                    CardStatus.USED.name -> CyanPrimary
                                    else -> AmberWarning
                                }
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = statusColor) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${card.serialNumber} · PIN: ${card.pinCode}", fontWeight = FontWeight.Bold)
                                            Text("${card.packageName} · السلسلة ${card.series}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (!card.assignedManagerName.isNullOrBlank()) {
                                                Text(tr("بيد المدير: ${card.assignedManagerName}", "Manager: ${card.assignedManagerName}"), style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                                            }
                                        }
                                        StatusPill(text = card.status, color = statusColor)
                                    }
                                    if (card.status == CardStatus.UNUSED.name) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (state.rolePermissions.canManageSalesAndInventory || state.rolePermissions.canManageInventory) {
                                                CompactOutlinedButton(
                                                    text = tr("تحويل لمدير", "Assign Mgr"),
                                                    icon = Icons.Filled.Send,
                                                    onClick = { transferCard = card },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            if (state.rolePermissions.canRenewSubscribers) {
                                                CompactButton(
                                                    text = tr("تفعيل لمشترك", "Redeem"),
                                                    onClick = { renewWithCard = card },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        val specialSubs = state.subscribers.filter { it.fixedPrice > 0 || it.discountAmount > 0 }
                        item {
                            var baseInput by remember { mutableStateOf("45000") }
                            var discInput by remember { mutableStateOf("5000") }
                            var fixedInput by remember { mutableStateOf("0") }
                            val b = baseInput.toDoubleOrNull() ?: 0.0
                            val d = discInput.toDoubleOrNull() ?: 0.0
                            val f = fixedInput.toDoubleOrNull() ?: 0.0
                            val finalPrice = if (f > 0.0) f else (b - d).coerceAtLeast(0.0)
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                Text(tr("قاعدة الأولوية وحاسبة التسعير", "Priority Rule & Price Calculator"), fontWeight = FontWeight.Bold)
                                Text(tr("السعر الثابت يلغي الخصم، وعند إزالته يُستأنف الخصم أو سعر الباقة.", "Fixed price overrides discount."), style = MaterialTheme.typography.bodySmall)
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    NumberTextField(value = baseInput, onValueChange = { baseInput = it }, label = tr("الأساسي", "Base"), modifier = Modifier.weight(1f))
                                    NumberTextField(value = discInput, onValueChange = { discInput = it }, label = tr("الخصم", "Disc"), modifier = Modifier.weight(1f))
                                    NumberTextField(value = fixedInput, onValueChange = { fixedInput = it }, label = tr("الثابت", "Fixed"), modifier = Modifier.weight(1f))
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(tr("السعر النهائي عند التجديد: ${formatIqd(finalPrice)}", "Final Renewal Price: ${formatIqd(finalPrice)}"), fontWeight = FontWeight.Bold, color = EmeraldSecondary)
                            }
                        }
                        item {
                            Text(tr("المشتركون ذوو التسعيرة الخاصة (${specialSubs.size})", "Special Pricing (${specialSubs.size})"), fontWeight = FontWeight.Bold)
                        }
                        items(specialSubs, key = { it.id }) { sub ->
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sub.fullName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(sub.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    if (sub.fixedPrice > 0) {
                                        StatusPill(text = tr("ثابت: ${formatIqd(sub.fixedPrice)}", "Fixed: ${formatIqd(sub.fixedPrice)}"), color = CyanPrimary)
                                    } else {
                                        StatusPill(text = tr("خصم: ${formatIqd(sub.discountAmount)}", "Discount: ${formatIqd(sub.discountAmount)}"), color = EmeraldSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddPkg) {
        AddPackageDialog(state, viewModel) { showAddPkg = false }
    }
    if (showBuyCards) {
        BuyCardsDialog(state, viewModel) { showBuyCards = false }
    }
    transferCard?.let { card ->
        TransferCardDialog(card, state, viewModel) { transferCard = null }
    }
    if (showBulkTransferDialog) {
        val managers = state.teamMembers.filter { it.role == TeamRole.SUB_MANAGER.name }
        val unassignedIds = state.cards.filter { it.status == CardStatus.UNUSED.name && it.assignedManagerId.isNullOrBlank() }.map { it.id }
        var chosen by remember { mutableStateOf(managers.firstOrNull()) }
        AlertDialog(
            onDismissRequest = { showBulkTransferDialog = false },
            title = { Text(tr("تحويل جماعي (${unassignedIds.size} كارت)", "Bulk Transfer Cards")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (managers.isEmpty()) Text(tr("لا يوجد مدراء فرعيون.", "No sub-managers."))
                    else managers.forEach { mgr ->
                        CompactOutlinedButton(
                            text = "${mgr.name}${if (chosen?.id == mgr.id) " ✓" else ""}",
                            onClick = { chosen = mgr },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(enabled = chosen != null && unassignedIds.isNotEmpty(), onClick = {
                    viewModel.transferCardsToManager(unassignedIds, chosen!!.id, chosen!!.name)
                    showBulkTransferDialog = false
                }) { Text(tr("تحويل الكل", "Transfer All")) }
            },
            dismissButton = { TextButton(onClick = { showBulkTransferDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
    renewWithCard?.let { card ->
        RedeemCardDialog(card, state, viewModel) { renewWithCard = null }
    }
}

@Composable
private fun AddPackageDialog(state: MainErpUiState, viewModel: MainErpViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var speed by remember { mutableStateOf("50") }
    var days by remember { mutableStateOf("30") }
    var cost by remember { mutableStateOf("18000") }
    var sell by remember { mutableStateOf("35000") }
    var mgrPrice by remember { mutableStateOf("26000") }
    var portalVisible by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("إضافة باقة جديدة", "Add Package"), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم الباقة", "Package Name")) }, modifier = Modifier.fillMaxWidth())
                NumberTextField(value = speed, onValueChange = { speed = it }, label = "Speed (Mbps)", allowDecimal = false)
                NumberTextField(value = days, onValueChange = { days = it }, label = tr("المدة (أيام)", "Duration (Days)"), allowDecimal = false)
                NumberTextField(value = cost, onValueChange = { cost = it }, label = tr("كلفة الشراء", "Purchase Cost"))
                NumberTextField(value = sell, onValueChange = { sell = it }, label = tr("سعر البيع", "Selling Price"))
                NumberTextField(value = mgrPrice, onValueChange = { mgrPrice = it }, label = tr("سعر المدير الفرعي", "Sub-Manager Price"))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("عرض في بوابة المشترك", "Show in Portal"), modifier = Modifier.weight(1f))
                    Switch(checked = portalVisible, onCheckedChange = { portalVisible = it })
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    val companyId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                    viewModel.savePackage(
                        ServicePackage(
                            companyId = companyId,
                            name = name.trim(),
                            providerType = state.activeCompany?.providerType ?: ProviderType.LOCAL.name,
                            speedMbps = speed.toLongOrNull() ?: 35L,
                            durationDays = days.toLongOrNull() ?: 30L,
                            purchaseCost = cost.toDoubleOrNull() ?: 0.0,
                            sellingPrice = sell.toDoubleOrNull() ?: 0.0,
                            subManagerPrice = mgrPrice.toDoubleOrNull() ?: 0.0,
                            portalVisible = portalVisible,
                            sortOrder = (state.packages.size + 1).toLong()
                        )
                    )
                    onDismiss()
                }
            ) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BuyCardsDialog(state: MainErpUiState, viewModel: MainErpViewModel, onDismiss: () -> Unit) {
    var selectedPkg by remember { mutableStateOf(state.packages.firstOrNull()) }
    var series by remember { mutableStateOf("ISP26") }
    var qty by remember { mutableStateOf("5") }
    var pkgMenu by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("شراء دفعة كارتات", "Purchase Card Batch"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.packages.isEmpty()) {
                    Text(tr("أضف باقة أولاً.", "Add a package first."))
                } else {
                    ExposedDropdownMenuBox(expanded = pkgMenu, onExpandedChange = { pkgMenu = !pkgMenu }) {
                        OutlinedTextField(
                            value = selectedPkg?.name.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(tr("الباقة", "Package")) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = pkgMenu) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = pkgMenu, onDismissRequest = { pkgMenu = false }) {
                            state.packages.forEach { p ->
                                DropdownMenuItem(text = { Text(p.name) }, onClick = { selectedPkg = p; pkgMenu = false })
                            }
                        }
                    }
                    OutlinedTextField(value = series, onValueChange = { series = it }, label = { Text(tr("رمز السلسلة", "Series Code")) }, modifier = Modifier.fillMaxWidth())
                    NumberTextField(value = qty, onValueChange = { qty = it }, label = tr("الكمية (1-50)", "Quantity (1-50)"), allowDecimal = false)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedPkg != null && (qty.toIntOrNull() ?: 0) in 1..50,
                onClick = {
                    val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                    viewModel.purchaseCardBatch(compId, selectedPkg!!, series.ifBlank { "CRD" }, qty.toIntOrNull() ?: 5)
                    onDismiss()
                }
            ) { Text(tr("شراء وتوليد", "Generate")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@Composable
private fun TransferCardDialog(card: ScratchCard, state: MainErpUiState, viewModel: MainErpViewModel, onDismiss: () -> Unit) {
    val managers = state.teamMembers.filter { it.role == TeamRole.SUB_MANAGER.name }
    var chosen by remember { mutableStateOf(managers.firstOrNull()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تحويل الكارت لمدير فرعي", "Assign Card to Manager")) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (managers.isEmpty()) {
                    Text(tr("لا يوجد مدراء فرعيون مضافون.", "No sub-managers available."))
                } else {
                    managers.forEach { mgr ->
                        CompactOutlinedButton(
                            text = "${mgr.name}${if (chosen?.id == mgr.id) " ✓" else ""}",
                            onClick = { chosen = mgr },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = chosen != null,
                onClick = {
                    viewModel.transferCardsToManager(listOf(card.id), chosen!!.id, chosen!!.name)
                    onDismiss()
                }
            ) { Text(tr("تحويل", "Transfer")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@Composable
private fun RedeemCardDialog(card: ScratchCard, state: MainErpUiState, viewModel: MainErpViewModel, onDismiss: () -> Unit) {
    var chosenSub by remember { mutableStateOf(state.subscribers.firstOrNull()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تفعيل الكارت لمشترك", "Redeem Card for Subscriber")) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.subscribers.take(8).forEach { sub ->
                    CompactOutlinedButton(
                        text = "${sub.fullName}${if (chosenSub?.id == sub.id) " ✓" else ""}",
                        onClick = { chosenSub = sub },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = chosenSub != null,
                onClick = {
                    val pkg = state.packages.firstOrNull { it.id == card.packageId } ?: state.packages.firstOrNull()
                    if (pkg != null) {
                        viewModel.renewSubscriber(chosenSub!!, pkg, PaymentMode.CARD, pkg.sellingPrice, false, card.id)
                    }
                    onDismiss()
                }
            ) { Text(tr("تفعيل الآن", "Redeem")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}
